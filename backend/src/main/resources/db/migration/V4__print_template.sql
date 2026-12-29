-- =====================================================================
-- V4 打印模板（PLT-08）：可视化设计的版式（JSON，单位 mm），按业务单据类型选用默认模板
-- 默认模板由 backend/tools/gen_v4_print.py 生成
-- =====================================================================

CREATE TABLE print_template (
    id            bigint PRIMARY KEY,
    org_id        bigint        NOT NULL,
    code          varchar(50)   NOT NULL,
    name          varchar(100)  NOT NULL,
    name_en       varchar(200),
    biz_type      varchar(30)   NOT NULL,      -- 值域 PRINT_BIZ_TYPE
    paper_width   numeric(6,1)  NOT NULL,      -- 纸张宽度 mm
    paper_height  numeric(6,1)  NOT NULL,      -- 纸张高度 mm
    content       text          NOT NULL,      -- 版式 JSON：{"elements":[...]}
    is_default    smallint      NOT NULL DEFAULT 0,  -- 同一单据类型的默认模板
    revision      int           NOT NULL DEFAULT 1,  -- 版式修订号，每次保存版式 +1
    remark        varchar(300),
    status        smallint      NOT NULL DEFAULT 1,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted       smallint      NOT NULL DEFAULT 0,
    version       int           NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_print_template_code ON print_template (org_id, code);
CREATE INDEX idx_print_template_biz ON print_template (org_id, biz_type, status);

-- 版式历史：每次修改版式前保存旧版本，便于追溯与恢复
CREATE TABLE print_template_history (
    id            bigint PRIMARY KEY,
    org_id        bigint        NOT NULL,
    template_id   bigint        NOT NULL,
    revision      int           NOT NULL,
    paper_width   numeric(6,1)  NOT NULL,
    paper_height  numeric(6,1)  NOT NULL,
    content       text          NOT NULL,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted       smallint      NOT NULL DEFAULT 0,
    version       int           NOT NULL DEFAULT 0
);
CREATE INDEX idx_print_history_tpl ON print_template_history (template_id, revision);

INSERT INTO dict_type (type_code, name, name_en, standard_ref, editable, sort_no) VALUES
 ('PRINT_BIZ_TYPE', '打印单据类型', 'Print Document Type', NULL, 0, 30);
INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (2701,'PRINT_BIZ_TYPE','PATIENT_LABEL','患者条码标签','Patient Barcode Label',1),
 (2702,'PRINT_BIZ_TYPE','REG_SLIP','挂号单','Registration Slip',2),
 (2703,'PRINT_BIZ_TYPE','PRESCRIPTION','处方笺','Prescription',3),
 (2704,'PRINT_BIZ_TYPE','CHARGE_LIST','门诊费用清单','Outpatient Charge List',4),
 (2705,'PRINT_BIZ_TYPE','WRISTBAND','住院腕带','Inpatient Wristband',5),
 (2706,'PRINT_BIZ_TYPE','SPECIMEN_LABEL','标本条码','Specimen Label',6),
 (2707,'PRINT_BIZ_TYPE','INFUSION_LABEL','输液贴','Infusion Label',7),
 (2708,'PRINT_BIZ_TYPE','DEPOSIT_RECEIPT','预交金收据','Deposit Receipt',8),
 (2709,'PRINT_BIZ_TYPE','MEDICAL_CERT','诊断证明书','Medical Certificate',9);

INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (3005,'system:print','打印模板','Print Templates','MENU','system','/system/print-templates',NULL,5,'SYS_ADMIN');
INSERT INTO sys_role_permission (role_id, perm_code) VALUES (1,'system:print');

INSERT INTO print_template (id, org_id, code, name, name_en, biz_type, paper_width, paper_height, content, is_default, revision) VALUES
 (1,1,'PATIENT_LABEL_DEFAULT','患者条码标签','Patient Barcode Label','PATIENT_LABEL',50,30,'{"elements":[{"id":"e1","type":"text","x":2,"y":1.5,"w":46,"h":5,"text":"{{patient.name}}  {{patient.genderName}}  {{patient.ageText}}","fontSize":10,"bold":true,"align":"left"},{"id":"e2","type":"text","x":2,"y":7,"w":46,"h":4,"text":"病历号 {{patient.patientNo}}","fontSize":8,"bold":false,"align":"left"},{"id":"e3","type":"barcode","x":2,"y":11.5,"w":46,"h":13,"field":"patient.patientNo","showText":true},{"id":"e4","type":"text","x":2,"y":25.5,"w":46,"h":3.5,"text":"{{org.name}}","fontSize":6,"bold":false,"align":"center"}]}',1,1),
 (2,1,'WRISTBAND_DEFAULT','住院腕带','Inpatient Wristband','WRISTBAND',200,25,'{"elements":[{"id":"e1","type":"text","x":32,"y":2,"w":76,"h":7,"text":"{{patient.name}}","fontSize":14,"bold":true,"align":"left"},{"id":"e2","type":"text","x":32,"y":10,"w":76,"h":5,"text":"{{patient.genderName}}  {{patient.ageText}}  {{inpatient.wardName}} {{inpatient.bedNo}}床","fontSize":9,"bold":false,"align":"left"},{"id":"e3","type":"text","x":32,"y":16,"w":76,"h":5,"text":"住院号 {{inpatient.admissionNo}}  入院 {{inpatient.admitTime|date}}","fontSize":9,"bold":false,"align":"left"},{"id":"e4","type":"qrcode","x":110,"y":2,"w":21,"h":21,"field":"inpatient.admissionNo"},{"id":"e5","type":"text","x":134,"y":3,"w":60,"h":6,"text":"{{patient.allergyText}}","fontSize":10,"bold":true,"align":"left"},{"id":"e6","type":"text","x":134,"y":16,"w":60,"h":5,"text":"{{org.name}}","fontSize":8,"bold":false,"align":"left"}]}',1,1),
 (3,1,'REG_SLIP_DEFAULT','挂号单（80mm）','Registration Slip (80 mm)','REG_SLIP',80,110,'{"elements":[{"id":"e1","type":"text","x":4,"y":3,"w":72,"h":6,"text":"{{org.name}}","fontSize":12,"bold":true,"align":"center"},{"id":"e2","type":"text","x":4,"y":10,"w":72,"h":5,"text":"门诊挂号单","fontSize":10,"bold":false,"align":"center"},{"id":"e3","type":"line","x":4,"y":16.5,"w":72,"h":0.3},{"id":"e4","type":"text","x":4,"y":19,"w":72,"h":5,"text":"病历号：{{patient.patientNo}}","fontSize":9,"bold":false,"align":"left"},{"id":"e5","type":"text","x":4,"y":25,"w":72,"h":5,"text":"姓名：{{patient.name}}  {{patient.genderName}}  {{patient.ageText}}","fontSize":9,"bold":false,"align":"left"},{"id":"e6","type":"text","x":4,"y":31,"w":72,"h":5,"text":"科室：{{visit.deptName}}","fontSize":9,"bold":false,"align":"left"},{"id":"e7","type":"text","x":4,"y":37,"w":72,"h":5,"text":"医生：{{visit.doctorName}}（{{visit.regTypeName}}）","fontSize":9,"bold":false,"align":"left"},{"id":"e8","type":"text","x":4,"y":44,"w":72,"h":10,"text":"就诊序号 {{visit.queueNo}}","fontSize":16,"bold":true,"align":"center"},{"id":"e9","type":"text","x":4,"y":56,"w":72,"h":5,"text":"挂号费：{{visit.fee|money}} 元","fontSize":9,"bold":false,"align":"left"},{"id":"e10","type":"text","x":4,"y":62,"w":72,"h":5,"text":"时间：{{visit.regTime|datetime}}","fontSize":9,"bold":false,"align":"left"},{"id":"e11","type":"barcode","x":10,"y":69,"w":60,"h":14,"field":"visit.visitNo","showText":true},{"id":"e12","type":"line","x":4,"y":86,"w":72,"h":0.3},{"id":"e13","type":"text","x":4,"y":88,"w":72,"h":8,"text":"请按序号候诊；当日有效。","fontSize":8,"bold":false,"align":"center"}]}',1,1),
 (4,1,'PRESCRIPTION_DEFAULT','处方笺（A5）','Prescription (A5)','PRESCRIPTION',148,210,'{"elements":[{"id":"e1","type":"text","x":10,"y":8,"w":128,"h":7,"text":"{{org.name}}","fontSize":14,"bold":true,"align":"center"},{"id":"e2","type":"text","x":10,"y":16,"w":128,"h":6,"text":"处 方 笺","fontSize":12,"bold":true,"align":"center"},{"id":"e3","type":"rect","x":118,"y":8,"w":20,"h":8},{"id":"e4","type":"text","x":118,"y":9.5,"w":20,"h":5,"text":"{{rx.typeName}}","fontSize":10,"bold":true,"align":"center"},{"id":"e5","type":"text","x":10,"y":25,"w":64,"h":5,"text":"科别：{{visit.deptName}}","fontSize":9,"bold":false,"align":"left"},{"id":"e6","type":"text","x":74,"y":25,"w":64,"h":5,"text":"门诊号：{{visit.visitNo}}","fontSize":9,"bold":false,"align":"left"},{"id":"e7","type":"text","x":10,"y":31,"w":64,"h":5,"text":"姓名：{{patient.name}}","fontSize":9,"bold":false,"align":"left"},{"id":"e8","type":"text","x":74,"y":31,"w":32,"h":5,"text":"性别：{{patient.genderName}}","fontSize":9,"bold":false,"align":"left"},{"id":"e9","type":"text","x":106,"y":31,"w":32,"h":5,"text":"年龄：{{patient.ageText}}","fontSize":9,"bold":false,"align":"left"},{"id":"e10","type":"text","x":10,"y":37,"w":128,"h":5,"text":"临床诊断：{{rx.diagnosis}}","fontSize":9,"bold":false,"align":"left"},{"id":"e11","type":"text","x":10,"y":43,"w":128,"h":5,"text":"开具日期：{{rx.time|date}}","fontSize":9,"bold":false,"align":"left"},{"id":"e12","type":"line","x":10,"y":49.5,"w":128,"h":0.4},{"id":"e13","type":"text","x":10,"y":51,"w":14,"h":8,"text":"Rp","fontSize":16,"bold":true,"align":"left"},{"id":"e14","type":"table","x":14,"y":60,"w":124,"h":105,"field":"rx.items","fontSize":9,"header":false,"headerHeight":0,"rowHeight":11,"columns":[{"title":"药品","width":64,"text":"{{name}}  {{spec}}","align":"left"},{"title":"数量","width":18,"text":"×{{qty}}{{unit}}","align":"right"},{"title":"用法","width":42,"text":"{{usage}}","align":"left"}]},{"id":"e15","type":"line","x":10,"y":168,"w":128,"h":0.4},{"id":"e16","type":"text","x":10,"y":170,"w":64,"h":5,"text":"医师：{{rx.doctorName}}","fontSize":9,"bold":false,"align":"left"},{"id":"e17","type":"text","x":74,"y":170,"w":64,"h":5,"text":"金额：{{rx.amount|money}} 元","fontSize":9,"bold":false,"align":"left"},{"id":"e18","type":"text","x":10,"y":176,"w":64,"h":5,"text":"审核药师：{{rx.reviewerName}}","fontSize":9,"bold":false,"align":"left"},{"id":"e19","type":"text","x":74,"y":176,"w":64,"h":5,"text":"调配/核对发药：","fontSize":9,"bold":false,"align":"left"},{"id":"e20","type":"text","x":10,"y":196,"w":128,"h":5,"text":"第 {{page}} / {{pages}} 页","fontSize":8,"bold":false,"align":"center"}]}',1,1),
 (5,1,'CHARGE_LIST_DEFAULT','门诊费用清单（80mm）','Outpatient Charge List (80 mm)','CHARGE_LIST',80,140,'{"elements":[{"id":"e1","type":"text","x":4,"y":3,"w":72,"h":6,"text":"{{org.name}}","fontSize":12,"bold":true,"align":"center"},{"id":"e2","type":"text","x":4,"y":10,"w":72,"h":5,"text":"门诊费用清单","fontSize":10,"bold":false,"align":"center"},{"id":"e3","type":"text","x":4,"y":17,"w":72,"h":5,"text":"病历号：{{patient.patientNo}}  {{patient.name}}","fontSize":9,"bold":false,"align":"left"},{"id":"e4","type":"text","x":4,"y":23,"w":72,"h":5,"text":"结算号：{{settle.settleNo}}","fontSize":9,"bold":false,"align":"left"},{"id":"e5","type":"line","x":4,"y":29,"w":72,"h":0.3},{"id":"e6","type":"table","x":4,"y":30,"w":72,"h":70,"field":"settle.items","fontSize":8,"header":true,"headerHeight":5,"rowHeight":5,"columns":[{"title":"项目","width":36,"text":"{{name}}","align":"left"},{"title":"数量","width":12,"text":"{{qty}}","align":"right"},{"title":"单价","width":12,"text":"{{price}}","align":"right"},{"title":"金额","width":12,"text":"{{amount|money}}","align":"right"}]},{"id":"e7","type":"line","x":4,"y":101,"w":72,"h":0.3},{"id":"e8","type":"text","x":4,"y":103,"w":72,"h":5,"text":"合计：{{settle.total|money}}  医保支付：{{settle.insurancePay|money}}","fontSize":9,"bold":false,"align":"left"},{"id":"e9","type":"text","x":4,"y":109,"w":72,"h":5,"text":"个人支付：{{settle.selfPay|money}}  支付方式：{{settle.payMethodName}}","fontSize":9,"bold":false,"align":"left"},{"id":"e10","type":"text","x":4,"y":115,"w":72,"h":5,"text":"收费员：{{settle.cashierName}}  {{settle.time|datetime}}","fontSize":8,"bold":false,"align":"left"},{"id":"e11","type":"text","x":4,"y":124,"w":72,"h":5,"text":"电子票据请扫码或在公众号查询","fontSize":8,"bold":false,"align":"center"},{"id":"e12","type":"text","x":4,"y":130,"w":72,"h":4,"text":"第 {{page}} / {{pages}} 页","fontSize":7,"bold":false,"align":"center"}]}',1,1);
