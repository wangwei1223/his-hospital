-- 患者健康档案：过敏状态、既往史等各类病史、个人/婚育/月经史

-- 过敏状态：UNKNOWN 未询问 / NONE 无已知过敏（经询问确认）/ HAS 有过敏（有有效过敏记录）
-- 区分"没问过"和"问过没有"，供开药过敏提示（RUL-01）使用
ALTER TABLE pat_patient ADD COLUMN allergy_status varchar(10) NOT NULL DEFAULT 'UNKNOWN';
UPDATE pat_patient SET allergy_status = 'HAS' WHERE allergy_flag = 1;
COMMENT ON COLUMN pat_patient.allergy_status IS '过敏状态 UNKNOWN 未询问 / NONE 无已知过敏 / HAS 有过敏';

-- 药物过敏关联药品院内码（allergen_code）时，记录当时的药品名称便于追溯；来源
ALTER TABLE pat_allergy ADD COLUMN source varchar(10);
COMMENT ON COLUMN pat_allergy.source IS '来源 SELF 患者自述 / RECORD 既往病历 / TEST 皮试或检测';

-- 各类病史（多条）
CREATE TABLE pat_history (
    id            bigint PRIMARY KEY,
    org_id        bigint       NOT NULL,
    patient_id    bigint       NOT NULL,
    category      varchar(12)  NOT NULL,   -- DISEASE 既往疾病 / SURGERY 手术 / TRAUMA 外伤 / TRANSFUSION 输血 / FAMILY 家族史 / INFECTIOUS 传染病 / VACCINATION 预防接种
    item_code     varchar(32),             -- 疾病、家族史：诊断院内码；手术：手术操作院内码
    item_name     varchar(100) NOT NULL,   -- 疾病名、手术名、血液成分、疫苗名等
    relation      varchar(10),             -- 家族史：与患者关系
    occur_time    varchar(10),             -- 发生/诊断时间：YYYY、YYYY-MM 或 YYYY-MM-DD（患者常只记得年份）
    chronic       smallint     NOT NULL DEFAULT 0,   -- 既往疾病：是否慢性病（高血压、糖尿病等）
    detail        varchar(500),            -- 补充：治疗情况、输血反应、接种剂次等
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted       smallint     NOT NULL DEFAULT 0,
    version       int          NOT NULL DEFAULT 0
);
CREATE INDEX idx_pat_history_patient ON pat_history (patient_id, category);
COMMENT ON TABLE pat_history IS '患者病史条目（既往疾病、手术、外伤、输血、家族、传染病、预防接种）';

-- 个人史、婚育史、月经史，以及各类病史的"否认"（每位患者一条）
CREATE TABLE pat_health_profile (
    id               bigint PRIMARY KEY,
    org_id           bigint       NOT NULL,
    patient_id       bigint       NOT NULL,
    denied           varchar(100),            -- 经询问否认的病史类别，逗号分隔，如 DISEASE,SURGERY
    smoking          varchar(10),             -- NEVER 从不 / CURRENT 吸烟 / FORMER 已戒
    smoking_detail   varchar(100),            -- 如：20 年，每日 10 支
    drinking         varchar(10),             -- NEVER 从不 / OCCASIONAL 偶尔 / REGULAR 经常 / FORMER 已戒
    drinking_detail  varchar(100),
    personal_note    varchar(500),            -- 职业暴露、疫区旅居、冶游史等
    pregnancies      smallint,                -- 孕次（G）
    births           smallint,                -- 产次（P）
    obstetric_note   varchar(200),            -- 婚育情况补充：结婚年龄、配偶及子女健康等
    menarche_age     smallint,                -- 初潮年龄
    cycle_days       varchar(10),             -- 月经周期（天），如 28 或 28-30
    period_days      varchar(10),             -- 经期（天），如 5 或 4-6
    lmp              date,                    -- 末次月经
    menopause        smallint     NOT NULL DEFAULT 0,
    menopause_age    smallint,
    menstrual_note   varchar(200),            -- 经量、痛经等
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted          smallint     NOT NULL DEFAULT 0,
    version          int          NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_pat_health_profile ON pat_health_profile (patient_id);
COMMENT ON TABLE pat_health_profile IS '患者个人史、婚育史、月经史';

-- 病史含传染病等隐私信息：查看与维护单独授权（过敏史关乎用药安全，仍随患者信息对所有可查患者的人可见）
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (1005, 'patient:history',      '查看病史',       'View Medical History',     'BUTTON', 'patient:list', NULL, NULL, 5, 'BUSINESS'),
 (1006, 'patient:history:edit', '维护病史',       'Edit Medical History',     'BUTTON', 'patient:list', NULL, NULL, 6, 'BUSINESS');

-- 医生、护士查看和维护（病案质控员的患者访问权限在 1D 病历质控时一并确定）
INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (12, 'patient:history'), (12, 'patient:history:edit'),
 (13, 'patient:history'), (13, 'patient:history:edit'),
 (14, 'patient:history'), (14, 'patient:history:edit'),
 (15, 'patient:history'), (15, 'patient:history:edit');
