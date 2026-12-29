-- 1B 第 4 步：门诊收费（OPD-13）、诊间结算（OPD-12）、退费审批与部分退费、折扣授权、数电发票（OPD-14）、收费日结（OPD-15）

-- ---------------------------------------------------------------- 结算单：折扣
ALTER TABLE bil_settlement ADD COLUMN discount_rate      numeric(5,4);      -- 折扣率（0.9 = 九折）；空 = 无折扣
ALTER TABLE bil_settlement ADD COLUMN discount_auth_id   bigint;            -- 超出收费员权限时的授权人（用户 ID）
ALTER TABLE bil_settlement ADD COLUMN discount_auth_name varchar(50);
ALTER TABLE bil_settlement ADD COLUMN discount_reason    varchar(200);
ALTER TABLE bil_settlement ADD COLUMN refund_request_id  bigint;            -- 退费单：对应的退费申请
CREATE INDEX idx_bil_settlement_close ON bil_settlement (cashier_id, daily_close_id);
CREATE INDEX idx_bil_charge_source ON bil_charge (source_type, source_id);

-- ---------------------------------------------------------------- 数电发票
-- 每张收费结算单开一张蓝票；退费时全额红冲，部分退费再按剩余项目开新蓝票
CREATE TABLE bil_invoice (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    settlement_id   bigint        NOT NULL,
    patient_id      bigint        NOT NULL,
    invoice_type    varchar(4)    NOT NULL,      -- BLUE 蓝票 / RED 红票
    request_no      varchar(40)   NOT NULL,      -- 开票 / 红冲请求流水号（幂等键）
    orig_invoice_id bigint,                      -- 红票对应的蓝票
    invoice_no      varchar(30),
    -- PENDING 开票中（结果未知，定时查询）/ ISSUED 已开具 / FAILED 失败（可重试）/ RED 蓝票已红冲 / VOID 未开出即作废
    status          varchar(8)    NOT NULL,
    total_amount    numeric(12,2) NOT NULL,
    tax_amount      numeric(12,2),
    buyer_type      varchar(8)    NOT NULL DEFAULT 'PERSON',
    buyer_name      varchar(100)  NOT NULL,
    issued_at       timestamp,
    file_url        varchar(300),
    error_msg       varchar(300),
    retry_count     integer       NOT NULL DEFAULT 0,
    red_reason      varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_bil_invoice_req ON bil_invoice (request_no);
CREATE INDEX idx_bil_invoice_settlement ON bil_invoice (settlement_id);
CREATE INDEX idx_bil_invoice_status ON bil_invoice (status, created_at);

-- ---------------------------------------------------------------- 退费申请（收费员申请 → 财务审批 → 收费员退款）
CREATE TABLE bil_refund_request (
    id                   bigint        PRIMARY KEY,
    org_id               bigint        NOT NULL,
    request_no           varchar(20)   NOT NULL,
    settlement_id        bigint        NOT NULL,
    patient_id           bigint        NOT NULL,
    visit_id             bigint,
    amount               numeric(12,2) NOT NULL,      -- 申请退费的项目金额合计（折扣、医保分担在退款时计算）
    reason               varchar(200)  NOT NULL,
    -- PENDING 待审批 / APPROVED 已批准待退款 / REJECTED 已驳回 / DONE 已退款 / CANCELLED 已撤销
    status               varchar(10)   NOT NULL,
    applicant_id         bigint        NOT NULL,
    applicant_name       varchar(50)   NOT NULL,
    approver_id          bigint,
    approver_name        varchar(50),
    approved_at          timestamp,
    approve_comment      varchar(200),
    refund_settlement_id bigint,
    done_at              timestamp,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_bil_refund_req_no ON bil_refund_request (org_id, request_no);
CREATE INDEX idx_bil_refund_req_status ON bil_refund_request (status, created_at);
CREATE INDEX idx_bil_refund_req_settlement ON bil_refund_request (settlement_id);

CREATE TABLE bil_refund_request_item (
    id         bigint        PRIMARY KEY,
    org_id     bigint        NOT NULL,
    request_id bigint        NOT NULL,
    charge_id  bigint        NOT NULL,
    amount     numeric(12,2) NOT NULL,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_bil_refund_item_req ON bil_refund_request_item (request_id);
CREATE INDEX idx_bil_refund_item_charge ON bil_refund_request_item (charge_id);

-- ---------------------------------------------------------------- 收费日结
CREATE TABLE bil_daily_close (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    close_no        varchar(20)   NOT NULL,
    cashier_id      bigint        NOT NULL,
    cashier_name    varchar(50)   NOT NULL,
    start_at        timestamp,                    -- 本次日结包含的最早一笔
    end_at          timestamp     NOT NULL,       -- 日结时刻
    charge_count    integer       NOT NULL,
    refund_count    integer       NOT NULL,
    total_amount    numeric(12,2) NOT NULL,       -- 费用合计（收费 - 退费）
    discount_amount numeric(12,2) NOT NULL,
    fund_pay        numeric(12,2) NOT NULL,
    acct_pay        numeric(12,2) NOT NULL,
    cash_amount     numeric(12,2) NOT NULL,       -- 系统现金（收 - 退）
    mobile_amount   numeric(12,2) NOT NULL,
    cash_handed     numeric(12,2) NOT NULL,       -- 收费员实交现金
    cash_diff       numeric(12,2) NOT NULL,       -- 实交 - 系统现金
    invoice_count   integer       NOT NULL DEFAULT 0,
    red_count       integer       NOT NULL DEFAULT 0,
    detail          text,                          -- 按业务类型、收费类别汇总（JSON）
    status          varchar(10)   NOT NULL,        -- SUBMITTED 已交账 / CONFIRMED 财务已确认
    confirmed_by    bigint,
    confirmed_name  varchar(50),
    confirmed_at    timestamp,
    remark          varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_bil_daily_close_no ON bil_daily_close (org_id, close_no);
CREATE INDEX idx_bil_daily_close_cashier ON bil_daily_close (cashier_id, end_at);

-- ---------------------------------------------------------------- 编号与参数
INSERT INTO sys_seq (seq_name, prefix, cur_value, width, remark) VALUES
 ('REFUND_REQ_NO',  'TF', 0, 10, '退费申请号'),
 ('DAILY_CLOSE_NO', 'RJ', 0, 10, '日结单号'),
 ('INVOICE_REQ_NO', 'FP', 0, 14, '开票请求流水号');

INSERT INTO sys_param (param_key, param_value, value_type, category, name, name_en) VALUES
 ('bil.discountMinRate',     '0.90', 'STRING', 'SYSTEM', '收费员可直接给的最低折扣率（如 0.90 = 九折）', 'Lowest discount rate a cashier may give without authorization'),
 ('bil.discountAuthMinRate', '0.50', 'STRING', 'SYSTEM', '主管授权的最低折扣率', 'Lowest discount rate a supervisor may authorize'),
 ('bil.invoiceAuto',         'true', 'BOOL',   'SYSTEM', '收费成功后自动开具数电发票', 'Issue e-invoices automatically after payment');

-- ---------------------------------------------------------------- 打印
INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (2711,'PRINT_BIZ_TYPE','DAILY_CLOSE','收费日结单','Cashier Daily Closing Report',11);

-- 门诊费用清单：末行改为数电发票号码（仅当模板未被修改过）
UPDATE print_template SET content = REPLACE(content, '电子票据请扫码或在公众号查询', '数电发票：{{settle.invoiceNo}}')
 WHERE id = 5 AND revision = 1;

INSERT INTO print_template (id, org_id, code, name, name_en, biz_type, paper_width, paper_height, content, is_default, revision) VALUES
 (12,1,'DAILY_CLOSE_DEFAULT','收费日结单','Cashier Daily Closing Report','DAILY_CLOSE',148,210,
 '{"elements":[{"id":"e1","type":"text","x":8,"y":6,"w":132,"h":7,"text":"{{org.name}}","fontSize":13,"bold":true,"align":"center"},{"id":"e2","type":"text","x":8,"y":14,"w":132,"h":6,"text":"收费日结单","fontSize":12,"bold":true,"align":"center"},{"id":"e3","type":"text","x":8,"y":24,"w":66,"h":5,"text":"日结单号：{{close.closeNo}}","fontSize":9,"bold":false,"align":"left"},{"id":"e4","type":"text","x":74,"y":24,"w":66,"h":5,"text":"收费员：{{close.cashierName}}","fontSize":9,"bold":false,"align":"left"},{"id":"e5","type":"text","x":8,"y":30,"w":132,"h":5,"text":"时段：{{close.startAt|datetime}} 至 {{close.endAt|datetime}}","fontSize":9,"bold":false,"align":"left"},{"id":"e6","type":"line","x":8,"y":37,"w":132,"h":0.3},{"id":"e7","type":"table","x":8,"y":39,"w":132,"h":60,"field":"close.items","fontSize":9,"header":true,"headerHeight":6,"rowHeight":6,"columns":[{"title":"项目","width":72,"text":"{{name}}","align":"left"},{"title":"笔数","width":20,"text":"{{count}}","align":"right"},{"title":"金额","width":40,"text":"{{amount|money}}","align":"right"}]},{"id":"e8","type":"line","x":8,"y":101,"w":132,"h":0.3},{"id":"e9","type":"text","x":8,"y":104,"w":66,"h":5,"text":"收费 {{close.chargeCount}} 笔  退费 {{close.refundCount}} 笔","fontSize":9,"bold":false,"align":"left"},{"id":"e10","type":"text","x":74,"y":104,"w":66,"h":5,"text":"费用合计：{{close.totalAmount|money}}","fontSize":9,"bold":false,"align":"left"},{"id":"e11","type":"text","x":8,"y":111,"w":66,"h":5,"text":"优惠：{{close.discountAmount|money}}","fontSize":9,"bold":false,"align":"left"},{"id":"e12","type":"text","x":74,"y":111,"w":66,"h":5,"text":"医保统筹：{{close.fundPay|money}}","fontSize":9,"bold":false,"align":"left"},{"id":"e13","type":"text","x":8,"y":118,"w":66,"h":5,"text":"个人账户：{{close.acctPay|money}}","fontSize":9,"bold":false,"align":"left"},{"id":"e14","type":"text","x":74,"y":118,"w":66,"h":5,"text":"移动支付：{{close.mobileAmount|money}}","fontSize":9,"bold":false,"align":"left"},{"id":"e15","type":"text","x":8,"y":125,"w":66,"h":5,"text":"现金（系统）：{{close.cashAmount|money}}","fontSize":9,"bold":true,"align":"left"},{"id":"e16","type":"text","x":74,"y":125,"w":66,"h":5,"text":"现金（实交）：{{close.cashHanded|money}}","fontSize":9,"bold":true,"align":"left"},{"id":"e17","type":"text","x":8,"y":132,"w":66,"h":5,"text":"现金差额：{{close.cashDiff|money}}","fontSize":9,"bold":false,"align":"left"},{"id":"e18","type":"text","x":74,"y":132,"w":66,"h":5,"text":"发票 {{close.invoiceCount}} 张  红冲 {{close.redCount}} 张","fontSize":9,"bold":false,"align":"left"},{"id":"e19","type":"text","x":8,"y":139,"w":132,"h":5,"text":"备注：{{close.remark}}","fontSize":9,"bold":false,"align":"left"},{"id":"e20","type":"text","x":8,"y":160,"w":66,"h":5,"text":"收费员签字：","fontSize":9,"bold":false,"align":"left"},{"id":"e21","type":"text","x":74,"y":160,"w":66,"h":5,"text":"财务签字：","fontSize":9,"bold":false,"align":"left"},{"id":"e22","type":"text","x":8,"y":200,"w":132,"h":4,"text":"打印时间：{{now|datetime}}","fontSize":7,"bold":false,"align":"right"}]}',
 1, 1);

-- ---------------------------------------------------------------- 权限
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (8010,'opd:charge',             '门诊收费',       'Outpatient Charging',        'MENU',  'opd',     '/opd/charge',            NULL, 6,'BUSINESS'),
 (8011,'opd:clinic:settle',      '诊间结算',       'Point-of-care Payment',      'BUTTON','opd',     NULL,                     NULL, 8,'BUSINESS'),
 (8100,'billing',                '收费管理',       'Billing',                    'MENU',  NULL,      NULL,                     'Wallet', 16,'BUSINESS'),
 (8101,'billing:settlement',     '收费记录',       'Payment Records',            'MENU',  'billing', '/billing/settlements',   NULL, 1,'BUSINESS'),
 (8102,'billing:settlement:all', '查看全部收费记录', 'View All Payment Records',  'BUTTON','billing', NULL,                     NULL, 2,'BUSINESS'),
 (8103,'billing:refund',         '退费申请',       'Refund Requests',            'MENU',  'billing', '/billing/refunds',       NULL, 3,'BUSINESS'),
 (8104,'billing:refund:apply',   '申请与办理退费', 'Request and Process Refunds','BUTTON','billing', NULL,                     NULL, 4,'BUSINESS'),
 (8105,'billing:refund:approve', '审批退费',       'Approve Refunds',            'BUTTON','billing', NULL,                     NULL, 5,'BUSINESS'),
 (8106,'billing:discount',       '收费折扣',       'Give Discounts',             'BUTTON','billing', NULL,                     NULL, 6,'BUSINESS'),
 (8107,'billing:discount:auth',  '授权超限折扣',   'Authorize Larger Discounts', 'BUTTON','billing', NULL,                     NULL, 7,'BUSINESS'),
 (8108,'billing:close',          '收费日结',       'Daily Closing',              'MENU',  'billing', '/billing/daily-close',   NULL, 8,'BUSINESS'),
 (8109,'billing:close:confirm',  '确认日结',       'Confirm Daily Closing',      'BUTTON','billing', NULL,                     NULL, 9,'BUSINESS');

INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 -- 挂号收费员：门诊收费、收费记录（本人）、申请与办理退费、折扣、日结
 (11,'opd:charge'),(11,'billing'),(11,'billing:settlement'),(11,'billing:refund'),(11,'billing:refund:apply'),
 (11,'billing:discount'),(11,'billing:close'),
 -- 门诊医生：诊间结算；收的钱也要日结
 (12,'opd:clinic:settle'),(12,'billing'),(12,'billing:close'),
 -- 财务：全部收费记录、审批退费、授权折扣、确认日结
 (19,'billing'),(19,'billing:settlement'),(19,'billing:settlement:all'),(19,'billing:refund'),(19,'billing:refund:approve'),
 (19,'billing:discount:auth'),(19,'billing:close'),(19,'billing:close:confirm'),
 -- 院领导：查看收费记录与日结
 (20,'billing'),(20,'billing:settlement'),(20,'billing:settlement:all'),(20,'billing:close');
