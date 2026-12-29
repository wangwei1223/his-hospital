-- 1C 第 6 步：转科、出院核对、出院结算、危急值。
-- 转科：医生开转科医嘱 → 原病区护士校对后办理转出（停止全部长期医嘱、释放床位，状态"转科中"）→ 转入病区护士接收分床。
-- 出院：医生开出院医嘱 → 护士校对（待出院）→ 出院核对（关键项阻断、其他提醒；通过后停止全部医嘱、释放床位、冲销出院当天及以后的自动计费、医保 2402）
--       → 住院处出院结算（医保 2301 上传明细、2303 预结算、2304 结算；押金多退少补；自动开电子发票）。
-- 结算撤销：住院处申请 → 财务审批 → 住院处执行（医保 2305、发票红冲、患者已付的钱转回预交金，恢复为待结算）。
-- 危急值：检验 / 检查报告含危急值时推送开单医生（住院患者同时推送病区护士），医生确认并填写处理措施；超时未处理提醒科室主任。

-- ---------------------------------------------------------------- 住院记录：转科、出院
ALTER TABLE ipd_admission ADD COLUMN transfer_order_id bigint;          -- 待办理的转科医嘱（护士校对后写入）
ALTER TABLE ipd_admission ADD COLUMN transfer_dept_id bigint;
ALTER TABLE ipd_admission ADD COLUMN transfer_ward_id bigint;
ALTER TABLE ipd_admission ADD COLUMN transfer_out_at timestamp;         -- 办理转出时间（转科中）
ALTER TABLE ipd_admission ADD COLUMN transfer_from_ward_id bigint;      -- 转出病区（撤销转科时回到原病区）
ALTER TABLE ipd_admission ADD COLUMN transfer_from_dept_id bigint;
ALTER TABLE ipd_admission ADD COLUMN transfer_from_bed_id bigint;
ALTER TABLE ipd_admission ADD COLUMN discharge_order_id bigint;         -- 出院医嘱（护士校对后写入，"待出院"）
ALTER TABLE ipd_admission ADD COLUMN discharge_plan_at timestamp;
ALTER TABLE ipd_admission ADD COLUMN discharge_way varchar(4);          -- 离院方式（字典 DISCHARGE_WAY，病案首页）
ALTER TABLE ipd_admission ADD COLUMN discharge_bed_id bigint;           -- 出院前所在床位（撤销出院时优先回原床）
ALTER TABLE ipd_admission ADD COLUMN discharge_checked_by bigint;
ALTER TABLE ipd_admission ADD COLUMN discharge_checked_name varchar(50);
ALTER TABLE ipd_admission ADD COLUMN settlement_id bigint;              -- 出院结算单（收费模块）
-- 一位患者只能有一条未结束的住院记录：加入"转科中"
DROP INDEX uk_ipd_admission_active;
CREATE UNIQUE INDEX uk_ipd_admission_active ON ipd_admission (patient_id)
    WHERE status IN ('REGISTERED', 'IN_WARD', 'TRANSFERRING', 'DISCHARGED') AND deleted = 0;
CREATE INDEX idx_ipd_admission_transfer ON ipd_admission (transfer_ward_id, status);

-- ---------------------------------------------------------------- 住院医嘱：转科、出院医嘱
ALTER TABLE cln_ip_order ADD COLUMN target_dept_id bigint;              -- 转科：转入科室
ALTER TABLE cln_ip_order ADD COLUMN target_ward_id bigint;              -- 转科：转入病区
ALTER TABLE cln_ip_order ADD COLUMN discharge_way varchar(4);           -- 出院：离院方式

-- ---------------------------------------------------------------- 住院结算撤销申请
CREATE TABLE bil_ip_undo (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    request_no      varchar(20)   NOT NULL,
    settlement_id   bigint        NOT NULL,
    visit_id        bigint        NOT NULL,      -- 住院记录 ID
    patient_id      bigint        NOT NULL,
    amount          numeric(12,2) NOT NULL,      -- 结算总额
    reason          varchar(200)  NOT NULL,
    status          varchar(12)   NOT NULL,      -- PENDING 待审批 / APPROVED 已批准 / REJECTED 已驳回 / DONE 已撤销 / CANCELLED 已取消
    applicant_id    bigint,
    applicant_name  varchar(50),
    approver_id     bigint,
    approver_name   varchar(50),
    approved_at     timestamp,
    approve_comment varchar(200),
    refund_settlement_id bigint,                 -- 执行后生成的冲销单
    done_by         bigint,
    done_name       varchar(50),
    done_at         timestamp,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_bil_ip_undo_no ON bil_ip_undo (request_no);
CREATE INDEX idx_bil_ip_undo_settle ON bil_ip_undo (settlement_id);
CREATE INDEX idx_bil_ip_undo_status ON bil_ip_undo (status);

-- ---------------------------------------------------------------- 危急值
CREATE TABLE exm_critical (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    exam_order_id   bigint        NOT NULL,
    report_id       bigint        NOT NULL,
    report_revision integer       NOT NULL,
    req_no          varchar(20)   NOT NULL,
    patient_id      bigint        NOT NULL,
    visit_type      varchar(10)   NOT NULL,      -- OPD 门诊 / IPD 住院
    visit_id        bigint,
    dept_id         bigint,                      -- 开单科室
    ward_id         bigint,                      -- 住院患者当时所在病区
    doctor_id       bigint,                      -- 开单医生
    doctor_name     varchar(50),
    items           varchar(500)  NOT NULL,      -- 危急项目与结果（如"血钾 6.8 mmol/L ↑↑"）
    items_en        varchar(1000),
    reported_at     timestamp     NOT NULL,
    status          varchar(12)   NOT NULL,      -- PENDING 待处理 / HANDLED 已处理 / VOID 报告撤回
    nurse_read_by   bigint,
    nurse_read_name varchar(50),
    nurse_read_at   timestamp,
    handled_by      bigint,
    handled_name    varchar(50),
    handled_at      timestamp,
    measure         varchar(500),                -- 处理措施
    escalated_at    timestamp,                   -- 超时提醒科室主任的时间
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_exm_critical_report ON exm_critical (report_id, report_revision);
CREATE INDEX idx_exm_critical_doctor ON exm_critical (doctor_id, status);
CREATE INDEX idx_exm_critical_ward ON exm_critical (ward_id, status);
CREATE INDEX idx_exm_critical_dept ON exm_critical (dept_id, status);

-- 科室主任（危急值超时提醒对象）
ALTER TABLE org_dept ADD COLUMN director_id bigint;

-- ---------------------------------------------------------------- 字典、参数、序号
INSERT INTO dict_type (type_code, name, name_en, standard_ref, editable, sort_no) VALUES
 ('DISCHARGE_WAY', '离院方式', 'Discharge Disposition', '住院病案首页', 0, 42);
INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (4201,'DISCHARGE_WAY','1','医嘱离院',                         'Discharged on medical advice', 1),
 (4202,'DISCHARGE_WAY','2','医嘱转院',                         'Transferred to another hospital', 2),
 (4203,'DISCHARGE_WAY','3','医嘱转社区卫生服务机构/乡镇卫生院', 'Transferred to a community health centre', 3),
 (4204,'DISCHARGE_WAY','4','非医嘱离院',                       'Left against medical advice', 4),
 (4205,'DISCHARGE_WAY','5','死亡',                             'Death', 5),
 (4206,'DISCHARGE_WAY','9','其他',                             'Other', 9),
 (2723,'PRINT_BIZ_TYPE','IPD_SETTLE','住院结算单','Inpatient Settlement Statement',23);

INSERT INTO sys_param (param_key, param_value, value_type, category, name, name_en) VALUES
 ('exm.criticalAckMinutes', '10', 'INT', 'SYSTEM', '危急值处理时限（分钟），超时未处理提醒科室主任', 'Minutes allowed to handle a critical value before the department director is alerted');

INSERT INTO sys_seq (seq_name, prefix, cur_value, width, remark) VALUES
 ('IP_SETTLE_UNDO', 'CX', 0, 10, '住院结算撤销申请号');

-- ---------------------------------------------------------------- 打印模板：住院结算单
INSERT INTO print_template (id, org_id, code, name, name_en, biz_type, paper_width, paper_height, content, is_default, revision) VALUES
 (27,1,'IPD_SETTLE_DEFAULT','住院结算单（A4）','Inpatient Settlement Statement (A4)','IPD_SETTLE',210,297,
 '{"elements":[{"id":"e1","type":"text","x":10,"y":8,"w":190,"h":8,"text":"{{org.name}} 住院费用结算单","fontSize":14,"bold":true,"align":"center"},{"id":"e2","type":"text","x":10,"y":18,"w":190,"h":5,"text":"结算号：{{settle.settleNo}}    住院号：{{inpatient.admissionNo}}    姓名：{{patient.name}}    性别：{{patient.genderName}}    年龄：{{patient.ageText}}    费别：{{settle.settleTypeName}}","fontSize":9,"bold":false,"align":"left"},{"id":"e3","type":"text","x":10,"y":23.5,"w":190,"h":5,"text":"科室：{{inpatient.deptName}}    病区：{{inpatient.wardName}}    入院：{{inpatient.admitTime|datetime}}    出院：{{settle.dischargeTime|datetime}}    住院 {{settle.days}} 天","fontSize":9,"bold":false,"align":"left"},{"id":"e4","type":"table","x":10,"y":31,"w":120,"h":150,"field":"settle.rows","fontSize":9,"header":true,"headerHeight":6,"rowHeight":6.5,"columns":[{"title":"费用类别","width":70,"text":"{{feeCategory}}","align":"left"},{"title":"金额（元）","width":50,"text":"{{amount}}","align":"right"}]},{"id":"e50","type":"text","x":136,"y":33,"w":64,"h":6,"text":"费用合计：{{settle.total|money}}","fontSize":10,"bold":false,"align":"left"},{"id":"e51","type":"text","x":136,"y":40,"w":64,"h":6,"text":"医保统筹：{{settle.fundPay|money}}","fontSize":10,"bold":false,"align":"left"},{"id":"e52","type":"text","x":136,"y":47,"w":64,"h":6,"text":"个人账户：{{settle.acctPay|money}}","fontSize":10,"bold":false,"align":"left"},{"id":"e53","type":"text","x":136,"y":54,"w":64,"h":6,"text":"个人自付：{{settle.selfPay|money}}","fontSize":10,"bold":false,"align":"left"},{"id":"e54","type":"text","x":136,"y":61,"w":64,"h":6,"text":"预交金：{{settle.deposit|money}}","fontSize":10,"bold":false,"align":"left"},{"id":"e59","type":"text","x":136,"y":68,"w":64,"h":6,"text":"{{settle.balanceLabel}}：{{settle.balanceAmount|money}}","fontSize":11,"bold":true,"align":"left"},{"id":"e6","type":"text","x":10,"y":186,"w":190,"h":5,"text":"支付方式：{{settle.payText}}    电子发票：{{settle.invoiceNo}}","fontSize":9,"bold":false,"align":"left"},{"id":"e7","type":"text","x":10,"y":194,"w":190,"h":5,"text":"收费员：{{settle.cashierName}}    结算时间：{{settle.time|datetime}}    患者签字：__________","fontSize":9,"bold":false,"align":"left"},{"id":"e8","type":"text","x":10,"y":285,"w":190,"h":5,"text":"第 {{page}} / {{pages}} 页","fontSize":8,"bold":false,"align":"center"}]}',
 1, 1);

-- ---------------------------------------------------------------- 权限
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (9217,'ipd:transfer',       '办理转科',     'Transfer Patients',        'BUTTON','ipd',  NULL,              NULL, 15,'BUSINESS'),
 (9218,'ipd:discharge',      '出院核对',     'Discharge Check',          'BUTTON','ipd',  NULL,              NULL, 16,'BUSINESS'),
 (9219,'ipd:settle',         '出院结算',     'Discharge Settlement',     'MENU',  'ipd',  '/ipd/settle',     NULL, 17,'BUSINESS'),
 (9220,'ipd:settle:approve', '审批结算撤销', 'Approve Settlement Reversal','BUTTON','ipd', NULL,             NULL, 18,'BUSINESS'),
 (9104,'exam:critical',      '危急值',       'Critical Values',          'MENU',  'exam', '/exam/critical',  NULL, 4,'BUSINESS'),
 (9105,'exam:critical:handle','处理危急值',  'Handle Critical Values',   'BUTTON','exam', NULL,              NULL, 5,'BUSINESS');

INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (15,'ipd:transfer'), (15,'ipd:discharge'),
 (24,'ipd:settle'), (19,'ipd:settle'), (19,'ipd:settle:approve'),
 (12,'exam:critical'), (12,'exam:critical:handle'), (13,'exam:critical'), (13,'exam:critical:handle'),
 (15,'exam:critical'), (20,'exam:critical'), (22,'exam:critical');
