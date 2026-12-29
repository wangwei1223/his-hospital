-- 1E 第 5 步：耗材科室领用（MAT-06）
-- 科室申领单（科室 → 物资库）→ 物资库按申领出库（DOUT：制单 → 提交 → 审核，审核即扣库存、计入科室消耗）→ 科室签收（RECEIVED）或拒收（REFUSED，退回原批次）；
-- 科室退库（DRET）：科室按已签收的出库单明细制单 → 提交 → 物资库接收（加回原批次、冲减科室消耗）或拒收。科室不设二级库存。

CREATE TABLE sto_dreq (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    req_no          varchar(20)   NOT NULL,
    store_id        bigint        NOT NULL,               -- 向哪个库房申领（物资库）
    dept_id         bigint        NOT NULL,               -- 申领科室（临床科室 / 病区 / 医技科室）
    item_kind       varchar(10)   NOT NULL,               -- MATERIAL
    status          varchar(10)   NOT NULL,               -- DRAFT / SUBMITTED / PARTIAL / DONE / CLOSED / CANCELLED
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
CREATE UNIQUE INDEX uk_sto_dreq_no ON sto_dreq (org_id, req_no);
CREATE INDEX idx_sto_dreq_store ON sto_dreq (store_id, status, created_at);
CREATE INDEX idx_sto_dreq_dept ON sto_dreq (dept_id, status, created_at);

CREATE TABLE sto_dreq_item (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    req_id          bigint        NOT NULL,
    line_no         integer       NOT NULL,
    item_code       varchar(16)   NOT NULL,
    item_name       varchar(200)  NOT NULL,
    spec            varchar(100),
    unit            varchar(20),
    pack_unit       varchar(20),
    pack_qty        numeric(10,2),
    unit_type       varchar(4)    NOT NULL,               -- PACK / BASE
    qty             numeric(14,4) NOT NULL,
    base_qty        numeric(14,4) NOT NULL,               -- 申领数量（最小单位）
    issued_qty      numeric(14,4) NOT NULL DEFAULT 0,     -- 已出库（审核通过、未被拒收）
    remark          varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_sto_dreq_item_req ON sto_dreq_item (req_id, line_no);

-- doc_type 新增：DOUT 科室领用出库（req_id → sto_dreq，req_item_id → sto_dreq_item）/ DRET 科室退库（src_item_id → 原 DOUT 明细）
ALTER TABLE sto_doc_item ADD COLUMN src_item_id bigint;
CREATE INDEX idx_sto_doc_item_src ON sto_doc_item (src_item_id);
CREATE INDEX idx_sto_doc_type_time ON sto_doc (doc_type, status, reviewed_at);

INSERT INTO sys_seq (seq_name, prefix, cur_value, width, remark) VALUES
 ('STO_DREQ_NO', 'SL', 0, 10, '科室申领单号'),
 ('STO_DOUT_NO', 'LY', 0, 10, '科室领用出库单号'),
 ('STO_DRET_NO', 'KT', 0, 10, '科室退库单号');

-- ---------------------------------------------------------------- 权限
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (9321,'store:dept',           '科室领用出库', 'Department Issues',      'MENU',  'store', '/store/dept',    NULL, 21, 'BUSINESS'),
 (9322,'store:dept:edit',      '领用出库制单', 'Draft Department Issues','BUTTON','store', NULL,             NULL, 22, 'BUSINESS'),
 (9323,'store:dept:review',    '领用出库审核', 'Approve Department Issues','BUTTON','store', NULL,           NULL, 23, 'BUSINESS'),
 (9324,'store:consume',        '科室消耗与计费','Department Consumption', 'MENU',  'store', '/store/consume', NULL, 24, 'BUSINESS'),
 (9400,'material',             '物资领用',     'Supplies',               'MENU',  NULL,    NULL,             'ShoppingCart', 20, 'BUSINESS'),
 (9401,'material:req',         '科室领用',     'Department Requisition', 'MENU',  'material', '/material/req', NULL, 1, 'BUSINESS'),
 (9402,'material:req:edit',    '申领 / 签收 / 退库','Request, Receive & Return','BUTTON','material', NULL,   NULL, 2, 'BUSINESS');

INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (17,'store:dept'), (17,'store:dept:edit'), (17,'store:dept:review'), (17,'store:consume'),
 (19,'store:dept'), (19,'store:dept:review'), (19,'store:consume'),
 (20,'store:dept'), (20,'store:consume'),
 (14,'material'), (14,'material:req'), (14,'material:req:edit'),
 (15,'material'), (15,'material:req'), (15,'material:req:edit');

-- ---------------------------------------------------------------- 打印：科室领用出库单沿用 STORE_DOC 模板（printXDoc 按 docType 出标题）
