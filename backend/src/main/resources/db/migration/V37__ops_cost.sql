-- 1F 第 3 步：运营管理 · 成本核算（OPS-02）
-- 按月归集科室直接成本：药品费（药房发药按批次进价）、卫生材料费（科室领用 − 退库，库房报损计入库房）、固定资产折旧（设备折旧）自动取数；
-- 人员经费、无形资产摊销、提取医疗风险基金、其他运行费用手工录入（也可对自动项手工调整）。
-- 三级分摊：行政 → 后勤 / 医技 / 临床（按人数）；后勤 → 医技 / 临床（按收入）；医技 → 临床（按开单收入）。病区并入所属临床科室。
-- 期间生成后可锁定，锁定后不能重新计算或修改手工项。

INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (9603, 'ops:cost',      '成本核算',         'Cost Accounting',        'MENU',   'ops',      '/ops/cost', NULL, 3, 'BUSINESS'),
 (9604, 'ops:cost:edit', '成本核算 · 计算与录入', 'Cost Accounting · Edit', 'BUTTON', 'ops:cost', NULL,        NULL, 1, 'BUSINESS');

-- 财务运营可计算、录入、锁定；院领导只读
INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (19, 'ops:cost'), (19, 'ops:cost:edit'),
 (20, 'ops:cost');

-- 成本期间：每月一条
CREATE TABLE ops_cost_period (
    id           bigint       PRIMARY KEY,
    org_id       bigint       NOT NULL,
    period       varchar(7)   NOT NULL,                 -- YYYY-MM
    status       varchar(16)  NOT NULL,                 -- OPEN 可重算 / LOCKED 已锁定
    calc_at      timestamp,
    calc_name    varchar(50),
    locked_at    timestamp,
    locked_name  varchar(50),
    remark       varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_ops_cost_period ON ops_cost_period (org_id, period);

-- 成本明细：AUTO 自动取数（重算时覆盖）/ MANUAL 手工录入
CREATE TABLE ops_cost_item (
    id           bigint        PRIMARY KEY,
    org_id       bigint        NOT NULL,
    period       varchar(7)    NOT NULL,
    dept_id      bigint        NOT NULL,                -- 原始科室（病区在报表中并入所属科室）
    category     varchar(16)   NOT NULL,                -- PERSONNEL / MATERIAL / DRUG / DEPRECIATION / AMORTIZATION / RISK / OTHER
    source       varchar(8)    NOT NULL,                -- AUTO / MANUAL
    amount       numeric(12,2) NOT NULL,
    remark       varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_ops_cost_item_period ON ops_cost_item (org_id, period, source);

-- 自动取数所需索引
CREATE INDEX idx_pha_stock_log_ctime ON pha_stock_log (created_at, change_type);
