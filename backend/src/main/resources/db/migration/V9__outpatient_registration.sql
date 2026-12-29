-- 1B-1：门诊排班、分时段号源、预约、挂号与退号（OPD-01/02/03）；收费核心：费用、结算、支付（OPD-12/13 的基础）
-- 仅使用 PostgreSQL 与人大金仓共同支持的语法

-- ---------------------------------------------------------------- 排班

-- 周排班模板：按模板批量生成出诊排班
CREATE TABLE opd_schedule_template (
    id               bigint       PRIMARY KEY,
    org_id           bigint       NOT NULL,
    dept_id          bigint       NOT NULL,
    doctor_id        bigint,                       -- 为空表示科室普通号（不指定医生）
    weekday          smallint     NOT NULL,        -- 1 周一 … 7 周日
    period           varchar(8)   NOT NULL,        -- AM 上午 / PM 下午 / EVE 晚间
    start_time       time         NOT NULL,
    end_time         time         NOT NULL,
    slot_minutes     integer      NOT NULL,        -- 每个时段的分钟数
    slot_capacity    integer      NOT NULL,        -- 每个时段的号数
    clinic_type      varchar(16)  NOT NULL,        -- 号别：GENERAL 普通 / ASSOCIATE 副主任 / CHIEF 主任 / EXPERT 知名专家 / EMERGENCY 急诊
    charge_item_code varchar(32)  NOT NULL,        -- 挂号收取的诊查费（收费项目院内码）
    status           smallint     NOT NULL DEFAULT 1,
    remark           varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_opd_template ON opd_schedule_template (org_id, dept_id, COALESCE(doctor_id, 0), weekday, period) WHERE deleted = 0;

-- 出诊排班：某天某时段某医生（或科室普通号）出诊
CREATE TABLE opd_schedule (
    id               bigint       PRIMARY KEY,
    org_id           bigint       NOT NULL,
    dept_id          bigint       NOT NULL,
    doctor_id        bigint,
    work_date        date         NOT NULL,
    period           varchar(8)   NOT NULL,
    start_time       time         NOT NULL,
    end_time         time         NOT NULL,
    slot_minutes     integer      NOT NULL,
    slot_capacity    integer      NOT NULL,
    clinic_type      varchar(16)  NOT NULL,
    charge_item_code varchar(32)  NOT NULL,
    status           varchar(10)  NOT NULL DEFAULT 'OPEN',   -- OPEN 出诊 / STOPPED 停诊
    stop_reason      varchar(200),
    template_id      bigint,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_opd_schedule ON opd_schedule (org_id, dept_id, COALESCE(doctor_id, 0), work_date, period) WHERE deleted = 0;
CREATE INDEX idx_opd_schedule_date ON opd_schedule (org_id, work_date);

-- 号源：排班按时段切分，used 含预约和挂号占用；占号用条件更新（used < capacity）保证不超号
CREATE TABLE opd_slot (
    id           bigint   PRIMARY KEY,
    org_id       bigint   NOT NULL,
    schedule_id  bigint   NOT NULL,
    seq_no       integer  NOT NULL,
    start_time   time     NOT NULL,
    end_time     time     NOT NULL,
    capacity     integer  NOT NULL,
    used         integer  NOT NULL DEFAULT 0,
    no_start     integer  NOT NULL,                -- 本时段第一个就诊序号（序号按时段先后排列）
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_opd_slot ON opd_slot (schedule_id, seq_no) WHERE deleted = 0;

-- ---------------------------------------------------------------- 就诊（预约 / 挂号）

CREATE TABLE opd_visit (
    id               bigint       PRIMARY KEY,
    org_id           bigint       NOT NULL,
    visit_no         varchar(20)  NOT NULL,
    patient_id       bigint       NOT NULL,
    dept_id          bigint       NOT NULL,
    doctor_id        bigint,
    schedule_id      bigint       NOT NULL,
    slot_id          bigint       NOT NULL,
    visit_date       date         NOT NULL,
    slot_start       time         NOT NULL,
    slot_end         time         NOT NULL,
    queue_no         integer,                      -- 就诊序号（号序），挂号成功时分配
    clinic_type      varchar(16)  NOT NULL,
    charge_item_code varchar(32)  NOT NULL,
    -- BOOKED 已预约 / PAYING 缴费中 / REGISTERED 已挂号 / CANCELLED 已退号或已取消 / NO_SHOW 爽约
    -- （候诊、就诊中、完成等状态在分诊叫号和医生站阶段加入）
    status           varchar(16)  NOT NULL,
    source           varchar(10)  NOT NULL,        -- 预约来源 WINDOW 窗口 / PHONE 电话；直接挂号为 WINDOW
    booked           smallint     NOT NULL DEFAULT 0,  -- 是否由预约转来
    booked_at        timestamp,
    booked_by        bigint,
    registered_at    timestamp,
    registered_by    bigint,
    cancelled_at     timestamp,
    cancelled_by     bigint,
    cancel_reason    varchar(200),
    settle_type      varchar(10),                  -- SELF 自费 / INSURANCE 医保
    settlement_id    bigint,                       -- 挂号收费结算单
    ins_psn_no       varchar(30),
    ins_insutype     varchar(6),
    ins_mdtrt_id     varchar(40),                  -- 医保就诊 ID（2201 返回）
    ins_cert_type    varchar(4),
    ins_cert_no_enc  varchar(256),                 -- 就诊凭证号（SM4 密文）
    remark           varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_opd_visit_no ON opd_visit (org_id, visit_no);
CREATE INDEX idx_opd_visit_date ON opd_visit (org_id, visit_date, dept_id);
CREATE INDEX idx_opd_visit_patient ON opd_visit (patient_id);
CREATE INDEX idx_opd_visit_schedule ON opd_visit (schedule_id);
-- 同一排班内就诊序号不重复（退号的序号可再分配）
CREATE UNIQUE INDEX uk_opd_visit_queue ON opd_visit (schedule_id, queue_no) WHERE queue_no IS NOT NULL AND status <> 'CANCELLED' AND deleted = 0;

-- ---------------------------------------------------------------- 收费核心

-- 费用明细：挂号、处方、检查检验、处置等产生的收费行
CREATE TABLE bil_charge (
    id                   bigint        PRIMARY KEY,
    org_id               bigint        NOT NULL,
    patient_id           bigint        NOT NULL,
    visit_id             bigint,
    settlement_id        bigint,                    -- 所属结算单（未结算为空）
    refund_settlement_id bigint,                    -- 退费结算单
    source_type          varchar(16)   NOT NULL,    -- REGISTER 挂号 / 后续：PRESCRIPTION、EXAM、TREATMENT
    source_id            bigint,
    item_type            varchar(10)   NOT NULL,    -- CHARGE / DRUG / MATERIAL
    item_code            varchar(32)   NOT NULL,
    item_name            varchar(200)  NOT NULL,
    spec                 varchar(100),
    unit                 varchar(20),
    qty                  numeric(12,4) NOT NULL,
    unit_price           numeric(12,4) NOT NULL,
    amount               numeric(12,2) NOT NULL,
    fee_category         varchar(20),
    price_id             bigint,                    -- 计价所用价格记录
    order_dept_id        bigint,
    exec_dept_id         bigint,
    doctor_id            bigint,
    charge_time          timestamp     NOT NULL,
    status               varchar(10)   NOT NULL,    -- UNPAID 未缴 / PAID 已缴 / REFUNDED 已退 / CANCELLED 已作废
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_bil_charge_patient ON bil_charge (patient_id, status);
CREATE INDEX idx_bil_charge_visit ON bil_charge (visit_id);
CREATE INDEX idx_bil_charge_settlement ON bil_charge (settlement_id);

-- 结算单：收费为正数；退费另生成一张 REFUND 结算单（金额为负），便于日结按收费员汇总
CREATE TABLE bil_settlement (
    id                 bigint        PRIMARY KEY,
    org_id             bigint        NOT NULL,
    settle_no          varchar(20)   NOT NULL,
    kind               varchar(8)    NOT NULL,      -- CHARGE 收费 / REFUND 退费
    orig_settlement_id bigint,                      -- 退费单对应的原结算单
    patient_id         bigint        NOT NULL,
    visit_id           bigint,
    biz_type           varchar(16)   NOT NULL,      -- REGISTER 挂号 / 后续：OUTPATIENT 门诊收费
    settle_type        varchar(10)   NOT NULL,      -- SELF / INSURANCE
    -- PENDING 待缴费 / SETTLING 医保结算中 / SETTLED 已结算 / CANCELLED 已取消 / REFUNDING 退费中 / REFUNDED 已全额退费
    -- 退费单：PENDING 退款未完成（移动支付退款失败可重试）/ SETTLED 已退完
    status             varchar(12)   NOT NULL,
    total_amount       numeric(12,2) NOT NULL,      -- 费用总额
    fund_pay           numeric(12,2) NOT NULL DEFAULT 0,  -- 医保基金支付
    acct_pay           numeric(12,2) NOT NULL DEFAULT 0,  -- 医保个人账户支付
    self_pay           numeric(12,2) NOT NULL,      -- 患者现金部分（现金或移动支付）
    discount_amount    numeric(12,2) NOT NULL DEFAULT 0,
    cashier_id         bigint,
    cashier_name       varchar(50),
    settled_at         timestamp,
    ins_psn_no         varchar(30),
    ins_insutype       varchar(6),
    ins_mdtrt_id       varchar(40),
    ins_cert_type      varchar(4),
    ins_cert_no_enc    varchar(256),
    ins_chrg_bchno     varchar(40),                 -- 医保收费批次号（2204）
    ins_setl_id        varchar(40),                 -- 医保结算 ID（2207）
    daily_close_id     bigint,                      -- 日结单（后续）
    remark             varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_bil_settle_no ON bil_settlement (org_id, settle_no);
CREATE INDEX idx_bil_settlement_patient ON bil_settlement (patient_id);
CREATE INDEX idx_bil_settlement_cashier ON bil_settlement (cashier_id, settled_at);

-- 支付明细：一张结算单可由多种方式组成（医保基金、个人账户、现金、移动支付）；退费为负数
CREATE TABLE bil_payment (
    id             bigint        PRIMARY KEY,
    org_id         bigint        NOT NULL,
    settlement_id  bigint        NOT NULL,
    method         varchar(16)   NOT NULL,          -- CASH / MOBILE / INS_FUND / INS_ACCT
    amount         numeric(12,2) NOT NULL,
    received       numeric(12,2),                   -- 现金实收
    change_amount  numeric(12,2),                   -- 现金找零
    pay_mode       varchar(10),                     -- 移动支付：NATIVE 扫码 / MICROPAY 付款码
    out_trade_no   varchar(40),
    trade_no       varchar(64),
    channel        varchar(16),
    code_url       varchar(500),
    expire_at      timestamp,
    out_refund_no  varchar(40),
    status         varchar(10)   NOT NULL,          -- PENDING / SUCCESS / FAILED / CLOSED
    paid_at        timestamp,
    error_msg      varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_bil_payment_settlement ON bil_payment (settlement_id);
CREATE UNIQUE INDEX uk_bil_payment_trade ON bil_payment (out_trade_no) WHERE out_trade_no IS NOT NULL;
CREATE INDEX idx_bil_payment_pending ON bil_payment (status, created_at);

-- ---------------------------------------------------------------- 编号

INSERT INTO sys_seq (seq_name, prefix, cur_value, width, remark) VALUES
 ('VISIT_NO',  'MZ', 0, 10, '门诊就诊号'),
 ('SETTLE_NO', 'JS', 0, 10, '结算单号');

-- ---------------------------------------------------------------- 参数

INSERT INTO sys_param (param_key, param_value, value_type, category, name, name_en) VALUES
 ('opd.bookDays',          '7',  'INT', 'SYSTEM', '可预约天数（含当天）', 'Days open for appointment (incl. today)'),
 ('opd.noShowMinutes',     '30', 'INT', 'SYSTEM', '预约时段结束后多少分钟未取号记为爽约', 'Minutes after slot end before a booking becomes no-show'),
 ('bil.payExpireMinutes',  '5',  'INT', 'SYSTEM', '待缴费单有效期（分钟），超时未付自动取消', 'Minutes before an unpaid bill is cancelled automatically'),
 ('opd.cancelSameDayOnly', 'true', 'BOOL', 'SYSTEM', '只允许当天退号', 'Allow cancelling a registration on the visit day only'),
 -- 号别默认收取的诊查费（收费项目院内码），排班时可改
 ('opd.consultItem.GENERAL',   '90000001', 'STRING', 'SYSTEM', '普通号诊查费项目', 'Consultation fee item: general'),
 ('opd.consultItem.ASSOCIATE', '90000002', 'STRING', 'SYSTEM', '副主任号诊查费项目', 'Consultation fee item: associate chief'),
 ('opd.consultItem.CHIEF',     '90000003', 'STRING', 'SYSTEM', '主任号诊查费项目', 'Consultation fee item: chief'),
 ('opd.consultItem.EXPERT',    '90000004', 'STRING', 'SYSTEM', '知名专家号诊查费项目', 'Consultation fee item: renowned expert'),
 ('opd.consultItem.EMERGENCY', '90000005', 'STRING', 'SYSTEM', '急诊号诊查费项目', 'Consultation fee item: emergency');

-- ---------------------------------------------------------------- 角色与权限

INSERT INTO sys_role (id, org_id, code, name, name_en, role_kind, builtin, remark) VALUES
 (22, 1, 'OPD_OFFICE', '门诊办公室', 'Outpatient Office', 'BUSINESS', 1, '维护医生排班、停诊；电话预约');

INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (8000,'opd',               '门诊管理',   'Outpatient',            'MENU',  NULL,  NULL,             'FirstAidKit', 15,'BUSINESS'),
 (8001,'opd:register',      '挂号',       'Registration',          'MENU',  'opd', '/opd/register',  NULL, 1,'BUSINESS'),
 (8002,'opd:appoint',       '预约登记',   'Appointments',          'MENU',  'opd', '/opd/appoint',   NULL, 2,'BUSINESS'),
 (8003,'opd:visit',         '挂号查询',   'Registration Records',  'MENU',  'opd', '/opd/visits',    NULL, 3,'BUSINESS'),
 (8004,'opd:schedule',      '出诊排班',   'Doctor Schedules',      'MENU',  'opd', '/opd/schedules', NULL, 4,'BUSINESS'),
 (8005,'opd:schedule:edit', '维护排班',   'Maintain Schedules',    'BUTTON','opd', NULL,             NULL, 5,'BUSINESS');

INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 -- 挂号收费员：挂号、退号、预约、查询，查看排班
 (11,'opd'),(11,'opd:register'),(11,'opd:appoint'),(11,'opd:visit'),(11,'opd:schedule'),
 -- 门诊办公室：维护排班、电话预约、查询
 (22,'opd'),(22,'opd:schedule'),(22,'opd:schedule:edit'),(22,'opd:appoint'),(22,'opd:visit'),(22,'patient'),(22,'patient:list'),(22,'patient:edit'),
 -- 分诊护士：电话预约、查询、查看排班
 (14,'opd'),(14,'opd:appoint'),(14,'opd:visit'),(14,'opd:schedule'),
 -- 院领导：查看排班与挂号
 (20,'opd'),(20,'opd:schedule'),(20,'opd:visit');

-- 挂号单：提示就诊时段
UPDATE print_template SET content = replace(content, '请按序号候诊；当日有效。', '请于 {{visit.slotTime}} 到分诊台签到候诊')
 WHERE id = 3 AND content LIKE '%请按序号候诊；当日有效。%';
