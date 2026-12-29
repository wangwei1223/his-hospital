-- EMR-01/02/05 电子病历编辑器原型：病历文书（每次保存留一个版本，提交后锁定，内容带防篡改校验码）、病历模板

CREATE TABLE emr_template (
    id            bigint PRIMARY KEY,
    org_id        bigint        NOT NULL,
    doc_type      varchar(32)   NOT NULL,   -- 文书类型，如 OUTPATIENT_RECORD 门诊病历
    name          varchar(100)  NOT NULL,
    scope         varchar(16)   NOT NULL,   -- HOSPITAL 全院 / DEPT 科室 / PERSONAL 个人
    dept_id       bigint,
    owner_user_id bigint,
    content       text          NOT NULL,   -- 编辑器文档 JSON
    status        smallint      NOT NULL DEFAULT 1,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted       smallint      NOT NULL DEFAULT 0,
    version       int           NOT NULL DEFAULT 0
);
CREATE INDEX idx_emr_template ON emr_template (org_id, doc_type, scope);
COMMENT ON TABLE emr_template IS '病历模板（全院/科室/个人）';

CREATE TABLE emr_document (
    id            bigint PRIMARY KEY,
    org_id        bigint        NOT NULL,
    patient_id    bigint        NOT NULL,
    doc_type      varchar(32)   NOT NULL,
    title         varchar(100)  NOT NULL,
    template_id   bigint,
    status        varchar(16)   NOT NULL,   -- DRAFT 书写中 / SUBMITTED 已提交（锁定）
    version_no    int           NOT NULL,   -- 当前版本号（每次保存 +1）
    content       text          NOT NULL,
    structured    text,                     -- 服务端从文档中提取的结构化数据（数据元 → 值）
    content_hash  varchar(64)   NOT NULL,   -- HMAC-SM3 防篡改校验码
    author_id     bigint        NOT NULL,
    author_name   varchar(50)   NOT NULL,
    submitted_by  bigint,
    submitted_at  timestamp,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted       smallint      NOT NULL DEFAULT 0,
    version       int           NOT NULL DEFAULT 0
);
CREATE INDEX idx_emr_doc_patient ON emr_document (patient_id, doc_type, created_at);
COMMENT ON TABLE emr_document IS '病历文书（当前版本）';

CREATE TABLE emr_document_version (
    id            bigint PRIMARY KEY,
    org_id        bigint        NOT NULL,
    document_id   bigint        NOT NULL,
    version_no    int           NOT NULL,
    change_type   varchar(16)   NOT NULL,   -- CREATE / SAVE / SUBMIT
    content       text          NOT NULL,
    structured    text,
    content_hash  varchar(64)   NOT NULL,
    editor_name   varchar(50)   NOT NULL,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted       smallint      NOT NULL DEFAULT 0,
    version       int           NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_emr_doc_version ON emr_document_version (document_id, version_no);
COMMENT ON TABLE emr_document_version IS '病历文书版本（修改留痕，只增不改）';

INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (7000,'emr',          '电子病历',       'EMR',                    'MENU',  NULL, NULL,         'Notebook', 30,'BUSINESS'),
 (7001,'emr:write',    '病历书写（原型）', 'Record Writing (Prototype)', 'MENU',  'emr','/emr/editor', NULL,       1, 'BUSINESS'),
 (7002,'emr:template', '维护全院/科室模板', 'Maintain Shared Templates', 'BUTTON','emr', NULL,         NULL,       2, 'BUSINESS');

-- 门诊、住院医生书写病历；全院和科室模板由医生维护（个人模板人人可存）
INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (12,'emr'),(12,'emr:write'),(12,'emr:template'),
 (13,'emr'),(13,'emr:write'),(13,'emr:template');
