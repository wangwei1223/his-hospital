-- 1E 第 6 步：设备资产（MAT-07 基本版）
-- 一物一卡（手工建卡 / Excel 期初导入，不进库存）；领用、科室间调拨、退回设备科直接登记并留变动记录；
-- 科室报修 → 设备科接单 → 维修完成登记（费用只记录）；报废申请 → 财务审批（审批时补提当月折旧、转出净值）；
-- 平均年限法按月计提：当月新增次月开始提，当月报废当月照提，残值率按卡片；折旧按使用科室归集（未领用的计入设备管理部门），供 1F 成本核算。

CREATE TABLE eqp_category (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    code            varchar(16)   NOT NULL,
    name            varchar(50)   NOT NULL,
    name_en         varchar(100),
    life_years      integer       NOT NULL,               -- 默认折旧年限
    residual_rate   numeric(5,4)  NOT NULL DEFAULT 0.05,  -- 默认残值率
    sort_no         integer       NOT NULL DEFAULT 0,
    status          smallint      NOT NULL DEFAULT 1,
    remark          varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_eqp_category_code ON eqp_category (org_id, code);

CREATE TABLE eqp_asset (
    id               bigint        PRIMARY KEY,
    org_id           bigint        NOT NULL,
    asset_no         varchar(20)   NOT NULL,
    name             varchar(100)  NOT NULL,
    name_en          varchar(200),
    category_id      bigint        NOT NULL,
    model            varchar(100),                         -- 规格型号
    brand            varchar(100),                         -- 品牌 / 生产厂家
    serial_no        varchar(64),                          -- 出厂编号
    supplier_name    varchar(100),
    purchase_date    date,
    start_date       date          NOT NULL,               -- 启用（入账）日期
    invoice_no       varchar(50),
    warranty_until   date,
    original_value   numeric(12,2) NOT NULL,
    residual_rate    numeric(5,4)  NOT NULL,
    life_months      integer       NOT NULL,
    init_dep_amount  numeric(12,2) NOT NULL DEFAULT 0,     -- 期初已提折旧（导入）
    init_dep_months  integer       NOT NULL DEFAULT 0,
    init_dep_period  varchar(7),                           -- 期初折旧截至期间 YYYY-MM
    acc_dep          numeric(12,2) NOT NULL DEFAULT 0,     -- 累计折旧（含期初）
    dep_months       integer       NOT NULL DEFAULT 0,     -- 已提月数（含期初）
    last_dep_period  varchar(7),                           -- 最近已提期间
    status           varchar(10)   NOT NULL,               -- IDLE 在库 / IN_USE 在用 / SCRAPPED 已报废
    use_dept_id      bigint,
    keeper           varchar(50),
    location         varchar(100),
    repairing        smallint      NOT NULL DEFAULT 0,     -- 有未完成的维修单
    scrap_pending    smallint      NOT NULL DEFAULT 0,     -- 有待审批的报废申请
    scrap_date       date,
    scrap_net_value  numeric(12,2),
    remark           varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_eqp_asset_no ON eqp_asset (org_id, asset_no);
CREATE INDEX idx_eqp_asset_dept ON eqp_asset (use_dept_id, status);
CREATE INDEX idx_eqp_asset_category ON eqp_asset (category_id, status);

-- 变动记录：CREATE 建卡 / IMPORT 期初导入 / ASSIGN 领用 / TRANSFER 调拨 / RETURN 退回 / SCRAP 报废 / EDIT 修改卡片
CREATE TABLE eqp_move (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    asset_id        bigint        NOT NULL,
    move_type       varchar(10)   NOT NULL,
    from_dept_id    bigint,
    to_dept_id      bigint,
    from_keeper     varchar(50),
    to_keeper       varchar(50),
    move_date       date          NOT NULL,
    remark          varchar(200),
    operator_id     bigint,
    operator_name   varchar(50),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_eqp_move_asset ON eqp_move (asset_id, created_at);
CREATE INDEX idx_eqp_move_date ON eqp_move (move_date, move_type);

-- 维修单：REPORTED 待接单 / REPAIRING 维修中 / DONE 已完成 / CANCELLED 已撤销
CREATE TABLE eqp_repair (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    repair_no       varchar(20)   NOT NULL,
    asset_id        bigint        NOT NULL,
    dept_id         bigint,                                -- 报修科室（未领用设备为设备管理部门）
    status          varchar(10)   NOT NULL,
    urgent          smallint      NOT NULL DEFAULT 0,
    fault_desc      varchar(500)  NOT NULL,
    contact         varchar(50),
    reporter_id     bigint,
    reporter_name   varchar(50),
    reported_at     timestamp     NOT NULL,
    accepter_name   varchar(50),
    accepted_at     timestamp,
    repairer        varchar(50),                           -- 维修人 / 工程师
    repair_mode     varchar(10),                           -- SELF 自修 / VENDOR 厂家 / THIRD 第三方
    vendor_name     varchar(100),
    cost            numeric(12,2),
    result_desc     varchar(500),
    finished_at     timestamp,
    finisher_name   varchar(50),
    cancel_reason   varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_eqp_repair_no ON eqp_repair (org_id, repair_no);
CREATE INDEX idx_eqp_repair_asset ON eqp_repair (asset_id, reported_at);
CREATE INDEX idx_eqp_repair_status ON eqp_repair (status, dept_id, reported_at);

-- 报废申请：SUBMITTED 待审批 / APPROVED 已批准 / REJECTED 已驳回 / CANCELLED 已撤销
CREATE TABLE eqp_scrap (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    scrap_no        varchar(20)   NOT NULL,
    asset_id        bigint        NOT NULL,
    dept_id         bigint,                                -- 申请时的使用科室（未领用为设备管理部门）
    status          varchar(10)   NOT NULL,
    reason          varchar(500)  NOT NULL,
    disposal_mode   varchar(10)   NOT NULL,                -- SELL 出售 / DESTROY 销毁 / DONATE 捐赠 / OTHER 其他
    applicant_id    bigint,
    applicant_name  varchar(50),
    applied_at      timestamp     NOT NULL,
    original_value  numeric(12,2),                         -- 审批时快照
    acc_dep         numeric(12,2),
    net_value       numeric(12,2),
    reviewer_id     bigint,
    reviewer_name   varchar(50),
    reviewed_at     timestamp,
    review_remark   varchar(200),
    cancel_reason   varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_eqp_scrap_no ON eqp_scrap (org_id, scrap_no);
CREATE INDEX idx_eqp_scrap_asset ON eqp_scrap (asset_id, applied_at);
CREATE INDEX idx_eqp_scrap_status ON eqp_scrap (status, applied_at);

-- 折旧明细：每台每期一行；撤销本期时物理删除（派生数据）
CREATE TABLE eqp_dep (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    period          varchar(7)    NOT NULL,
    asset_id        bigint        NOT NULL,
    category_id     bigint        NOT NULL,
    dept_id         bigint,                                -- 归集科室
    amount          numeric(12,2) NOT NULL,
    acc_after       numeric(12,2) NOT NULL,
    net_after       numeric(12,2) NOT NULL,
    month_no        integer       NOT NULL,                -- 第几个月（含期初）
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_eqp_dep_asset_period ON eqp_dep (asset_id, period);
CREATE INDEX idx_eqp_dep_period ON eqp_dep (period, dept_id);

-- 计提 / 撤销操作日志
CREATE TABLE eqp_dep_log (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    period          varchar(7)    NOT NULL,
    action          varchar(10)   NOT NULL,                -- RUN / UNDO
    asset_count     integer       NOT NULL,
    amount          numeric(12,2) NOT NULL,
    operator_name   varchar(50),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_eqp_dep_log_period ON eqp_dep_log (period, created_at);

INSERT INTO sys_seq (seq_name, prefix, cur_value, width, remark) VALUES
 ('EQP_ASSET_NO',  'ZC', 0, 10, '设备资产编号'),
 ('EQP_REPAIR_NO', 'WX', 0, 10, '设备维修单号'),
 ('EQP_SCRAP_NO',  'BF', 0, 10, '设备报废单号');

INSERT INTO sys_param (param_key, param_value, value_type, category, name, name_en) VALUES
 ('eqp.manageDept', 'K0411', 'STRING', 'STORE', '设备管理部门（部门编码；未领用设备的折旧计入该部门）',
  'Equipment management dept (dept code; depreciation of unassigned equipment is charged here)');

-- 资产类别（折旧年限参照医院固定资产折旧年限常用口径，可在台账中调整）
INSERT INTO eqp_category (id, org_id, code, name, name_en, life_years, residual_rate, sort_no) VALUES
 (1, 1, 'EQ01', '影像设备',     'Imaging Equipment',               6, 0.05, 1),
 (2, 1, 'EQ02', '检验设备',     'Laboratory Equipment',            5, 0.05, 2),
 (3, 1, 'EQ03', '手术急救设备', 'Surgical & Emergency Equipment',  5, 0.05, 3),
 (4, 1, 'EQ04', '监护治疗设备', 'Monitoring & Therapy Equipment',  5, 0.05, 4),
 (5, 1, 'EQ05', '消毒灭菌设备', 'Sterilization Equipment',         6, 0.05, 5),
 (6, 1, 'EQ06', '其他医疗设备', 'Other Medical Equipment',         5, 0.05, 6),
 (7, 1, 'EQ07', '计算机设备',   'Computer Equipment',              6, 0.05, 7),
 (8, 1, 'EQ08', '办公设备',     'Office Equipment',                6, 0.05, 8),
 (9, 1, 'EQ09', '家具',         'Furniture',                      15, 0.05, 9),
 (10, 1, 'EQ10', '车辆',        'Vehicles',                        8, 0.05, 10);

-- ---------------------------------------------------------------- 权限
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (9500, 'asset',               '设备资产',     'Equipment',                  'MENU',   NULL,       NULL,                 'Monitor', 21, 'BUSINESS'),
 (9501, 'asset:card',          '设备台账',     'Equipment Register',         'MENU',   'asset',    '/asset/cards',       NULL, 1, 'BUSINESS'),
 (9502, 'asset:card:edit',     '建卡 / 领用调拨', 'Register & Move Equipment', 'BUTTON', 'asset',    NULL,                 NULL, 2, 'BUSINESS'),
 (9503, 'asset:repair',        '维修管理',     'Repairs',                    'MENU',   'asset',    '/asset/repairs',     NULL, 3, 'BUSINESS'),
 (9504, 'asset:repair:edit',   '维修登记',     'Record Repairs',             'BUTTON', 'asset',    NULL,                 NULL, 4, 'BUSINESS'),
 (9505, 'asset:scrap',         '报废管理',     'Disposals',                  'MENU',   'asset',    '/asset/scraps',      NULL, 5, 'BUSINESS'),
 (9506, 'asset:scrap:edit',    '报废申请',     'Apply for Disposal',         'BUTTON', 'asset',    NULL,                 NULL, 6, 'BUSINESS'),
 (9507, 'asset:scrap:review',  '报废审批',     'Approve Disposals',          'BUTTON', 'asset',    NULL,                 NULL, 7, 'BUSINESS'),
 (9508, 'asset:dep',           '折旧计提',     'Depreciation',               'MENU',   'asset',    '/asset/depreciation', NULL, 8, 'BUSINESS'),
 (9509, 'asset:dep:run',       '计提 / 撤销折旧', 'Run Depreciation',        'BUTTON', 'asset',    NULL,                 NULL, 9, 'BUSINESS'),
 (9403, 'material:asset',      '科室设备',     'Department Equipment',       'MENU',   'material', '/material/assets',   NULL, 3, 'BUSINESS'),
 (9404, 'material:asset:edit', '报修 / 申请报废', 'Report Repairs & Apply for Disposal', 'BUTTON', 'material', NULL, NULL, 4, 'BUSINESS');

INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (17,'asset'), (17,'asset:card'), (17,'asset:card:edit'), (17,'asset:repair'), (17,'asset:repair:edit'),
 (17,'asset:scrap'), (17,'asset:scrap:edit'), (17,'asset:dep'), (17,'asset:dep:run'),
 (19,'asset'), (19,'asset:card'), (19,'asset:repair'), (19,'asset:scrap'), (19,'asset:scrap:review'), (19,'asset:dep'), (19,'asset:dep:run'),
 (20,'asset'), (20,'asset:card'), (20,'asset:repair'), (20,'asset:scrap'), (20,'asset:dep'),
 (14,'material:asset'), (14,'material:asset:edit'),
 (15,'material:asset'), (15,'material:asset:edit');
