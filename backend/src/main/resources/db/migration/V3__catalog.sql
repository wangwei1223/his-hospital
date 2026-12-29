-- =====================================================================
-- V3 医疗字典：诊断、诊疗项目、药品、耗材、频次、编码映射、价格（PLT-05/06/07）
-- 院内码为权威主键（8 位，不复用，作废不删除）；国标码、医保码等通过 dict_code_map 映射
-- =====================================================================

INSERT INTO sys_seq (seq_name, prefix, cur_value, width, remark) VALUES
 ('DIAG_CODE',     '', 81000000, 8, '诊断院内码'),
 ('ITEM_CODE',     '', 90000000, 8, '诊疗项目院内码'),
 ('DRUG_CODE',     '', 82000000, 8, '药品院内码'),
 ('MATERIAL_CODE', '', 83000000, 8, '耗材院内码'),
 ('PROC_CODE',     '', 84000000, 8, '手术操作院内码'),
 ('CHARGE_CODE',   '', 91000000, 8, '收费项目院内码');

-- ---------- 诊断 ----------
CREATE TABLE dict_diagnosis (
    id          bigint PRIMARY KEY,
    org_id      bigint       NOT NULL,
    code        varchar(16)  NOT NULL,       -- 院内诊断码
    name        varchar(200) NOT NULL,
    name_en     varchar(300),
    pinyin      varchar(100),
    category    varchar(20)  NOT NULL DEFAULT 'WESTERN', -- WESTERN 西医诊断 / TCM_DISEASE 中医病名 / TCM_SYNDROME 中医证候
    specialty   varchar(50),                 -- 所属专业，用于常用诊断分组
    status      smallint     NOT NULL DEFAULT 1,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted     smallint     NOT NULL DEFAULT 0,
    version     int          NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_diag_code ON dict_diagnosis (org_id, code);
CREATE INDEX idx_diag_pinyin ON dict_diagnosis (org_id, pinyin);
COMMENT ON TABLE dict_diagnosis IS '诊断字典（院内码）。病历中的诊断须保存编码、版本、名称快照';

-- ---------- 编码映射（国标、ICD 各版本、医保等） ----------
CREATE TABLE dict_code_map (
    id             bigint PRIMARY KEY,
    org_id         bigint       NOT NULL,
    entity_type    varchar(20)  NOT NULL,   -- DIAGNOSIS / PROCEDURE / CHARGE / ITEM / DRUG / MATERIAL / ROUTE
    internal_code  varchar(32)  NOT NULL,
    code_system    varchar(40)  NOT NULL,   -- 值域 CODE_SYSTEM，如 WHO-ICD10、ICD10-CN、ICD10-NHSA
    code_version   varchar(20)  NOT NULL,   -- 如 2019、2.0
    external_code  varchar(64)  NOT NULL,
    external_name  varchar(300),
    relation       varchar(20)  NOT NULL DEFAULT 'EQUIVALENT', -- EQUIVALENT 一致 / BROADER 外部码范围更宽 / NARROWER 更窄 / NAME_CHANGED 名称差异
    needs_review   smallint     NOT NULL DEFAULT 0,  -- 历史数据迁移前需人工复核
    is_default     smallint     NOT NULL DEFAULT 0,  -- 同一编码体系下默认使用的版本
    effective_from date,
    effective_to   date,                    -- 不含当日；空表示持续有效
    remark         varchar(200),
    status         smallint     NOT NULL DEFAULT 1,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted        smallint     NOT NULL DEFAULT 0,
    version        int          NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_code_map ON dict_code_map (org_id, entity_type, internal_code, code_system, code_version, external_code) WHERE deleted = 0;
CREATE INDEX idx_code_map_ext ON dict_code_map (code_system, external_code);

-- ---------- 手术操作（ICD-9-CM-3） ----------
CREATE TABLE dict_procedure (
    id          bigint PRIMARY KEY,
    org_id      bigint       NOT NULL,
    code        varchar(16)  NOT NULL,
    name        varchar(200) NOT NULL,
    name_en     varchar(300),
    pinyin      varchar(100),
    op_type     varchar(20)  NOT NULL DEFAULT 'SURGERY', -- SURGERY 手术 / PROCEDURE 治疗性操作 / DIAGNOSTIC 诊断性操作 / INTERVENTION 介入
    op_level    smallint,                    -- 手术分级 1~4，操作为空
    status      smallint     NOT NULL DEFAULT 1,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted     smallint     NOT NULL DEFAULT 0,
    version     int          NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_proc_code ON dict_procedure (org_id, code);
CREATE INDEX idx_proc_pinyin ON dict_procedure (org_id, pinyin);

-- ---------- 收费项目（计价单元，挂价格；按发票项目归类） ----------
CREATE TABLE dict_charge_item (
    id              bigint PRIMARY KEY,
    org_id          bigint       NOT NULL,
    code            varchar(16)  NOT NULL,
    name            varchar(200) NOT NULL,
    name_en         varchar(300),
    pinyin          varchar(100),
    unit            varchar(20)  NOT NULL,
    fee_category    varchar(20)  NOT NULL,   -- 值域 FEE_CATEGORY（发票项目）
    insurance_class varchar(10),             -- 值域 INSURANCE_CLASS：A 甲类 / B 乙类 / C 丙类（自费）
    price_decimals  smallint     NOT NULL DEFAULT 2,
    qty_decimals    smallint     NOT NULL DEFAULT 0,
    remark          varchar(300),
    status          smallint     NOT NULL DEFAULT 1,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted         smallint     NOT NULL DEFAULT 0,
    version         int          NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_charge_code ON dict_charge_item (org_id, code);
CREATE INDEX idx_charge_pinyin ON dict_charge_item (org_id, pinyin);

-- ---------- 诊疗项目（检验、检查、治疗、手术、护理、床位等可开立的服务项目） ----------
CREATE TABLE dict_clinical_item (
    id              bigint PRIMARY KEY,
    org_id          bigint       NOT NULL,
    code            varchar(16)  NOT NULL,
    name            varchar(200) NOT NULL,
    name_en         varchar(300),
    pinyin          varchar(100),
    category        varchar(20)  NOT NULL,  -- 值域 ITEM_CATEGORY
    request_type    varchar(20)  NOT NULL,  -- LAB 检验 / EXAM 检查 / TREAT 治疗 / SURGERY 手术 / ANES 麻醉 / NURSING 护理 / BED 床位 / CONSULT 诊查 / CHECKUP 体检
    exec_mode       varchar(10)  NOT NULL DEFAULT 'FIXED', -- FIXED 固定执行科室 / ORDERING 开单科室（或患者所在病区）执行
    exec_dept_id    bigint,
    unit            varchar(20)  NOT NULL,  -- 计价单位
    qty_decimals    smallint     NOT NULL DEFAULT 0,
    for_outpatient  smallint     NOT NULL DEFAULT 1,
    for_emergency   smallint     NOT NULL DEFAULT 1,
    for_inpatient   smallint     NOT NULL DEFAULT 1,
    for_checkup     smallint     NOT NULL DEFAULT 0,
    specimen        varchar(20),            -- 检验标本，值域 SPECIMEN
    procedure_code  varchar(16),            -- 手术项目对应的 dict_procedure.code
    remark          varchar(300),
    status          smallint     NOT NULL DEFAULT 1,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted         smallint     NOT NULL DEFAULT 0,
    version         int          NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_item_code ON dict_clinical_item (org_id, code);
CREATE INDEX idx_item_pinyin ON dict_clinical_item (org_id, pinyin);

-- 诊疗项目的收费组成：一个可开立项目对应一个或多个收费项目/耗材
CREATE TABLE dict_clinical_item_charge (
    id           bigint PRIMARY KEY,
    org_id       bigint        NOT NULL,
    item_code    varchar(16)   NOT NULL,
    charge_type  varchar(10)   NOT NULL,   -- CHARGE 收费项目 / MATERIAL 耗材
    charge_code  varchar(16)   NOT NULL,
    qty          numeric(12,4) NOT NULL DEFAULT 1,
    sort_no      int           NOT NULL DEFAULT 0,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted      smallint      NOT NULL DEFAULT 0,
    version      int           NOT NULL DEFAULT 0
);
CREATE INDEX idx_item_charge ON dict_clinical_item_charge (org_id, item_code) WHERE deleted = 0;

-- ---------- 药品 ----------
CREATE TABLE dict_drug (
    id                 bigint PRIMARY KEY,
    org_id             bigint        NOT NULL,
    code               varchar(16)   NOT NULL,
    name               varchar(200)  NOT NULL,      -- 通用名（含规格的显示名）
    trade_name         varchar(200),                -- 商品名
    name_en            varchar(300),
    pinyin             varchar(100),
    drug_category      varchar(20)   NOT NULL,      -- WESTERN 西药 / PATENT 中成药 / HERB_PIECE 中药饮片 / HERB_GRANULE 中药配方颗粒
    dosage_form        varchar(20),                 -- 值域 DOSAGE_FORM
    spec               varchar(100),                -- 规格，如 0.5g*12片
    manufacturer       varchar(200),
    approval_no        varchar(100),                -- 批准文号
    pack_unit          varchar(20)   NOT NULL,      -- 包装单位：盒、瓶、箱
    pack_qty           numeric(12,4) NOT NULL,      -- 每包装含计价单位数量（可非整数，如 4.5 m）
    unit               varchar(20)   NOT NULL,      -- 计价单位（最小单位）：片、粒、mL、g
    dose_per_unit      numeric(12,4),               -- 每计价单位含剂量，如每片 0.5
    dose_unit          varchar(20),                 -- 剂量单位：g、mg、mL
    price_decimals     smallint      NOT NULL DEFAULT 4,
    qty_decimals       smallint      NOT NULL DEFAULT 0,
    default_route      varchar(20),                 -- 值域 ROUTE
    default_frequency  varchar(20),                 -- dict_frequency.code
    default_dose       numeric(12,4),
    max_single_dose    numeric(12,4),               -- 单次最大剂量（剂量单位），用于开方提示（RUL-02）
    max_daily_dose     numeric(12,4),
    antibacterial_level varchar(20)  NOT NULL DEFAULT 'NONE', -- NONE / UNRESTRICTED 非限制 / RESTRICTED 限制 / SPECIAL 特殊
    otc                smallint      NOT NULL DEFAULT 0,
    high_alert         smallint      NOT NULL DEFAULT 0,
    skin_test          smallint      NOT NULL DEFAULT 0,
    insurance_class    varchar(10),
    remark             varchar(300),
    status             smallint      NOT NULL DEFAULT 1,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted            smallint      NOT NULL DEFAULT 0,
    version            int           NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_drug_code ON dict_drug (org_id, code);
CREATE INDEX idx_drug_pinyin ON dict_drug (org_id, pinyin);

-- ---------- 耗材 ----------
CREATE TABLE dict_material (
    id               bigint PRIMARY KEY,
    org_id           bigint        NOT NULL,
    code             varchar(16)   NOT NULL,
    name             varchar(200)  NOT NULL,
    name_en          varchar(300),
    pinyin           varchar(100),
    spec             varchar(100),
    manufacturer     varchar(200),
    registration_no  varchar(100),               -- 医疗器械注册证号
    pack_unit        varchar(20)   NOT NULL,
    pack_qty         numeric(12,4) NOT NULL,
    unit             varchar(20)   NOT NULL,
    price_decimals   smallint      NOT NULL DEFAULT 4,
    qty_decimals     smallint      NOT NULL DEFAULT 0,
    billable         smallint      NOT NULL DEFAULT 1,   -- 可单独收费
    insurance_class  varchar(10),
    remark           varchar(300),
    status           smallint      NOT NULL DEFAULT 1,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted          smallint      NOT NULL DEFAULT 0,
    version          int           NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_material_code ON dict_material (org_id, code);
CREATE INDEX idx_material_pinyin ON dict_material (org_id, pinyin);

-- ---------- 频次 ----------
CREATE TABLE dict_frequency (
    id            bigint PRIMARY KEY,
    org_id        bigint      NOT NULL,
    code          varchar(20) NOT NULL,      -- QD、BID、Q8H ...
    name          varchar(50) NOT NULL,
    name_en       varchar(100),
    pinyin        varchar(100),
    times         int,                       -- 每个周期执行次数；ST/PRN 为空
    period_days   int,                       -- 周期天数：QD=1，QOD=2，QW=7
    exec_times    varchar(100),              -- 默认执行时间点，如 08:00,16:00
    sort_no       int         NOT NULL DEFAULT 0,
    status        smallint    NOT NULL DEFAULT 1,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted       smallint    NOT NULL DEFAULT 0,
    version       int         NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_frequency_code ON dict_frequency (org_id, code);

-- ---------- 价格 ----------
-- 生效时间当刻起使用，失效时间当刻起停用；失效时间为空表示持续有效。
-- 同一项目已审批的价格时间段不得重叠；允许有空档（空档期间不能收费）；零价为有效价格。
CREATE TABLE dict_price (
    id               bigint PRIMARY KEY,
    org_id           bigint        NOT NULL,
    item_type        varchar(10)   NOT NULL,   -- CHARGE 收费项目 / DRUG 药品 / MATERIAL 耗材
    item_code        varchar(16)   NOT NULL,
    price_version    varchar(20),
    pack_price       numeric(12,4),            -- 药品/耗材包装价（如有）
    unit_price       numeric(12,4) NOT NULL,   -- 计价单位单价（院内价）
    insurance_price  numeric(12,4),            -- 医保支付标准（按计价单位）；超出部分患者自付
    effective_from   timestamp     NOT NULL,
    effective_to     timestamp,
    status           varchar(10)   NOT NULL DEFAULT 'PENDING', -- PENDING 待审批 / APPROVED 已生效 / REJECTED 驳回 / VOID 撤销
    reason           varchar(300),             -- 调价原因
    submitted_by     bigint,
    submitted_at     timestamp,
    reviewed_by      bigint,
    reviewed_at      timestamp,
    review_comment   varchar(300),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted          smallint      NOT NULL DEFAULT 0,
    version          int           NOT NULL DEFAULT 0
);
CREATE INDEX idx_price_item ON dict_price (org_id, item_type, item_code, status, effective_from);
CREATE INDEX idx_price_status ON dict_price (org_id, status);

-- ---------- 值域 ----------
INSERT INTO dict_type (type_code, name, name_en, standard_ref, editable, sort_no) VALUES
 ('ITEM_CATEGORY', '诊疗项目类别', 'Clinical Item Category', NULL, 1, 20),
 ('DOSAGE_FORM',   '剂型',         'Dosage Form',            NULL, 1, 21),
 ('ROUTE',         '用法',         'Route',                  '院内用法，映射 WS 364.3 CV06.00.102', 1, 22),
 ('FEE_CATEGORY',  '发票项目',     'Fee Category',           '医疗收费票据项目', 0, 23),
 ('INSURANCE_CLASS','医保类别',    'Insurance Class',        NULL, 0, 24),
 ('SPECIMEN',      '标本类型',     'Specimen Type',          NULL, 1, 25),
 ('CODE_SYSTEM',   '编码体系',     'Code System',            NULL, 1, 26);

INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (2001,'ITEM_CATEGORY','CONSULT','诊查与急诊','Consultation & Emergency',1),
 (2002,'ITEM_CATEGORY','LAB','医学检验','Laboratory',2),
 (2003,'ITEM_CATEGORY','RAD','放射影像','Radiology',3),
 (2004,'ITEM_CATEGORY','US_FUNC','超声与功能检查','Ultrasound & Function Tests',4),
 (2005,'ITEM_CATEGORY','ENDO','内镜检查','Endoscopy',5),
 (2006,'ITEM_CATEGORY','PATH','病理','Pathology',6),
 (2007,'ITEM_CATEGORY','TREAT','一般治疗','General Treatment',7),
 (2008,'ITEM_CATEGORY','REHAB','康复治疗','Rehabilitation',8),
 (2009,'ITEM_CATEGORY','SURGERY','手术','Surgery',9),
 (2010,'ITEM_CATEGORY','ANES','麻醉','Anesthesia',10),
 (2011,'ITEM_CATEGORY','BED_NURSING','床位与护理','Bed & Nursing',11),
 (2012,'ITEM_CATEGORY','CHECKUP','体检服务','Health Check-up',12),
 (2101,'DOSAGE_FORM','TAB','片剂','Tablet',1),(2102,'DOSAGE_FORM','CAP','胶囊剂','Capsule',2),
 (2103,'DOSAGE_FORM','GRA','颗粒剂','Granules',3),(2104,'DOSAGE_FORM','POW','散剂','Powder',4),
 (2105,'DOSAGE_FORM','SOL','口服溶液剂','Oral Solution',5),(2106,'DOSAGE_FORM','SYR','糖浆剂','Syrup',6),
 (2107,'DOSAGE_FORM','INJ','注射剂','Injection',7),(2108,'DOSAGE_FORM','IVF','大容量注射液','Large-volume Infusion',8),
 (2109,'DOSAGE_FORM','OINT','软膏剂','Ointment',9),(2110,'DOSAGE_FORM','LOT','洗剂','Lotion',10),
 (2111,'DOSAGE_FORM','EYE','滴眼剂','Eye Drops',11),(2112,'DOSAGE_FORM','AER','气雾剂','Aerosol',12),
 (2113,'DOSAGE_FORM','SUP','栓剂','Suppository',13),(2114,'DOSAGE_FORM','PAT','贴剂','Patch',14),
 (2115,'DOSAGE_FORM','PIL','丸剂','Pill',15),(2116,'DOSAGE_FORM','HERB','中药饮片','Herbal Pieces',16),
 (2117,'DOSAGE_FORM','HGRA','中药配方颗粒','Herbal Formula Granules',17),
 (2201,'ROUTE','PO','口服','PO (Oral)',1),(2202,'ROUTE','IVGTT','静脉滴注','IV Drip',2),
 (2203,'ROUTE','IV','静脉注射','IV (Intravenous)',3),(2204,'ROUTE','IM','肌内注射','IM (Intramuscular)',4),
 (2205,'ROUTE','H','皮下注射','SC (Subcutaneous)',5),(2206,'ROUTE','ID','皮内注射','ID (Intradermal)',6),
 (2207,'ROUTE','INH','雾化吸入','Inhalation',7),(2208,'ROUTE','SL','舌下含服','Sublingual',8),
 (2209,'ROUTE','PR','直肠给药','Rectal',9),(2210,'ROUTE','TOP','外用','Topical',10),
 (2211,'ROUTE','OD','滴眼','Eye Drops',11),(2212,'ROUTE','NAS','滴鼻','Nasal',12),
 (2213,'ROUTE','GARG','含漱','Gargle',13),(2214,'ROUTE','DECOCT','煎服','Decoction (Oral)',14),
 (2215,'ROUTE','MIX','冲服','Dissolve and Take',15),
 (2301,'FEE_CATEGORY','BED','床位费','Bed Fee',1),(2302,'FEE_CATEGORY','CONSULT','诊察费','Consultation Fee',2),
 (2303,'FEE_CATEGORY','EXAM','检查费','Examination Fee',3),(2304,'FEE_CATEGORY','LAB','化验费','Laboratory Fee',4),
 (2305,'FEE_CATEGORY','TREAT','治疗费','Treatment Fee',5),(2306,'FEE_CATEGORY','SURGERY','手术费','Surgery Fee',6),
 (2307,'FEE_CATEGORY','NURSING','护理费','Nursing Fee',7),(2308,'FEE_CATEGORY','MATERIAL','卫生材料费','Medical Supplies Fee',8),
 (2309,'FEE_CATEGORY','WESTERN','西药费','Western Medicine Fee',9),(2310,'FEE_CATEGORY','PATENT','中成药费','Chinese Patent Medicine Fee',10),
 (2311,'FEE_CATEGORY','HERB','中药饮片费','Chinese Herbal Pieces Fee',11),(2312,'FEE_CATEGORY','GENERAL','一般诊疗费','General Diagnosis & Treatment Fee',12),
 (2313,'FEE_CATEGORY','REG','挂号费','Registration Fee',13),(2314,'FEE_CATEGORY','OTHER','其他费','Other Fees',14),
 (2401,'INSURANCE_CLASS','A','甲类','Class A',1),(2402,'INSURANCE_CLASS','B','乙类','Class B',2),(2403,'INSURANCE_CLASS','C','丙类（自费）','Class C (Self-pay)',3),
 (2501,'SPECIMEN','BLOOD','全血','Whole Blood',1),(2502,'SPECIMEN','SERUM','血清','Serum',2),(2503,'SPECIMEN','PLASMA','血浆','Plasma',3),
 (2504,'SPECIMEN','URINE','尿液','Urine',4),(2505,'SPECIMEN','STOOL','粪便','Stool',5),(2506,'SPECIMEN','SPUTUM','痰液','Sputum',6),
 (2507,'SPECIMEN','SWAB','拭子','Swab',7),(2508,'SPECIMEN','CSF','脑脊液','Cerebrospinal Fluid',8),(2509,'SPECIMEN','TISSUE','组织','Tissue',9),
 (2510,'SPECIMEN','CELL','细胞学标本','Cytology Specimen',10),(2599,'SPECIMEN','OTHER','其他','Other',99),
 (2601,'CODE_SYSTEM','WHO-ICD10','WHO ICD-10','WHO ICD-10',1),
 (2602,'CODE_SYSTEM','ICD10-CN','ICD-10 国家临床版','ICD-10 China Clinical Edition',2),
 (2603,'CODE_SYSTEM','ICD10-NHSA','ICD-10 医保版','ICD-10 NHSA Edition',3),
 (2604,'CODE_SYSTEM','ICD9CM','ICD-9-CM 第三卷','ICD-9-CM Volume 3',4),
 (2605,'CODE_SYSTEM','ICD9CM3-CN','ICD-9-CM-3 国家临床版','ICD-9-CM-3 China Clinical Edition',5),
 (2606,'CODE_SYSTEM','ICD9CM3-NHSA','ICD-9-CM-3 医保版','ICD-9-CM-3 NHSA Edition',6),
 (2607,'CODE_SYSTEM','NHSA-SERVICE','医保医疗服务项目代码','NHSA Medical Service Code',7),
 (2608,'CODE_SYSTEM','NHSA-DRUG','医保药品代码','NHSA Drug Code',8),
 (2609,'CODE_SYSTEM','NHSA-MATERIAL','医保医用耗材代码','NHSA Medical Consumable Code',9),
 (2610,'CODE_SYSTEM','WS364-CV06.00.102','WS 364 用药途径代码','WS 364 Route Code',10);

-- 用法与 WS 364.3 CV06.00.102 用药途径代码的映射（互联互通数据集使用）
INSERT INTO dict_code_map (id, org_id, entity_type, internal_code, code_system, code_version, external_code, external_name, is_default) VALUES
 (3001,1,'ROUTE','PO','WS364-CV06.00.102','2011','1','口服',1),
 (3002,1,'ROUTE','IVGTT','WS364-CV06.00.102','2011','404','静脉注射或静脉滴注',1),
 (3003,1,'ROUTE','IV','WS364-CV06.00.102','2011','404','静脉注射或静脉滴注',1),
 (3004,1,'ROUTE','IM','WS364-CV06.00.102','2011','403','肌内注射',1),
 (3005,1,'ROUTE','H','WS364-CV06.00.102','2011','401','皮下注射',1),
 (3006,1,'ROUTE','ID','WS364-CV06.00.102','2011','402','皮内注射',1),
 (3007,1,'ROUTE','INH','WS364-CV06.00.102','2011','5','吸入',1),
 (3008,1,'ROUTE','SL','WS364-CV06.00.102','2011','3','舌下用药',1),
 (3009,1,'ROUTE','PR','WS364-CV06.00.102','2011','2','直肠用药',1),
 (3010,1,'ROUTE','TOP','WS364-CV06.00.102','2011','612','擦皮肤',1),
 (3011,1,'ROUTE','OD','WS364-CV06.00.102','2011','607','滴眼',1),
 (3012,1,'ROUTE','NAS','WS364-CV06.00.102','2011','608','滴鼻',1),
 (3013,1,'ROUTE','GARG','WS364-CV06.00.102','2011','610','含漱',1),
 (3014,1,'ROUTE','DECOCT','WS364-CV06.00.102','2011','1','口服',1),
 (3015,1,'ROUTE','MIX','WS364-CV06.00.102','2011','1','口服',1);

INSERT INTO dict_frequency (id, org_id, code, name, name_en, times, period_days, exec_times, sort_no) VALUES
 (4001,1,'QD','每日一次','QD (once daily)',1,1,'08:00',1),
 (4002,1,'BID','每日两次','BID (twice daily)',2,1,'08:00,16:00',2),
 (4003,1,'TID','每日三次','TID (three times daily)',3,1,'08:00,12:00,16:00',3),
 (4004,1,'QID','每日四次','QID (four times daily)',4,1,'08:00,12:00,16:00,20:00',4),
 (4005,1,'Q12H','每 12 小时一次','Q12H (every 12 hours)',2,1,'08:00,20:00',5),
 (4006,1,'Q8H','每 8 小时一次','Q8H (every 8 hours)',3,1,'08:00,16:00,24:00',6),
 (4007,1,'Q6H','每 6 小时一次','Q6H (every 6 hours)',4,1,'06:00,12:00,18:00,24:00',7),
 (4008,1,'QN','每晚一次','QN (every night)',1,1,'20:00',8),
 (4009,1,'QOD','隔日一次','QOD (every other day)',1,2,'08:00',9),
 (4010,1,'QW','每周一次','QW (once weekly)',1,7,'08:00',10),
 (4011,1,'ST','立即','STAT',NULL,NULL,NULL,11),
 (4012,1,'PRN','必要时','PRN (as needed)',NULL,NULL,NULL,12),
 (4013,1,'ONCE','一次','Once',1,NULL,NULL,13);

-- ---------- 权限（业务类：医疗字典由信息科/药剂科/物价维护，不属于系统管理员） ----------
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (6000,'catalog',                 '医疗字典',     'Medical Catalogs',      'MENU',  NULL,       NULL,                   'Collection', 70,'BUSINESS'),
 (6001,'catalog:diagnosis',       '诊断字典',     'Diagnoses',             'MENU',  'catalog',  '/catalog/diagnoses',   NULL, 1,'BUSINESS'),
 (6002,'catalog:procedure',       '手术操作',     'Procedures',            'MENU',  'catalog',  '/catalog/procedures',  NULL, 2,'BUSINESS'),
 (6003,'catalog:item',            '诊疗项目',     'Clinical Items',        'MENU',  'catalog',  '/catalog/items',       NULL, 3,'BUSINESS'),
 (6004,'catalog:charge',          '收费项目',     'Charge Items',          'MENU',  'catalog',  '/catalog/charges',     NULL, 4,'BUSINESS'),
 (6005,'catalog:drug',            '药品目录',     'Drugs',                 'MENU',  'catalog',  '/catalog/drugs',       NULL, 5,'BUSINESS'),
 (6006,'catalog:material',        '耗材目录',     'Consumables',           'MENU',  'catalog',  '/catalog/materials',   NULL, 6,'BUSINESS'),
 (6007,'catalog:frequency',       '频次',         'Frequencies',           'MENU',  'catalog',  '/catalog/frequencies', NULL, 7,'BUSINESS'),
 (6008,'catalog:price',           '价格管理',     'Prices',                'MENU',  'catalog',  '/catalog/prices',      NULL, 8,'BUSINESS'),
 (6011,'catalog:diagnosis:edit',  '维护诊断',     'Edit Diagnoses',        'BUTTON','catalog:diagnosis',NULL,NULL,1,'BUSINESS'),
 (6012,'catalog:procedure:edit',  '维护手术操作', 'Edit Procedures',       'BUTTON','catalog:procedure',NULL,NULL,1,'BUSINESS'),
 (6013,'catalog:item:edit',       '维护诊疗项目', 'Edit Clinical Items',   'BUTTON','catalog:item',     NULL,NULL,1,'BUSINESS'),
 (6014,'catalog:charge:edit',     '维护收费项目', 'Edit Charge Items',     'BUTTON','catalog:charge',   NULL,NULL,1,'BUSINESS'),
 (6015,'catalog:drug:edit',       '维护药品',     'Edit Drugs',            'BUTTON','catalog:drug',     NULL,NULL,1,'BUSINESS'),
 (6016,'catalog:material:edit',   '维护耗材',     'Edit Consumables',      'BUTTON','catalog:material', NULL,NULL,1,'BUSINESS'),
 (6017,'catalog:frequency:edit',  '维护频次',     'Edit Frequencies',      'BUTTON','catalog:frequency',NULL,NULL,1,'BUSINESS'),
 (6018,'catalog:price:edit',      '提交调价',     'Submit Price Changes',  'BUTTON','catalog:price',    NULL,NULL,1,'BUSINESS'),
 (6019,'catalog:price:approve',   '审批价格',     'Approve Prices',        'BUTTON','catalog:price',    NULL,NULL,2,'BUSINESS'),
 (6020,'catalog:mapping:edit',    '维护编码映射', 'Edit Code Mappings',    'BUTTON','catalog',          NULL,NULL,9,'BUSINESS');

INSERT INTO sys_role (id, org_id, code, name, name_en, role_kind, builtin, remark) VALUES
 (21, 1, 'CATALOG_ADMIN', '字典维护员', 'Catalog Administrator', 'BUSINESS', 1, '信息科维护医疗字典，可提交调价，不能审批价格');

INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 -- 药库：药品、耗材维护，可提交药品/耗材调价
 (17,'catalog'),(17,'catalog:drug'),(17,'catalog:material'),(17,'catalog:price'),(17,'catalog:drug:edit'),(17,'catalog:material:edit'),(17,'catalog:price:edit'),
 -- 药剂师：查看药品目录
 (16,'catalog'),(16,'catalog:drug'),
 -- 病案质控：维护诊断、手术操作及编码映射
 (18,'catalog'),(18,'catalog:diagnosis'),(18,'catalog:procedure'),(18,'catalog:diagnosis:edit'),(18,'catalog:procedure:edit'),(18,'catalog:mapping:edit'),
 -- 财务：查看目录，审批价格
 (19,'catalog'),(19,'catalog:item'),(19,'catalog:charge'),(19,'catalog:drug'),(19,'catalog:material'),(19,'catalog:price'),(19,'catalog:price:approve'),
 -- 院领导：审批价格
 (20,'catalog'),(20,'catalog:price'),(20,'catalog:price:approve');
-- 字典维护员：全部医疗字典维护 + 提交调价（不含审批，调价与审批分离）
INSERT INTO sys_role_permission (role_id, perm_code)
SELECT 21, code FROM sys_permission WHERE code LIKE 'catalog%' AND code <> 'catalog:price:approve';
