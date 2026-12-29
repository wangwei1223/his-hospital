-- 1D 第 2 步：病历修改留痕（EMR-05）——已完成文书的解锁申请与审批、质控退回、操作记录
-- 已完成（锁定）的文书要修改：书写医师申请解锁并写明原因 → 病案质控员审批 → 回到草稿，修改后重新提交（须审签的重新审签）；
-- 质控员也可直接"质控退回"。每一步记入操作记录，内容变化仍按版本留存。

-- 文书最近一次被退回 / 解锁的情况（书写人打开时提示）；退回意见沿用 sign_comment
ALTER TABLE emr_document ADD COLUMN return_type varchar(8);        -- SIGN 上级医师退回 / QC 质控退回 / UNLOCK 解锁
ALTER TABLE emr_document ADD COLUMN returned_by_name varchar(50);
ALTER TABLE emr_document ADD COLUMN returned_at timestamp;

-- 早期（1B）门诊病历没有记录时间：按创建时间补齐，质控按记录日期查询
UPDATE emr_document SET record_at = created_at WHERE record_at IS NULL;

-- 解锁申请
CREATE TABLE emr_unlock_request (
    id              bigint       PRIMARY KEY,
    org_id          bigint       NOT NULL,
    document_id     bigint       NOT NULL,
    patient_id      bigint       NOT NULL,
    admission_id    bigint,
    dept_id         bigint,
    doc_type        varchar(30)  NOT NULL,
    doc_title       varchar(100) NOT NULL,
    reason          varchar(500) NOT NULL,
    status          varchar(12)  NOT NULL,                -- PENDING / APPROVED / REJECTED / CANCELLED
    requested_by    bigint       NOT NULL,
    requested_name  varchar(50)  NOT NULL,
    handled_by      bigint,
    handled_name    varchar(50),
    handled_at      timestamp,
    handle_comment  varchar(500),
    created_by      bigint,
    created_at      timestamp    NOT NULL,
    updated_by      bigint,
    updated_at      timestamp,
    deleted         smallint     NOT NULL DEFAULT 0,
    version         integer      NOT NULL DEFAULT 0
);
CREATE INDEX idx_emr_unlock_doc ON emr_unlock_request (document_id, status);
CREATE INDEX idx_emr_unlock_status ON emr_unlock_request (status, created_at);

-- 文书操作记录（状态变化；内容变化见 emr_document_version）
CREATE TABLE emr_doc_log (
    id              bigint       PRIMARY KEY,
    org_id          bigint       NOT NULL,
    document_id     bigint       NOT NULL,
    action          varchar(20)  NOT NULL,                -- CREATE / SUBMIT / SIGN / SIGN_RETURN / UNLOCK_REQUEST / UNLOCK_APPROVE / UNLOCK_REJECT / UNLOCK_CANCEL / QC_RETURN
    version_no      integer      NOT NULL,
    status_after    varchar(16)  NOT NULL,
    operator_id     bigint       NOT NULL,
    operator_name   varchar(50)  NOT NULL,
    comment         varchar(500),
    created_by      bigint,
    created_at      timestamp    NOT NULL,
    updated_by      bigint,
    updated_at      timestamp,
    deleted         smallint     NOT NULL DEFAULT 0,
    version         integer      NOT NULL DEFAULT 0
);
CREATE INDEX idx_emr_doc_log_doc ON emr_doc_log (document_id, created_at);

-- 权限：病历质控（查阅全院病历、质控退回、审批解锁），授予病案质控员
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (7003, 'emr:qc', '病历质控', 'Record Quality Control', 'MENU', 'emr', '/emr/qc', NULL, 3, 'BUSINESS');
-- 病案质控员查阅病历时要看患者与住院信息：授予患者查询、在院患者（第 4 步病案首页也要用）
INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (18, 'emr'), (18, 'emr:qc'), (18, 'patient'), (18, 'patient:list'), (18, 'ipd'), (18, 'ipd:inpatients');
