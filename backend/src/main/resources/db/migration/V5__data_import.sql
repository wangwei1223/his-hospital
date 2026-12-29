-- PLT-10 批量导入：导入记录、菜单权限；价格支持"审批通过即生效"

CREATE TABLE imp_batch (
    id            bigint PRIMARY KEY,
    org_id        bigint        NOT NULL,
    type_code     varchar(32)   NOT NULL,   -- 导入类型，如 DRUG / STAFF
    file_name     varchar(200)  NOT NULL,
    total_rows    int           NOT NULL,
    created_rows  int           NOT NULL,
    updated_rows  int           NOT NULL,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted       smallint      NOT NULL DEFAULT 0,
    version       int           NOT NULL DEFAULT 0
);
CREATE INDEX idx_imp_batch_type ON imp_batch (org_id, type_code, created_at);
COMMENT ON TABLE imp_batch IS '批量导入记录（只记成功提交的批次）';

-- 调价申请未指定生效时间：审批通过即生效
ALTER TABLE dict_price ADD COLUMN effective_on_approval smallint NOT NULL DEFAULT 0;

INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (3006,'system:import', '数据导入', 'Data Import',    'MENU','system', '/system/import', NULL,6,'SYS_ADMIN'),
 (6009,'catalog:import','字典导入', 'Catalog Import', 'MENU','catalog','/catalog/import',NULL,9,'BUSINESS');

-- 系统管理员导入科室、人员；字典维护员、药库、质控按各自维护权限导入
INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (1,'system:import'),
 (21,'catalog:import'),
 (17,'catalog:import'),
 (18,'catalog:import');
