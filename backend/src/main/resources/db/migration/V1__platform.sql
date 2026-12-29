-- =====================================================================
-- V1 基础平台：机构科室、人员、账号权限、审计、参数、通用字典、编号、患者主索引
-- 约定（见 CLAUDE.md）：
--   * 主键 bigint，应用层雪花算法生成
--   * 所有业务表含 org_id 及审计字段；deleted 为作废标志（0 有效 1 作废），不做物理删除
--   * 双语名称：name（中文）+ name_en（英文，可空，空时界面回退中文）
--   * 敏感字段 *_enc 为 SM4 密文，*_hash 为 HMAC-SM3 摘要（用于查重检索）
--   * 只用 PostgreSQL 与人大金仓共同支持的语法
-- =====================================================================

-- ---------- 编号生成 ----------
CREATE TABLE sys_seq (
    seq_name    varchar(64)  PRIMARY KEY,
    prefix      varchar(16)  NOT NULL DEFAULT '',
    cur_value   bigint       NOT NULL DEFAULT 0,
    width       int          NOT NULL DEFAULT 8,
    remark      varchar(200)
);
COMMENT ON TABLE sys_seq IS '编号生成器：院内码、病历号等';

-- ---------- 机构 ----------
CREATE TABLE org_institution (
    id           bigint PRIMARY KEY,
    code         varchar(32)  NOT NULL UNIQUE,
    name         varchar(100) NOT NULL,
    name_en      varchar(200),
    short_name   varchar(50),
    grade        varchar(20),           -- 医院等级，如 二级甲等
    hosp_type    varchar(20),           -- 综合 / 专科
    ownership    varchar(20),           -- 公立 / 民营
    address      varchar(200),
    phone        varchar(50),
    status       smallint     NOT NULL DEFAULT 1,
    created_by   bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by   bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted      smallint     NOT NULL DEFAULT 0,
    version      int          NOT NULL DEFAULT 0
);
COMMENT ON TABLE org_institution IS '医疗机构';

-- ---------- 科室/病区/药房/收费点等组织单元 ----------
CREATE TABLE org_dept (
    id           bigint PRIMARY KEY,
    org_id       bigint       NOT NULL,
    code         varchar(32)  NOT NULL,
    name         varchar(100) NOT NULL,
    name_en      varchar(200),
    pinyin       varchar(100),          -- 拼音首码，用于检索
    dept_category varchar(20) NOT NULL, -- CLINICAL 临床 / MEDTECH 医技 / ADMIN 行政 / LOGISTICS 后勤
    unit_type    varchar(20)  NOT NULL, -- DEPT 科室 / WARD 病区 / PHARMACY 药房 / WAREHOUSE 库房 / CASHIER 收费点 / EXEC 执行科室
    parent_id    bigint,
    outpatient   smallint     NOT NULL DEFAULT 0,  -- 是否开展门诊
    inpatient    smallint     NOT NULL DEFAULT 0,  -- 是否开展住院
    location     varchar(100),
    phone        varchar(50),
    sort_no      int          NOT NULL DEFAULT 0,
    status       smallint     NOT NULL DEFAULT 1,
    created_by   bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by   bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted      smallint     NOT NULL DEFAULT 0,
    version      int          NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_org_dept_code ON org_dept (org_id, code);
COMMENT ON TABLE org_dept IS '组织单元：科室、病区、药房、库房、收费点';

-- ---------- 人员档案 ----------
CREATE TABLE org_staff (
    id             bigint PRIMARY KEY,
    org_id         bigint       NOT NULL,
    code           varchar(32)  NOT NULL,      -- 工号
    name           varchar(50)  NOT NULL,
    name_en        varchar(100),
    pinyin         varchar(50),
    gender_code    varchar(2),                 -- GB/T 2261.1
    birth_date     date,
    dept_id        bigint,
    staff_type     varchar(20)  NOT NULL,      -- DOCTOR / NURSE / PHARMACIST / TECHNICIAN / CASHIER / ADMIN / OTHER
    title_code     varchar(20),                -- 职称
    license_no     varchar(50),                -- 执业证书编号
    license_expiry date,                       -- 执业证书有效期
    id_no_enc      varchar(256),
    id_no_hash     varchar(64),
    phone_enc      varchar(256),
    entry_date     date,
    status         smallint     NOT NULL DEFAULT 1, -- 1 在职 0 离职
    created_by     bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by     bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted        smallint     NOT NULL DEFAULT 0,
    version        int          NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_org_staff_code ON org_staff (org_id, code);
COMMENT ON TABLE org_staff IS '人员档案（含执业信息）';

-- ---------- 账号 ----------
CREATE TABLE sys_user (
    id              bigint PRIMARY KEY,
    org_id          bigint       NOT NULL,
    username        varchar(50)  NOT NULL,
    password_hash   varchar(256) NOT NULL,
    display_name    varchar(50)  NOT NULL,
    staff_id        bigint,
    status          varchar(16)  NOT NULL DEFAULT 'ACTIVE', -- ACTIVE / LOCKED / DISABLED
    fail_count      int          NOT NULL DEFAULT 0,
    locked_until    timestamp,
    must_change_pwd smallint     NOT NULL DEFAULT 1,
    pwd_changed_at  timestamp,
    last_login_at   timestamp,
    last_login_ip   varchar(64),
    locale          varchar(10)  NOT NULL DEFAULT 'zh-CN',
    created_by      bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by      bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted         smallint     NOT NULL DEFAULT 0,
    version         int          NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_sys_user_username ON sys_user (username);
COMMENT ON TABLE sys_user IS '登录账号';

-- ---------- 角色 ----------
CREATE TABLE sys_role (
    id          bigint PRIMARY KEY,
    org_id      bigint       NOT NULL,
    code        varchar(50)  NOT NULL,
    name        varchar(50)  NOT NULL,
    name_en     varchar(100),
    role_kind   varchar(20)  NOT NULL DEFAULT 'BUSINESS', -- BUSINESS / SYS_ADMIN / SEC_ADMIN / AUDIT_ADMIN（三员）
    builtin     smallint     NOT NULL DEFAULT 0,
    remark      varchar(200),
    status      smallint     NOT NULL DEFAULT 1,
    created_by  bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by  bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted     smallint     NOT NULL DEFAULT 0,
    version     int          NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_sys_role_code ON sys_role (org_id, code);

-- ---------- 权限（菜单 + 按钮） ----------
CREATE TABLE sys_permission (
    id          bigint PRIMARY KEY,
    code        varchar(100) NOT NULL UNIQUE,
    name        varchar(50)  NOT NULL,
    name_en     varchar(100),
    perm_type   varchar(10)  NOT NULL,  -- MENU / BUTTON
    parent_code varchar(100),
    path        varchar(200),           -- 前端路由
    icon        varchar(50),
    sort_no     int          NOT NULL DEFAULT 0,
    -- 只允许授予哪类角色：BUSINESS / SYS_ADMIN / SEC_ADMIN / AUDIT_ADMIN，保证三员分立
    grant_kind  varchar(20)  NOT NULL DEFAULT 'BUSINESS'
);

CREATE TABLE sys_role_permission (
    role_id   bigint NOT NULL,
    perm_code varchar(100) NOT NULL,
    PRIMARY KEY (role_id, perm_code)
);

CREATE TABLE sys_user_role (
    user_id bigint NOT NULL,
    role_id bigint NOT NULL,
    PRIMARY KEY (user_id, role_id)
);

-- 历史口令（禁止重复使用最近 N 次口令）
CREATE TABLE sys_password_history (
    id            bigint PRIMARY KEY,
    user_id       bigint       NOT NULL,
    password_hash varchar(256) NOT NULL,
    created_at    timestamp    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_pwd_history_user ON sys_password_history (user_id, created_at);

-- 数据范围：账号可操作哪些科室/病区/药房/收费点
CREATE TABLE sys_user_scope (
    user_id bigint NOT NULL,
    dept_id bigint NOT NULL,
    PRIMARY KEY (user_id, dept_id)
);

-- ---------- 审计日志（只增不改，业务人员无删除入口） ----------
CREATE TABLE sys_audit_log (
    id          bigint PRIMARY KEY,
    org_id      bigint,
    user_id     bigint,
    username    varchar(50),
    action      varchar(50)  NOT NULL,   -- LOGIN / LOGOUT / CREATE / UPDATE / VOID / VIEW_SENSITIVE / GRANT ...
    module      varchar(50),
    target_type varchar(50),
    target_id   varchar(64),
    detail      text,
    ip          varchar(64),
    user_agent  varchar(300),
    success     smallint     NOT NULL DEFAULT 1,
    error_msg   varchar(500),
    created_at  timestamp    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_audit_time ON sys_audit_log (created_at);
CREATE INDEX idx_audit_user ON sys_audit_log (user_id, created_at);

-- ---------- 系统参数 ----------
CREATE TABLE sys_param (
    param_key   varchar(100) PRIMARY KEY,
    param_value varchar(500) NOT NULL,
    value_type  varchar(10)  NOT NULL DEFAULT 'STRING', -- STRING / INT / BOOL
    category    varchar(50)  NOT NULL,                  -- SECURITY 由安全管理员维护，其余由系统管理员维护
    name        varchar(100) NOT NULL,
    name_en     varchar(200),
    updated_by  bigint,
    updated_at  timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- ---------- 通用字典（值域） ----------
CREATE TABLE dict_type (
    type_code    varchar(50)  PRIMARY KEY,
    name         varchar(50)  NOT NULL,
    name_en      varchar(100),
    standard_ref varchar(100),           -- 依据标准，如 GB/T 2261.1-2003
    editable     smallint     NOT NULL DEFAULT 1,
    sort_no      int          NOT NULL DEFAULT 0
);

CREATE TABLE dict_item (
    id          bigint PRIMARY KEY,
    type_code   varchar(50)  NOT NULL,
    item_code   varchar(50)  NOT NULL,
    name        varchar(100) NOT NULL,
    name_en     varchar(200),
    pinyin      varchar(100),
    sort_no     int          NOT NULL DEFAULT 0,
    status      smallint     NOT NULL DEFAULT 1,
    created_by  bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by  bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted     smallint     NOT NULL DEFAULT 0,
    version     int          NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_dict_item ON dict_item (type_code, item_code);

-- ---------- 患者主索引 ----------
CREATE TABLE pat_patient (
    id                 bigint PRIMARY KEY,
    org_id             bigint       NOT NULL,
    patient_no         varchar(20)  NOT NULL,      -- 病历号 MRN
    name               varchar(50)  NOT NULL,
    pinyin             varchar(50),
    gender_code        varchar(2)   NOT NULL,      -- GB/T 2261.1
    birth_date         date,
    id_type_code       varchar(4),                 -- 证件类型 WS 364.3 CV02.01.101
    id_no_enc          varchar(256),
    id_no_hash         varchar(64),
    phone_enc          varchar(256),
    phone_hash         varchar(64),
    address_enc        varchar(512),
    nationality_code   varchar(8),                 -- GB/T 2659
    ethnicity_code     varchar(4),                 -- GB/T 3304
    marital_code       varchar(4),                 -- GB/T 2261.2
    occupation_code    varchar(8),                 -- GB/T 2261.4
    blood_abo_code     varchar(4),
    contact_name       varchar(50),
    contact_relation   varchar(4),                 -- GB/T 4761
    contact_phone_enc  varchar(256),
    insurance_type     varchar(10),                -- 医保类型：SELF 自费 / 职工 / 居民 ...
    insurance_no       varchar(50),
    allergy_flag       smallint     NOT NULL DEFAULT 0,
    temporary          smallint     NOT NULL DEFAULT 0, -- 临时档
    merged_into_id     bigint,                     -- 合并后指向保留档案
    status             smallint     NOT NULL DEFAULT 1,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted            smallint     NOT NULL DEFAULT 0,
    version            int          NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_pat_no ON pat_patient (org_id, patient_no);
CREATE UNIQUE INDEX uk_pat_id_no ON pat_patient (org_id, id_no_hash) WHERE deleted = 0 AND merged_into_id IS NULL AND id_no_hash IS NOT NULL;
CREATE INDEX idx_pat_name ON pat_patient (org_id, name);
CREATE INDEX idx_pat_phone ON pat_patient (org_id, phone_hash);
COMMENT ON TABLE pat_patient IS '患者主索引 EMPI';

-- 过敏史（WS 445 过敏史数据元）
CREATE TABLE pat_allergy (
    id            bigint PRIMARY KEY,
    org_id        bigint       NOT NULL,
    patient_id    bigint       NOT NULL,
    allergen_type varchar(10)  NOT NULL,   -- DRUG 药物 / FOOD 食物 / OTHER 其他
    allergen_code varchar(32),             -- 药物过敏时关联药品院内码（字典上线后）
    allergen_name varchar(100) NOT NULL,
    reaction      varchar(200),
    severity      varchar(10),             -- MILD / MODERATE / SEVERE
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted       smallint     NOT NULL DEFAULT 0,
    version       int          NOT NULL DEFAULT 0
);
CREATE INDEX idx_allergy_patient ON pat_allergy (patient_id);

-- 档案变更留痕（更正、合并）
CREATE TABLE pat_change_log (
    id          bigint PRIMARY KEY,
    org_id      bigint      NOT NULL,
    patient_id  bigint      NOT NULL,
    change_type varchar(20) NOT NULL,   -- CREATE / UPDATE / MERGE / TO_FORMAL
    field_name  varchar(50),
    old_value   varchar(500),           -- 敏感字段只记录“已修改”，不记录明文
    new_value   varchar(500),
    reason      varchar(200),
    created_by  bigint,
    created_at  timestamp   NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_pat_change ON pat_change_log (patient_id);
