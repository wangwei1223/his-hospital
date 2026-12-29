-- 1D 第 3 步：书写时限提醒（EMR-06）与环节质控（EMR-08）
-- 1) 病情医嘱：医生开"病危 / 病重"长期医嘱，护士校对后生效，床位卡显示；日常病程记录的书写频次按病情判断
-- 2) 文书首次提交时间：书写时限以首次提交（书写完成）为准，之后解锁、退回再提交不改变
-- 3) 质控规则：时限规则（锚点 + 小时数）与内容规则（数据元必填、长度上限），病案质控员可调整时限、启停

-- ---------------------------------------------------------------- 病情
ALTER TABLE ipd_admission ADD COLUMN ill_state varchar(10);   -- 当前病情（字典 ILL_STATE；空 = 病情稳定），由病情医嘱更新
COMMENT ON COLUMN cln_ip_order.category IS 'DRUG 西药中成药 / HERBAL 中药 / TREAT 治疗 / NURSING 护理等级 / DIET 饮食 / CONDITION 病情 / EXAM 检查检验 / TEXT 嘱托 / TRANSFER 转科 / DISCHARGE 出院';

INSERT INTO dict_type (type_code, name, name_en, standard_ref, editable, sort_no) VALUES
 ('ILL_STATE', '病情', 'Condition Severity', '病历书写基本规范', 0, 43);
INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (4301,'ILL_STATE','CRITICAL','病危','Critical condition', 1),
 (4302,'ILL_STATE','SERIOUS', '病重','Serious condition', 2);

-- ---------------------------------------------------------------- 首次提交时间
ALTER TABLE emr_document ADD COLUMN first_submitted_at timestamp;
UPDATE emr_document d SET first_submitted_at = (SELECT min(l.created_at) FROM emr_doc_log l WHERE l.document_id = d.id AND l.action = 'SUBMIT');
UPDATE emr_document SET first_submitted_at = submitted_at WHERE first_submitted_at IS NULL AND submitted_at IS NOT NULL;

-- ---------------------------------------------------------------- 质控规则
CREATE TABLE emr_qc_rule (
    id              bigint       PRIMARY KEY,
    org_id          bigint       NOT NULL,
    code            varchar(30)  NOT NULL,
    kind            varchar(8)   NOT NULL,                -- TIME 书写时限 / FIELD 内容
    doc_type        varchar(30)  NOT NULL,
    anchor          varchar(16),                          -- TIME：WARD_IN 入科 / TRANSFER_OUT 转出 / TRANSFER_IN 转入 / DISCHARGE 出院 / DEATH 死亡 / PROGRESS 上一次病程记录
    ill_state       varchar(10),                          -- PROGRESS：CRITICAL 病危 / SERIOUS 病重 / STABLE 病情稳定
    hours           integer,                              -- TIME：锚点后多少小时内完成（0 = 锚点前完成）
    concept_id      varchar(40),                          -- FIELD：检查的数据元
    max_len         integer,                              -- FIELD：内容长度上限（空 = 只检查不能为空）
    name            varchar(100) NOT NULL,
    name_en         varchar(200) NOT NULL,
    basis           varchar(200),                         -- 依据
    enabled         smallint     NOT NULL DEFAULT 1,
    sort_no         integer      NOT NULL DEFAULT 0,
    created_by      bigint,
    created_at      timestamp    NOT NULL,
    updated_by      bigint,
    updated_at      timestamp,
    deleted         smallint     NOT NULL DEFAULT 0,
    version         integer      NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_emr_qc_rule_code ON emr_qc_rule (org_id, code);

INSERT INTO emr_qc_rule (id, org_id, code, kind, doc_type, anchor, ill_state, hours, concept_id, max_len, name, name_en, basis, sort_no, created_at) VALUES
 (2401, 1, 'T_ADMISSION',     'TIME', 'ADMISSION_RECORD', 'WARD_IN',      NULL,       24, NULL, NULL, '入院记录：入院后 24 小时内完成', 'Admission note within 24 h of admission', '病历书写基本规范 第十八条', 1, CURRENT_TIMESTAMP),
 (2402, 1, 'T_FIRST_COURSE',  'TIME', 'FIRST_COURSE',     'WARD_IN',      NULL,        8, NULL, NULL, '首次病程记录：入院后 8 小时内完成', 'First progress note within 8 h of admission', '病历书写基本规范 第二十二条', 2, CURRENT_TIMESTAMP),
 (2403, 1, 'T_FIRST_ROUND',   'TIME', 'WARD_ROUND',       'WARD_IN',      NULL,       48, NULL, NULL, '上级医师首次查房记录：入院后 48 小时内完成', 'First senior ward round note within 48 h of admission', '病历书写基本规范 第二十二条', 3, CURRENT_TIMESTAMP),
 (2404, 1, 'T_COURSE_CRITICAL','TIME','DAILY_COURSE',     'PROGRESS',     'CRITICAL', 24, NULL, NULL, '病危患者：病程记录至少每天 1 次', 'Critical patients: progress note at least daily', '病历书写基本规范 第二十二条', 4, CURRENT_TIMESTAMP),
 (2405, 1, 'T_COURSE_SERIOUS','TIME', 'DAILY_COURSE',     'PROGRESS',     'SERIOUS',  48, NULL, NULL, '病重患者：病程记录至少 2 天 1 次', 'Serious patients: progress note at least every 2 days', '病历书写基本规范 第二十二条', 5, CURRENT_TIMESTAMP),
 (2406, 1, 'T_COURSE_STABLE', 'TIME', 'DAILY_COURSE',     'PROGRESS',     'STABLE',   72, NULL, NULL, '病情稳定患者：病程记录至少 3 天 1 次', 'Stable patients: progress note at least every 3 days', '病历书写基本规范 第二十二条', 6, CURRENT_TIMESTAMP),
 (2407, 1, 'T_TRANSFER_OUT',  'TIME', 'TRANSFER_NOTE',    'TRANSFER_OUT', NULL,        0, NULL, NULL, '转出记录：转出科室前完成', 'Transfer-out note before leaving the department', '病历书写基本规范 第二十二条', 7, CURRENT_TIMESTAMP),
 (2408, 1, 'T_TRANSFER_IN',   'TIME', 'TRANSFER_NOTE',    'TRANSFER_IN',  NULL,       24, NULL, NULL, '转入记录：转入后 24 小时内完成', 'Transfer-in note within 24 h of transfer', '病历书写基本规范 第二十二条', 8, CURRENT_TIMESTAMP),
 (2409, 1, 'T_DISCHARGE',     'TIME', 'DISCHARGE_RECORD', 'DISCHARGE',    NULL,       24, NULL, NULL, '出院记录：出院后 24 小时内完成', 'Discharge summary within 24 h of discharge', '病历书写基本规范 第二十二条', 9, CURRENT_TIMESTAMP),
 (2410, 1, 'T_DEATH',         'TIME', 'DEATH_RECORD',     'DEATH',        NULL,       24, NULL, NULL, '死亡记录：死亡后 24 小时内完成', 'Death record within 24 h of death', '病历书写基本规范 第二十二条', 10, CURRENT_TIMESTAMP),
 (2421, 1, 'F_CC_LEN',        'FIELD','ADMISSION_RECORD', NULL, NULL, NULL, 'CHIEF_COMPLAINT',  20,   '入院记录：主诉不超过 20 字', 'Admission note: chief complaint at most 20 characters', '住院病历质量评价标准', 21, CURRENT_TIMESTAMP),
 (2422, 1, 'F_ADM_PAST',      'FIELD','ADMISSION_RECORD', NULL, NULL, NULL, 'PAST_HISTORY',     NULL, '入院记录：既往史不能为空', 'Admission note: past history required', '病历书写基本规范 第十八条', 22, CURRENT_TIMESTAMP),
 (2423, 1, 'F_ADM_PERSONAL',  'FIELD','ADMISSION_RECORD', NULL, NULL, NULL, 'PERSONAL_HISTORY', NULL, '入院记录：个人史不能为空', 'Admission note: personal history required', '病历书写基本规范 第十八条', 23, CURRENT_TIMESTAMP),
 (2424, 1, 'F_ADM_FAMILY',    'FIELD','ADMISSION_RECORD', NULL, NULL, NULL, 'FAMILY_HISTORY',   NULL, '入院记录：家族史不能为空', 'Admission note: family history required', '病历书写基本规范 第十八条', 24, CURRENT_TIMESTAMP),
 (2425, 1, 'F_ADM_PE',        'FIELD','ADMISSION_RECORD', NULL, NULL, NULL, 'PHYSICAL_EXAM',    NULL, '入院记录：体格检查不能为空', 'Admission note: physical examination required', '病历书写基本规范 第十八条', 25, CURRENT_TIMESTAMP),
 (2426, 1, 'F_ADM_DIAG',      'FIELD','ADMISSION_RECORD', NULL, NULL, NULL, 'DIAGNOSIS',        NULL, '入院记录：初步诊断不能为空', 'Admission note: preliminary diagnosis required', '病历书写基本规范 第十八条', 26, CURRENT_TIMESTAMP),
 (2427, 1, 'F_FC_DIFF',       'FIELD','FIRST_COURSE',     NULL, NULL, NULL, 'DIFF_DIAGNOSIS',   NULL, '首次病程记录：鉴别诊断不能为空', 'First progress note: differential diagnosis required', '病历书写基本规范 第二十二条', 27, CURRENT_TIMESTAMP),
 (2428, 1, 'F_FC_PLAN',       'FIELD','FIRST_COURSE',     NULL, NULL, NULL, 'TREATMENT_PLAN',   NULL, '首次病程记录：诊疗计划不能为空', 'First progress note: treatment plan required', '病历书写基本规范 第二十二条', 28, CURRENT_TIMESTAMP),
 (2429, 1, 'F_ROUND_OPINION', 'FIELD','WARD_ROUND',       NULL, NULL, NULL, 'ROUND_OPINION',    NULL, '查房记录：查房意见不能为空', 'Ward round note: rounding opinion required', '病历书写基本规范 第二十二条', 29, CURRENT_TIMESTAMP),
 (2430, 1, 'F_DIS_DIAG',      'FIELD','DISCHARGE_RECORD', NULL, NULL, NULL, 'DISCHARGE_DIAGNOSIS', NULL, '出院记录：出院诊断不能为空', 'Discharge summary: discharge diagnosis required', '病历书写基本规范 第二十二条', 30, CURRENT_TIMESTAMP),
 (2431, 1, 'F_DIS_ORDER',     'FIELD','DISCHARGE_RECORD', NULL, NULL, NULL, 'DISCHARGE_ORDER',  NULL, '出院记录：出院医嘱不能为空', 'Discharge summary: discharge instructions required', '病历书写基本规范 第二十二条', 31, CURRENT_TIMESTAMP),
 (2432, 1, 'F_DEATH_CAUSE',   'FIELD','DEATH_RECORD',     NULL, NULL, NULL, 'DEATH_CAUSE',      NULL, '死亡记录：死亡原因不能为空', 'Death record: cause of death required', '病历书写基本规范 第二十二条', 32, CURRENT_TIMESTAMP),
 (2433, 1, 'F_DEATH_DIAG',    'FIELD','DEATH_RECORD',     NULL, NULL, NULL, 'DEATH_DIAGNOSIS',  NULL, '死亡记录：死亡诊断不能为空', 'Death record: diagnosis at death required', '病历书写基本规范 第二十二条', 33, CURRENT_TIMESTAMP);

INSERT INTO sys_param (param_key, param_value, value_type, category, name, name_en) VALUES
 ('emr.timeWarnHours', '4', 'INT', 'SYSTEM', '书写时限提前提醒（小时）：距截止不足此时长时提示"即将到期"',
  'Deadline warning (hours): records due within this time are shown as due soon');
