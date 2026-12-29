-- 1B 第 3 步：门诊医生站（OPD-05 接诊、OPD-06 诊断、OPD-07/08 处方、OPD-09 检查检验申请、OPD-10 治疗处置）
-- 与基础用药规则（RUL-01 过敏、RUL-02 剂量、RUL-03 重复用药、RUL-04 配伍禁忌）、抗菌药物分级管理。

-- ------------------------------------------------------------------ 药品：规则所需属性
ALTER TABLE dict_drug ADD COLUMN ingredient varchar(100);            -- 主要成分（重复用药、过敏、配伍按成分匹配）；中药饮片填药材名
ALTER TABLE dict_drug ADD COLUMN drug_class varchar(50);             -- 药理分类（同类药重复提示、按类别过敏/配伍），如 青霉素类、非甾体抗炎药
ALTER TABLE dict_drug ADD COLUMN ped_max_dose_per_kg numeric(12,4);  -- 儿童单次极量（剂量单位/kg）
ALTER TABLE dict_drug ADD COLUMN ped_max_daily_per_kg numeric(12,4); -- 儿童每日极量（剂量单位/kg）
ALTER TABLE dict_drug ADD COLUMN decoct_method varchar(20);          -- 中药饮片默认特殊煎法：值域 DECOCT_METHOD

-- 医生个人抗菌药物处方权（为空按职称默认，见参数 rx.abxLevelByTitle）
ALTER TABLE org_staff ADD COLUMN abx_level varchar(20);

-- 就诊：接诊、诊结
ALTER TABLE opd_visit ADD COLUMN seen_at timestamp;
ALTER TABLE opd_visit ADD COLUMN seen_by bigint;
ALTER TABLE opd_visit ADD COLUMN finished_at timestamp;
ALTER TABLE opd_visit ADD COLUMN finished_by bigint;

-- 病历关联本次就诊（门诊病历按就诊统计是否完成）
ALTER TABLE emr_document ADD COLUMN visit_id bigint;
CREATE INDEX idx_emr_document_visit ON emr_document (visit_id);

-- ------------------------------------------------------------------ 诊断
CREATE TABLE cln_diagnosis (
    id          bigint       PRIMARY KEY,
    org_id      bigint       NOT NULL,
    visit_type  varchar(10)  NOT NULL,      -- OPD 门诊 / IPD 住院
    visit_id    bigint       NOT NULL,
    patient_id  bigint       NOT NULL,
    diag_code   varchar(16)  NOT NULL,      -- 院内诊断编码（dict_diagnosis.code）
    diag_name   varchar(200) NOT NULL,
    diag_name_en varchar(300),
    is_main     smallint     NOT NULL DEFAULT 0,
    suspected   smallint     NOT NULL DEFAULT 0,  -- 疑似（打印为"？"）
    sort_no     integer      NOT NULL DEFAULT 0,
    doctor_id   bigint,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_cln_diagnosis_visit ON cln_diagnosis (visit_id);
CREATE INDEX idx_cln_diagnosis_patient ON cln_diagnosis (patient_id);

-- ------------------------------------------------------------------ 处方
CREATE TABLE cln_prescription (
    id             bigint        PRIMARY KEY,
    org_id         bigint        NOT NULL,
    rx_no          varchar(20)   NOT NULL,
    visit_type     varchar(10)   NOT NULL,
    visit_id       bigint        NOT NULL,
    patient_id     bigint        NOT NULL,
    dept_id        bigint        NOT NULL,
    doctor_id      bigint        NOT NULL,
    doctor_name    varchar(50)   NOT NULL,
    rx_kind        varchar(10)   NOT NULL,     -- WESTERN 西药/中成药 / HERBAL 中药
    rx_type        varchar(10)   NOT NULL,     -- NORMAL 普通 / EMERGENCY 急诊 / PEDIATRIC 儿科
    status         varchar(12)   NOT NULL,     -- DRAFT 草稿 / SUBMITTED 已签发 / CANCELLED 已作废
    diagnosis_text varchar(500),               -- 签发时的诊断快照（处方必须写诊断）
    weight_kg      numeric(6,2),               -- 儿科处方体重
    herb_form      varchar(10),                -- 中药：HERB_PIECE 饮片 / HERB_GRANULE 配方颗粒
    herb_doses     integer,                    -- 中药剂数
    decoction      varchar(10),                -- 中药：SELF 自煎 / AGENT 代煎
    herb_frequency varchar(20),                -- 中药服用频次（频次编码）
    herb_usage     varchar(200),               -- 中药用法，如"水煎服，早晚各一次温服"
    total_amount   numeric(12,2) NOT NULL DEFAULT 0,
    alerts         text,                       -- 签发时的规则提示与医生理由（JSON），供药师审方
    submitted_at   timestamp,
    cancelled_at   timestamp,
    cancelled_by   bigint,
    cancel_reason  varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_cln_prescription_no ON cln_prescription (org_id, rx_no);
CREATE INDEX idx_cln_prescription_visit ON cln_prescription (visit_id);
CREATE INDEX idx_cln_prescription_patient ON cln_prescription (patient_id, status);

CREATE TABLE cln_prescription_item (
    id            bigint        PRIMARY KEY,
    org_id        bigint        NOT NULL,
    rx_id         bigint        NOT NULL,
    sort_no       integer       NOT NULL DEFAULT 0,
    group_no      integer,                     -- 组号：同组药品一起使用（输液）
    drug_code     varchar(16)   NOT NULL,
    drug_name     varchar(200)  NOT NULL,
    spec          varchar(100),
    dose          numeric(12,4) NOT NULL,      -- 单次剂量（中药：每剂克数）
    dose_unit     varchar(20),
    route         varchar(20),                 -- 值域 ROUTE
    frequency     varchar(20),                 -- 频次编码
    days          integer,
    qty           numeric(12,4) NOT NULL,      -- 总量（最小单位）
    unit          varchar(20)   NOT NULL,
    unit_price    numeric(12,4) NOT NULL,
    amount        numeric(12,2) NOT NULL,
    skin_test     smallint      NOT NULL DEFAULT 0,
    decoct_method varchar(20),                 -- 中药特殊煎法
    remark        varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_cln_prescription_item_rx ON cln_prescription_item (rx_id);

-- ------------------------------------------------------------------ 检查检验 / 治疗处置申请（EXM-01：门诊住院统一，申请号全局唯一）
CREATE TABLE cln_request (
    id             bigint        PRIMARY KEY,
    org_id         bigint        NOT NULL,
    req_no         varchar(20)   NOT NULL,
    visit_type     varchar(10)   NOT NULL,
    visit_id       bigint        NOT NULL,
    patient_id     bigint        NOT NULL,
    dept_id        bigint        NOT NULL,
    doctor_id      bigint        NOT NULL,
    doctor_name    varchar(50)   NOT NULL,
    request_type   varchar(20)   NOT NULL,     -- LAB / EXAM / PATH / TREAT …（dict_clinical_item.request_type）
    exec_dept_id   bigint,
    specimen       varchar(20),
    clinical_note  varchar(500),               -- 临床摘要 / 检查目的
    diagnosis_text varchar(500),
    status         varchar(12)   NOT NULL,     -- SUBMITTED 已申请 / CANCELLED 已作废（结果回传在第 6 步）
    total_amount   numeric(12,2) NOT NULL DEFAULT 0,
    submitted_at   timestamp,
    cancelled_at   timestamp,
    cancelled_by   bigint,
    cancel_reason  varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_cln_request_no ON cln_request (org_id, req_no);
CREATE INDEX idx_cln_request_visit ON cln_request (visit_id);
CREATE INDEX idx_cln_request_patient ON cln_request (patient_id);

CREATE TABLE cln_request_item (
    id           bigint        PRIMARY KEY,
    org_id       bigint        NOT NULL,
    request_id   bigint        NOT NULL,
    sort_no      integer       NOT NULL DEFAULT 0,
    item_code    varchar(16)   NOT NULL,
    item_name    varchar(200)  NOT NULL,
    item_name_en varchar(300),
    qty          numeric(12,4) NOT NULL,
    unit         varchar(20),
    amount       numeric(12,2) NOT NULL DEFAULT 0,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_cln_request_item_req ON cln_request_item (request_id);

-- ------------------------------------------------------------------ 组套
CREATE TABLE cln_order_set (
    id          bigint       PRIMARY KEY,
    org_id      bigint       NOT NULL,
    kind        varchar(12)  NOT NULL,     -- WESTERN 西药/中成药 / HERBAL 中药 / REQUEST 检查检验与处置
    name        varchar(100) NOT NULL,
    name_en     varchar(200),
    pinyin      varchar(100),
    scope       varchar(10)  NOT NULL,     -- PERSONAL / DEPT / HOSPITAL
    owner_id    bigint,                    -- 个人组套的医生（staff id）
    dept_id     bigint,                    -- 科室组套
    content     text         NOT NULL,     -- JSON：明细
    status      smallint     NOT NULL DEFAULT 1,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_cln_order_set ON cln_order_set (org_id, kind, scope);

-- ------------------------------------------------------------------ 配伍禁忌规则库（RUL-04，可维护）
CREATE TABLE rul_interaction (
    id             bigint       PRIMARY KEY,
    org_id         bigint       NOT NULL,
    a_kind         varchar(12)  NOT NULL,     -- INGREDIENT 成分 / CLASS 药理分类
    a_value        varchar(100) NOT NULL,
    b_kind         varchar(12)  NOT NULL,
    b_value        varchar(100) NOT NULL,
    severity       varchar(10)  NOT NULL,     -- FORBID 禁用（须填理由）/ CAUTION 慎用（提醒）
    description    varchar(300) NOT NULL,
    description_en varchar(500),
    status         smallint     NOT NULL DEFAULT 1,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_rul_interaction ON rul_interaction (org_id, status);

-- 中药"十八反""十九畏"及常见西药配伍禁忌（基础规则，医院可在"配伍禁忌"页维护）
INSERT INTO rul_interaction (id, org_id, a_kind, a_value, b_kind, b_value, severity, description, description_en) VALUES
 (1001,1,'INGREDIENT','甘草','INGREDIENT','甘遂','FORBID','十八反：甘草反甘遂','Eighteen incompatibilities: Gancao vs Gansui'),
 (1002,1,'INGREDIENT','甘草','INGREDIENT','京大戟','FORBID','十八反：甘草反大戟','Eighteen incompatibilities: Gancao vs Daji'),
 (1003,1,'INGREDIENT','甘草','INGREDIENT','海藻','FORBID','十八反：甘草反海藻','Eighteen incompatibilities: Gancao vs Haizao'),
 (1004,1,'INGREDIENT','甘草','INGREDIENT','芫花','FORBID','十八反：甘草反芫花','Eighteen incompatibilities: Gancao vs Yuanhua'),
 (1011,1,'CLASS','乌头类','INGREDIENT','半夏','FORBID','十八反：乌头反半夏','Eighteen incompatibilities: Wutou vs Banxia'),
 (1012,1,'CLASS','乌头类','INGREDIENT','瓜蒌','FORBID','十八反：乌头反瓜蒌','Eighteen incompatibilities: Wutou vs Gualou'),
 (1013,1,'CLASS','乌头类','CLASS','贝母类','FORBID','十八反：乌头反贝母','Eighteen incompatibilities: Wutou vs Beimu'),
 (1014,1,'CLASS','乌头类','INGREDIENT','白蔹','FORBID','十八反：乌头反白蔹','Eighteen incompatibilities: Wutou vs Bailian'),
 (1015,1,'CLASS','乌头类','INGREDIENT','白及','FORBID','十八反：乌头反白及','Eighteen incompatibilities: Wutou vs Baiji'),
 (1021,1,'INGREDIENT','藜芦','INGREDIENT','人参','FORBID','十八反：藜芦反人参','Eighteen incompatibilities: Lilu vs Renshen'),
 (1022,1,'INGREDIENT','藜芦','CLASS','沙参类','FORBID','十八反：藜芦反沙参','Eighteen incompatibilities: Lilu vs Shashen'),
 (1023,1,'INGREDIENT','藜芦','INGREDIENT','丹参','FORBID','十八反：藜芦反丹参','Eighteen incompatibilities: Lilu vs Danshen'),
 (1024,1,'INGREDIENT','藜芦','INGREDIENT','玄参','FORBID','十八反：藜芦反玄参','Eighteen incompatibilities: Lilu vs Xuanshen'),
 (1025,1,'INGREDIENT','藜芦','INGREDIENT','细辛','FORBID','十八反：藜芦反细辛','Eighteen incompatibilities: Lilu vs Xixin'),
 (1026,1,'INGREDIENT','藜芦','CLASS','芍药类','FORBID','十八反：藜芦反芍药','Eighteen incompatibilities: Lilu vs Shaoyao'),
 (1031,1,'INGREDIENT','丁香','INGREDIENT','郁金','CAUTION','十九畏：丁香畏郁金','Nineteen antagonisms: Dingxiang vs Yujin'),
 (1032,1,'INGREDIENT','人参','INGREDIENT','五灵脂','CAUTION','十九畏：人参畏五灵脂','Nineteen antagonisms: Renshen vs Wulingzhi'),
 (1033,1,'INGREDIENT','肉桂','INGREDIENT','赤石脂','CAUTION','十九畏：官桂畏赤石脂','Nineteen antagonisms: Rougui vs Chishizhi'),
 (1034,1,'INGREDIENT','芒硝','INGREDIENT','三棱','CAUTION','十九畏：牙硝畏三棱','Nineteen antagonisms: Mangxiao vs Sanleng'),
 (1101,1,'INGREDIENT','头孢曲松','INGREDIENT','葡萄糖酸钙','FORBID','头孢曲松与含钙注射液合用可形成沉淀，禁止同时或 48 小时内经静脉使用','Ceftriaxone with calcium-containing IV solutions may precipitate; do not co-administer'),
 (1102,1,'INGREDIENT','华法林','INGREDIENT','阿司匹林','CAUTION','华法林与阿司匹林合用出血风险增加，需监测 INR','Warfarin with aspirin increases bleeding risk; monitor INR'),
 (1103,1,'INGREDIENT','克拉霉素','CLASS','他汀类','CAUTION','克拉霉素抑制 CYP3A4，与他汀合用增加肌病风险','Clarithromycin inhibits CYP3A4; risk of myopathy with statins'),
 (1104,1,'INGREDIENT','硝酸甘油','INGREDIENT','西地那非','FORBID','硝酸酯类与 PDE5 抑制剂合用可致严重低血压','Nitrates with PDE5 inhibitors may cause severe hypotension'),
 (1105,1,'CLASS','喹诺酮类','INGREDIENT','茶碱','CAUTION','喹诺酮类可升高茶碱血药浓度','Quinolones may raise theophylline levels');

-- ------------------------------------------------------------------ 值域
INSERT INTO dict_type (type_code, name, name_en, standard_ref, editable, sort_no) VALUES
 ('DECOCT_METHOD', '中药特殊煎法', 'Special Decoction Method', NULL, 1, 40);
INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (4001,'DECOCT_METHOD','FIRST','先煎','Decoct first',1),
 (4002,'DECOCT_METHOD','LATER','后下','Add later',2),
 (4003,'DECOCT_METHOD','WRAP','包煎','Wrap-boil',3),
 (4004,'DECOCT_METHOD','MELT','烊化','Melt',4),
 (4005,'DECOCT_METHOD','SEPARATE','另煎','Decoct separately',5),
 (4006,'DECOCT_METHOD','INFUSE','冲服','Take infused',6);

INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (2710,'PRINT_BIZ_TYPE','REQUEST_SLIP','检查检验申请单','Exam/Lab Request Slip',10);

-- ------------------------------------------------------------------ 编号、参数
INSERT INTO sys_seq (seq_name, prefix, cur_value, width, remark) VALUES
 ('RX_NO',  'CF', 0, 10, '处方号'),
 ('REQ_NO', 'SQ', 0, 10, '检查检验/处置申请号（全院唯一）');

INSERT INTO sys_param (param_key, param_value, value_type, category, name, name_en) VALUES
 ('rx.normalMaxDays',    '7',  'INT',  'SYSTEM', '普通处方用药天数上限（超过提醒）', 'Max days for a normal prescription (warn above)'),
 ('rx.emergencyMaxDays', '3',  'INT',  'SYSTEM', '急诊处方用药天数上限（超过提醒）', 'Max days for an emergency prescription (warn above)'),
 ('rx.pediatricAge',     '14', 'INT',  'SYSTEM', '儿科处方年龄（周岁以下），默认开儿科处方并按体重校验剂量', 'Pediatric prescriptions below this age (years); dose checked by weight'),
 ('rx.wholePack',        'true','BOOL','SYSTEM', '门诊西药/中成药按整包装发药（总量向上取整到包装）', 'Dispense outpatient drugs in whole packs (round total up)'),
 ('rx.abxLevelByTitle',  '231:SPECIAL,232:SPECIAL,233:RESTRICTED,234:UNRESTRICTED,235:UNRESTRICTED', 'STRING', 'SYSTEM',
  '按职称默认抗菌药物处方权（职称编码:级别），医生个人设置优先', 'Default antibacterial privilege by title (title:level); personal setting overrides');

-- ------------------------------------------------------------------ 权限
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (8008,'opd:clinic',          '门诊医生站',         'Doctor Workstation',        'MENU',  'opd',     '/opd/clinic',          NULL, 7,'BUSINESS'),
 (8009,'opd:orderset:shared', '维护全院/科室组套',  'Maintain Shared Order Sets','BUTTON','opd:clinic', NULL,              NULL, 1,'BUSINESS'),
 (6021,'catalog:interaction', '配伍禁忌',           'Drug Interactions',         'MENU',  'catalog', '/catalog/interactions',NULL,10,'BUSINESS'),
 (6022,'catalog:interaction:edit','维护配伍禁忌',   'Edit Drug Interactions',    'BUTTON','catalog:interaction',NULL, NULL, 1,'BUSINESS');

INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (12,'opd'),(12,'opd:clinic'),(12,'opd:orderset:shared'),
 (16,'catalog:interaction'),(16,'catalog:interaction:edit'),
 (21,'catalog:interaction'),(21,'catalog:interaction:edit'),
 (20,'catalog:interaction');

-- ------------------------------------------------------------------ 打印模板：检查检验申请单（A6 横向）
INSERT INTO print_template (id, org_id, code, name, name_en, biz_type, paper_width, paper_height, content, is_default, revision) VALUES
 (11,1,'REQUEST_SLIP_DEFAULT','检查检验申请单','Exam/Lab Request Slip','REQUEST_SLIP',148,105,
 '{"elements":[{"id":"e1","type":"text","x":6,"y":4,"w":90,"h":6,"text":"{{org.name}}","fontSize":12,"bold":true,"align":"left"},{"id":"e2","type":"text","x":6,"y":11,"w":90,"h":6,"text":"{{req.typeName}}申请单","fontSize":11,"bold":true,"align":"left"},{"id":"e3","type":"barcode","x":96,"y":3,"w":46,"h":14,"field":"req.reqNo","showText":true},{"id":"e4","type":"line","x":6,"y":19,"w":136,"h":0.3},{"id":"e5","type":"text","x":6,"y":21,"w":70,"h":5,"text":"姓名：{{patient.name}}  {{patient.genderName}}  {{patient.ageText}}","fontSize":9,"bold":false,"align":"left"},{"id":"e6","type":"text","x":76,"y":21,"w":66,"h":5,"text":"病历号：{{patient.patientNo}}","fontSize":9,"bold":false,"align":"left"},{"id":"e7","type":"text","x":6,"y":27,"w":70,"h":5,"text":"科别：{{visit.deptName}}","fontSize":9,"bold":false,"align":"left"},{"id":"e8","type":"text","x":76,"y":27,"w":66,"h":5,"text":"门诊号：{{visit.visitNo}}","fontSize":9,"bold":false,"align":"left"},{"id":"e9","type":"text","x":6,"y":33,"w":136,"h":5,"text":"临床诊断：{{req.diagnosis}}","fontSize":9,"bold":false,"align":"left"},{"id":"e10","type":"text","x":6,"y":39,"w":136,"h":5,"text":"临床摘要：{{req.clinicalNote}}","fontSize":9,"bold":false,"align":"left"},{"id":"e11","type":"table","x":6,"y":46,"w":136,"h":36,"field":"req.items","fontSize":9,"header":true,"headerHeight":6,"rowHeight":6,"columns":[{"title":"项目","width":96,"text":"{{name}}","align":"left"},{"title":"数量","width":16,"text":"{{qty}}","align":"right"},{"title":"金额","width":24,"text":"{{amount|money}}","align":"right"}]},{"id":"e12","type":"line","x":6,"y":84,"w":136,"h":0.3},{"id":"e13","type":"text","x":6,"y":86,"w":70,"h":5,"text":"执行科室：{{req.execDeptName}}  {{req.specimenName}}","fontSize":9,"bold":false,"align":"left"},{"id":"e14","type":"text","x":76,"y":86,"w":66,"h":5,"text":"合计：{{req.amount|money}} 元","fontSize":9,"bold":false,"align":"left"},{"id":"e15","type":"text","x":6,"y":92,"w":70,"h":5,"text":"申请医生：{{req.doctorName}}","fontSize":9,"bold":false,"align":"left"},{"id":"e16","type":"text","x":76,"y":92,"w":66,"h":5,"text":"申请时间：{{req.time|datetime}}","fontSize":9,"bold":false,"align":"left"}]}',
 1, 1);
