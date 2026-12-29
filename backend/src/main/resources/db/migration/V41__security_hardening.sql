-- 1F-7 等保加固（SRS 7.3）：管理员双因素登录、审计日志防篡改链与只增不改、关键单据（结算、病历）防篡改封签

-- ---------------------------------------------------------------- 双因素登录（TOTP，RFC 6238）
-- 每个账号一行；密钥 SM4 加密存储；last_step 记录最近一次通过的时间步，防止同一动态码重放。
CREATE TABLE sys_user_mfa (
    user_id     bigint       PRIMARY KEY,
    secret_enc  varchar(256),                 -- 空 = 未启用（或已被安全管理员重置）
    enabled_at  timestamp,
    last_step   bigint,
    reset_at    timestamp,
    reset_by    bigint,
    created_at  timestamp    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  timestamp    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- 恢复码：一次性，只存 HMAC-SM3 摘要；重新生成或重置时旧码作废（revoked_at），不删除。
CREATE TABLE sys_mfa_recovery (
    id          bigint       PRIMARY KEY,
    user_id     bigint       NOT NULL,
    code_hash   varchar(64)  NOT NULL,
    used_at     timestamp,
    revoked_at  timestamp,
    created_at  timestamp    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_mfa_recovery_user ON sys_mfa_recovery (user_id);

-- ---------------------------------------------------------------- 审计日志：哈希链 + 禁止修改/删除
-- 每条日志的 row_hash = HMAC-SM3(上一条 row_hash + 本条全部字段)，chain_seq 连续递增；
-- 本迁移之前的历史日志没有链字段，校验时单独计数。
ALTER TABLE sys_audit_log ADD COLUMN chain_seq bigint;
ALTER TABLE sys_audit_log ADD COLUMN prev_hash varchar(64);
ALTER TABLE sys_audit_log ADD COLUMN row_hash varchar(64);
CREATE UNIQUE INDEX uk_audit_chain_seq ON sys_audit_log (chain_seq);

-- 链头：写审计日志时 SELECT ... FOR UPDATE 串行化，保证序号连续、链不分叉。
CREATE TABLE sys_audit_chain (
    id          integer      PRIMARY KEY,
    last_seq    bigint       NOT NULL,
    last_hash   varchar(64)  NOT NULL,
    started_at  timestamp    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  timestamp
);
INSERT INTO sys_audit_chain (id, last_seq, last_hash) VALUES (1, 0, 'GENESIS');

CREATE OR REPLACE FUNCTION sys_audit_log_guard() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'sys_audit_log is append-only: % is not allowed', TG_OP;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_audit_log_no_change BEFORE UPDATE OR DELETE ON sys_audit_log
    FOR EACH ROW EXECUTE PROCEDURE sys_audit_log_guard();
CREATE TRIGGER trg_audit_log_no_truncate BEFORE TRUNCATE ON sys_audit_log
    FOR EACH STATEMENT EXECUTE PROCEDURE sys_audit_log_guard();

-- ---------------------------------------------------------------- 关键单据封签
-- 单据进入终态（结算完成、病历提交/审签）时对关键字段及明细计算 HMAC-SM3 封签；
-- members 记录封签时纳入的明细 ID（费用、支付），校验时按这些 ID 重算，明细被删改即不一致。
CREATE TABLE itg_seal (
    id          bigint       PRIMARY KEY,
    org_id      bigint       NOT NULL,
    biz_type    varchar(32)  NOT NULL,        -- SETTLEMENT 结算单 / EMR_DOC 病历文书
    biz_id      bigint       NOT NULL,
    members     text,
    seal        varchar(64)  NOT NULL,
    status      varchar(16)  NOT NULL,        -- ACTIVE 有效 / VOID 已撤封（病历退回修改）
    baseline    smallint     NOT NULL DEFAULT 0,  -- 1 = 上线时为存量单据补建
    sealed_at   timestamp    NOT NULL,
    void_at     timestamp,
    void_reason varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_itg_seal ON itg_seal (biz_type, biz_id);
CREATE INDEX idx_itg_seal_time ON itg_seal (biz_type, sealed_at);

-- 完整性校验记录（上线补建基线、每日自动校验、审计管理员手工校验），只增不改。
CREATE TABLE itg_check_run (
    id              bigint       PRIMARY KEY,
    org_id          bigint       NOT NULL,
    kind            varchar(16)  NOT NULL,    -- BASELINE / NIGHTLY / MANUAL
    started_at      timestamp    NOT NULL,
    finished_at     timestamp,
    ok              smallint     NOT NULL,
    audit_last_seq  bigint,                   -- 校验时链尾序号，下次校验若变小说明链尾被截断
    audit_last_hash varchar(64),
    summary         text,
    operator_id     bigint,
    operator_name   varchar(50),
    created_at      timestamp    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_itg_check_run ON itg_check_run (kind, started_at);

-- ---------------------------------------------------------------- 参数
INSERT INTO sys_param (param_key, param_value, value_type, category, name, name_en) VALUES
 ('security.mfa.adminRequired', 'true', 'BOOL', 'SECURITY', '三员（系统、安全、审计管理员）登录须双因素认证', 'Require two-factor sign-in for system, security and audit administrators'),
 ('security.audit.retainMonths', '6',   'INT',  'SECURITY', '审计日志保存期限（月，不少于 6；系统不提供删除）', 'Audit log retention in months (at least 6; logs are never deleted by the system)');

-- ---------------------------------------------------------------- 权限
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (4004, 'security:mfa:reset', '重置双因素认证', 'Reset Two-Factor Authentication', 'BUTTON', 'security:grant', NULL, NULL, 4, 'SEC_ADMIN'),
 (5002, 'audit:integrity',    '完整性校验',     'Integrity Check',                 'MENU',   'audit', '/audit/integrity', NULL, 2, 'AUDIT_ADMIN');

INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (2, 'security:mfa:reset'),
 (3, 'audit:integrity');
