-- 1F 第 1 步：运营管理 · 财务核算（OPS-01）
-- 只读报表：收入（门诊按结算时间、住院按记账时间）、收款（按支付方式）、日报 / 月报、日结核对。

INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (9600, 'ops',         '运营管理', 'Operations',        'MENU', NULL,  NULL,           'DataAnalysis', 40, 'BUSINESS'),
 (9601, 'ops:finance', '财务核算', 'Financial Accounting', 'MENU', 'ops', '/ops/finance', NULL,           1,  'BUSINESS');

-- 财务运营、院领导
INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (19, 'ops'), (19, 'ops:finance'),
 (20, 'ops'), (20, 'ops:finance');

-- 报表按时间查询所需索引
CREATE INDEX idx_bil_charge_time ON bil_charge (charge_time);
CREATE INDEX idx_bil_charge_refund ON bil_charge (refund_settlement_id);
CREATE INDEX idx_bil_settlement_settled ON bil_settlement (settled_at);
CREATE INDEX idx_bil_daily_close_end ON bil_daily_close (end_at);
