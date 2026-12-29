-- 1C 第 4 步：住院按日自动计费（床位费、护理费、住院诊查费）、病区记账（补记 / 冲账）、一日清单

-- 每日自动计费记录：每位患者每天每类一条，保证不重复计、漏计可补。
-- 算入不算出：入科当天计，出院当天不计（当天入出院的计 1 天）；按每天 0 点的床位和护理等级计整天，
-- 入科当天按入科床位和当天第一个护理等级。费用明细在收费模块（来源 DAY，来源单据 = 本表 id）。
CREATE TABLE ipd_day_charge (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    admission_id    bigint        NOT NULL,
    patient_id      bigint        NOT NULL,
    ward_id         bigint        NOT NULL,
    bill_date       date          NOT NULL,
    kind            varchar(10)   NOT NULL,      -- BED 床位费 / NURSING 护理费 / CONSULT 诊查费
    item_type       varchar(10)   NOT NULL,      -- CHARGE 收费项目（床位）/ ITEM 诊疗项目（护理等级、诊查，按项目对应的收费项目计）
    item_code       varchar(32)   NOT NULL,
    bed_id          bigint,
    amount          numeric(12,2) NOT NULL,
    status          varchar(10)   NOT NULL,      -- CHARGED 已计 / REVERSED 已冲销（出院当天等不应计的）
    reverse_reason  varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_ipd_day_charge ON ipd_day_charge (admission_id, bill_date, kind, item_code);
CREATE INDEX idx_ipd_day_charge_date ON ipd_day_charge (bill_date);

-- 费用明细：冲账行关联被冲的原明细；病区记账的备注 / 冲账原因；记账人（病区补记、冲账）
ALTER TABLE bil_charge ADD COLUMN orig_charge_id bigint;
ALTER TABLE bil_charge ADD COLUMN remark varchar(200);
ALTER TABLE bil_charge ADD COLUMN operator_name varchar(50);
CREATE INDEX idx_bil_charge_orig ON bil_charge (orig_charge_id);
CREATE INDEX idx_bil_charge_visit_time ON bil_charge (visit_id, charge_time);

INSERT INTO sys_param (param_key, param_value, value_type, category, name, name_en) VALUES
 ('ipd.dailyBillingDays', '62', 'INT', 'SYSTEM', '自动计费最多往前补计的天数（防止异常数据一次补计过多）', 'Maximum number of past days the daily billing job catches up');

-- ---------------------------------------------------------------- 一日清单模板
INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (2720,'PRINT_BIZ_TYPE','DAILY_LIST','住院一日清单','Inpatient Daily Bill',20);

INSERT INTO print_template (id, org_id, code, name, name_en, biz_type, paper_width, paper_height, content, is_default, revision) VALUES
 (24,1,'DAILY_LIST_DEFAULT','住院一日清单（A4）','Inpatient Daily Bill (A4)','DAILY_LIST',210,297,
 '{"elements":[{"id":"e1","type":"text","x":10,"y":8,"w":190,"h":8,"text":"{{org.name}}","fontSize":14,"bold":true,"align":"center"},{"id":"e2","type":"text","x":10,"y":16,"w":190,"h":7,"text":"住院费用一日清单","fontSize":13,"bold":true,"align":"center"},{"id":"e3","type":"text","x":10,"y":25,"w":190,"h":5,"text":"姓名：{{patient.name}}   性别：{{patient.genderName}}   年龄：{{patient.ageText}}   住院号：{{inpatient.admissionNo}}   科室：{{inpatient.deptName}}   病区：{{inpatient.wardName}}   床号：{{inpatient.bedNo}}","fontSize":8.5,"bold":false,"align":"left"},{"id":"e4","type":"text","x":10,"y":30.5,"w":190,"h":5,"text":"清单日期：{{list.date}}   入院日期：{{inpatient.admitTime|date}}   住院天数：{{list.days}}   费别：{{list.settleTypeName}}","fontSize":8.5,"bold":false,"align":"left"},{"id":"e5","type":"table","x":10,"y":37,"w":190,"h":222,"field":"list.rows","fontSize":8,"header":true,"headerHeight":6,"rowHeight":6,"columns":[{"title":"费用类别","width":20,"text":"{{feeCategory}}","align":"left"},{"title":"项目名称","width":64,"text":"{{name}}","align":"left"},{"title":"规格","width":26,"text":"{{spec}}","align":"left"},{"title":"单位","width":12,"text":"{{unit}}","align":"center"},{"title":"数量","width":14,"text":"{{qty}}","align":"right"},{"title":"单价","width":18,"text":"{{price}}","align":"right"},{"title":"金额","width":20,"text":"{{amount}}","align":"right"},{"title":"备注","width":16,"text":"{{remark}}","align":"left"}]},{"id":"e6","type":"text","x":10,"y":261,"w":190,"h":5,"text":"分类：{{list.categoryText}}","fontSize":8,"bold":false,"align":"left"},{"id":"e7","type":"text","x":10,"y":267,"w":190,"h":5.5,"text":"当日费用：{{list.dayTotal|money}} 元    累计费用：{{list.total|money}} 元    预交金：{{list.deposit|money}} 元    余额：{{list.balance|money}} 元","fontSize":9,"bold":true,"align":"left"},{"id":"e8","type":"text","x":10,"y":274,"w":190,"h":5,"text":"如对费用有疑问，请向病区护士站或住院收费处咨询。打印时间：{{now|datetime}}","fontSize":7.5,"bold":false,"align":"left"},{"id":"e9","type":"text","x":10,"y":285,"w":190,"h":5,"text":"第 {{page}} / {{pages}} 页","fontSize":8,"bold":false,"align":"center"}]}',
 1, 1);

-- ---------------------------------------------------------------- 权限
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (9213,'ipd:charge', '病区记账', 'Ward Charges',      'MENU',  'ipd', '/ipd/fees', NULL, 12,'BUSINESS'),
 (9214,'ipd:fees',   '住院费用查询', 'Inpatient Fee Inquiry', 'BUTTON','ipd', NULL, NULL, 13,'BUSINESS');

INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (15,'ipd:charge'), (15,'ipd:fees'),   -- 病区护士：记账、查询、打印清单
 (13,'ipd:fees'),                      -- 住院医生：查看费用
 (24,'ipd:fees');                      -- 住院收费员：查看费用
