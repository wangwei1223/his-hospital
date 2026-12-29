-- 1B 第 6 步：检查检验（EXM-01/02/03、OPD-09、INT-04）。
-- 申请单仍由医生站（cln_request）开立；本模块（com.his.exam）负责执行跟踪：缴费后检验进入标本采集、检查发送 PACS，
-- 采集后发送 LIS，LIS/PACS（一期为模拟服务）以 HL7 v2 报文回传状态与报告。
-- 状态：NEW 待缴费 → WAIT_COLLECT 待采集（检验/病理）| WAIT_EXAM 待检查（检查）→ COLLECTED 已采集 → RECEIVED 已签收/已检查
--       → REPORTED 已出报告；REVOKED 医技已撤销执行（可退费）；CANCELLED 已作废/已退费。
-- 危急值本步只标记（exm_report.critical、exm_result.critical），推送与确认闭环在 1C（EXM-04）。

-- ---------------------------------------------------------------- 执行单（一张申请一行）
CREATE TABLE exm_order (
    id             bigint PRIMARY KEY,
    org_id         bigint        NOT NULL,
    request_id     bigint        NOT NULL,          -- cln_request.id
    req_no         varchar(20)   NOT NULL,          -- 申请号（全院唯一，对外即医嘱号 / Placer Order Number）
    request_type   varchar(20)   NOT NULL,          -- LAB / EXAM / PATH
    target         varchar(10)   NOT NULL,          -- LIS / PACS
    visit_type     varchar(10)   NOT NULL,
    visit_id       bigint        NOT NULL,
    visit_no       varchar(20),
    patient_id     bigint        NOT NULL,
    dept_id        bigint        NOT NULL,          -- 开单科室
    doctor_id      bigint        NOT NULL,
    doctor_name    varchar(50)   NOT NULL,
    exec_dept_id   bigint,
    specimen       varchar(20),
    clinical_note  varchar(500),
    diagnosis_text varchar(500),
    status         varchar(14)   NOT NULL,
    barcode        varchar(20),                     -- 标本条码（检验/病理）
    paid_at        timestamp,
    collected_at   timestamp,
    collected_by   bigint,
    collector_name varchar(50),
    sent_at        timestamp,                       -- 已成功发送给 LIS/PACS（为空表示待发送或发送失败，定时重发）
    send_error     varchar(200),
    received_at    timestamp,                       -- LIS 标本签收 / PACS 检查完成
    reported_at    timestamp,
    reject_reason  varchar(200),                    -- 最近一次标本拒收原因（拒收后回到待采集）
    revoked_at     timestamp,
    revoke_reason  varchar(200),
    cancel_reason  varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_exm_order_request ON exm_order (request_id);
CREATE UNIQUE INDEX uk_exm_order_req_no ON exm_order (org_id, req_no);
CREATE UNIQUE INDEX uk_exm_order_barcode ON exm_order (org_id, barcode);
CREATE INDEX idx_exm_order_status ON exm_order (org_id, status);
CREATE INDEX idx_exm_order_patient ON exm_order (patient_id);
CREATE INDEX idx_exm_order_visit ON exm_order (visit_id);

-- 执行单明细（申请明细）：退费的明细置 CANCELLED，不再发送给 LIS/PACS
CREATE TABLE exm_order_item (
    id              bigint PRIMARY KEY,
    org_id          bigint       NOT NULL,
    order_id        bigint       NOT NULL,
    request_item_id bigint,                         -- cln_request_item.id（第 6 步之前的申请为空）
    item_code       varchar(16)  NOT NULL,
    item_name       varchar(200) NOT NULL,
    item_name_en    varchar(300),
    status          varchar(10)  NOT NULL,          -- ACTIVE / CANCELLED
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_exm_order_item ON exm_order_item (order_id);

-- 报告：一张执行单一份当前报告；LIS/PACS 更正报告时覆盖并递增 revision；撤销执行时 withdrawn = 1
CREATE TABLE exm_report (
    id            bigint PRIMARY KEY,
    org_id        bigint        NOT NULL,
    order_id      bigint        NOT NULL,
    report_no     varchar(30)   NOT NULL,           -- 对方报告号
    report_kind   varchar(10)   NOT NULL,           -- RESULT 结构化结果（检验）/ TEXT 文字报告（检查、病理）
    findings      text,                             -- 检查所见 / 病理描述
    impression    text,                             -- 诊断意见 / 印象
    accession_no  varchar(30),                      -- 影像检查号
    image_count   integer,
    abnormal      smallint      NOT NULL DEFAULT 0,
    critical      smallint      NOT NULL DEFAULT 0, -- 含危急值（1C 做推送与确认）
    reporter      varchar(50),
    verifier      varchar(50),
    reported_at   timestamp     NOT NULL,
    revision      integer       NOT NULL DEFAULT 1,
    withdrawn     smallint      NOT NULL DEFAULT 0,
    viewed_at     timestamp,                        -- 开单医生首次查看
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_exm_report_order ON exm_report (order_id);

-- 检验结果明细（指标）
CREATE TABLE exm_result (
    id         bigint PRIMARY KEY,
    org_id     bigint       NOT NULL,
    report_id  bigint       NOT NULL,
    order_id   bigint       NOT NULL,
    sort_no    integer      NOT NULL DEFAULT 0,
    item_code  varchar(16),                         -- 所属申请项目（院内诊疗项目编码）
    code       varchar(30)  NOT NULL,               -- 检验指标代码
    name       varchar(100) NOT NULL,
    name_en    varchar(200),
    value      varchar(100),
    unit       varchar(30),
    ref_range  varchar(60),
    flag       varchar(4),                          -- 空/N 正常；H 偏高；L 偏低；HH/LL 危急；A 异常（定性）
    critical   smallint     NOT NULL DEFAULT 0,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_exm_result_report ON exm_result (report_id);

-- ---------------------------------------------------------------- LIS/PACS 模拟服务自己的库（模拟"对方系统"）
CREATE TABLE sim_exm_order (
    id             bigint PRIMARY KEY,
    org_id         bigint        NOT NULL,
    system_code    varchar(10)   NOT NULL,          -- LIS / PACS
    placer_no      varchar(20)   NOT NULL,          -- HIS 申请号
    filler_no      varchar(30)   NOT NULL,          -- 对方单号（LIS 检验号 / PACS 检查号）
    barcode        varchar(20),
    patient_no     varchar(20),
    patient_name   varchar(50),
    sex            varchar(2),
    birth_date     varchar(8),
    dept_name      varchar(50),
    doctor_name    varchar(50),
    specimen       varchar(20),
    items_json     text          NOT NULL,          -- [{code,name}]
    status         varchar(10)   NOT NULL,          -- NEW 已接收申请 / RECEIVED 已签收·已检查 / REPORTED / REJECTED 拒收 / REVOKED 撤销执行 / CANCELLED HIS 已撤销
    status_note    varchar(200),
    due_at         timestamp,                       -- 下一步自动处理时间（自动签收 / 自动出报告）
    pushed_status  varchar(10),                     -- 已成功通知 HIS 的状态（与 status 不同则重发）
    push_attempts  integer       NOT NULL DEFAULT 0,
    report_json    text,
    received_at    timestamp,
    reported_at    timestamp,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_sim_exm_order ON sim_exm_order (system_code, placer_no);
CREATE INDEX idx_sim_exm_order_due ON sim_exm_order (status, due_at);

-- ---------------------------------------------------------------- 编号、参数
INSERT INTO sys_seq (seq_name, prefix, cur_value, width, remark) VALUES
 ('SPECIMEN_BARCODE', '', 1000000000, 10, '标本条码');

INSERT INTO sys_param (param_key, param_value, value_type, category, name, name_en) VALUES
 ('exm.labTimeoutHours',  '4',  'INT', 'SYSTEM', '检验超时未回传告警（小时，从送检算起）', 'Lab result overdue alert (hours after the specimen is sent)'),
 ('exm.examTimeoutHours', '24', 'INT', 'SYSTEM', '检查超时未回传告警（小时，从发送申请算起）', 'Exam report overdue alert (hours after the order is sent)');

-- ---------------------------------------------------------------- 打印
INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (2713,'PRINT_BIZ_TYPE','LAB_REPORT','检验报告','Lab Report',13),
 (2714,'PRINT_BIZ_TYPE','EXAM_REPORT','检查报告','Exam Report',14);

INSERT INTO print_template (id, org_id, code, name, name_en, biz_type, paper_width, paper_height, content, is_default, revision) VALUES
 (14,1,'SPECIMEN_LABEL_DEFAULT','标本条码','Specimen Label','SPECIMEN_LABEL',50,30,
 '{"elements":[{"id":"e1","type":"text","x":2,"y":1.2,"w":30,"h":4.5,"text":"{{patient.name}} {{patient.genderName}} {{patient.ageText}}","fontSize":8,"bold":true,"align":"left"},{"id":"e2","type":"text","x":32,"y":1.2,"w":16,"h":4.5,"text":"{{specimen.container}}","fontSize":7,"bold":true,"align":"right"},{"id":"e3","type":"barcode","x":2,"y":6,"w":46,"h":11,"field":"specimen.barcode","showText":true},{"id":"e4","type":"text","x":2,"y":17.5,"w":46,"h":7,"text":"{{specimen.itemNames}}","fontSize":6.5,"bold":false,"align":"left"},{"id":"e5","type":"text","x":2,"y":25,"w":30,"h":3.5,"text":"{{specimen.specimenName}} {{specimen.deptName}}","fontSize":6,"bold":false,"align":"left"},{"id":"e6","type":"text","x":30,"y":25,"w":18,"h":3.5,"text":"{{now|datetime}}","fontSize":5.5,"bold":false,"align":"right"}]}',
 1, 1),
 (15,1,'LAB_REPORT_DEFAULT','检验报告单（A5 横向）','Lab Report (A5 landscape)','LAB_REPORT',210,148,
 '{"elements":[{"id":"e1","type":"text","x":8,"y":5,"w":194,"h":7,"text":"{{org.name}}检验报告单","fontSize":13,"bold":true,"align":"center"},{"id":"e2","type":"text","x":8,"y":14,"w":60,"h":5,"text":"姓名：{{patient.name}}","fontSize":9,"bold":false,"align":"left"},{"id":"e3","type":"text","x":68,"y":14,"w":40,"h":5,"text":"性别：{{patient.genderName}}","fontSize":9,"bold":false,"align":"left"},{"id":"e4","type":"text","x":108,"y":14,"w":40,"h":5,"text":"年龄：{{patient.ageText}}","fontSize":9,"bold":false,"align":"left"},{"id":"e5","type":"text","x":148,"y":14,"w":54,"h":5,"text":"病历号：{{patient.patientNo}}","fontSize":9,"bold":false,"align":"left"},{"id":"e6","type":"text","x":8,"y":20,"w":60,"h":5,"text":"科别：{{report.deptName}}","fontSize":9,"bold":false,"align":"left"},{"id":"e7","type":"text","x":68,"y":20,"w":80,"h":5,"text":"标本：{{report.specimenName}}  条码：{{report.barcode}}","fontSize":9,"bold":false,"align":"left"},{"id":"e8","type":"text","x":148,"y":20,"w":54,"h":5,"text":"申请号：{{report.reqNo}}","fontSize":9,"bold":false,"align":"left"},{"id":"e9","type":"text","x":8,"y":26,"w":194,"h":5,"text":"检验项目：{{report.items}}","fontSize":9,"bold":false,"align":"left"},{"id":"e10","type":"line","x":8,"y":32,"w":194,"h":0.3},{"id":"e11","type":"table","x":8,"y":33,"w":194,"h":92,"field":"report.results","fontSize":8.5,"header":true,"headerHeight":5.5,"rowHeight":5,"columns":[{"title":"项目","width":70,"text":"{{name}}","align":"left"},{"title":"结果","width":30,"text":"{{value}}","align":"right"},{"title":"提示","width":14,"text":"{{flagText}}","align":"center"},{"title":"单位","width":30,"text":"{{unit}}","align":"left"},{"title":"参考范围","width":50,"text":"{{refRange}}","align":"left"}]},{"id":"e12","type":"line","x":8,"y":127,"w":194,"h":0.3},{"id":"e13","type":"text","x":8,"y":129,"w":64,"h":5,"text":"申请医生：{{report.doctorName}}","fontSize":8.5,"bold":false,"align":"left"},{"id":"e14","type":"text","x":72,"y":129,"w":64,"h":5,"text":"检验者：{{report.reporter}}  审核者：{{report.verifier}}","fontSize":8.5,"bold":false,"align":"left"},{"id":"e15","type":"text","x":136,"y":129,"w":66,"h":5,"text":"报告时间：{{report.reportedAt|datetime}}","fontSize":8.5,"bold":false,"align":"left"},{"id":"e16","type":"text","x":8,"y":136,"w":194,"h":5,"text":"↑ 偏高  ↓ 偏低  ↑↑/↓↓ 危急值。本报告仅对所检标本负责。  第 {{page}}/{{pages}} 页","fontSize":7,"bold":false,"align":"left"}]}',
 1, 1),
 (16,1,'EXAM_REPORT_DEFAULT','检查报告单（A5）','Exam Report (A5)','EXAM_REPORT',148,210,
 '{"elements":[{"id":"e1","type":"text","x":8,"y":6,"w":132,"h":7,"text":"{{org.name}}","fontSize":13,"bold":true,"align":"center"},{"id":"e2","type":"text","x":8,"y":14,"w":132,"h":6,"text":"{{report.items}}报告","fontSize":11,"bold":true,"align":"center"},{"id":"e3","type":"text","x":8,"y":23,"w":44,"h":5,"text":"姓名：{{patient.name}}","fontSize":9,"bold":false,"align":"left"},{"id":"e4","type":"text","x":52,"y":23,"w":40,"h":5,"text":"性别：{{patient.genderName}}  年龄：{{patient.ageText}}","fontSize":9,"bold":false,"align":"left"},{"id":"e5","type":"text","x":92,"y":23,"w":48,"h":5,"text":"病历号：{{patient.patientNo}}","fontSize":9,"bold":false,"align":"left"},{"id":"e6","type":"text","x":8,"y":29,"w":44,"h":5,"text":"科别：{{report.deptName}}","fontSize":9,"bold":false,"align":"left"},{"id":"e7","type":"text","x":52,"y":29,"w":40,"h":5,"text":"申请号：{{report.reqNo}}","fontSize":9,"bold":false,"align":"left"},{"id":"e8","type":"text","x":92,"y":29,"w":48,"h":5,"text":"检查号：{{report.accessionNo}}","fontSize":9,"bold":false,"align":"left"},{"id":"e9","type":"line","x":8,"y":35,"w":132,"h":0.3},{"id":"e10","type":"text","x":8,"y":38,"w":132,"h":5,"text":"检查所见：","fontSize":10,"bold":true,"align":"left"},{"id":"e11","type":"text","x":12,"y":44,"w":128,"h":80,"text":"{{report.findings}}","fontSize":9.5,"bold":false,"align":"left"},{"id":"e12","type":"text","x":8,"y":127,"w":132,"h":5,"text":"诊断意见：","fontSize":10,"bold":true,"align":"left"},{"id":"e13","type":"text","x":12,"y":133,"w":128,"h":45,"text":"{{report.impression}}","fontSize":9.5,"bold":true,"align":"left"},{"id":"e14","type":"line","x":8,"y":183,"w":132,"h":0.3},{"id":"e15","type":"text","x":8,"y":185,"w":66,"h":5,"text":"报告医生：{{report.reporter}}","fontSize":9,"bold":false,"align":"left"},{"id":"e16","type":"text","x":74,"y":185,"w":66,"h":5,"text":"审核医生：{{report.verifier}}","fontSize":9,"bold":false,"align":"left"},{"id":"e17","type":"text","x":8,"y":191,"w":66,"h":5,"text":"申请医生：{{report.doctorName}}","fontSize":9,"bold":false,"align":"left"},{"id":"e18","type":"text","x":74,"y":191,"w":66,"h":5,"text":"报告时间：{{report.reportedAt|datetime}}","fontSize":9,"bold":false,"align":"left"},{"id":"e19","type":"text","x":8,"y":199,"w":132,"h":5,"text":"本报告仅供临床参考。","fontSize":7,"bold":false,"align":"left"}]}',
 1, 1);

-- ---------------------------------------------------------------- 权限
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (9100,'exam',          '检查检验', 'Labs & Exams',        'MENU',  NULL,   NULL,            'Document', 18,'BUSINESS'),
 (9101,'exam:collect',  '标本采集', 'Specimen Collection', 'MENU',  'exam', '/exam/collect', NULL, 1,'BUSINESS'),
 (9102,'exam:report',   '报告查询', 'Reports',             'MENU',  'exam', '/exam/reports', NULL, 2,'BUSINESS'),
 (9103,'exam:recon',    '接口对账', 'Interface Reconciliation', 'BUTTON','exam', NULL,     NULL, 3,'BUSINESS');

INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 -- 门诊（分诊）护士：标本采集、查看报告
 (14,'exam'),(14,'exam:collect'),(14,'exam:report'),
 -- 病区护士：查看报告（住院采集在 1C）
 (15,'exam'),(15,'exam:report'),
 -- 医生：报告查询（医生站内也可直接看本次申请的报告）
 (12,'exam'),(12,'exam:report'),
 (13,'exam'),(13,'exam:report'),
 -- 门诊办公室：报告查询、接口对账
 (22,'exam'),(22,'exam:report'),(22,'exam:recon'),
 -- 院领导、病案质控：查看报告
 (20,'exam'),(20,'exam:report'),
 (18,'exam'),(18,'exam:report');
