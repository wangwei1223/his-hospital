-- 1D 第 4 步：住院病案首页（EMR-07，卫健委《住院病案首页》2011 版及 2016 年数据填写规范）
-- 1) ICD 编码库：疾病诊断 ICD-10 国家临床版、手术操作 ICD-9-CM-3 国家临床版。按"编码体系 + 版本"存，
--    病案室导入官方 Excel 即为完整库；当前使用的版本由参数 emr.icdDiagVersion / emr.icdOpVersion 决定
-- 2) 病案首页：医生填写 → 提交（必填与逻辑校验）→ 病案室编码审核（通过锁定 / 退回）。
--    非敏感字段存 JSON（data），身份证号、电话、地址类存 SM4 密文 JSON（secret_enc），诊断与手术存子表

-- ---------------------------------------------------------------- ICD 编码库
CREATE TABLE dict_icd (
    id              bigint       PRIMARY KEY,
    org_id          bigint       NOT NULL,
    code_system     varchar(32)  NOT NULL,                -- ICD10-CN 疾病诊断 / ICD9CM3-CN 手术操作（字典 CODE_SYSTEM）
    code_version    varchar(20)  NOT NULL,                -- 如 2.0、3.0
    code            varchar(32)  NOT NULL,
    name            varchar(300) NOT NULL,
    pinyin          varchar(100),
    gender_limit    varchar(1),                           -- 仅限性别：1 男 / 2 女（空 = 不限）
    op_type         varchar(20),                          -- 手术操作：SURGERY 手术 / PROCEDURE 治疗性操作 / DIAGNOSTIC 诊断性操作 / INTERVENTION 介入
    op_level        smallint,                             -- 手术分级 1~4
    source          varchar(10)  NOT NULL DEFAULT 'IMPORT', -- IMPORT 导入 / MANUAL 手工 / DEMO 演示数据
    status          smallint     NOT NULL DEFAULT 1,
    created_by      bigint,
    created_at      timestamp    NOT NULL,
    updated_by      bigint,
    updated_at      timestamp,
    deleted         smallint     NOT NULL DEFAULT 0,
    version         integer      NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_dict_icd ON dict_icd (org_id, code_system, code_version, code);
CREATE INDEX idx_dict_icd_name ON dict_icd (code_system, code_version, name);

INSERT INTO sys_param (param_key, param_value, value_type, category, name, name_en) VALUES
 ('emr.icdDiagVersion', '2.0', 'STRING', 'SYSTEM', '病案首页疾病编码使用的 ICD-10 国家临床版版本', 'ICD-10 China Clinical Edition version used for front sheet coding'),
 ('emr.icdOpVersion',   '3.0', 'STRING', 'SYSTEM', '病案首页手术操作编码使用的 ICD-9-CM-3 国家临床版版本', 'ICD-9-CM-3 China Clinical Edition version used for front sheet coding'),
 ('emr.fpFeeMap', 'REG:F01,CONSULT:F01,BED:F01,TREAT:F02,NURSING:F03,GENERAL:F04,LAB:F06,EXAM:F07,SURGERY:F10,MATERIAL:F22,WESTERN:F13,PATENT:F14,HERB:F15,OTHER:F24',
  'STRING', 'SYSTEM', '病案首页费用归类：费用类别:首页费用项（F01 一般医疗服务费 … F24 其他费），逗号分隔；未列出的类别计入其他费',
  'Front sheet fee mapping: fee category:front sheet item (F01 general medical service … F24 other), comma separated; unlisted categories count as other');

-- ---------------------------------------------------------------- 病案首页
CREATE TABLE emr_front_page (
    id              bigint       PRIMARY KEY,
    org_id          bigint       NOT NULL,
    admission_id    bigint       NOT NULL,
    patient_id      bigint       NOT NULL,
    status          varchar(12)  NOT NULL,                -- DRAFT 填写中 / SUBMITTED 待编码审核 / RETURNED 已退回 / CODED 审核通过（锁定）
    dept_id         bigint,                               -- 出院科室
    discharged_at   timestamp,
    main_diag_code  varchar(32),
    main_diag_name  varchar(300),
    total_fee       numeric(12,2),
    data            text         NOT NULL,                -- 非敏感字段 JSON
    secret_enc      text,                                 -- 敏感字段 JSON 的 SM4 密文（身份证号、电话、地址类）
    doctor_snapshot text,                                 -- 医生最近一次提交时的诊断与手术 JSON（编码员改动后对照）
    submitted_by    bigint,
    submitted_name  varchar(50),
    submitted_at    timestamp,
    coded_by        bigint,
    coded_name      varchar(50),
    coded_at        timestamp,
    return_reason   varchar(500),
    created_by      bigint,
    created_at      timestamp    NOT NULL,
    updated_by      bigint,
    updated_at      timestamp,
    deleted         smallint     NOT NULL DEFAULT 0,
    version         integer      NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_emr_front_page_adm ON emr_front_page (admission_id);
CREATE INDEX idx_emr_front_page_status ON emr_front_page (status, discharged_at);

-- 诊断：OUTPATIENT 门（急）诊诊断 / MAIN 主要诊断 / OTHER 其他诊断 / EXTERNAL 损伤中毒外部原因 / PATHOLOGY 病理诊断
CREATE TABLE emr_fp_diagnosis (
    id              bigint       PRIMARY KEY,
    org_id          bigint       NOT NULL,
    front_page_id   bigint       NOT NULL,
    seq             integer      NOT NULL,
    kind            varchar(10)  NOT NULL,
    code            varchar(32),
    name            varchar(300),
    admit_condition varchar(2),                           -- 入院病情 1 有 / 2 临床未确定 / 3 情况不明 / 4 无（出院诊断填写）
    created_by      bigint,
    created_at      timestamp    NOT NULL,
    updated_by      bigint,
    updated_at      timestamp,
    deleted         smallint     NOT NULL DEFAULT 0,
    version         integer      NOT NULL DEFAULT 0
);
CREATE INDEX idx_emr_fp_diagnosis ON emr_fp_diagnosis (front_page_id);
CREATE INDEX idx_emr_fp_diagnosis_code ON emr_fp_diagnosis (code);

CREATE TABLE emr_fp_operation (
    id              bigint       PRIMARY KEY,
    org_id          bigint       NOT NULL,
    front_page_id   bigint       NOT NULL,
    seq             integer      NOT NULL,
    code            varchar(32),
    name            varchar(300),
    op_date         timestamp,
    op_level        smallint,                             -- 手术级别 1~4（字典 FP_OP_LEVEL）
    surgeon         varchar(50),
    assistant1      varchar(50),
    assistant2      varchar(50),
    incision        varchar(2),                           -- 切口类别（字典 FP_INCISION）
    healing         varchar(2),                           -- 愈合等级（字典 FP_HEALING）
    anesthesia      varchar(4),                           -- 麻醉方式（字典 FP_ANESTHESIA）
    anesthetist     varchar(50),
    created_by      bigint,
    created_at      timestamp    NOT NULL,
    updated_by      bigint,
    updated_at      timestamp,
    deleted         smallint     NOT NULL DEFAULT 0,
    version         integer      NOT NULL DEFAULT 0
);
CREATE INDEX idx_emr_fp_operation ON emr_fp_operation (front_page_id);

CREATE TABLE emr_fp_log (
    id              bigint       PRIMARY KEY,
    org_id          bigint       NOT NULL,
    front_page_id   bigint       NOT NULL,
    action          varchar(12)  NOT NULL,                -- CREATE / SAVE / REFRESH / SUBMIT / CODE 编码审核通过 / RETURN 退回 / REOPEN 撤销审核
    status_after    varchar(12)  NOT NULL,
    operator_name   varchar(50),
    comment         varchar(500),
    created_by      bigint,
    created_at      timestamp    NOT NULL,
    updated_by      bigint,
    updated_at      timestamp,
    deleted         smallint     NOT NULL DEFAULT 0,
    version         integer      NOT NULL DEFAULT 0
);
CREATE INDEX idx_emr_fp_log ON emr_fp_log (front_page_id);

-- ---------------------------------------------------------------- 首页值域（住院病案首页数据填写质量规范）
INSERT INTO dict_type (type_code, name, name_en, standard_ref, editable, sort_no) VALUES
 ('FP_PAY_METHOD', '医疗付费方式', 'Payment Method', '住院病案首页', 0, 44),
 ('FP_ADMIT_ROUTE', '入院途径', 'Admission Route', '住院病案首页', 0, 44),
 ('FP_ADMIT_COND', '入院病情', 'Condition on Admission', '住院病案首页', 0, 44),
 ('FP_ALLERGY', '药物过敏', 'Drug Allergy', '住院病案首页', 0, 44),
 ('FP_AUTOPSY', '死亡患者尸检', 'Autopsy', '住院病案首页', 0, 44),
 ('FP_READMIT', '31 天内再住院计划', 'Readmission Plan within 31 Days', '住院病案首页', 0, 44),
 ('FP_ABO', '血型（首页）', 'ABO Blood Group (Front Sheet)', '住院病案首页', 0, 44),
 ('FP_RH', 'Rh 血型', 'Rh Blood Group', '住院病案首页', 0, 44),
 ('FP_OP_LEVEL', '手术级别', 'Surgery Level', '住院病案首页', 0, 44),
 ('FP_INCISION', '切口类别', 'Incision Class', '住院病案首页', 0, 44),
 ('FP_HEALING', '切口愈合等级', 'Wound Healing Grade', '住院病案首页', 0, 44),
 ('FP_ANESTHESIA', '麻醉方式', 'Anesthesia Method', 'CV06.00.103', 1, 44),
 ('FP_QUALITY', '病案质量', 'Record Quality Grade', '住院病案首页', 0, 44);
INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (4401,'FP_PAY_METHOD','1','城镇职工基本医疗保险','Urban employee basic medical insurance',1),
 (4402,'FP_PAY_METHOD','2','城镇居民基本医疗保险','Urban resident basic medical insurance',2),
 (4403,'FP_PAY_METHOD','3','新型农村合作医疗','New rural cooperative medical scheme',3),
 (4404,'FP_PAY_METHOD','4','贫困救助','Medical assistance for the poor',4),
 (4405,'FP_PAY_METHOD','5','商业医疗保险','Commercial health insurance',5),
 (4406,'FP_PAY_METHOD','6','全公费','Fully publicly funded',6),
 (4407,'FP_PAY_METHOD','7','全自费','Fully self-paid',7),
 (4408,'FP_PAY_METHOD','8','其他社会保险','Other social insurance',8),
 (4409,'FP_PAY_METHOD','9','其他','Other',9),
 (4411,'FP_ADMIT_ROUTE','1','急诊','Emergency',1),
 (4412,'FP_ADMIT_ROUTE','2','门诊','Outpatient',2),
 (4413,'FP_ADMIT_ROUTE','3','其他医疗机构转入','Transferred from another institution',3),
 (4414,'FP_ADMIT_ROUTE','9','其他','Other',4),
 (4421,'FP_ADMIT_COND','1','有','Present',1),
 (4422,'FP_ADMIT_COND','2','临床未确定','Clinically undetermined',2),
 (4423,'FP_ADMIT_COND','3','情况不明','Unknown',3),
 (4424,'FP_ADMIT_COND','4','无','Absent',4),
 (4431,'FP_ALLERGY','1','无','No',1),
 (4432,'FP_ALLERGY','2','有','Yes',2),
 (4436,'FP_AUTOPSY','1','是','Yes',1),
 (4437,'FP_AUTOPSY','2','否','No',2),
 (4441,'FP_READMIT','1','无','No',1),
 (4442,'FP_READMIT','2','有','Yes',2),
 (4451,'FP_ABO','1','A','A',1),
 (4452,'FP_ABO','2','B','B',2),
 (4453,'FP_ABO','3','O','O',3),
 (4454,'FP_ABO','4','AB','AB',4),
 (4455,'FP_ABO','5','不详','Unknown',5),
 (4456,'FP_ABO','6','未查','Not tested',6),
 (4461,'FP_RH','1','阴','Negative',1),
 (4462,'FP_RH','2','阳','Positive',2),
 (4463,'FP_RH','3','不详','Unknown',3),
 (4464,'FP_RH','4','未查','Not tested',4),
 (4471,'FP_OP_LEVEL','1','一级手术','Level 1 surgery',1),
 (4472,'FP_OP_LEVEL','2','二级手术','Level 2 surgery',2),
 (4473,'FP_OP_LEVEL','3','三级手术','Level 3 surgery',3),
 (4474,'FP_OP_LEVEL','4','四级手术','Level 4 surgery',4),
 (4481,'FP_INCISION','0','0 类切口','Class 0 incision',1),
 (4482,'FP_INCISION','1','Ⅰ类切口','Class I incision',2),
 (4483,'FP_INCISION','2','Ⅱ类切口','Class II incision',3),
 (4484,'FP_INCISION','3','Ⅲ类切口','Class III incision',4),
 (4486,'FP_HEALING','1','甲','Grade A',1),
 (4487,'FP_HEALING','2','乙','Grade B',2),
 (4488,'FP_HEALING','3','丙','Grade C',3),
 (4489,'FP_HEALING','9','其他','Other',4),
 (4491,'FP_ANESTHESIA','1','全身麻醉','General anesthesia',1),
 (4492,'FP_ANESTHESIA','21','椎管内麻醉','Neuraxial anesthesia',2),
 (4493,'FP_ANESTHESIA','22','神经阻滞麻醉','Nerve block anesthesia',3),
 (4494,'FP_ANESTHESIA','23','局部麻醉','Local anesthesia',4),
 (4495,'FP_ANESTHESIA','3','复合麻醉','Combined anesthesia',5),
 (4496,'FP_ANESTHESIA','9','其他','Other',6),
 (4497,'FP_QUALITY','1','甲','Grade A',1),
 (4498,'FP_QUALITY','2','乙','Grade B',2),
 (4499,'FP_QUALITY','3','丙','Grade C',3);

-- ---------------------------------------------------------------- 权限
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (7004, 'emr:coding', '病案编码', 'Front Sheet Coding', 'MENU', 'emr', '/emr/coding', NULL, 4, 'BUSINESS'),
 (6023, 'catalog:icd', 'ICD 编码库', 'ICD Code Library', 'MENU', 'catalog', '/catalog/icd', NULL, 11, 'BUSINESS'),
 (6024, 'catalog:icd:edit', '维护 ICD 编码库', 'Maintain ICD Code Library', 'BUTTON', 'catalog:icd', NULL, NULL, 1, 'BUSINESS');
INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (18, 'emr:coding'), (18, 'catalog:icd'), (18, 'catalog:icd:edit'),
 (21, 'catalog:icd'), (21, 'catalog:icd:edit');
