-- 1F 第 4 步：运营管理 · 绩效（OPS-03）
-- 规则可配置：指标（工作量、医疗服务收入、医技工作量、收支结余）× 单价或比例，作用于科室或医生；
-- 按月生成绩效表（快照），科室考核得分（系数）与奖惩可调整；可锁定、导出。
-- 按《医疗机构工作人员廉洁从业九项准则》，指标不含药品、卫生材料、检查、化验收入。

INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (9605, 'ops:perf',      '绩效',              'Performance',          'MENU',   'ops',      '/ops/perf', NULL, 4, 'BUSINESS'),
 (9606, 'ops:perf:edit', '绩效 · 规则与核算', 'Performance · Edit',   'BUTTON', 'ops:perf', NULL,        NULL, 1, 'BUSINESS');

-- 财务运营可配置规则、核算、调整、锁定；院领导只读
INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (19, 'ops:perf'), (19, 'ops:perf:edit'),
 (20, 'ops:perf');

-- 绩效规则
CREATE TABLE ops_perf_rule (
    id           bigint        PRIMARY KEY,
    org_id       bigint        NOT NULL,
    code         varchar(20)   NOT NULL,
    name         varchar(50)   NOT NULL,
    name_en      varchar(100),
    indicator    varchar(24)   NOT NULL,   -- OP_VISITS / DISCHARGES / BED_DAYS / SERVICE_REVENUE / MEDTECH_ITEMS / SURPLUS
    target       varchar(8)    NOT NULL,   -- DEPT 科室 / DOCTOR 医生
    dept_class   varchar(16),              -- 适用科室类别 CLINICAL / MEDTECH / ...；空 = 不限
    dept_ids     varchar(500),             -- 适用科室（逗号分隔 ID）；空 = 按类别
    rate         numeric(12,4) NOT NULL,   -- 单价（元 / 单位）或比例（%）
    sort_no      integer       NOT NULL DEFAULT 0,
    status       smallint      NOT NULL DEFAULT 1,
    remark       varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_ops_perf_rule_code ON ops_perf_rule (org_id, code);

-- 绩效期间
CREATE TABLE ops_perf_period (
    id           bigint       PRIMARY KEY,
    org_id       bigint       NOT NULL,
    period       varchar(7)   NOT NULL,
    status       varchar(16)  NOT NULL,                 -- OPEN / LOCKED
    calc_at      timestamp,
    calc_name    varchar(50),
    locked_at    timestamp,
    locked_name  varchar(50),
    remark       varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_ops_perf_period ON ops_perf_period (org_id, period);

-- 绩效明细（核算快照：规则名称、指标、单价随行保存，规则修改不影响已生成的期间）
CREATE TABLE ops_perf_line (
    id           bigint        PRIMARY KEY,
    org_id       bigint        NOT NULL,
    period       varchar(7)    NOT NULL,
    rule_id      bigint        NOT NULL,
    rule_code    varchar(20)   NOT NULL,
    rule_name    varchar(50)   NOT NULL,
    rule_name_en varchar(100),
    indicator    varchar(24)   NOT NULL,
    target       varchar(8)    NOT NULL,
    dept_id      bigint        NOT NULL,
    staff_id     bigint,                     -- 医生规则时为医生
    base         numeric(14,2) NOT NULL,     -- 指标值
    rate         numeric(12,4) NOT NULL,
    amount       numeric(12,2) NOT NULL,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_ops_perf_line_period ON ops_perf_line (org_id, period);

-- 调整：SCORE 科室考核得分（%，每科室每月一条，默认 100）/ AMOUNT 奖惩金额（科室或个人，正奖负罚）
CREATE TABLE ops_perf_adjust (
    id           bigint        PRIMARY KEY,
    org_id       bigint        NOT NULL,
    period       varchar(7)    NOT NULL,
    kind         varchar(8)    NOT NULL,
    dept_id      bigint        NOT NULL,
    staff_id     bigint,
    value        numeric(12,2) NOT NULL,
    reason       varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_ops_perf_adjust_period ON ops_perf_adjust (org_id, period);

-- 默认规则（可在界面修改或停用）
INSERT INTO ops_perf_rule (id, org_id, code, name, name_en, indicator, target, dept_class, rate, sort_no) VALUES
 (9610, 1, 'R01', '门急诊工作量',     'Outpatient workload',        'OP_VISITS',       'DEPT',   'CLINICAL', 5.0000,  1),
 (9611, 1, 'R02', '出院工作量',       'Discharge workload',         'DISCHARGES',      'DEPT',   'CLINICAL', 60.0000, 2),
 (9612, 1, 'R03', '床日工作量',       'Bed-day workload',           'BED_DAYS',        'DEPT',   'CLINICAL', 8.0000,  3),
 (9613, 1, 'R04', '医疗服务收入',     'Medical service revenue',    'SERVICE_REVENUE', 'DEPT',   'CLINICAL', 6.0000,  4),
 (9614, 1, 'R05', '医技工作量',       'Medical technology workload', 'MEDTECH_ITEMS',  'DEPT',   'MEDTECH',  3.0000,  5),
 (9615, 1, 'R06', '收支结余',         'Surplus',                    'SURPLUS',         'DEPT',   'CLINICAL', 5.0000,  6),
 (9616, 1, 'R11', '医生门诊工作量',   'Doctor outpatient workload', 'OP_VISITS',       'DOCTOR', 'CLINICAL', 2.0000, 11),
 (9617, 1, 'R12', '医生出院工作量',   'Doctor discharge workload',  'DISCHARGES',      'DOCTOR', 'CLINICAL', 20.0000, 12);
