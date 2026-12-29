-- 1D 第 5 步：终末质控（EMR-09）与病案归档（EMR-10）
-- 终末质控：病案质控员对出院病历按评分标准扣分评级（百分制，甲 ≥90、乙 ≥75、丙；单项否决直接为丙），
--           需整改的问题退回责任医师（关联的文书、病案首页一并退回），医师整改后标记，质控员复核后通过。
--           初评分数在第一次作出结论（通过或退回）时冻结；终评分数不计已复核整改的问题。
-- 病案归档：终末质控通过、病案首页编码审核通过、文书全部完成后归档；归档后病历与首页只读，可检索调阅（记录调阅目的）。
--           需要修改时由病案室撤销归档（写明原因）。

-- ---------------------------------------------------------------- 评分标准
CREATE TABLE emr_score_item (
    id              bigint       PRIMARY KEY,
    org_id          bigint       NOT NULL,
    code            varchar(20)  NOT NULL,
    category        varchar(16)  NOT NULL,                -- FRONT_PAGE / ADMISSION / COURSE / DISCHARGE / CONSENT / GENERAL
    content         varchar(200) NOT NULL,
    content_en      varchar(300),
    points          numeric(5,1) NOT NULL,                -- 每处扣分
    max_points      numeric(5,1),                         -- 本项最多扣分（空 = 不封顶）
    veto            smallint     NOT NULL DEFAULT 0,      -- 单项否决：有此问题直接评为丙级
    auto_key        varchar(200),                         -- 自动检查来源（系统预置，逗号分隔）：质控规则编码 / MISSING:文书类型 / UNSIGNED / DRAFT / FP_NOT_SUBMITTED / FP_ERROR
    doc_type        varchar(30),                          -- 关联的文书类型（添加问题时提示选择文书）
    builtin         smallint     NOT NULL DEFAULT 0,
    enabled         smallint     NOT NULL DEFAULT 1,
    sort_no         integer      NOT NULL DEFAULT 0,
    created_by      bigint,
    created_at      timestamp    NOT NULL,
    updated_by      bigint,
    updated_at      timestamp,
    deleted         smallint     NOT NULL DEFAULT 0,
    version         integer      NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_emr_score_item ON emr_score_item (org_id, code);

-- ---------------------------------------------------------------- 病案（每次住院一条：终末质控与归档状态）
CREATE TABLE emr_case (
    id              bigint       PRIMARY KEY,
    org_id          bigint       NOT NULL,
    admission_id    bigint       NOT NULL,
    patient_id      bigint       NOT NULL,
    dept_id         bigint,
    discharged_at   timestamp,
    status          varchar(12)  NOT NULL,                -- SCORING 评审中 / RETURNED 退回整改 / RECTIFIED 整改完成待复审 / PASSED 质控通过 / ARCHIVED 已归档
    review_round    integer      NOT NULL DEFAULT 1,      -- 第几次评审
    score           numeric(5,1),                         -- 当前（终评）分数
    grade           varchar(1),                           -- A 甲 / B 乙 / C 丙
    first_score     numeric(5,1),                         -- 初评（第一次作出结论时）
    first_grade     varchar(1),
    return_count    integer      NOT NULL DEFAULT 0,
    remark          varchar(500),                         -- 评审意见
    reviewer_id     bigint,
    reviewer_name   varchar(50),
    reviewed_at     timestamp,                            -- 最近一次作出结论
    passed_at       timestamp,
    archived_at     timestamp,
    archived_by     bigint,
    archived_name   varchar(50),
    created_by      bigint,
    created_at      timestamp    NOT NULL,
    updated_by      bigint,
    updated_at      timestamp,
    deleted         smallint     NOT NULL DEFAULT 0,
    version         integer      NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_emr_case_adm ON emr_case (admission_id);
CREATE INDEX idx_emr_case_status ON emr_case (status, discharged_at);

-- 扣分与整改记录
CREATE TABLE emr_case_defect (
    id              bigint       PRIMARY KEY,
    org_id          bigint       NOT NULL,
    case_id         bigint       NOT NULL,
    admission_id    bigint       NOT NULL,
    review_round    integer      NOT NULL,                -- 第几次评审时发现
    item_id         bigint       NOT NULL,
    item_code       varchar(20)  NOT NULL,
    category        varchar(16)  NOT NULL,
    content         varchar(200) NOT NULL,                -- 评分项内容（快照）
    points          numeric(5,1) NOT NULL,                -- 每处扣分（快照）
    max_points      numeric(5,1),
    veto            smallint     NOT NULL DEFAULT 0,
    qty             integer      NOT NULL DEFAULT 1,      -- 处数
    source          varchar(8)   NOT NULL,                -- AUTO 自动检查 / MANUAL 人工
    source_key      varchar(80),                          -- 自动检查的来源（规则编码 + 文书），重新检查时去重
    document_id     bigint,
    doc_type        varchar(30),
    doc_title       varchar(100),
    note            varchar(500),                         -- 具体问题
    fix_status      varchar(10)  NOT NULL,                -- NONE 不需整改 / PENDING 待整改 / FIXED 已整改待复核 / VERIFIED 复核通过
    responsible_id  bigint,                               -- 责任医师账号
    responsible_name varchar(50),
    fixed_note      varchar(500),
    fixed_name      varchar(50),
    fixed_at        timestamp,
    verified_name   varchar(50),
    verified_at     timestamp,
    verify_comment  varchar(500),                         -- 复核不通过的意见
    created_by      bigint,
    created_at      timestamp    NOT NULL,
    updated_by      bigint,
    updated_at      timestamp,
    deleted         smallint     NOT NULL DEFAULT 0,
    version         integer      NOT NULL DEFAULT 0
);
CREATE INDEX idx_emr_case_defect ON emr_case_defect (case_id);
CREATE INDEX idx_emr_case_defect_resp ON emr_case_defect (responsible_id, fix_status);

-- 病案操作记录
CREATE TABLE emr_case_log (
    id              bigint       PRIMARY KEY,
    org_id          bigint       NOT NULL,
    case_id         bigint       NOT NULL,
    action          varchar(16)  NOT NULL,                -- START / RETURN / FIX / RECTIFIED / VERIFY / REJECT / PASS / REOPEN / ARCHIVE / UNARCHIVE
    status_after    varchar(12)  NOT NULL,
    review_round    integer      NOT NULL,
    operator_name   varchar(50),
    comment         varchar(500),
    created_by      bigint,
    created_at      timestamp    NOT NULL,
    updated_by      bigint,
    updated_at      timestamp,
    deleted         smallint     NOT NULL DEFAULT 0,
    version         integer      NOT NULL DEFAULT 0
);
CREATE INDEX idx_emr_case_log ON emr_case_log (case_id);

-- 归档病案调阅记录
CREATE TABLE emr_archive_access (
    id              bigint       PRIMARY KEY,
    org_id          bigint       NOT NULL,
    case_id         bigint       NOT NULL,
    admission_id    bigint       NOT NULL,
    patient_id      bigint       NOT NULL,
    user_id         bigint       NOT NULL,
    user_name       varchar(50)  NOT NULL,
    purpose         varchar(8)   NOT NULL,                -- 字典 ARCHIVE_PURPOSE
    remark          varchar(200),
    created_by      bigint,
    created_at      timestamp    NOT NULL,
    updated_by      bigint,
    updated_at      timestamp,
    deleted         smallint     NOT NULL DEFAULT 0,
    version         integer      NOT NULL DEFAULT 0
);
CREATE INDEX idx_emr_archive_access ON emr_archive_access (created_at);
CREATE INDEX idx_emr_archive_access_adm ON emr_archive_access (admission_id);

-- ---------------------------------------------------------------- 参数
INSERT INTO sys_param (param_key, param_value, value_type, category, name, name_en) VALUES
 ('emr.qcGradeA', '90', 'INT', 'SYSTEM', '终末质控甲级病案分数线（不低于）', 'Final record QC: minimum score for grade A'),
 ('emr.qcGradeB', '75', 'INT', 'SYSTEM', '终末质控乙级病案分数线（不低于）', 'Final record QC: minimum score for grade B'),
 ('emr.archiveDays', '7', 'INT', 'SYSTEM', '出院后应在多少天内归档（超过提示超期）', 'Days after discharge within which records should be archived');

-- ---------------------------------------------------------------- 调阅目的
INSERT INTO dict_type (type_code, name, name_en, standard_ref, editable, sort_no) VALUES
 ('ARCHIVE_PURPOSE', '病案调阅目的', 'Record Access Purpose', NULL, 1, 45);
INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (4501,'ARCHIVE_PURPOSE','1','临床诊疗','Clinical care',1),
 (4502,'ARCHIVE_PURPOSE','2','医疗质量管理','Quality management',2),
 (4503,'ARCHIVE_PURPOSE','3','医保审核','Insurance review',3),
 (4504,'ARCHIVE_PURPOSE','4','教学科研','Teaching and research',4),
 (4505,'ARCHIVE_PURPOSE','5','复印（患者申请）','Copy requested by patient',5),
 (4506,'ARCHIVE_PURPOSE','6','司法、公安调查','Legal or police inquiry',6),
 (4509,'ARCHIVE_PURPOSE','9','其他','Other',9);

-- ---------------------------------------------------------------- 评分标准（参照各地《住院病历质量评价标准》，可调整、补充）
INSERT INTO emr_score_item (id, org_id, code, category, content, content_en, points, max_points, veto, auto_key, doc_type, builtin, sort_no, created_at) VALUES
 (2701,1,'FP00','FRONT_PAGE','病案首页未提交','Front sheet not submitted',5,NULL,0,'FP_NOT_SUBMITTED',NULL,1,1,CURRENT_TIMESTAMP),
 (2702,1,'FP01','FRONT_PAGE','首页必填项缺项或逻辑校验错误（每项）','Front sheet: required item missing or logic check failed (each)',1,10,0,'FP_ERROR',NULL,1,2,CURRENT_TIMESTAMP),
 (2703,1,'FP02','FRONT_PAGE','主要诊断选择错误','Front sheet: wrong principal diagnosis',3,NULL,0,NULL,NULL,1,3,CURRENT_TIMESTAMP),
 (2704,1,'FP03','FRONT_PAGE','其他诊断漏填或填写错误（每项）','Front sheet: other diagnosis missing or wrong (each)',1,4,0,NULL,NULL,1,4,CURRENT_TIMESTAMP),
 (2705,1,'FP04','FRONT_PAGE','主要手术及操作选择错误或漏填','Front sheet: principal procedure wrong or missing',2,NULL,0,NULL,NULL,1,5,CURRENT_TIMESTAMP),
 (2706,1,'FP05','FRONT_PAGE','诊断、手术编码错误（每项）','Front sheet: wrong diagnosis or procedure code (each)',1,4,0,NULL,NULL,1,6,CURRENT_TIMESTAMP),
 (2711,1,'AR00','ADMISSION','缺入院记录','Admission note missing',0,NULL,1,'MISSING:ADMISSION_RECORD','ADMISSION_RECORD',1,11,CURRENT_TIMESTAMP),
 (2712,1,'AR01','ADMISSION','入院记录未在规定时间内完成','Admission note not completed in time',5,NULL,0,'T_ADMISSION','ADMISSION_RECORD',1,12,CURRENT_TIMESTAMP),
 (2713,1,'AR02','ADMISSION','主诉不规范（超过 20 字或不能导出第一诊断）','Chief complaint not standard (over 20 characters or not leading to the first diagnosis)',2,NULL,0,'F_CC_LEN','ADMISSION_RECORD',1,13,CURRENT_TIMESTAMP),
 (2714,1,'AR03','ADMISSION','现病史记录不全（起病情况、主要症状特点、诊治经过等，每项）','History of present illness incomplete (onset, main symptoms, prior treatment, each)',2,6,0,NULL,'ADMISSION_RECORD',1,14,CURRENT_TIMESTAMP),
 (2715,1,'AR04','ADMISSION','既往史、个人史、婚育史、家族史缺项（每项）','Past, personal, marital/obstetric or family history missing (each)',1,4,0,'F_ADM_PAST,F_ADM_PERSONAL,F_ADM_FAMILY','ADMISSION_RECORD',1,15,CURRENT_TIMESTAMP),
 (2716,1,'AR05','ADMISSION','体格检查缺项或专科检查不全','Physical examination incomplete',2,4,0,'F_ADM_PE','ADMISSION_RECORD',1,16,CURRENT_TIMESTAMP),
 (2717,1,'AR06','ADMISSION','初步诊断缺项或不规范','Preliminary diagnosis missing or not standard',2,NULL,0,'F_ADM_DIAG','ADMISSION_RECORD',1,17,CURRENT_TIMESTAMP),
 (2721,1,'PC00','COURSE','缺首次病程记录','First progress note missing',0,NULL,1,'MISSING:FIRST_COURSE','FIRST_COURSE',1,21,CURRENT_TIMESTAMP),
 (2722,1,'PC01','COURSE','首次病程记录未在规定时间内完成','First progress note not completed in time',5,NULL,0,'T_FIRST_COURSE','FIRST_COURSE',1,22,CURRENT_TIMESTAMP),
 (2723,1,'PC02','COURSE','首次病程缺病例特点、诊断依据、鉴别诊断或诊疗计划（每项）','First progress note lacks case summary, diagnostic basis, differential diagnosis or plan (each)',2,6,0,'F_FC_DIFF,F_FC_PLAN','FIRST_COURSE',1,23,CURRENT_TIMESTAMP),
 (2724,1,'PC03','COURSE','上级医师首次查房未在规定时间内记录','First senior ward round not recorded in time',5,NULL,0,'T_FIRST_ROUND','WARD_ROUND',1,24,CURRENT_TIMESTAMP),
 (2725,1,'PC04','COURSE','查房记录无上级医师意见（每份）','Ward round note without senior opinion (each)',2,4,0,'F_ROUND_OPINION','WARD_ROUND',1,25,CURRENT_TIMESTAMP),
 (2726,1,'PC05','COURSE','病程记录不及时（病危每天、病重 2 天、病情稳定 3 天，每次）','Progress notes not timely (critical daily, serious every 2 days, stable every 3 days; each)',2,6,0,'T_COURSE_CRITICAL,T_COURSE_SERIOUS,T_COURSE_STABLE','DAILY_COURSE',1,26,CURRENT_TIMESTAMP),
 (2727,1,'PC06','COURSE','转科记录缺失或未按时完成（每次）','Transfer note missing or late (each)',3,6,0,'T_TRANSFER_OUT,T_TRANSFER_IN','TRANSFER_NOTE',1,27,CURRENT_TIMESTAMP),
 (2728,1,'PC07','COURSE','重要检查结果、病情变化、治疗调整未记录分析（每次）','Key results, condition changes or treatment changes not analysed (each)',2,6,0,NULL,'DAILY_COURSE',1,28,CURRENT_TIMESTAMP),
 (2729,1,'PC08','COURSE','病程记录复制粘贴、内容雷同或前后矛盾','Progress notes copied, duplicated or contradictory',3,NULL,0,NULL,'DAILY_COURSE',1,29,CURRENT_TIMESTAMP),
 (2731,1,'DR00','DISCHARGE','缺出院记录或死亡记录','Discharge summary or death record missing',0,NULL,1,'MISSING:DISCHARGE','DISCHARGE_RECORD',1,31,CURRENT_TIMESTAMP),
 (2732,1,'DR01','DISCHARGE','出院（死亡）记录未在规定时间内完成','Discharge summary or death record not completed in time',5,NULL,0,'T_DISCHARGE,T_DEATH','DISCHARGE_RECORD',1,32,CURRENT_TIMESTAMP),
 (2733,1,'DR02','DISCHARGE','出院记录缺入院情况、诊疗经过、出院诊断或出院医嘱（每项）','Discharge summary lacks admission status, course, discharge diagnosis or instructions (each)',2,6,0,'F_DIS_DIAG,F_DIS_ORDER','DISCHARGE_RECORD',1,33,CURRENT_TIMESTAMP),
 (2734,1,'DR03','DISCHARGE','死亡记录缺死亡原因或死亡诊断（每项）','Death record lacks cause of death or diagnosis (each)',2,4,0,'F_DEATH_CAUSE,F_DEATH_DIAG','DEATH_RECORD',1,34,CURRENT_TIMESTAMP),
 (2735,1,'DR04','DISCHARGE','出院诊断与病案首页不一致','Discharge diagnosis differs from front sheet',2,NULL,0,NULL,'DISCHARGE_RECORD',1,35,CURRENT_TIMESTAMP),
 (2741,1,'IC00','CONSENT','手术、输血、特殊检查或特殊治疗无知情同意书','No informed consent for surgery, transfusion or special examination/treatment',0,NULL,1,NULL,'CONSENT',1,41,CURRENT_TIMESTAMP),
 (2742,1,'IC01','CONSENT','知情同意书缺患者（或代理人）、医师签名或日期（每份）','Consent form lacks patient/proxy or doctor signature or date (each)',2,4,0,NULL,'CONSENT',1,42,CURRENT_TIMESTAMP),
 (2751,1,'GN00','GENERAL','病历记录失实、伪造或篡改','Record falsified or tampered with',0,NULL,1,NULL,NULL,1,51,CURRENT_TIMESTAMP),
 (2752,1,'GN01','GENERAL','须上级医师审签的文书未审签（每份）','Record requiring countersignature not signed (each)',3,6,0,'UNSIGNED',NULL,1,52,CURRENT_TIMESTAMP),
 (2753,1,'GN02','GENERAL','文书未提交（草稿，每份）','Record not submitted (draft; each)',2,6,0,'DRAFT',NULL,1,53,CURRENT_TIMESTAMP),
 (2754,1,'GN03','GENERAL','错别字、术语不规范、医学用语不当（每处）','Typos or non-standard terminology (each)',0.5,3,0,NULL,NULL,1,54,CURRENT_TIMESTAMP);

-- ---------------------------------------------------------------- 权限
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (7005, 'emr:finalqc', '终末质控', 'Final Record QC', 'MENU', 'emr', '/emr/final-qc', NULL, 5, 'BUSINESS'),
 (7006, 'emr:archive', '病案归档', 'Record Archiving', 'MENU', 'emr', '/emr/archive', NULL, 6, 'BUSINESS');
INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (18, 'emr:finalqc'), (18, 'emr:archive');
