-- INT-01/02/03 外部接口适配层与模拟服务：接口调用日志、模拟参数、医保/支付/发票模拟库、接口管理权限
-- sim_* 表模拟的是"对方系统"的数据库，接真实接口后不再使用（保留供演示与培训）

CREATE TABLE ext_call_log (
    id              bigint PRIMARY KEY,
    org_id          bigint        NOT NULL,
    system_code     varchar(16)   NOT NULL,   -- INSURANCE / PAYMENT / EINVOICE / LIS / PACS
    direction       varchar(4)    NOT NULL,   -- OUT 我方调用 / IN 对方回调
    interface_code  varchar(32)   NOT NULL,   -- 交易编号，如 2207、pay.native
    biz_type        varchar(32),
    biz_key         varchar(64),              -- 业务单号，便于按单据追查
    msg_id          varchar(64),
    success         smallint      NOT NULL,
    err_code        varchar(64),
    err_msg         varchar(500),
    duration_ms     int           NOT NULL,
    request_body    text,                     -- 已脱敏
    response_body   text,                     -- 已脱敏
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted         smallint      NOT NULL DEFAULT 0,
    version         int           NOT NULL DEFAULT 0
);
CREATE INDEX idx_ext_log_time ON ext_call_log (org_id, created_at);
CREATE INDEX idx_ext_log_sys ON ext_call_log (system_code, interface_code, created_at);
CREATE INDEX idx_ext_log_biz ON ext_call_log (biz_key);
COMMENT ON TABLE ext_call_log IS '外部接口调用日志（报文脱敏）';

CREATE TABLE sim_setting (
    id              bigint PRIMARY KEY,
    org_id          bigint        NOT NULL,
    system_code     varchar(16)   NOT NULL,
    setting_key     varchar(64)   NOT NULL,
    setting_value   varchar(200)  NOT NULL,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted         smallint      NOT NULL DEFAULT 0,
    version         int           NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_sim_setting ON sim_setting (system_code, setting_key);
COMMENT ON TABLE sim_setting IS '模拟服务参数（未设置的取代码默认值）';

-- ---------------------------------------------------------------- 医保模拟
CREATE TABLE sim_ins_person (
    id              bigint PRIMARY KEY,
    org_id          bigint        NOT NULL,
    psn_no          varchar(30)   NOT NULL,
    certno          varchar(50)   NOT NULL,   -- 虚构人员，非真实身份信息
    card_sn         varchar(50),
    ecard_no        varchar(64),
    psn_name        varchar(50)   NOT NULL,
    gend            varchar(6)    NOT NULL,
    brdy            date          NOT NULL,
    insutype        varchar(6)    NOT NULL,   -- 310 职工 / 390 居民
    psn_type        varchar(6)    NOT NULL,   -- 11 在职 / 21 退休 / 1501 居民 / 1502 学生
    insuplc_admdvs  varchar(6)    NOT NULL,
    emp_name        varchar(200),
    acct_balc       numeric(12,2) NOT NULL DEFAULT 0,
    insu_stas       varchar(3)    NOT NULL DEFAULT '1',   -- 1 正常 / 2 暂停
    acc_year        int,
    acc_dedc        numeric(12,2) NOT NULL DEFAULT 0,     -- 本年已累计起付线
    acc_pool        numeric(12,2) NOT NULL DEFAULT 0,     -- 本年已累计统筹支付
    remark          varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted         smallint      NOT NULL DEFAULT 0,
    version         int           NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_sim_ins_person ON sim_ins_person (psn_no);
CREATE INDEX idx_sim_ins_person_cert ON sim_ins_person (certno);

CREATE TABLE sim_ins_catalog (
    id              bigint PRIMARY KEY,
    org_id          bigint        NOT NULL,
    med_list_codg   varchar(50)   NOT NULL,
    name            varchar(200)  NOT NULL,
    list_type       varchar(6),               -- 101 西药 / 201 服务项目 / 301 耗材
    chrgitm_lv      varchar(3)    NOT NULL,   -- 01 甲 / 02 乙 / 03 丙
    selfpay_prop    numeric(6,4)  NOT NULL DEFAULT 0,
    pric_uplmt_amt  numeric(12,4),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted         smallint      NOT NULL DEFAULT 0,
    version         int           NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_sim_ins_catalog ON sim_ins_catalog (med_list_codg);

CREATE TABLE sim_ins_visit (
    id              bigint PRIMARY KEY,
    org_id          bigint        NOT NULL,
    mdtrt_id        varchar(30)   NOT NULL,
    psn_no          varchar(30)   NOT NULL,
    insutype        varchar(6)    NOT NULL,
    ipt_otp_no      varchar(30)   NOT NULL,
    begntime        timestamp     NOT NULL,
    stas            smallint      NOT NULL,   -- 1 有效 / 0 已撤销
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted         smallint      NOT NULL DEFAULT 0,
    version         int           NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_sim_ins_visit ON sim_ins_visit (mdtrt_id);
CREATE INDEX idx_sim_ins_visit_otp ON sim_ins_visit (ipt_otp_no);

CREATE TABLE sim_ins_fee (
    id               bigint PRIMARY KEY,
    org_id           bigint        NOT NULL,
    mdtrt_id         varchar(30)   NOT NULL,
    psn_no           varchar(30)   NOT NULL,
    chrg_bchno       varchar(30)   NOT NULL,
    feedetl_sn       varchar(30)   NOT NULL,
    med_list_codg    varchar(50),
    medins_list_codg varchar(50),
    cnt              numeric(12,4) NOT NULL,
    pric             numeric(12,4) NOT NULL,
    amt              numeric(12,2) NOT NULL,
    chrgitm_lv       varchar(3)    NOT NULL,
    selfpay_prop     numeric(6,4)  NOT NULL,
    pric_uplmt_amt   numeric(12,4),
    fulamt_ownpay    numeric(12,2) NOT NULL,
    overlmt          numeric(12,2) NOT NULL,
    preselfpay       numeric(12,2) NOT NULL,
    inscp            numeric(12,2) NOT NULL,
    setl_id          varchar(30),
    stas             smallint      NOT NULL,   -- 1 有效 / 0 已撤销
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted          smallint      NOT NULL DEFAULT 0,
    version          int           NOT NULL DEFAULT 0
);
CREATE INDEX idx_sim_ins_fee_md ON sim_ins_fee (mdtrt_id, chrg_bchno);
CREATE INDEX idx_sim_ins_fee_setl ON sim_ins_fee (setl_id);

CREATE TABLE sim_ins_setl (
    id                 bigint PRIMARY KEY,
    org_id             bigint        NOT NULL,
    setl_id            varchar(30)   NOT NULL,
    mdtrt_id           varchar(30)   NOT NULL,
    psn_no             varchar(30)   NOT NULL,
    insutype           varchar(6)    NOT NULL,
    chrg_bchno         varchar(30),
    medfee_sumamt      numeric(12,2) NOT NULL,
    fulamt_ownpay_amt  numeric(12,2) NOT NULL,
    overlmt_selfpay    numeric(12,2) NOT NULL,
    preselfpay_amt     numeric(12,2) NOT NULL,
    inscp_scp_amt      numeric(12,2) NOT NULL,
    act_pay_dedc       numeric(12,2) NOT NULL,
    hifp_pay           numeric(12,2) NOT NULL,
    pool_prop_selfpay  numeric(12,2) NOT NULL,
    fund_pay_sumamt    numeric(12,2) NOT NULL,
    psn_part_amt       numeric(12,2) NOT NULL,
    acct_pay           numeric(12,2) NOT NULL,
    psn_cash_pay       numeric(12,2) NOT NULL,
    balc               numeric(12,2) NOT NULL,
    setl_time          timestamp     NOT NULL,
    refd_setl_flag     varchar(3)    NOT NULL,   -- 0 正常 / 1 已撤销 / 2 撤销记录（负数）
    orig_setl_id       varchar(30),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted            smallint      NOT NULL DEFAULT 0,
    version            int           NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_sim_ins_setl ON sim_ins_setl (setl_id);
CREATE INDEX idx_sim_ins_setl_md ON sim_ins_setl (mdtrt_id);
CREATE INDEX idx_sim_ins_setl_time ON sim_ins_setl (setl_time);

-- ---------------------------------------------------------------- 支付模拟（金额：分）
CREATE TABLE sim_pay_order (
    id                bigint PRIMARY KEY,
    org_id            bigint        NOT NULL,
    mch_id            varchar(32)   NOT NULL,
    out_trade_no      varchar(32)   NOT NULL,
    trade_no          varchar(32)   NOT NULL,
    trade_type        varchar(16)   NOT NULL,   -- NATIVE / MICROPAY
    channel           varchar(16),              -- WECHAT / ALIPAY / UNIONPAY
    total_fee         bigint        NOT NULL,
    refund_fee_total  bigint        NOT NULL DEFAULT 0,
    body              varchar(128),
    state             varchar(16)   NOT NULL,   -- NOTPAY / USERPAYING / SUCCESS / PAYERROR / CLOSED / REFUND
    err_code          varchar(32),
    expire_at         timestamp,
    paid_at           timestamp,
    notify_status     varchar(16)   NOT NULL,   -- NONE / PENDING / SUCCESS / FAILED
    notify_count      int           NOT NULL DEFAULT 0,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted           smallint      NOT NULL DEFAULT 0,
    version           int           NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_sim_pay_order ON sim_pay_order (out_trade_no);
CREATE UNIQUE INDEX uk_sim_pay_trade ON sim_pay_order (trade_no);
CREATE INDEX idx_sim_pay_paid ON sim_pay_order (paid_at);

CREATE TABLE sim_pay_refund (
    id              bigint PRIMARY KEY,
    org_id          bigint        NOT NULL,
    out_trade_no    varchar(32)   NOT NULL,
    out_refund_no   varchar(64)   NOT NULL,
    refund_id       varchar(32)   NOT NULL,
    refund_fee      bigint        NOT NULL,
    reason          varchar(80),
    status          varchar(16)   NOT NULL,
    refunded_at     timestamp,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted         smallint      NOT NULL DEFAULT 0,
    version         int           NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_sim_pay_refund ON sim_pay_refund (out_refund_no);
CREATE INDEX idx_sim_pay_refund_time ON sim_pay_refund (refunded_at);

-- ---------------------------------------------------------------- 数电发票模拟
CREATE TABLE sim_einv (
    id               bigint PRIMARY KEY,
    org_id           bigint        NOT NULL,
    req_no           varchar(40)   NOT NULL,
    invoice_no       varchar(20)   NOT NULL,
    invoice_type     varchar(8)    NOT NULL,   -- BLUE / RED
    status           varchar(8)    NOT NULL,   -- ISSUED / RED
    orig_invoice_no  varchar(20),
    seller_tax_no    varchar(20)   NOT NULL,
    buyer_type       varchar(8)    NOT NULL,
    buyer_name       varchar(200)  NOT NULL,
    buyer_tax_no     varchar(20),
    total_amount     numeric(12,2) NOT NULL,
    tax_amount       numeric(12,2) NOT NULL,
    items_json       text          NOT NULL,
    remark           varchar(200),
    drawer           varchar(50),
    red_reason       varchar(200),
    issued_at        timestamp     NOT NULL,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted          smallint      NOT NULL DEFAULT 0,
    version          int           NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_sim_einv_req ON sim_einv (req_no);
CREATE UNIQUE INDEX uk_sim_einv_no ON sim_einv (invoice_no);

-- ---------------------------------------------------------------- 权限
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (3007,'system:integration','接口管理','Integrations','MENU','system','/system/integration',NULL,7,'SYS_ADMIN');

INSERT INTO sys_role_permission (role_id, perm_code) VALUES (1,'system:integration');
