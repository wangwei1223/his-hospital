-- 1D 第 6 步：护理评估（入院护理评估单、自理能力 Barthel、压力性损伤 Braden、跌倒 Morse、疼痛 NRS / 面部表情）
-- 量表条目与分级按通用标准写在代码里（NursingScales），复评间隔、是否必须填写护理措施按风险等级可维护（nur_assess_rule）。

-- ---------------------------------------------------------------- 评估记录
CREATE TABLE nur_assessment (
    id              bigint       PRIMARY KEY,
    org_id          bigint       NOT NULL,
    admission_id    bigint       NOT NULL,
    patient_id      bigint       NOT NULL,
    ward_id         bigint,
    scale_code      varchar(16)  NOT NULL,                -- ADMISSION / BARTHEL / BRADEN / MORSE / PAIN
    trigger_code    varchar(16)  NOT NULL,                -- ADMISSION / ROUTINE / TRANSFER_IN / CHANGE / POST_OP / INTERVENTION / DISCHARGE
    assess_at       timestamp    NOT NULL,
    score           numeric(5,1),                         -- 入院评估单为空
    level_code      varchar(16),
    answers         varchar(1000),                        -- 各条目得分 JSON：{"SENSORY":3,...}
    extra           varchar(4000),                        -- 入院评估单内容、疼痛部位/性质等 JSON
    measures        varchar(500),                         -- 护理措施（字典编码，逗号分隔）
    measure_note    varchar(500),
    next_due_at     timestamp,                            -- 按保存时的规则算出的下次评估时间（空 = 不需要定期复评）
    nurse_id        bigint,
    nurse_name      varchar(50),
    status          varchar(10)  NOT NULL,                -- NORMAL / VOIDED
    void_reason     varchar(200),
    voided_by       bigint,
    voided_name     varchar(50),
    voided_at       timestamp,
    created_by      bigint,
    created_at      timestamp    NOT NULL,
    updated_by      bigint,
    updated_at      timestamp,
    deleted         smallint     NOT NULL DEFAULT 0,
    version         integer      NOT NULL DEFAULT 0
);
CREATE INDEX idx_nur_assess_adm ON nur_assessment (admission_id, scale_code, assess_at);
CREATE INDEX idx_nur_assess_patient ON nur_assessment (patient_id);

-- ---------------------------------------------------------------- 复评规则
CREATE TABLE nur_assess_rule (
    id               bigint       PRIMARY KEY,
    org_id           bigint       NOT NULL,
    scale_code       varchar(16)  NOT NULL,
    level_code       varchar(16)  NOT NULL,
    reassess_hours   integer,                             -- 空 = 不需要定期复评
    measure_required smallint     NOT NULL DEFAULT 0,     -- 1 = 保存时必须选择护理措施
    created_by       bigint,
    created_at       timestamp    NOT NULL,
    updated_by       bigint,
    updated_at       timestamp,
    deleted          smallint     NOT NULL DEFAULT 0,
    version          integer      NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_nur_assess_rule ON nur_assess_rule (org_id, scale_code, level_code);

INSERT INTO nur_assess_rule (id, org_id, scale_code, level_code, reassess_hours, measure_required, created_at) VALUES
 (2801,1,'BRADEN','VERY_HIGH', 24, 1, CURRENT_TIMESTAMP),
 (2802,1,'BRADEN','HIGH',      24, 1, CURRENT_TIMESTAMP),
 (2803,1,'BRADEN','MID',       72, 0, CURRENT_TIMESTAMP),
 (2804,1,'BRADEN','LOW',      168, 0, CURRENT_TIMESTAMP),
 (2805,1,'BRADEN','NONE',    NULL, 0, CURRENT_TIMESTAMP),
 (2806,1,'MORSE', 'HIGH',      24, 1, CURRENT_TIMESTAMP),
 (2807,1,'MORSE', 'MID',      168, 0, CURRENT_TIMESTAMP),
 (2808,1,'MORSE', 'LOW',     NULL, 0, CURRENT_TIMESTAMP),
 (2809,1,'PAIN',  'SEVERE',     1, 1, CURRENT_TIMESTAMP),
 (2810,1,'PAIN',  'MODERATE',   8, 1, CURRENT_TIMESTAMP),
 (2811,1,'PAIN',  'MILD',      24, 0, CURRENT_TIMESTAMP),
 (2812,1,'PAIN',  'NONE',    NULL, 0, CURRENT_TIMESTAMP),
 (2813,1,'BARTHEL','SEVERE',  168, 0, CURRENT_TIMESTAMP),
 (2814,1,'BARTHEL','MODERATE',168, 0, CURRENT_TIMESTAMP),
 (2815,1,'BARTHEL','MILD',    168, 0, CURRENT_TIMESTAMP),
 (2816,1,'BARTHEL','NONE',   NULL, 0, CURRENT_TIMESTAMP);

-- ---------------------------------------------------------------- 参数
INSERT INTO sys_param (param_key, param_value, value_type, category, name, name_en) VALUES
 ('nur.initialAssessHours', '24', 'INT', 'SYSTEM', '入科（转入）后多少小时内完成入院评估和风险评估', 'Hours after ward-in / transfer-in to complete the initial nursing assessments'),
 ('nur.assessWarnHours', '4', 'INT', 'SYSTEM', '护理评估到期前多少小时开始提醒', 'Hours before a nursing assessment is due to start reminding');

-- ---------------------------------------------------------------- 字典（均可维护）
INSERT INTO dict_type (type_code, name, name_en, standard_ref, editable, sort_no) VALUES
 ('NUR_ADMIT_MODE',     '入院方式',             'Mode of Arrival',             NULL, 1, 46),
 ('NUR_COMMUNICATION',  '沟通能力',             'Communication',               NULL, 1, 47),
 ('NUR_APPETITE',       '食欲',                 'Appetite',                    NULL, 1, 48),
 ('NUR_SLEEP',          '睡眠',                 'Sleep',                       NULL, 1, 49),
 ('NUR_URINE',          '排尿',                 'Urination',                   NULL, 1, 50),
 ('NUR_STOOL',          '排便',                 'Bowel Movement',              NULL, 1, 51),
 ('NUR_SKIN',           '皮肤情况',             'Skin Condition',              NULL, 1, 52),
 ('NUR_TUBE',           '管路',                 'Lines and Tubes',             NULL, 1, 53),
 ('NUR_MOOD',           '心理状态',             'Psychological State',         NULL, 1, 54),
 ('NUR_HABIT',          '嗜好',                 'Habits',                      NULL, 1, 55),
 ('NUR_EDU',            '入院宣教',             'Admission Education',         NULL, 1, 56),
 ('NUR_PAIN_NATURE',    '疼痛性质',             'Pain Character',              NULL, 1, 57),
 ('NUR_MEASURE_BRADEN', '压力性损伤预防措施',   'Pressure Injury Prevention',  NULL, 1, 58),
 ('NUR_MEASURE_MORSE',  '跌倒预防措施',         'Fall Prevention',             NULL, 1, 59),
 ('NUR_MEASURE_PAIN',   '疼痛护理措施',         'Pain Interventions',          NULL, 1, 60);

INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (4601,'NUR_ADMIT_MODE','1','步行','Walking',1),
 (4602,'NUR_ADMIT_MODE','2','轮椅','Wheelchair',2),
 (4603,'NUR_ADMIT_MODE','3','平车','Stretcher',3),
 (4604,'NUR_ADMIT_MODE','4','抱入','Carried',4),
 (4605,'NUR_ADMIT_MODE','9','其他','Other',9),

 (4611,'NUR_COMMUNICATION','1','正常','Normal',1),
 (4612,'NUR_COMMUNICATION','2','语言障碍','Speech impairment',2),
 (4613,'NUR_COMMUNICATION','3','听力障碍','Hearing impairment',3),
 (4614,'NUR_COMMUNICATION','4','视力障碍','Visual impairment',4),
 (4615,'NUR_COMMUNICATION','5','方言 / 需翻译','Dialect / interpreter needed',5),

 (4621,'NUR_APPETITE','1','正常','Normal',1),
 (4622,'NUR_APPETITE','2','减退','Decreased',2),
 (4623,'NUR_APPETITE','3','亢进','Increased',3),
 (4624,'NUR_APPETITE','4','禁食','Nil by mouth',4),

 (4631,'NUR_SLEEP','1','正常','Normal',1),
 (4632,'NUR_SLEEP','2','入睡困难','Difficulty falling asleep',2),
 (4633,'NUR_SLEEP','3','易醒 / 多梦','Easily woken',3),
 (4634,'NUR_SLEEP','4','失眠','Insomnia',4),
 (4635,'NUR_SLEEP','5','药物助眠','Sleep medication',5),

 (4641,'NUR_URINE','1','正常','Normal',1),
 (4642,'NUR_URINE','2','尿频 / 尿急','Frequency / urgency',2),
 (4643,'NUR_URINE','3','尿失禁','Urinary incontinence',3),
 (4644,'NUR_URINE','4','尿潴留','Urinary retention',4),
 (4645,'NUR_URINE','5','留置导尿','Indwelling catheter',5),

 (4651,'NUR_STOOL','1','正常','Normal',1),
 (4652,'NUR_STOOL','2','便秘','Constipation',2),
 (4653,'NUR_STOOL','3','腹泻','Diarrhoea',3),
 (4654,'NUR_STOOL','4','大便失禁','Faecal incontinence',4),
 (4655,'NUR_STOOL','5','造口','Stoma',5),

 (4661,'NUR_SKIN','1','完整','Intact',1),
 (4662,'NUR_SKIN','2','压力性损伤','Pressure injury',2),
 (4663,'NUR_SKIN','3','破损 / 伤口','Broken skin / wound',3),
 (4664,'NUR_SKIN','4','水肿','Oedema',4),
 (4665,'NUR_SKIN','5','皮疹','Rash',5),
 (4666,'NUR_SKIN','6','黄染','Jaundice',6),

 (4671,'NUR_TUBE','1','胃管','Nasogastric tube',1),
 (4672,'NUR_TUBE','2','导尿管','Urinary catheter',2),
 (4673,'NUR_TUBE','3','引流管','Drain',3),
 (4674,'NUR_TUBE','4','中心静脉导管','Central venous catheter',4),
 (4675,'NUR_TUBE','5','PICC','PICC',5),
 (4676,'NUR_TUBE','6','气管插管 / 气管切开','Endotracheal / tracheostomy tube',6),

 (4681,'NUR_MOOD','1','平静','Calm',1),
 (4682,'NUR_MOOD','2','焦虑','Anxious',2),
 (4683,'NUR_MOOD','3','恐惧','Fearful',3),
 (4684,'NUR_MOOD','4','抑郁','Depressed',4),
 (4685,'NUR_MOOD','5','烦躁','Agitated',5),

 (4691,'NUR_HABIT','1','吸烟','Smoking',1),
 (4692,'NUR_HABIT','2','饮酒','Alcohol',2),

 (4701,'NUR_EDU','1','入院须知','Admission notice',1),
 (4702,'NUR_EDU','2','病区环境','Ward orientation',2),
 (4703,'NUR_EDU','3','作息与探视制度','Daily routine and visiting',3),
 (4704,'NUR_EDU','4','防跌倒、防压力性损伤','Fall and pressure injury prevention',4),
 (4705,'NUR_EDU','5','呼叫器使用','Call bell',5),
 (4706,'NUR_EDU','6','贵重物品保管','Valuables',6),
 (4707,'NUR_EDU','7','饮食指导','Diet advice',7),

 (4711,'NUR_PAIN_NATURE','1','刺痛','Stabbing',1),
 (4712,'NUR_PAIN_NATURE','2','胀痛','Distending',2),
 (4713,'NUR_PAIN_NATURE','3','钝痛','Dull',3),
 (4714,'NUR_PAIN_NATURE','4','绞痛','Colicky',4),
 (4715,'NUR_PAIN_NATURE','5','烧灼痛','Burning',5),
 (4716,'NUR_PAIN_NATURE','6','酸痛','Aching',6),
 (4717,'NUR_PAIN_NATURE','7','刀割样痛','Cutting',7),
 (4718,'NUR_PAIN_NATURE','8','放射痛','Radiating',8),

 (4721,'NUR_MEASURE_BRADEN','1','定时翻身（每 2 小时）','Turn every 2 hours',1),
 (4722,'NUR_MEASURE_BRADEN','2','使用减压床垫','Pressure-relieving mattress',2),
 (4723,'NUR_MEASURE_BRADEN','3','骨隆突处减压保护','Protect bony prominences',3),
 (4724,'NUR_MEASURE_BRADEN','4','保持皮肤清洁干燥','Keep skin clean and dry',4),
 (4725,'NUR_MEASURE_BRADEN','5','营养支持','Nutritional support',5),
 (4726,'NUR_MEASURE_BRADEN','6','告知患者及家属','Patient and family informed',6),
 (4727,'NUR_MEASURE_BRADEN','7','上报护理部','Reported to nursing department',7),

 (4731,'NUR_MEASURE_MORSE','1','床头悬挂防跌倒标识','Fall-risk sign at bedside',1),
 (4732,'NUR_MEASURE_MORSE','2','使用床栏','Bed rails up',2),
 (4733,'NUR_MEASURE_MORSE','3','呼叫器、常用物品放在手边','Call bell and items within reach',3),
 (4734,'NUR_MEASURE_MORSE','4','专人陪护','Constant companion',4),
 (4735,'NUR_MEASURE_MORSE','5','穿防滑鞋，地面保持干燥','Non-slip shoes, dry floor',5),
 (4736,'NUR_MEASURE_MORSE','6','告知患者及家属','Patient and family informed',6),
 (4737,'NUR_MEASURE_MORSE','7','上报护理部','Reported to nursing department',7),

 (4741,'NUR_MEASURE_PAIN','1','心理疏导','Psychological support',1),
 (4742,'NUR_MEASURE_PAIN','2','调整舒适体位','Comfortable positioning',2),
 (4743,'NUR_MEASURE_PAIN','3','冷敷 / 热敷','Cold / warm compress',3),
 (4744,'NUR_MEASURE_PAIN','4','分散注意力','Distraction',4),
 (4745,'NUR_MEASURE_PAIN','5','通知医生','Doctor notified',5),
 (4746,'NUR_MEASURE_PAIN','6','遵医嘱给予镇痛药','Analgesic given as ordered',6);

-- ---------------------------------------------------------------- 打印模板
INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (2724,'PRINT_BIZ_TYPE','NURSING_ASSESS','入院护理评估单','Admission Nursing Assessment',24),
 (2725,'PRINT_BIZ_TYPE','RISK_ASSESS','护理风险评估单','Nursing Risk Assessment Record',25);

INSERT INTO print_template (id, org_id, code, name, name_en, biz_type, paper_width, paper_height, content, is_default, revision) VALUES
 (28,1,'NURSING_ASSESS_DEFAULT','入院护理评估单（A4）','Admission Nursing Assessment (A4)','NURSING_ASSESS',210,297,
 '{"elements":[{"id":"e1","type":"text","x":10,"y":8,"w":190,"h":8,"text":"{{org.name}}","fontSize":14,"bold":true,"align":"center"},{"id":"e2","type":"text","x":10,"y":16,"w":190,"h":7,"text":"入 院 护 理 评 估 单","fontSize":13,"bold":true,"align":"center"},{"id":"e3","type":"text","x":10,"y":25,"w":190,"h":5,"text":"姓名：{{patient.name}}   性别：{{patient.genderName}}   年龄：{{patient.ageText}}   科室：{{inpatient.deptName}}   病区：{{inpatient.wardName}}   床号：{{inpatient.bedNo}}   住院号：{{inpatient.admissionNo}}","fontSize":8.5,"bold":false,"align":"left"},{"id":"e4","type":"table","x":10,"y":31,"w":190,"h":240,"field":"sheet.rows","fontSize":9,"header":true,"headerHeight":7,"rowHeight":8,"columns":[{"title":"项目","width":36,"text":"{{label}}","align":"left"},{"title":"评估内容","width":154,"text":"{{value}}","align":"left"}]},{"id":"e5","type":"text","x":10,"y":275,"w":190,"h":5,"text":"评估时间：{{sheet.assessAt}}      评估护士：{{sheet.nurseName}}","fontSize":9,"bold":false,"align":"right"},{"id":"e6","type":"text","x":10,"y":285,"w":190,"h":5,"text":"第 {{page}} / {{pages}} 页","fontSize":8,"bold":false,"align":"center"}]}',
 1, 1),
 (29,1,'RISK_ASSESS_DEFAULT','护理风险评估单（A4 横向）','Nursing Risk Assessment Record (A4 landscape)','RISK_ASSESS',297,210,
 '{"elements":[{"id":"e1","type":"text","x":9,"y":7,"w":279,"h":8,"text":"{{org.name}} {{sheet.title}}","fontSize":14,"bold":true,"align":"center"},{"id":"e2","type":"text","x":9,"y":17,"w":279,"h":5,"text":"姓名：{{patient.name}}   性别：{{patient.genderName}}   年龄：{{patient.ageText}}   科室：{{inpatient.deptName}}   病区：{{inpatient.wardName}}   床号：{{inpatient.bedNo}}   住院号：{{inpatient.admissionNo}}   诊断：{{inpatient.diagnosis}}","fontSize":8.5,"bold":false,"align":"left"},{"id":"e3","type":"table","x":9,"y":23,"w":279,"h":175,"field":"sheet.rows","fontSize":7.5,"header":true,"headerHeight":7,"rowHeight":12,"columns":[{"title":"评估时间","width":24,"text":"{{assessAt}}","align":"center"},{"title":"评估原因","width":18,"text":"{{trigger}}","align":"center"},{"title":"各项得分","width":88,"text":"{{detail}}","align":"left"},{"title":"总分","width":12,"text":"{{score}}","align":"center"},{"title":"风险等级","width":18,"text":"{{level}}","align":"center"},{"title":"护理措施","width":79,"text":"{{measures}}","align":"left"},{"title":"下次评估","width":22,"text":"{{nextDue}}","align":"center"},{"title":"签名","width":18,"text":"{{nurseName}}","align":"center"}]},{"id":"e4","type":"text","x":9,"y":200,"w":279,"h":5,"text":"第 {{page}} / {{pages}} 页","fontSize":8,"bold":false,"align":"center"}]}',
 1, 1);

-- ---------------------------------------------------------------- 权限
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (9221,'ipd:assess',      '护理评估',     'Nursing Assessment',       'MENU',  'ipd', '/ipd/assess', NULL, 11, 'BUSINESS'),
 (9222,'ipd:assess:rule', '评估规则维护', 'Assessment Rule Settings', 'BUTTON','ipd', NULL,          NULL, 11, 'BUSINESS');

INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (15,'ipd:assess'), (15,'ipd:assess:rule');     -- 病区护士（正式使用时规则维护建议只授予护理部）
