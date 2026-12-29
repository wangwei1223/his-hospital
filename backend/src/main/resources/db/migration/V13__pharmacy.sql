-- 1B 第 5 步：门诊药房（OPD-16 处方审核、配药、发药核对、退药留痕、中药饮片调剂）与药房简单库存。
-- 库存按药品最小单位（dict_drug.unit）计，不分批号效期（1E 药库上线后补）。
-- 处方签发时预占库存：可用 = 库存 - 已签发未发药（pha_rx_task_item.status = RESERVED）。

-- ---------------------------------------------------------------- 费用明细关联到处方明细（退药、退费按行对应）
ALTER TABLE bil_charge ADD COLUMN source_item_id bigint;
CREATE INDEX idx_bil_charge_source_item ON bil_charge (source_item_id);

-- ---------------------------------------------------------------- 库存
CREATE TABLE pha_stock (
    id          bigint PRIMARY KEY,
    org_id      bigint        NOT NULL,
    pharmacy_id bigint        NOT NULL,          -- 药房（org_dept，unit_type = PHARMACY）
    drug_code   varchar(16)   NOT NULL,
    qty         numeric(14,4) NOT NULL DEFAULT 0, -- 实际库存（最小单位）
    location    varchar(30),                       -- 货位
    low_limit   numeric(14,4),                     -- 低库存预警线（最小单位）
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_pha_stock ON pha_stock (org_id, pharmacy_id, drug_code);

-- 库存流水：每次变动一行，qty_after 为变动后的库存
CREATE TABLE pha_stock_log (
    id            bigint PRIMARY KEY,
    org_id        bigint        NOT NULL,
    pharmacy_id   bigint        NOT NULL,
    drug_code     varchar(16)   NOT NULL,
    change_type   varchar(12)   NOT NULL,   -- INIT 期初 / IN 入库 / IMPORT 导入入库 / CHECK 盘点 / DISPENSE 发药 / RETURN 退药
    qty_change    numeric(14,4) NOT NULL,
    qty_after     numeric(14,4) NOT NULL,
    ref_type      varchar(12),              -- DOC 入库/盘点单 / TASK 处方 / RETURN 退药单
    ref_id        bigint,
    ref_no        varchar(30),
    remark        varchar(200),
    operator_name varchar(50),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_pha_stock_log_drug ON pha_stock_log (pharmacy_id, drug_code, created_at);
CREATE INDEX idx_pha_stock_log_time ON pha_stock_log (pharmacy_id, created_at);

-- 入库单 / 盘点单
CREATE TABLE pha_stock_doc (
    id            bigint PRIMARY KEY,
    org_id        bigint       NOT NULL,
    doc_no        varchar(20)  NOT NULL,
    doc_type      varchar(10)  NOT NULL,    -- IN 入库 / CHECK 盘点
    pharmacy_id   bigint       NOT NULL,
    item_count    integer      NOT NULL,
    supplier      varchar(100),
    remark        varchar(200),
    operator_name varchar(50),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_pha_stock_doc_no ON pha_stock_doc (org_id, doc_no);
CREATE INDEX idx_pha_stock_doc_pharmacy ON pha_stock_doc (pharmacy_id, created_at);

CREATE TABLE pha_stock_doc_item (
    id         bigint PRIMARY KEY,
    org_id     bigint        NOT NULL,
    doc_id     bigint        NOT NULL,
    drug_code  varchar(16)   NOT NULL,
    drug_name  varchar(200)  NOT NULL,
    spec       varchar(100),
    unit       varchar(20),
    book_qty   numeric(14,4),               -- 盘点：账面数（开始盘点时）
    actual_qty numeric(14,4),               -- 盘点：实盘数
    qty        numeric(14,4) NOT NULL,      -- 入库数 / 盘点差异（实盘 - 账面）
    qty_after  numeric(14,4) NOT NULL,
    remark     varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_pha_stock_doc_item_doc ON pha_stock_doc_item (doc_id);

-- ---------------------------------------------------------------- 处方调配任务（每张签发的门诊处方一行）
CREATE TABLE pha_rx_task (
    id             bigint PRIMARY KEY,
    org_id         bigint       NOT NULL,
    rx_id          bigint       NOT NULL,
    rx_no          varchar(20)  NOT NULL,
    rx_kind        varchar(10)  NOT NULL,
    pharmacy_id    bigint       NOT NULL,
    patient_id     bigint       NOT NULL,
    visit_id       bigint,
    dept_id        bigint,
    doctor_id      bigint,
    doctor_name    varchar(50),
    rx_date        date         NOT NULL,
    review_status  varchar(10)  NOT NULL,   -- PENDING 待审核 / APPROVED 通过 / REJECTED 退回
    review_comment varchar(300),
    reviewer_id    bigint,
    reviewer_name  varchar(50),
    reviewed_at    timestamp,
    status         varchar(10)  NOT NULL,   -- ACTIVE 待发药 / DISPENSED 已发药（可能部分）/ CLOSED 已关闭
    close_reason   varchar(12),             -- CANCELLED 医生作废 / REJECTED 审方退回 / EXPIRED 过期未缴费 / REFUNDED 已退费 / RETURNED 已全部退药
    prepared_name  varchar(50),
    prepared_at    timestamp,
    dispensed_by   bigint,
    dispensed_name varchar(50),
    dispensed_at   timestamp,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_pha_rx_task_rx ON pha_rx_task (rx_id);
CREATE INDEX idx_pha_rx_task_queue ON pha_rx_task (pharmacy_id, status, rx_date);
CREATE INDEX idx_pha_rx_task_patient ON pha_rx_task (patient_id);

CREATE TABLE pha_rx_task_item (
    id           bigint PRIMARY KEY,
    org_id       bigint        NOT NULL,
    task_id      bigint        NOT NULL,
    pharmacy_id  bigint        NOT NULL,
    rx_item_id   bigint        NOT NULL,
    drug_code    varchar(16)   NOT NULL,
    drug_name    varchar(200)  NOT NULL,
    spec         varchar(100),
    unit         varchar(20),
    qty          numeric(14,4) NOT NULL,
    status       varchar(10)   NOT NULL,   -- RESERVED 预占 / RELEASED 已释放 / DISPENSED 已发药 / RETURNED 已退药
    dispensed_at timestamp,
    return_id    bigint,
    returned_at  timestamp,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_pha_rx_task_item_task ON pha_rx_task_item (task_id);
CREATE INDEX idx_pha_rx_task_item_reserved ON pha_rx_task_item (pharmacy_id, drug_code, status);
CREATE UNIQUE INDEX uk_pha_rx_task_item_rx_item ON pha_rx_task_item (rx_item_id);

-- 退药单：退药后自动生成退费申请
CREATE TABLE pha_return (
    id             bigint PRIMARY KEY,
    org_id         bigint        NOT NULL,
    return_no      varchar(20)   NOT NULL,
    task_id        bigint        NOT NULL,
    pharmacy_id    bigint        NOT NULL,
    patient_id     bigint        NOT NULL,
    reason         varchar(200)  NOT NULL,
    item_count     integer       NOT NULL,
    amount         numeric(12,2) NOT NULL,
    refund_request_ids varchar(200),
    operator_name  varchar(50),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_pha_return_no ON pha_return (org_id, return_no);
CREATE INDEX idx_pha_return_task ON pha_return (task_id);

-- ---------------------------------------------------------------- 编号与参数
INSERT INTO sys_seq (seq_name, prefix, cur_value, width, remark) VALUES
 ('STOCK_IN_NO',    'RK', 0, 10, '药房入库单号'),
 ('STOCK_CHECK_NO', 'PD', 0, 10, '药房盘点单号'),
 ('DRUG_RETURN_NO', 'TY', 0, 10, '退药单号');

INSERT INTO sys_param (param_key, param_value, value_type, category, name, name_en) VALUES
 ('pha.reviewMode',       'PRE',   'STRING', 'SYSTEM', '处方审核时机：PRE 收费前审核（审核通过才能缴费）/ POST 收费后在药房审核',
                                                       'Prescription review: PRE = before payment (only approved prescriptions can be paid) / POST = at the pharmacy after payment'),
 ('pha.westernPharmacy',  'P0400', 'STRING', 'SYSTEM', '门诊西药/中成药处方的发药药房（科室编码）', 'Dispensing pharmacy for outpatient Western/patent prescriptions (dept code)'),
 ('pha.herbalPharmacy',   'P0402', 'STRING', 'SYSTEM', '门诊中药处方的发药药房（科室编码）', 'Dispensing pharmacy for outpatient herbal prescriptions (dept code)'),
 ('pha.rxValidDays',      '1',     'INT',    'SYSTEM', '处方有效天数（1 = 当日有效）；过期未缴费的处方释放预占库存，需重新开具',
                                                       'Prescription validity in days (1 = same day); unpaid expired prescriptions release reserved stock and must be re-issued');

-- ---------------------------------------------------------------- 打印
INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (2712,'PRINT_BIZ_TYPE','DRUG_LABEL','用药标签','Medication Label',12);

-- 处方笺：调配/核对发药填入发药药师（仅当模板未被修改过）
UPDATE print_template SET content = REPLACE(content, '"调配/核对发药："', '"调配/核对发药：{{rx.dispenserName}}"')
 WHERE id = 4 AND revision = 1;

INSERT INTO print_template (id, org_id, code, name, name_en, biz_type, paper_width, paper_height, content, is_default, revision) VALUES
 (13,1,'DRUG_LABEL_DEFAULT','用药标签','Medication Label','DRUG_LABEL',60,40,
 '{"elements":[{"id":"e1","type":"text","x":2,"y":2,"w":36,"h":5,"text":"{{patient.name}}","fontSize":10,"bold":true,"align":"left"},{"id":"e2","type":"text","x":38,"y":2,"w":20,"h":5,"text":"{{patient.genderName}} {{patient.ageText}}","fontSize":7,"bold":false,"align":"right"},{"id":"e3","type":"line","x":2,"y":8,"w":56,"h":0.3},{"id":"e4","type":"text","x":2,"y":9.5,"w":56,"h":5,"text":"{{label.drugName}}","fontSize":9,"bold":true,"align":"left"},{"id":"e5","type":"text","x":2,"y":15,"w":56,"h":4,"text":"{{label.spec}}  共 {{label.qty}}","fontSize":7,"bold":false,"align":"left"},{"id":"e6","type":"text","x":2,"y":20,"w":56,"h":10,"text":"{{label.usage}}","fontSize":10,"bold":true,"align":"left"},{"id":"e7","type":"text","x":2,"y":31,"w":56,"h":4,"text":"{{label.remark}}","fontSize":7,"bold":false,"align":"left"},{"id":"e8","type":"text","x":2,"y":35.5,"w":36,"h":3.5,"text":"{{org.name}} {{label.pharmacyName}}","fontSize":6,"bold":false,"align":"left"},{"id":"e9","type":"text","x":38,"y":35.5,"w":20,"h":3.5,"text":"{{now|date}}","fontSize":6,"bold":false,"align":"right"}]}',
 1, 1);

-- ---------------------------------------------------------------- 权限
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (9000,'pharmacy',             '药房管理', 'Pharmacy',             'MENU',  NULL,       NULL,                  'FirstAidKit', 17,'BUSINESS'),
 (9001,'pharmacy:review',      '处方审核', 'Prescription Review',  'MENU',  'pharmacy', '/pharmacy/review',    NULL, 1,'BUSINESS'),
 (9002,'pharmacy:dispense',    '门诊发药', 'Outpatient Dispensing','MENU',  'pharmacy', '/pharmacy/dispense',  NULL, 2,'BUSINESS'),
 (9003,'pharmacy:return',      '退药',     'Return Drug',          'BUTTON','pharmacy', NULL,                  NULL, 3,'BUSINESS'),
 (9004,'pharmacy:stock',       '药房库存', 'Pharmacy Stock',       'MENU',  'pharmacy', '/pharmacy/stock',     NULL, 4,'BUSINESS'),
 (9005,'pharmacy:stock:in',    '入库登记', 'Stock-in',             'BUTTON','pharmacy', NULL,                  NULL, 5,'BUSINESS'),
 (9006,'pharmacy:stock:check', '盘点',     'Stocktaking',          'BUTTON','pharmacy', NULL,                  NULL, 6,'BUSINESS');

INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 -- 药剂师：审方、发药、退药、库存（本人数据范围内的药房）
 (16,'pharmacy'),(16,'pharmacy:review'),(16,'pharmacy:dispense'),(16,'pharmacy:return'),(16,'pharmacy:stock'),
 (16,'pharmacy:stock:in'),(16,'pharmacy:stock:check'),
 -- 药库管理员：协助药房入库、盘点
 (17,'pharmacy'),(17,'pharmacy:stock'),(17,'pharmacy:stock:in'),(17,'pharmacy:stock:check'),
 -- 财务、院领导：查看库存
 (19,'pharmacy'),(19,'pharmacy:stock'),
 (20,'pharmacy'),(20,'pharmacy:stock');
