-- 1E 第 2 步：药房请领 → 药库出库（制单 + 审核）→ 药房收货；药房退库（药库接收）；退供应商、报损（制单 + 审核）。
-- 药房库存改为批次管理：pha_stock 仍是每个药品的总数（发药预占、可用量照旧用它），pha_stock_lot 记各批次，两者之和一致。
-- 现有药房库存转为一个“期初”批次（批号 INIT、进价 0、无效期）。

-- ---------------------------------------------------------------- 药房批次
CREATE TABLE pha_stock_lot (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    pharmacy_id     bigint        NOT NULL,
    drug_code       varchar(16)   NOT NULL,
    batch_no        varchar(40)   NOT NULL,               -- 期初为 INIT
    expiry_date     date,
    produce_date    date,
    cost_price      numeric(12,6) NOT NULL,               -- 最小单位进价（期初为 0）
    qty             numeric(14,4) NOT NULL DEFAULT 0,
    supplier_id     bigint,
    source          varchar(10)   NOT NULL,               -- INIT 期初 / STORE 库房调入
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_pha_stock_lot ON pha_stock_lot (pharmacy_id, drug_code, batch_no, cost_price);
CREATE INDEX idx_pha_stock_lot_drug ON pha_stock_lot (pharmacy_id, drug_code, expiry_date);

INSERT INTO pha_stock_lot (id, org_id, pharmacy_id, drug_code, batch_no, cost_price, qty, source)
SELECT s.id, s.org_id, s.pharmacy_id, s.drug_code, 'INIT', 0, s.qty, 'INIT'
FROM pha_stock s WHERE s.deleted = 0 AND s.qty > 0;

ALTER TABLE pha_stock_log ADD COLUMN lot_id bigint;
ALTER TABLE pha_stock_log ADD COLUMN batch_no varchar(40);

-- ---------------------------------------------------------------- 请领单（药房 → 药库）
CREATE TABLE sto_req (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    req_no          varchar(20)   NOT NULL,
    store_id        bigint        NOT NULL,               -- 向哪个库房请领
    pharmacy_id     bigint        NOT NULL,               -- 请领药房
    status          varchar(10)   NOT NULL,               -- DRAFT / SUBMITTED / PARTIAL 部分出库 / DONE 已出齐 / CLOSED 已结束（剩余不再出）/ CANCELLED
    item_count      integer       NOT NULL DEFAULT 0,
    remark          varchar(200),
    maker_id        bigint,
    maker_name      varchar(50),
    submitted_at    timestamp,
    closed_name     varchar(50),
    closed_at       timestamp,
    close_reason    varchar(200),
    cancel_reason   varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_sto_req_no ON sto_req (org_id, req_no);
CREATE INDEX idx_sto_req_store ON sto_req (store_id, status, created_at);
CREATE INDEX idx_sto_req_pharmacy ON sto_req (pharmacy_id, status, created_at);

CREATE TABLE sto_req_item (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    req_id          bigint        NOT NULL,
    line_no         integer       NOT NULL,
    drug_code       varchar(16)   NOT NULL,
    drug_name       varchar(200)  NOT NULL,
    spec            varchar(100),
    unit            varchar(20),
    pack_unit       varchar(20),
    pack_qty        numeric(10,2),
    unit_type       varchar(4)    NOT NULL,               -- PACK / BASE
    qty             numeric(14,4) NOT NULL,               -- 录入数量
    base_qty        numeric(14,4) NOT NULL,               -- 请领数量（最小单位）
    issued_qty      numeric(14,4) NOT NULL DEFAULT 0,     -- 已出库（审核通过、未被拒收）的最小单位数量
    remark          varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_sto_req_item_req ON sto_req_item (req_id, line_no);

-- ---------------------------------------------------------------- 库房单据新增类型
-- doc_type：IN 采购入库 / OUT 出库到药房 / RET 药房退库 / SRET 退供应商 / LOSS 报损
-- OUT：DRAFT → SUBMITTED → REVIEWED（已出库、待药房收货）→ RECEIVED 已收货 / REFUSED 药房拒收（退回原批次）
-- RET：药房制单 DRAFT → SUBMITTED（药房库存已扣）→ RECEIVED 药库已接收 / REFUSED 药库拒收（退回药房原批次）
-- SRET、LOSS：DRAFT → SUBMITTED → REVIEWED（审核时扣库存）
ALTER TABLE sto_doc ADD COLUMN req_id bigint;
ALTER TABLE sto_doc ADD COLUMN reason_code varchar(10);           -- 报损原因（字典 STO_LOSS_REASON）
ALTER TABLE sto_doc ADD COLUMN receiver_id bigint;                -- 收货 / 接收 / 拒收人
ALTER TABLE sto_doc ADD COLUMN receiver_name varchar(50);
ALTER TABLE sto_doc ADD COLUMN received_at timestamp;
ALTER TABLE sto_doc ADD COLUMN refuse_reason varchar(200);
CREATE INDEX idx_sto_doc_target ON sto_doc (target_dept_id, doc_type, status);

ALTER TABLE sto_doc_item ADD COLUMN req_item_id bigint;           -- OUT：对应请领明细
ALTER TABLE sto_doc_item ADD COLUMN src_lot_id bigint;            -- RET：药房批次

-- ---------------------------------------------------------------- 单号 / 字典
INSERT INTO sys_seq (seq_name, prefix, cur_value, width, remark) VALUES
 ('STO_REQ_NO',  'QL', 0, 10, '药房请领单号'),
 ('STO_OUT_NO',  'CK', 0, 10, '库房出库单号'),
 ('STO_RET_NO',  'TK', 0, 10, '药房退库单号'),
 ('STO_SRET_NO', 'TH', 0, 10, '退供应商单号'),
 ('STO_LOSS_NO', 'BS', 0, 10, '报损单号');

INSERT INTO dict_type (type_code, name, name_en, standard_ref, editable, sort_no) VALUES
 ('STO_LOSS_REASON', '报损原因', 'Write-off Reason', NULL, 1, 300);
INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (3001,'STO_LOSS_REASON','EXPIRED','过期失效','Expired',1),
 (3002,'STO_LOSS_REASON','DAMAGED','破损','Damaged',2),
 (3003,'STO_LOSS_REASON','SPOILED','霉变变质','Spoiled',3),
 (3004,'STO_LOSS_REASON','RECALL','召回','Recalled',4),
 (3005,'STO_LOSS_REASON','OTHER','其他','Other',9);

-- ---------------------------------------------------------------- 打印：通用库房单据（出库 / 退库 / 退供应商 / 报损）
INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (2902,'PRINT_BIZ_TYPE','STORE_DOC','库房单据（出库 / 退库 / 退货 / 报损）','Store Document (issue / return / write-off)',27);

INSERT INTO print_template (id, org_id, code, name, name_en, biz_type, paper_width, paper_height, content, is_default, revision) VALUES
 (31,1,'STORE_DOC_DEFAULT','库房单据（A4 横向）','Store Document (A4 landscape)','STORE_DOC',297,210,
 '{"elements":[{"id":"e1","type":"text","x":9,"y":7,"w":279,"h":8,"text":"{{org.name}} {{doc.title}}","fontSize":14,"bold":true,"align":"center"},{"id":"e2","type":"text","x":9,"y":17,"w":279,"h":5,"text":"单号：{{doc.docNo}}   {{doc.fromLabel}}：{{doc.fromName}}   {{doc.toLabel}}：{{doc.toName}}   {{doc.extra}}   日期：{{doc.date}}","fontSize":8.5,"bold":false,"align":"left"},{"id":"e3","type":"table","x":9,"y":23,"w":279,"h":160,"field":"rows","fontSize":7.5,"header":true,"headerHeight":7,"rowHeight":7,"columns":[{"title":"序号","width":9,"text":"{{lineNo}}","align":"center"},{"title":"品名","width":50,"text":"{{itemName}}","align":"left"},{"title":"规格","width":32,"text":"{{spec}}","align":"left"},{"title":"生产厂家","width":40,"text":"{{manufacturer}}","align":"left"},{"title":"单位","width":10,"text":"{{unit}}","align":"center"},{"title":"数量","width":18,"text":"{{qty}}","align":"right"},{"title":"批号","width":26,"text":"{{batchNo}}","align":"center"},{"title":"有效期","width":20,"text":"{{expiryDate}}","align":"center"},{"title":"进价金额","width":24,"text":"{{costAmount}}","align":"right"},{"title":"零售金额","width":24,"text":"{{retailAmount}}","align":"right"},{"title":"备注","width":26,"text":"{{remark}}","align":"left"}]},{"id":"e4","type":"text","x":9,"y":186,"w":279,"h":5,"text":"合计：{{doc.itemCount}} 项   进价金额 {{doc.costAmount}}   零售金额 {{doc.retailAmount}}","fontSize":8.5,"bold":false,"align":"left"},{"id":"e5","type":"text","x":9,"y":193,"w":279,"h":5,"text":"制单：{{doc.makerName}}        审核：{{doc.reviewerName}}        {{doc.receiverLabel}}：{{doc.receiverName}}","fontSize":8.5,"bold":false,"align":"left"},{"id":"e6","type":"text","x":9,"y":201,"w":279,"h":5,"text":"第 {{page}} / {{pages}} 页","fontSize":8,"bold":false,"align":"center"}]}',
 1, 1);

-- ---------------------------------------------------------------- 权限
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (9307,'store:out',              '药房出库',   'Issue to Pharmacies',     'MENU',  'store', '/store/out',      NULL, 7,  'BUSINESS'),
 (9308,'store:out:edit',         '出库制单',   'Draft Issues',            'BUTTON','store', NULL,              NULL, 8,  'BUSINESS'),
 (9309,'store:out:review',       '出库审核',   'Approve Issues',          'BUTTON','store', NULL,              NULL, 9,  'BUSINESS'),
 (9310,'store:writeoff',         '退货报损',   'Returns & Write-offs',    'MENU',  'store', '/store/writeoff', NULL, 10, 'BUSINESS'),
 (9311,'store:writeoff:edit',    '退货报损制单','Draft Returns & Write-offs','BUTTON','store', NULL,          NULL, 11, 'BUSINESS'),
 (9312,'store:writeoff:review',  '退货报损审核','Approve Returns & Write-offs','BUTTON','store', NULL,        NULL, 12, 'BUSINESS'),
 (9007,'pharmacy:req',           '药品请领',   'Drug Requisitions',       'MENU',  'pharmacy', '/pharmacy/requisition', NULL, 9, 'BUSINESS'),
 (9008,'pharmacy:req:edit',      '请领 / 收货 / 退库','Requisition, Receipt & Return','BUTTON','pharmacy', NULL, NULL, 10, 'BUSINESS');

INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (17,'store:out'), (17,'store:out:edit'), (17,'store:out:review'), (17,'store:writeoff'), (17,'store:writeoff:edit'), (17,'store:writeoff:review'),
 (19,'store:out'), (19,'store:out:review'), (19,'store:writeoff'), (19,'store:writeoff:review'),
 (20,'store:out'), (20,'store:writeoff'),
 (16,'pharmacy:req'), (16,'pharmacy:req:edit');
