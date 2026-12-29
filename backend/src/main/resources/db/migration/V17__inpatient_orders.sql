-- 1C-2：住院医嘱（IPD-04）——长期 / 临时医嘱、中药医嘱、检查检验申请、治疗护理、饮食、嘱托；
-- 药师审核与护士校对（IPD-05）；医嘱操作记录。仅使用 PostgreSQL 与人大金仓共同支持的语法。
--
-- 状态：DRAFT 草稿 → SUBMITTED 已下达 → VERIFIED 已校对（长期医嘱即"执行中"）→ COMPLETED 已完成（第 3 步执行后）
--       分支：REJECTED 已退回（医生修改后重新下达）、STOP_PENDING 停止待校对 → STOPPED 已停止、CANCELLED 已作废
-- 药品医嘱（DRUG / HERBAL）：下达后先由药房药师审核（pharm_status PENDING → APPROVED / REJECTED），通过后护士才能校对；
--       临时医嘱频次为"立即(ST)"的允许先校对执行，药师事后审核（pharm_post = 1）。

CREATE TABLE cln_ip_order (
    id                bigint        PRIMARY KEY,
    org_id            bigint        NOT NULL,
    order_no          varchar(20)   NOT NULL,
    admission_id      bigint        NOT NULL,
    patient_id        bigint        NOT NULL,
    dept_id           bigint        NOT NULL,      -- 开立时科室
    ward_id           bigint        NOT NULL,      -- 开立时病区
    order_type        varchar(10)   NOT NULL,      -- LONG 长期 / TEMP 临时
    category          varchar(10)   NOT NULL,      -- DRUG 西药中成药 / HERBAL 中药 / TREAT 治疗 / NURSING 护理等级 / DIET 饮食 / EXAM 检查检验 / TEXT 嘱托
    group_id          bigint,                      -- 成组药品（输液等）：组内首条医嘱的 id
    sort_no           integer       NOT NULL DEFAULT 0,
    item_code         varchar(32),                 -- 药品编码 / 诊疗项目编码 / 饮食字典码；嘱托为空
    item_name         varchar(500)  NOT NULL,      -- 名称快照；嘱托为医嘱内容
    spec              varchar(100),
    dose              numeric(12,4),               -- 单次剂量
    dose_unit         varchar(20),
    route             varchar(20),                 -- 给药途径
    frequency         varchar(20),                 -- 频次
    qty               numeric(12,4),               -- 临时医嘱总量（最小单位）；长期医嘱为空（按执行次数发药计费）
    unit              varchar(20),
    days              integer,                     -- 临时药品医嘱天数（出院带药等）
    herb_form         varchar(20),                 -- 中药：HERB_PIECE 饮片 / HERB_GRANULE 颗粒
    herb_doses        integer,                     -- 中药剂数
    decoction         varchar(10),                 -- 煎药方式：SELF 自煎 / AGENT 代煎
    herb_frequency    varchar(20),
    herb_usage        varchar(200),
    skin_test         smallint      NOT NULL DEFAULT 0,
    exec_dept_id      bigint,                      -- 执行科室：药房 / 医技科室 / 病区
    clinical_note     varchar(500),                -- 检查检验：临床摘要
    start_at          timestamp     NOT NULL,      -- 开始时间（长期医嘱从此时开始执行）
    stop_at           timestamp,                   -- 停止时间（医生停止时填写，可为将来时间）
    status            varchar(16)   NOT NULL,
    pharm_status      varchar(10),                 -- 药品医嘱：PENDING / APPROVED / REJECTED；非药品为空
    pharm_post        smallint      NOT NULL DEFAULT 0,   -- 1 = 立即医嘱先执行、药师事后审核
    pharm_by          bigint, pharm_name varchar(50), pharm_at timestamp, pharm_comment varchar(200),
    doctor_id         bigint        NOT NULL,      -- 开立医生（人员）
    doctor_name       varchar(50),
    submitted_at      timestamp,
    verified_by       bigint, verified_name varchar(50), verified_at timestamp,
    rejected_by       bigint, rejected_name varchar(50), rejected_at timestamp,
    reject_source     varchar(10),                 -- NURSE 护士退回 / PHARM 药师退回
    reject_reason     varchar(200),
    stop_by           bigint, stop_name varchar(50), stop_requested_at timestamp, stop_reason varchar(200),
    stop_verified_by  bigint, stop_verified_name varchar(50), stop_verified_at timestamp,
    cancel_by         bigint, cancel_name varchar(50), cancelled_at timestamp, cancel_reason varchar(200),
    alerts            text,                        -- 下达时的合理用药提示与医生理由（JSON）
    revision          integer       NOT NULL DEFAULT 0,   -- 退回后修改次数
    remark            varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_cln_ip_order_no ON cln_ip_order (org_id, order_no);
CREATE INDEX idx_cln_ip_order_adm ON cln_ip_order (admission_id, status);
CREATE INDEX idx_cln_ip_order_ward ON cln_ip_order (ward_id, status);
CREATE INDEX idx_cln_ip_order_pharm ON cln_ip_order (exec_dept_id, pharm_status);
CREATE INDEX idx_cln_ip_order_patient ON cln_ip_order (patient_id);

-- 中药医嘱明细（一条中药医嘱 = 一剂方子，多味药）
CREATE TABLE cln_ip_order_herb (
    id             bigint        PRIMARY KEY,
    org_id         bigint        NOT NULL,
    order_id       bigint        NOT NULL,
    sort_no        integer       NOT NULL DEFAULT 0,
    drug_code      varchar(32)   NOT NULL,
    drug_name      varchar(200)  NOT NULL,
    spec           varchar(100),
    dose           numeric(12,4) NOT NULL,       -- 每剂用量
    unit           varchar(20),
    qty            numeric(12,4) NOT NULL,       -- 总量 = 每剂用量 × 剂数
    decoct_method  varchar(20),                  -- 先煎 / 后下 / 包煎……
    remark         varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_cln_ip_order_herb ON cln_ip_order_herb (order_id);

-- 医嘱操作记录（下达、审核、校对、退回、修改、停止、作废），只增不改
CREATE TABLE cln_ip_order_log (
    id             bigint        PRIMARY KEY,
    org_id         bigint        NOT NULL,
    order_id       bigint        NOT NULL,
    action         varchar(20)   NOT NULL,       -- SUBMIT / PHARM_APPROVE / PHARM_REJECT / VERIFY / REJECT / MODIFY / STOP / STOP_VERIFY / AUTO_STOP / CANCEL
    operator_id    bigint,
    operator_name  varchar(50),
    comment        varchar(500),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_cln_ip_order_log ON cln_ip_order_log (order_id);

-- 床位卡显示当前护理等级与饮食（护士校对护理等级 / 饮食医嘱时更新）
ALTER TABLE ipd_admission ADD nursing_level varchar(32);
ALTER TABLE ipd_admission ADD diet varchar(32);

INSERT INTO sys_seq (seq_name, prefix, cur_value, width, remark) VALUES
 ('IP_ORDER_NO', 'YZ', 0, 10, '住院医嘱号');

INSERT INTO sys_param (param_key, param_value, value_type, category, name, name_en) VALUES
 ('pha.inpatientPharmacy', 'P0401', 'STRING', 'SYSTEM', '住院西药 / 中成药医嘱的审核与发药药房（科室编码）', 'Pharmacy that reviews and dispenses inpatient western / patent drug orders (dept code)'),
 ('ipd.dailyItems', '90000007', 'STRING', 'SYSTEM', '每日自动计费的诊疗项目编码（逗号分隔，如住院诊查），不能作为医嘱开立', 'Clinical items billed automatically every day (comma-separated, e.g. inpatient consultation); cannot be ordered');

-- ---------------------------------------------------------------- 饮食（医嘱用）
INSERT INTO dict_type (type_code, name, name_en, standard_ref, editable, sort_no) VALUES
 ('DIET', '饮食', 'Diet', NULL, 1, 41);
INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (4101,'DIET','REGULAR',     '普食',       'Regular diet', 1),
 (4102,'DIET','SOFT',        '软食',       'Soft diet', 2),
 (4103,'DIET','SEMI_LIQUID', '半流质饮食', 'Semi-liquid diet', 3),
 (4104,'DIET','LIQUID',      '流质饮食',   'Liquid diet', 4),
 (4105,'DIET','NPO',         '禁食',       'Nil by mouth', 5),
 (4106,'DIET','DIABETIC',    '糖尿病饮食', 'Diabetic diet', 6),
 (4107,'DIET','LOW_SALT_FAT','低盐低脂饮食','Low-salt low-fat diet', 7),
 (4108,'DIET','LOW_PROTEIN', '低蛋白饮食', 'Low-protein diet', 8),
 (4109,'DIET','HIGH_PROTEIN','高蛋白饮食', 'High-protein diet', 9);

-- ---------------------------------------------------------------- 权限
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (9208,'ipd:order',        '住院医生站',   'Inpatient Doctor Station', 'MENU','ipd',      '/ipd/doctor',          NULL, 8,'BUSINESS'),
 (9209,'ipd:verify',       '医嘱校对',     'Order Verification',       'MENU','ipd',      '/ipd/verify',          NULL, 9,'BUSINESS'),
 (9210,'pharmacy:ipd',     '住院医嘱审核', 'Inpatient Order Review',   'MENU','pharmacy', '/pharmacy/ipd-review', NULL, 7,'BUSINESS');

INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (13,'ipd:order'),        -- 住院医生
 (15,'ipd:verify'),       -- 病区护士
 (16,'pharmacy:ipd');     -- 药剂师（按药房数据范围）
