-- 1C 第 5 步：住院药房。病区护士领药（长期医嘱按天领次日用药、临时医嘱随时领）→ 药房汇总发药（扣库存、记药费）→ 病区退药（护士申请、药房确认）
-- 领药按护士校对后生成的每次用药执行记录汇总：同一领药单内同一患者同一药品的用量先合计，再向上取整到最小发药单位。
-- 药品执行前须已发药（临时"立即"医嘱除外，可先用病区备用药执行，之后照常领药）。

-- 领药单：每个病区每个药房一张
CREATE TABLE pha_ip_req (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    req_no          varchar(20)   NOT NULL,
    ward_id         bigint        NOT NULL,
    pharmacy_id     bigint        NOT NULL,
    kind            varchar(10)   NOT NULL,      -- DAILY 长期医嘱按天 / TEMP 临时（含"必要时"、立即医嘱）
    plan_date       date,                        -- DAILY：用药日期
    status          varchar(12)   NOT NULL,      -- SUBMITTED 待发药 / DISPENSED 已发药 / CANCELLED 已撤销
    item_count      integer       NOT NULL DEFAULT 0,
    patient_count   integer       NOT NULL DEFAULT 0,
    amount          numeric(12,2),               -- 发药金额
    submitted_by    bigint,
    submitted_name  varchar(50),
    submitted_at    timestamp,
    dispensed_by    bigint,
    dispensed_name  varchar(50),
    dispensed_at    timestamp,
    cancel_reason   varchar(200),
    remark          varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_pha_ip_req_no ON pha_ip_req (req_no);
CREATE INDEX idx_pha_ip_req_ph ON pha_ip_req (pharmacy_id, status);
CREATE INDEX idx_pha_ip_req_ward ON pha_ip_req (ward_id, submitted_at);

-- 领药明细：领药单内一位患者一种药品一行
CREATE TABLE pha_ip_req_item (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    req_id          bigint        NOT NULL,
    admission_id    bigint        NOT NULL,
    patient_id      bigint        NOT NULL,
    drug_code       varchar(32)   NOT NULL,
    drug_name       varchar(200)  NOT NULL,
    spec            varchar(100),
    unit            varchar(20),
    need_qty        numeric(12,4) NOT NULL,      -- 合计用量（最小单位，未取整）
    qty             numeric(12,4) NOT NULL,      -- 发药数量（取整后）
    dose_count      integer       NOT NULL DEFAULT 0,   -- 用药次数
    status          varchar(12)   NOT NULL,      -- PENDING 待发 / DISPENSED 已发 / SHORT 缺药未发 / CANCELLED 撤销
    returned_qty    numeric(12,4) NOT NULL DEFAULT 0,   -- 已退数量（药房确认后）
    charge_id       bigint,                      -- 药费明细
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_pha_ip_req_item_req ON pha_ip_req_item (req_id);
CREATE INDEX idx_pha_ip_req_item_adm ON pha_ip_req_item (admission_id);

-- 领药明细对应的执行记录（每次用药）。ACTIVE：已领（待发 / 已发）；RELEASED：撤销、缺药或退药后释放，可重新领
CREATE TABLE pha_ip_req_exec (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    req_id          bigint        NOT NULL,
    req_item_id     bigint        NOT NULL,
    exec_id         bigint        NOT NULL,
    order_id        bigint        NOT NULL,
    need_qty        numeric(12,4) NOT NULL,      -- 本次用量（最小单位）
    status          varchar(12)   NOT NULL,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_pha_ip_req_exec_exec ON pha_ip_req_exec (exec_id, status);
CREATE INDEX idx_pha_ip_req_exec_item ON pha_ip_req_exec (req_item_id);

-- 病区退药单
CREATE TABLE pha_ip_return (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    return_no       varchar(20)   NOT NULL,
    ward_id         bigint        NOT NULL,
    pharmacy_id     bigint        NOT NULL,
    status          varchar(12)   NOT NULL,      -- SUBMITTED 待确认 / CONFIRMED 已退药 / REJECTED 已拒收 / CANCELLED 已撤销
    item_count      integer       NOT NULL DEFAULT 0,
    amount          numeric(12,2),
    submitted_by    bigint,
    submitted_name  varchar(50),
    submitted_at    timestamp,
    confirmed_by    bigint,
    confirmed_name  varchar(50),
    confirmed_at    timestamp,
    reject_reason   varchar(200),
    remark          varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_pha_ip_return_no ON pha_ip_return (return_no);
CREATE INDEX idx_pha_ip_return_ph ON pha_ip_return (pharmacy_id, status);

CREATE TABLE pha_ip_return_item (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    return_id       bigint        NOT NULL,
    req_item_id     bigint        NOT NULL,
    admission_id    bigint        NOT NULL,
    patient_id      bigint        NOT NULL,
    drug_code       varchar(32)   NOT NULL,
    drug_name       varchar(200)  NOT NULL,
    spec            varchar(100),
    unit            varchar(20),
    qty             numeric(12,4) NOT NULL,
    reason          varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_pha_ip_return_item_ret ON pha_ip_return_item (return_id);
CREATE INDEX idx_pha_ip_return_item_req ON pha_ip_return_item (req_item_id);

INSERT INTO sys_seq (seq_name, prefix, cur_value, width, remark) VALUES
 ('IP_DRUG_REQ', 'LY', 0, 10, '住院领药单号'),
 ('IP_DRUG_RET', 'BT', 0, 10, '病区退药单号');

-- ---------------------------------------------------------------- 打印模板：发药汇总单、摆药单（按患者）
INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (2721,'PRINT_BIZ_TYPE','IP_DISPENSE_SUMMARY','住院发药汇总单','Inpatient Dispensing Summary',21),
 (2722,'PRINT_BIZ_TYPE','IP_DISPENSE_DETAIL','住院摆药单','Inpatient Dispensing Detail',22);

INSERT INTO print_template (id, org_id, code, name, name_en, biz_type, paper_width, paper_height, content, is_default, revision) VALUES
 (25,1,'IP_DISPENSE_SUMMARY_DEFAULT','住院发药汇总单（A4）','Inpatient Dispensing Summary (A4)','IP_DISPENSE_SUMMARY',210,297,
 '{"elements":[{"id":"e1","type":"text","x":10,"y":8,"w":190,"h":8,"text":"{{org.name}} 住院发药汇总单","fontSize":14,"bold":true,"align":"center"},{"id":"e2","type":"text","x":10,"y":18,"w":190,"h":5,"text":"领药单号：{{req.reqNo}}    病区：{{req.wardName}}    药房：{{req.pharmacyName}}    类型：{{req.kindName}}    用药日期：{{req.planDate}}","fontSize":9,"bold":false,"align":"left"},{"id":"e3","type":"text","x":10,"y":23.5,"w":190,"h":5,"text":"申请：{{req.submittedName}} {{req.submittedAt|datetime}}    发药：{{req.dispensedName}} {{req.dispensedAt|datetime}}    患者 {{req.patientCount}} 人","fontSize":9,"bold":false,"align":"left"},{"id":"e4","type":"table","x":10,"y":30,"w":190,"h":240,"field":"req.rows","fontSize":8.5,"header":true,"headerHeight":6,"rowHeight":6.5,"columns":[{"title":"序号","width":10,"text":"{{no}}","align":"center"},{"title":"药品名称","width":66,"text":"{{name}}","align":"left"},{"title":"规格","width":34,"text":"{{spec}}","align":"left"},{"title":"数量","width":16,"text":"{{qty}}","align":"right"},{"title":"单位","width":12,"text":"{{unit}}","align":"center"},{"title":"货位","width":20,"text":"{{location}}","align":"left"},{"title":"备注","width":32,"text":"{{remark}}","align":"left"}]},{"id":"e5","type":"text","x":10,"y":274,"w":190,"h":5,"text":"发药人：__________    领药人：__________    金额合计：{{req.amount|money}} 元","fontSize":9,"bold":false,"align":"left"},{"id":"e6","type":"text","x":10,"y":285,"w":190,"h":5,"text":"第 {{page}} / {{pages}} 页","fontSize":8,"bold":false,"align":"center"}]}',
 1, 1),
 (26,1,'IP_DISPENSE_DETAIL_DEFAULT','住院摆药单（A4）','Inpatient Dispensing Detail (A4)','IP_DISPENSE_DETAIL',210,297,
 '{"elements":[{"id":"e1","type":"text","x":10,"y":8,"w":190,"h":8,"text":"{{org.name}} 住院摆药单","fontSize":14,"bold":true,"align":"center"},{"id":"e2","type":"text","x":10,"y":18,"w":190,"h":5,"text":"领药单号：{{req.reqNo}}    病区：{{req.wardName}}    药房：{{req.pharmacyName}}    类型：{{req.kindName}}    用药日期：{{req.planDate}}","fontSize":9,"bold":false,"align":"left"},{"id":"e3","type":"table","x":10,"y":25,"w":190,"h":252,"field":"req.rows","fontSize":8,"header":true,"headerHeight":6,"rowHeight":6.5,"columns":[{"title":"床号","width":12,"text":"{{bedNo}}","align":"center"},{"title":"姓名","width":18,"text":"{{patientName}}","align":"left"},{"title":"住院号","width":24,"text":"{{admissionNo}}","align":"left"},{"title":"药品名称","width":54,"text":"{{name}}","align":"left"},{"title":"规格","width":28,"text":"{{spec}}","align":"left"},{"title":"用法","width":24,"text":"{{usage}}","align":"left"},{"title":"数量","width":16,"text":"{{qtyText}}","align":"right"},{"title":"状态","width":14,"text":"{{statusName}}","align":"center"}]},{"id":"e4","type":"text","x":10,"y":280,"w":190,"h":5,"text":"摆药人：__________    核对人：__________    打印：{{now|datetime}}","fontSize":9,"bold":false,"align":"left"},{"id":"e5","type":"text","x":10,"y":286,"w":190,"h":5,"text":"第 {{page}} / {{pages}} 页","fontSize":8,"bold":false,"align":"center"}]}',
 1, 1);

-- ---------------------------------------------------------------- 权限
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (9215,'ipd:drugreq',      '住院领药', 'Ward Drug Requisition',  'MENU','ipd',      '/ipd/drug-req',         NULL, 14,'BUSINESS'),
 (9216,'pharmacy:ipdisp',  '住院发药', 'Inpatient Dispensing',   'MENU','pharmacy', '/pharmacy/ipd-dispense', NULL, 8,'BUSINESS');

INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (15,'ipd:drugreq'),       -- 病区护士：领药、退药申请
 (16,'pharmacy:ipdisp');   -- 药剂师：住院发药、退药确认
