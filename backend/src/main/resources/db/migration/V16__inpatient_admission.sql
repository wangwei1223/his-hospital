-- 1C-1：入院登记、住院押金、床位与分床转床、腕带（IPD-01/02/12/16）；门诊开入院证；医保住院登记（2401/2404）
-- 仅使用 PostgreSQL 与人大金仓共同支持的语法

-- ---------------------------------------------------------------- 床位

CREATE TABLE ipd_bed (
    id               bigint       PRIMARY KEY,
    org_id           bigint       NOT NULL,
    ward_id          bigint       NOT NULL,
    bed_no           varchar(10)  NOT NULL,       -- 床号（病区内唯一）
    room_no          varchar(10),                 -- 房间号
    charge_item_code varchar(32)  NOT NULL,       -- 床位费收费项目（单人间、双人间、三人间、监护床……）
    gender_limit     varchar(2),                  -- 限收性别（GB/T 2261.1 代码 1 男 / 2 女），空为不限
    status           varchar(10)  NOT NULL DEFAULT 'FREE',   -- FREE 空床 / OCCUPIED 占用 / DISABLED 停用
    admission_id     bigint,                      -- 当前占用的住院记录
    sort_no          integer      NOT NULL DEFAULT 0,
    remark           varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_ipd_bed_no ON ipd_bed (ward_id, bed_no) WHERE deleted = 0;
-- 一个住院记录同时只占一张床
CREATE UNIQUE INDEX uk_ipd_bed_admission ON ipd_bed (admission_id) WHERE admission_id IS NOT NULL AND deleted = 0;

-- ---------------------------------------------------------------- 入院证（门诊 / 急诊医生开具）

CREATE TABLE ipd_admit_notice (
    id                bigint        PRIMARY KEY,
    org_id            bigint        NOT NULL,
    notice_no         varchar(20)   NOT NULL,
    patient_id        bigint        NOT NULL,
    visit_id          bigint,                      -- 开证时的门诊就诊
    dept_id           bigint        NOT NULL,      -- 收治科室
    ward_id           bigint,                      -- 建议病区
    diag_code         varchar(32),                 -- 门诊诊断（ICD-10 院内码）
    diag_name         varchar(200)  NOT NULL,
    admit_condition   varchar(10)   NOT NULL,      -- 入院病情：GENERAL 一般 / URGENT 急 / CRITICAL 危
    suggested_deposit numeric(12,2),               -- 建议预交金
    doctor_id         bigint        NOT NULL,
    doctor_name       varchar(50),
    issued_at         timestamp     NOT NULL,
    status            varchar(10)   NOT NULL,      -- ISSUED 待入院 / ADMITTED 已入院 / CANCELLED 已作废
    admission_id      bigint,
    cancel_reason     varchar(200),
    remark            varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_ipd_notice_no ON ipd_admit_notice (org_id, notice_no);
CREATE INDEX idx_ipd_notice_status ON ipd_admit_notice (org_id, status, issued_at);
CREATE INDEX idx_ipd_notice_patient ON ipd_admit_notice (patient_id);

-- ---------------------------------------------------------------- 住院记录

CREATE TABLE ipd_admission (
    id                bigint        PRIMARY KEY,
    org_id            bigint        NOT NULL,
    admission_no      varchar(20)   NOT NULL,      -- 住院号
    patient_id        bigint        NOT NULL,
    notice_id         bigint,                      -- 入院证（无证登记为空）
    no_notice_reason  varchar(200),                -- 无证登记原因
    dept_id           bigint        NOT NULL,      -- 当前科室
    ward_id           bigint        NOT NULL,      -- 当前病区
    bed_id            bigint,                      -- 当前床位（入科分床后）
    doctor_id         bigint,                      -- 主管医生
    nurse_id          bigint,                      -- 责任护士
    admit_source      varchar(10)   NOT NULL,      -- OUTPATIENT 门诊 / EMERGENCY 急诊 / TRANSFER 转院 / OTHER 其他
    admit_condition   varchar(10)   NOT NULL,      -- GENERAL / URGENT / CRITICAL
    diag_code         varchar(32),                 -- 入院诊断
    diag_name         varchar(200)  NOT NULL,
    -- REGISTERED 已登记待入科 / IN_WARD 在院 / DISCHARGED 病区已出院待结算 / SETTLED 已结算 / CANCELLED 已撤销
    status            varchar(12)   NOT NULL,
    admitted_at       timestamp     NOT NULL,      -- 入院登记时间（按日计费从这一天起算）
    admitted_by       bigint,
    ward_in_at        timestamp,                   -- 入科时间
    discharged_at     timestamp,                   -- 病区出院时间
    settled_at        timestamp,
    cancelled_at      timestamp,
    cancel_reason     varchar(200),
    settle_type       varchar(10)   NOT NULL,      -- SELF 自费 / INSURANCE 医保
    ins_psn_no        varchar(30),
    ins_insutype      varchar(6),
    ins_mdtrt_id      varchar(40),                 -- 医保住院就诊 ID（2401 返回）
    ins_cert_type     varchar(4),
    ins_cert_no_enc   varchar(256),
    remark            varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_ipd_admission_no ON ipd_admission (org_id, admission_no);
-- 同一患者同时只能有一条未结束的住院记录（出院结算或撤销后才能再次入院）
CREATE UNIQUE INDEX uk_ipd_admission_active ON ipd_admission (patient_id)
    WHERE status IN ('REGISTERED', 'IN_WARD', 'DISCHARGED') AND deleted = 0;
CREATE INDEX idx_ipd_admission_ward ON ipd_admission (ward_id, status);
CREATE INDEX idx_ipd_admission_date ON ipd_admission (org_id, admitted_at);

-- 床位占用记录：分床、转床、转科各记一段，按日计床位费和统计床日都以它为准
CREATE TABLE ipd_bed_stay (
    id            bigint       PRIMARY KEY,
    org_id        bigint       NOT NULL,
    admission_id  bigint       NOT NULL,
    dept_id       bigint       NOT NULL,
    ward_id       bigint       NOT NULL,
    bed_id        bigint       NOT NULL,
    start_at      timestamp    NOT NULL,
    end_at        timestamp,                      -- 为空表示当前占用
    reason        varchar(12)  NOT NULL,          -- WARD_IN 入科 / CHANGE_BED 转床 / TRANSFER 转科
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_ipd_bed_stay_admission ON ipd_bed_stay (admission_id, start_at);

-- ---------------------------------------------------------------- 医保模拟：区分门诊 / 住院就诊

ALTER TABLE sim_ins_visit ADD COLUMN med_type varchar(6) NOT NULL DEFAULT '11';   -- 11 普通门诊 / 21 普通住院
ALTER TABLE sim_ins_visit ADD COLUMN endtime timestamp;                             -- 出院时间（2402）

-- ---------------------------------------------------------------- 编号、参数

INSERT INTO sys_seq (seq_name, prefix, cur_value, width, remark) VALUES
 ('ADMISSION_NO',    'ZY', 0, 10, '住院号'),
 ('ADMIT_NOTICE_NO', 'RZ', 0, 10, '入院证号');

INSERT INTO sys_param (param_key, param_value, value_type, category, name, name_en) VALUES
 ('ipd.depositWarnAmount', '1000', 'INT', 'SYSTEM', '住院押金余额预警线（元），低于此值列入催缴名单', 'Inpatient deposit balance alert line (CNY)'),
 ('ipd.defaultDeposit',    '3000', 'INT', 'SYSTEM', '入院证默认建议预交金（元）', 'Default suggested deposit on an admission notice (CNY)');

-- ---------------------------------------------------------------- 角色与权限

INSERT INTO sys_role (id, org_id, code, name, name_en, role_kind, builtin, remark) VALUES
 (24, 1, 'IPD_CASHIER', '住院收费员', 'Inpatient Cashier', 'BUSINESS', 1, '入院登记、收退押金、出院结算');

INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (9200,'ipd',               '住院管理',   'Inpatient',            'MENU',  NULL,  NULL,             'OfficeBuilding', 16,'BUSINESS'),
 (9201,'ipd:admit',         '入院登记',   'Admission',            'MENU',  'ipd', '/ipd/admit',     NULL, 1,'BUSINESS'),
 (9202,'ipd:inpatients',    '在院患者',   'Inpatients',           'MENU',  'ipd', '/ipd/inpatients',NULL, 2,'BUSINESS'),
 (9203,'ipd:ward',          '病区床位',   'Ward Beds',            'MENU',  'ipd', '/ipd/ward',      NULL, 3,'BUSINESS'),
 (9204,'ipd:bed',           '床位维护',   'Bed Setup',            'MENU',  'ipd', '/ipd/beds',      NULL, 4,'BUSINESS'),
 (9205,'ipd:deposit',       '收退押金',   'Collect / Refund Deposits', 'BUTTON','ipd', NULL,       NULL, 5,'BUSINESS'),
 (9206,'ipd:admit:cancel',  '撤销入院',   'Cancel Admission',     'BUTTON','ipd', NULL,             NULL, 6,'BUSINESS'),
 (9207,'ipd:notice',        '开入院证',   'Issue Admission Notice','BUTTON','ipd', NULL,            NULL, 7,'BUSINESS');

INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 -- 住院收费员：入院登记、在院患者、收退押金、撤销入院；患者建档；收费记录与日结
 (24,'ipd'),(24,'ipd:admit'),(24,'ipd:inpatients'),(24,'ipd:deposit'),(24,'ipd:admit:cancel'),
 (24,'patient'),(24,'patient:list'),(24,'patient:edit'),
 (24,'billing'),(24,'billing:settlement'),(24,'billing:close'),
 -- 病区护士：病区床位（入科分床、转床、腕带）、床位维护、在院患者
 (15,'ipd'),(15,'ipd:ward'),(15,'ipd:bed'),(15,'ipd:inpatients'),
 -- 住院医生：在院患者、病区床位（查看）
 (13,'ipd'),(13,'ipd:inpatients'),(13,'ipd:ward'),
 -- 门诊医生：开入院证（医生站内按钮）
 (12,'ipd:notice'),
 -- 财务、院领导：在院患者
 (19,'ipd'),(19,'ipd:inpatients'),
 (20,'ipd'),(20,'ipd:inpatients');

-- ---------------------------------------------------------------- 打印

INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (2715,'PRINT_BIZ_TYPE','ADMIT_NOTICE','入院证','Admission Notice',15);

INSERT INTO print_template (id, org_id, code, name, name_en, biz_type, paper_width, paper_height, content, is_default, revision) VALUES
 (17,1,'ADMIT_NOTICE_DEFAULT','入院证（A5 横向）','Admission Notice (A5 landscape)','ADMIT_NOTICE',210,148,
 '{"elements":[{"id":"e1","type":"text","x":8,"y":6,"w":194,"h":8,"text":"{{org.name}}","fontSize":14,"bold":true,"align":"center"},{"id":"e2","type":"text","x":8,"y":15,"w":194,"h":7,"text":"住 院 证","fontSize":13,"bold":true,"align":"center"},{"id":"e3","type":"text","x":150,"y":24,"w":52,"h":5,"text":"No. {{notice.noticeNo}}","fontSize":9,"bold":false,"align":"right"},{"id":"e4","type":"line","x":8,"y":30,"w":194,"h":0.3},{"id":"e5","type":"text","x":10,"y":34,"w":60,"h":6,"text":"姓名：{{patient.name}}","fontSize":10,"bold":false,"align":"left"},{"id":"e6","type":"text","x":70,"y":34,"w":40,"h":6,"text":"性别：{{patient.genderName}}","fontSize":10,"bold":false,"align":"left"},{"id":"e7","type":"text","x":110,"y":34,"w":40,"h":6,"text":"年龄：{{patient.ageText}}","fontSize":10,"bold":false,"align":"left"},{"id":"e8","type":"text","x":150,"y":34,"w":52,"h":6,"text":"病历号：{{patient.patientNo}}","fontSize":10,"bold":false,"align":"left"},{"id":"e9","type":"text","x":10,"y":43,"w":100,"h":6,"text":"门诊号：{{notice.visitNo}}","fontSize":10,"bold":false,"align":"left"},{"id":"e10","type":"text","x":110,"y":43,"w":92,"h":6,"text":"联系电话：{{patient.phoneMasked}}","fontSize":10,"bold":false,"align":"left"},{"id":"e11","type":"text","x":10,"y":52,"w":192,"h":12,"text":"门诊诊断：{{notice.diagnosis}}","fontSize":10,"bold":false,"align":"left"},{"id":"e12","type":"text","x":10,"y":66,"w":100,"h":6,"text":"收住科室：{{notice.deptName}}","fontSize":10,"bold":true,"align":"left"},{"id":"e13","type":"text","x":110,"y":66,"w":92,"h":6,"text":"病区：{{notice.wardName}}","fontSize":10,"bold":false,"align":"left"},{"id":"e14","type":"text","x":10,"y":75,"w":100,"h":6,"text":"入院病情：{{notice.conditionName}}","fontSize":10,"bold":false,"align":"left"},{"id":"e15","type":"text","x":110,"y":75,"w":92,"h":6,"text":"建议预交金：{{notice.suggestedDeposit|money}} 元","fontSize":10,"bold":false,"align":"left"},{"id":"e16","type":"text","x":10,"y":84,"w":192,"h":12,"text":"备注：{{notice.remark}}","fontSize":10,"bold":false,"align":"left"},{"id":"e17","type":"line","x":8,"y":112,"w":194,"h":0.3},{"id":"e18","type":"text","x":10,"y":116,"w":100,"h":6,"text":"开证医生：{{notice.doctorName}}","fontSize":10,"bold":false,"align":"left"},{"id":"e19","type":"text","x":110,"y":116,"w":92,"h":6,"text":"开证时间：{{notice.issuedAt|datetime}}","fontSize":10,"bold":false,"align":"left"},{"id":"e20","type":"text","x":10,"y":128,"w":192,"h":10,"text":"请持本证及身份证件到住院收费处办理入院手续、交纳预交金。","fontSize":9,"bold":false,"align":"left"}]}',
 1, 1),
 (18,1,'DEPOSIT_RECEIPT_DEFAULT','预交金收据（A5 横向半张）','Deposit Receipt (half A5 landscape)','DEPOSIT_RECEIPT',210,99,
 '{"elements":[{"id":"e1","type":"text","x":8,"y":5,"w":194,"h":8,"text":"{{org.name}}","fontSize":13,"bold":true,"align":"center"},{"id":"e2","type":"text","x":8,"y":13,"w":194,"h":7,"text":"住院预交金收据","fontSize":12,"bold":true,"align":"center"},{"id":"e3","type":"text","x":140,"y":21,"w":62,"h":5,"text":"No. {{deposit.receiptNo}}","fontSize":9,"bold":false,"align":"right"},{"id":"e4","type":"line","x":8,"y":27,"w":194,"h":0.3},{"id":"e5","type":"text","x":10,"y":31,"w":64,"h":6,"text":"姓名：{{patient.name}}","fontSize":10,"bold":false,"align":"left"},{"id":"e6","type":"text","x":74,"y":31,"w":64,"h":6,"text":"住院号：{{inpatient.admissionNo}}","fontSize":10,"bold":false,"align":"left"},{"id":"e7","type":"text","x":138,"y":31,"w":64,"h":6,"text":"科室：{{inpatient.deptName}}","fontSize":10,"bold":false,"align":"left"},{"id":"e8","type":"text","x":10,"y":41,"w":128,"h":8,"text":"预交金额：￥{{deposit.amount|money}}","fontSize":12,"bold":true,"align":"left"},{"id":"e9","type":"text","x":138,"y":42,"w":64,"h":6,"text":"支付方式：{{deposit.payMethodName}}","fontSize":10,"bold":false,"align":"left"},{"id":"e10","type":"text","x":10,"y":52,"w":192,"h":6,"text":"大写：{{deposit.amountInWords}}","fontSize":10,"bold":false,"align":"left"},{"id":"e11","type":"line","x":8,"y":62,"w":194,"h":0.3},{"id":"e12","type":"text","x":10,"y":66,"w":64,"h":6,"text":"收款人：{{deposit.cashierName}}","fontSize":10,"bold":false,"align":"left"},{"id":"e13","type":"text","x":74,"y":66,"w":128,"h":6,"text":"收款时间：{{deposit.time|datetime}}","fontSize":10,"bold":false,"align":"left"},{"id":"e14","type":"text","x":10,"y":78,"w":192,"h":10,"text":"本收据为住院预交金凭证，出院结算时凭此收据多退少补，请妥善保管。","fontSize":8.5,"bold":false,"align":"left"}]}',
 1, 1);
