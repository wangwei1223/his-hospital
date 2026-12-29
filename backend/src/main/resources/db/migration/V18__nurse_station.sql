-- 1C-3：住院护士站（IPD-06/07）——医嘱执行记录（按频次拆分、瓶贴扫码执行、执行计费）、体温单、一般护理记录；
-- 执行单 / 瓶贴 / 医嘱单 / 护理记录单打印模板。仅使用 PostgreSQL 与人大金仓共同支持的语法。
--
-- 执行记录：长期医嘱按频次的默认执行时间每天拆分（护士校对时生成当天剩余的，定时任务生成当天与次日的），临时医嘱一条。
--   状态 PENDING 待执行 → DONE 已执行 / SKIPPED 未执行（拒绝、外出等，不计费）/ CANCELLED 医嘱停止或作废后取消。
--   类型 IV 输液 / INJ 注射（必须扫腕带 + 瓶贴；扫码设备故障可填原因手工执行）/ ORAL 口服 / DRUG 其他用药 / TREAT 治疗 /
--        LAB 检验采集（确认采集即发送 LIS）/ TEXT 嘱托。
--   计费：治疗在执行时记账，检验在采集时记账（费用来源 IPO = 住院医嘱，来源明细 = 执行记录）；药品在药房发药时计费（第 5 步）；
--         检查在护士校对后发送 PACS 并记账；撤销执行时按净额冲销。

CREATE TABLE cln_ip_exec (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    order_id        bigint        NOT NULL,
    admission_id    bigint        NOT NULL,
    patient_id      bigint        NOT NULL,
    ward_id         bigint        NOT NULL,
    group_id        bigint        NOT NULL,      -- 成组医嘱的组号；不成组为医嘱 id（同组同一时间共用一张瓶贴）
    exec_type       varchar(10)   NOT NULL,      -- IV / INJ / ORAL / DRUG / TREAT / LAB / TEXT
    plan_at         timestamp     NOT NULL,      -- 计划执行时间
    qty             numeric(12,4),               -- 本次用量：药品为单次剂量，治疗为次数，临时医嘱为总量
    barcode         varchar(20),                 -- 瓶贴条码（输液、注射）
    label_printed   smallint      NOT NULL DEFAULT 0,
    status          varchar(10)   NOT NULL,
    exec_by         bigint, exec_name varchar(50), exec_at timestamp,
    scanned         smallint      NOT NULL DEFAULT 0,   -- 1 = 扫码核对后执行
    manual_reason   varchar(200),                -- 必须扫码的执行改为手工时的原因
    skip_reason     varchar(200),
    cancel_reason   varchar(200),
    undo_reason     varchar(200),                -- 最近一次撤销执行的原因
    charged         smallint      NOT NULL DEFAULT 0,   -- 1 = 已记账（撤销执行后冲销并置 0）
    remark          varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_cln_ip_exec ON cln_ip_exec (order_id, plan_at);
CREATE INDEX idx_cln_ip_exec_ward ON cln_ip_exec (ward_id, plan_at);
CREATE INDEX idx_cln_ip_exec_adm ON cln_ip_exec (admission_id, plan_at);
CREATE INDEX idx_cln_ip_exec_barcode ON cln_ip_exec (barcode);

-- 体温单数据：每次测量一行；日项目（大便、出入量、体重、血压）记在当天任一行，体温单按天取最后一次
CREATE TABLE nur_vital (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    admission_id    bigint        NOT NULL,
    patient_id      bigint        NOT NULL,
    ward_id         bigint        NOT NULL,
    measure_at      timestamp     NOT NULL,
    temperature     numeric(4,1),                -- 体温 ℃
    temp_site       varchar(10),                 -- AXILLA 腋温 / ORAL 口温 / RECTAL 肛温 / EAR 耳温
    temp_retest     numeric(4,1),                -- 降温后复测体温
    pulse           integer,                     -- 脉搏 次/分
    heart_rate      integer,                     -- 心率 次/分（脉搏短绌时）
    respiration     integer,                     -- 呼吸 次/分
    bp_sys          integer,                     -- 收缩压 mmHg
    bp_dia          integer,                     -- 舒张压 mmHg
    spo2            integer,                     -- 血氧饱和度 %
    pain_score      integer,                     -- 疼痛评分 0–10
    weight          numeric(5,1),                -- 体重 kg
    height          numeric(5,1),                -- 身高 cm
    intake_ml       integer,                     -- 入量 mL
    output_ml       integer,                     -- 出量 mL
    urine_ml        integer,                     -- 尿量 mL
    stool           varchar(10),                 -- 大便次数（0、1、2……，※ 失禁，☆ 人工肛门，1/E 灌肠后）
    event           varchar(16),                 -- 体温单上方文字：ADMIT 入院 / TRANSFER_IN 转入 / SURGERY 手术 / DELIVERY 分娩 / DISCHARGE 出院 / DEATH 死亡 / OUT 外出 / REFUSED 拒测
    remark          varchar(200),
    recorder_id     bigint, recorder_name varchar(50),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_nur_vital_adm ON nur_vital (admission_id, measure_at);
CREATE INDEX idx_nur_vital_ward ON nur_vital (ward_id, measure_at);

-- 一般护理记录单：按时间记录病情观察和护理措施；记录人 24 小时内可修改，作废须填原因（不物理删除）
CREATE TABLE nur_record (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    admission_id    bigint        NOT NULL,
    patient_id      bigint        NOT NULL,
    ward_id         bigint        NOT NULL,
    record_at       timestamp     NOT NULL,
    temperature     numeric(4,1), pulse integer, respiration integer, bp_sys integer, bp_dia integer, spo2 integer,
    consciousness   varchar(16),                 -- CLEAR 清醒 / DROWSY 嗜睡 / CONFUSED 意识模糊 / STUPOR 昏睡 / COMA 昏迷
    intake_ml       integer,
    output_ml       integer,
    content         varchar(2000) NOT NULL,      -- 病情观察及护理措施
    nurse_id        bigint        NOT NULL,
    nurse_name      varchar(50),
    status          varchar(10)   NOT NULL,      -- NORMAL / VOIDED
    void_reason     varchar(200), voided_by bigint, voided_name varchar(50), voided_at timestamp,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_nur_record_adm ON nur_record (admission_id, record_at);

INSERT INTO sys_seq (seq_name, prefix, cur_value, width, remark) VALUES
 ('IP_EXEC_LABEL', 'P', 0, 11, '住院瓶贴条码');

INSERT INTO sys_param (param_key, param_value, value_type, category, name, name_en) VALUES
 ('ipd.execNextDayHour', '15', 'INT', 'SYSTEM', '每天几点以后生成次日的医嘱执行记录（便于下午打印次日瓶贴）', 'Hour of the day after which next-day order executions are generated (to print next-day labels)'),
 ('ipd.execUndoHours', '24', 'INT', 'SYSTEM', '执行后多少小时内可以撤销执行', 'Hours after execution during which it can be undone');

-- ---------------------------------------------------------------- 打印模板
INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (2716,'PRINT_BIZ_TYPE','EXEC_SHEET','医嘱执行单','Order Execution Sheet',16),
 (2717,'PRINT_BIZ_TYPE','LONG_ORDER_SHEET','长期医嘱单','Standing Order Sheet',17),
 (2718,'PRINT_BIZ_TYPE','TEMP_ORDER_SHEET','临时医嘱单','One-off Order Sheet',18),
 (2719,'PRINT_BIZ_TYPE','NURSING_RECORD','一般护理记录单','General Nursing Record',19);

INSERT INTO print_template (id, org_id, code, name, name_en, biz_type, paper_width, paper_height, content, is_default, revision) VALUES
 (19,1,'INFUSION_LABEL_DEFAULT','输液贴（瓶贴）','Infusion Label','INFUSION_LABEL',70,45,
 '{"elements":[{"id":"e1","type":"text","x":2,"y":1.5,"w":44,"h":5,"text":"{{patient.name}} {{patient.genderName}} {{patient.ageText}}","fontSize":9.5,"bold":true,"align":"left"},{"id":"e2","type":"text","x":46,"y":1.5,"w":22,"h":5,"text":"{{inpatient.bedNo}}床","fontSize":9.5,"bold":true,"align":"right"},{"id":"e3","type":"barcode","x":2,"y":7,"w":42,"h":10,"field":"infusion.barcode","showText":true},{"id":"e4","type":"text","x":45,"y":7.5,"w":23,"h":4,"text":"{{infusion.execTime|datetime}}","fontSize":6.5,"bold":false,"align":"right"},{"id":"e5","type":"text","x":45,"y":12,"w":23,"h":4,"text":"{{infusion.route}} {{infusion.frequency}}","fontSize":6.5,"bold":false,"align":"right"},{"id":"e6","type":"line","x":2,"y":18,"w":66,"h":0.2},{"id":"e7","type":"table","x":2,"y":18.5,"w":66,"h":20,"field":"infusion.items","fontSize":7,"header":false,"rowHeight":4,"columns":[{"title":"药品","width":50,"text":"{{name}}","align":"left"},{"title":"剂量","width":16,"text":"{{dose}}","align":"right"}]},{"id":"e8","type":"text","x":2,"y":39.5,"w":66,"h":4,"text":"{{inpatient.wardName}}  执行：______  核对：______","fontSize":6.5,"bold":false,"align":"left"}]}',
 1, 1),
 (20,1,'EXEC_SHEET_DEFAULT','医嘱执行单（A4）','Order Execution Sheet (A4)','EXEC_SHEET',210,297,
 '{"elements":[{"id":"e1","type":"text","x":10,"y":8,"w":190,"h":8,"text":"{{org.name}} {{sheet.title}}","fontSize":14,"bold":true,"align":"center"},{"id":"e2","type":"text","x":10,"y":18,"w":190,"h":5,"text":"病区：{{sheet.wardName}}    日期：{{sheet.date}}    打印：{{now|datetime}}","fontSize":9,"bold":false,"align":"left"},{"id":"e3","type":"table","x":10,"y":24,"w":190,"h":258,"field":"sheet.rows","fontSize":8,"header":true,"headerHeight":6,"rowHeight":6.5,"columns":[{"title":"床号","width":12,"text":"{{bedNo}}","align":"center"},{"title":"姓名","width":18,"text":"{{name}}","align":"left"},{"title":"计划时间","width":16,"text":"{{planTime}}","align":"center"},{"title":"医嘱内容","width":72,"text":"{{content}}","align":"left"},{"title":"用法","width":30,"text":"{{usage}}","align":"left"},{"title":"执行时间","width":24,"text":"{{execTime}}","align":"center"},{"title":"执行人","width":18,"text":"{{execName}}","align":"center"}]},{"id":"e4","type":"text","x":10,"y":285,"w":190,"h":5,"text":"第 {{page}} / {{pages}} 页","fontSize":8,"bold":false,"align":"center"}]}',
 1, 1),
 (21,1,'LONG_ORDER_SHEET_DEFAULT','长期医嘱单（A4）','Standing Order Sheet (A4)','LONG_ORDER_SHEET',210,297,
 '{"elements":[{"id":"e1","type":"text","x":10,"y":8,"w":190,"h":8,"text":"{{org.name}}","fontSize":14,"bold":true,"align":"center"},{"id":"e2","type":"text","x":10,"y":16,"w":190,"h":7,"text":"长 期 医 嘱 单","fontSize":13,"bold":true,"align":"center"},{"id":"e3","type":"text","x":10,"y":25,"w":190,"h":5,"text":"姓名：{{patient.name}}   性别：{{patient.genderName}}   年龄：{{patient.ageText}}   科室：{{inpatient.deptName}}   病区：{{inpatient.wardName}}   床号：{{inpatient.bedNo}}   住院号：{{inpatient.admissionNo}}","fontSize":8.5,"bold":false,"align":"left"},{"id":"e4","type":"table","x":10,"y":31,"w":190,"h":252,"field":"sheet.rows","fontSize":8,"header":true,"headerHeight":7,"rowHeight":7,"columns":[{"title":"开始时间","width":22,"text":"{{startAt}}","align":"center"},{"title":"医嘱内容","width":76,"text":"{{content}}","align":"left"},{"title":"医生","width":15,"text":"{{doctorName}}","align":"center"},{"title":"护士","width":15,"text":"{{nurseName}}","align":"center"},{"title":"停止时间","width":22,"text":"{{stopAt}}","align":"center"},{"title":"停止医生","width":15,"text":"{{stopDoctor}}","align":"center"},{"title":"停止护士","width":15,"text":"{{stopNurse}}","align":"center"}]},{"id":"e5","type":"text","x":10,"y":285,"w":190,"h":5,"text":"第 {{page}} / {{pages}} 页","fontSize":8,"bold":false,"align":"center"}]}',
 1, 1),
 (22,1,'TEMP_ORDER_SHEET_DEFAULT','临时医嘱单（A4）','One-off Order Sheet (A4)','TEMP_ORDER_SHEET',210,297,
 '{"elements":[{"id":"e1","type":"text","x":10,"y":8,"w":190,"h":8,"text":"{{org.name}}","fontSize":14,"bold":true,"align":"center"},{"id":"e2","type":"text","x":10,"y":16,"w":190,"h":7,"text":"临 时 医 嘱 单","fontSize":13,"bold":true,"align":"center"},{"id":"e3","type":"text","x":10,"y":25,"w":190,"h":5,"text":"姓名：{{patient.name}}   性别：{{patient.genderName}}   年龄：{{patient.ageText}}   科室：{{inpatient.deptName}}   病区：{{inpatient.wardName}}   床号：{{inpatient.bedNo}}   住院号：{{inpatient.admissionNo}}","fontSize":8.5,"bold":false,"align":"left"},{"id":"e4","type":"table","x":10,"y":31,"w":190,"h":252,"field":"sheet.rows","fontSize":8,"header":true,"headerHeight":7,"rowHeight":7,"columns":[{"title":"下达时间","width":22,"text":"{{startAt}}","align":"center"},{"title":"医嘱内容","width":88,"text":"{{content}}","align":"left"},{"title":"医生","width":16,"text":"{{doctorName}}","align":"center"},{"title":"执行时间","width":22,"text":"{{execTime}}","align":"center"},{"title":"执行人","width":16,"text":"{{execName}}","align":"center"},{"title":"校对护士","width":16,"text":"{{nurseName}}","align":"center"}]},{"id":"e5","type":"text","x":10,"y":285,"w":190,"h":5,"text":"第 {{page}} / {{pages}} 页","fontSize":8,"bold":false,"align":"center"}]}',
 1, 1),
 (23,1,'NURSING_RECORD_DEFAULT','一般护理记录单（A4 横向）','General Nursing Record (A4 landscape)','NURSING_RECORD',297,210,
 '{"elements":[{"id":"e1","type":"text","x":9,"y":7,"w":279,"h":8,"text":"{{org.name}} 一般护理记录单","fontSize":14,"bold":true,"align":"center"},{"id":"e2","type":"text","x":9,"y":17,"w":279,"h":5,"text":"姓名：{{patient.name}}   性别：{{patient.genderName}}   年龄：{{patient.ageText}}   科室：{{inpatient.deptName}}   病区：{{inpatient.wardName}}   床号：{{inpatient.bedNo}}   住院号：{{inpatient.admissionNo}}   诊断：{{inpatient.diagnosis}}","fontSize":8.5,"bold":false,"align":"left"},{"id":"e3","type":"table","x":9,"y":23,"w":279,"h":175,"field":"sheet.rows","fontSize":7.5,"header":true,"headerHeight":7,"rowHeight":12,"columns":[{"title":"日期时间","width":24,"text":"{{recordAt}}","align":"center"},{"title":"体温℃","width":11,"text":"{{temperature}}","align":"center"},{"title":"脉搏","width":10,"text":"{{pulse}}","align":"center"},{"title":"呼吸","width":10,"text":"{{respiration}}","align":"center"},{"title":"血压mmHg","width":17,"text":"{{bp}}","align":"center"},{"title":"血氧%","width":11,"text":"{{spo2}}","align":"center"},{"title":"意识","width":15,"text":"{{consciousness}}","align":"center"},{"title":"入量mL","width":13,"text":"{{intake}}","align":"center"},{"title":"出量mL","width":13,"text":"{{output}}","align":"center"},{"title":"病情观察及护理措施","width":137,"text":"{{content}}","align":"left"},{"title":"签名","width":18,"text":"{{nurseName}}","align":"center"}]},{"id":"e4","type":"text","x":9,"y":200,"w":279,"h":5,"text":"第 {{page}} / {{pages}} 页","fontSize":8,"bold":false,"align":"center"}]}',
 1, 1);

-- ---------------------------------------------------------------- 权限
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (9211,'ipd:exec',    '医嘱执行', 'Order Execution', 'MENU','ipd', '/ipd/exec',    NULL, 10,'BUSINESS'),
 (9212,'ipd:nursing', '护理文书', 'Nursing Records', 'MENU','ipd', '/ipd/nursing', NULL, 11,'BUSINESS');

INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (15,'ipd:exec'), (15,'ipd:nursing');     -- 病区护士
