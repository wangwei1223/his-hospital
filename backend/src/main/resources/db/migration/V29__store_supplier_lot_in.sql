-- 1E 第 1 步：药库 / 物资库 —— 供应商、批次库存、采购入库（制单 + 审核两步）。
-- 库房是 org_dept 中 unit_type = WAREHOUSE 的部门；哪个库房管药品、哪个管耗材由参数 sto.drugStores / sto.materialStores 指定。
-- 库存按批次记：同一库房、同一品种、同一批号、同一进价为一个批次行；数量统一用最小单位。

-- ---------------------------------------------------------------- 供应商
CREATE TABLE sto_supplier (
    id              bigint       PRIMARY KEY,
    org_id          bigint       NOT NULL,
    code            varchar(20)  NOT NULL,
    name            varchar(100) NOT NULL,
    pinyin          varchar(100),
    kind            varchar(10)  NOT NULL,                -- DRUG 药品 / MATERIAL 耗材 / BOTH 两者
    credit_code     varchar(30),                          -- 统一社会信用代码
    license_no      varchar(50),                          -- 药品经营许可证 / 医疗器械经营许可证号
    license_expiry  date,                                 -- 许可证有效期至（到期后不能入库）
    contact         varchar(50),
    phone           varchar(30),
    address         varchar(200),
    status          smallint     NOT NULL DEFAULT 1,
    remark          varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_sto_supplier_code ON sto_supplier (org_id, code);

-- ---------------------------------------------------------------- 批次库存
CREATE TABLE sto_stock (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    store_id        bigint        NOT NULL,
    item_kind       varchar(10)   NOT NULL,               -- DRUG / MATERIAL
    item_code       varchar(16)   NOT NULL,
    batch_no        varchar(40)   NOT NULL,               -- 无批号的耗材记为 '-'
    expiry_date     date,
    produce_date    date,
    cost_price      numeric(12,6) NOT NULL,               -- 最小单位进价（包装价÷包装数常除不尽，保留 6 位）
    qty             numeric(14,4) NOT NULL DEFAULT 0,     -- 最小单位
    supplier_id     bigint,
    location        varchar(30),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_sto_stock_lot ON sto_stock (store_id, item_kind, item_code, batch_no, cost_price);
CREATE INDEX idx_sto_stock_item ON sto_stock (store_id, item_kind, item_code);
CREATE INDEX idx_sto_stock_expiry ON sto_stock (store_id, expiry_date);

-- ---------------------------------------------------------------- 库房单据（本步只有 IN 采购入库；出库、退货、报损、盘点在后续步骤加）
CREATE TABLE sto_doc (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    doc_no          varchar(20)   NOT NULL,
    doc_type        varchar(10)   NOT NULL,               -- IN
    store_id        bigint        NOT NULL,
    item_kind       varchar(10)   NOT NULL,               -- DRUG / MATERIAL（一张单只含一类）
    supplier_id     bigint,
    supplier_name   varchar(100),
    target_dept_id  bigint,                               -- 出库 / 领用的对方部门（后续步骤用）
    invoice_no      varchar(50),
    invoice_date    date,
    item_count      integer       NOT NULL DEFAULT 0,
    cost_amount     numeric(12,2) NOT NULL DEFAULT 0,     -- 进价金额
    retail_amount   numeric(12,2) NOT NULL DEFAULT 0,     -- 零售金额（按审核时的现行价）
    status          varchar(10)   NOT NULL,               -- DRAFT 草稿 / SUBMITTED 待审核 / REVIEWED 已审核 / CANCELLED 已作废
    remark          varchar(200),
    maker_id        bigint,
    maker_name      varchar(50),
    submitted_at    timestamp,
    reviewer_id     bigint,
    reviewer_name   varchar(50),
    reviewed_at     timestamp,
    reject_reason   varchar(200),                         -- 最近一次审核退回的原因
    cancel_reason   varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_sto_doc_no ON sto_doc (org_id, doc_no);
CREATE INDEX idx_sto_doc_store ON sto_doc (store_id, doc_type, status, created_at);

CREATE TABLE sto_doc_item (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    doc_id          bigint        NOT NULL,
    line_no         integer       NOT NULL,
    item_kind       varchar(10)   NOT NULL,
    item_code       varchar(16)   NOT NULL,
    item_name       varchar(200)  NOT NULL,
    spec            varchar(100),
    manufacturer    varchar(200),
    unit            varchar(20),                          -- 最小单位
    pack_unit       varchar(20),
    pack_qty        numeric(10,2),
    unit_type       varchar(4)    NOT NULL,               -- PACK 按包装 / BASE 按最小单位
    qty             numeric(14,4) NOT NULL,               -- 录入数量（按 unit_type）
    base_qty        numeric(14,4) NOT NULL,               -- 折算成最小单位
    batch_no        varchar(40)   NOT NULL,
    produce_date    date,
    expiry_date     date,
    cost_price      numeric(12,4) NOT NULL,               -- 录入单价（按 unit_type）
    base_cost       numeric(12,6) NOT NULL,               -- 最小单位进价（包装价÷包装数常除不尽，保留 6 位）
    cost_amount     numeric(12,2) NOT NULL,
    retail_price    numeric(12,4),                        -- 最小单位零售价（审核时取现行价）
    retail_amount   numeric(12,2),
    stock_id        bigint,                               -- 审核后落到的批次
    remark          varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_sto_doc_item_doc ON sto_doc_item (doc_id, line_no);

-- ---------------------------------------------------------------- 库存流水（每个批次每次变动一行）
CREATE TABLE sto_stock_log (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    store_id        bigint        NOT NULL,
    stock_id        bigint        NOT NULL,
    item_kind       varchar(10)   NOT NULL,
    item_code       varchar(16)   NOT NULL,
    batch_no        varchar(40)   NOT NULL,
    change_type     varchar(10)   NOT NULL,               -- IN 采购入库（后续：OUT / RETURN / LOSS / CHECK ...）
    qty_change      numeric(14,4) NOT NULL,
    qty_after       numeric(14,4) NOT NULL,               -- 该批次变动后数量
    cost_price      numeric(12,6) NOT NULL,
    ref_type        varchar(10),
    ref_id          bigint,
    ref_no          varchar(20),
    remark          varchar(200),
    operator_name   varchar(50),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_sto_stock_log_store ON sto_stock_log (store_id, created_at);
CREATE INDEX idx_sto_stock_log_item ON sto_stock_log (store_id, item_kind, item_code, created_at);

-- ---------------------------------------------------------------- 单号 / 参数
INSERT INTO sys_seq (seq_name, prefix, cur_value, width, remark) VALUES
 ('STO_IN_NO',     'CG', 0, 10, '库房采购入库单号'),
 ('SUPPLIER_CODE', 'G',  0, 5,  '供应商编码');

INSERT INTO sys_param (param_key, param_value, value_type, category, name, name_en) VALUES
 ('sto.drugStores',       'K0410', 'STRING', 'STORE', '药品库房（部门编码，逗号分隔）',          'Drug stores (dept codes, comma-separated)'),
 ('sto.materialStores',   'K0411', 'STRING', 'STORE', '耗材库房（部门编码，逗号分隔）',          'Material stores (dept codes, comma-separated)'),
 ('sto.nearExpiryDays',   '180',   'INT',    'STORE', '近效期提醒天数',                          'Near-expiry warning (days)'),
 ('sto.licenseWarnDays',  '30',    'INT',    'STORE', '供应商许可证到期提醒天数',                'Supplier licence expiry warning (days)');

-- ---------------------------------------------------------------- 打印模板：入库单
INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (2901,'PRINT_BIZ_TYPE','STORE_IN','采购入库单','Purchase Receipt',26);

INSERT INTO print_template (id, org_id, code, name, name_en, biz_type, paper_width, paper_height, content, is_default, revision) VALUES
 (30,1,'STORE_IN_DEFAULT','采购入库单（A4 横向）','Purchase Receipt (A4 landscape)','STORE_IN',297,210,
 '{"elements":[{"id":"e1","type":"text","x":9,"y":7,"w":279,"h":8,"text":"{{org.name}} 采 购 入 库 单","fontSize":14,"bold":true,"align":"center"},{"id":"e2","type":"text","x":9,"y":17,"w":279,"h":5,"text":"单号：{{doc.docNo}}   库房：{{doc.storeName}}   供应商：{{doc.supplierName}}   发票号：{{doc.invoiceNo}}   发票日期：{{doc.invoiceDate}}   审核日期：{{doc.reviewedAt}}","fontSize":8.5,"bold":false,"align":"left"},{"id":"e3","type":"table","x":9,"y":23,"w":279,"h":160,"field":"rows","fontSize":7.5,"header":true,"headerHeight":7,"rowHeight":7,"columns":[{"title":"序号","width":9,"text":"{{lineNo}}","align":"center"},{"title":"品名","width":46,"text":"{{itemName}}","align":"left"},{"title":"规格","width":30,"text":"{{spec}}","align":"left"},{"title":"生产厂家","width":38,"text":"{{manufacturer}}","align":"left"},{"title":"单位","width":10,"text":"{{unit}}","align":"center"},{"title":"数量","width":16,"text":"{{qty}}","align":"right"},{"title":"批号","width":24,"text":"{{batchNo}}","align":"center"},{"title":"有效期","width":20,"text":"{{expiryDate}}","align":"center"},{"title":"进价","width":18,"text":"{{costPrice}}","align":"right"},{"title":"进价金额","width":22,"text":"{{costAmount}}","align":"right"},{"title":"零售价","width":20,"text":"{{retailPrice}}","align":"right"},{"title":"零售金额","width":26,"text":"{{retailAmount}}","align":"right"}]},{"id":"e4","type":"text","x":9,"y":186,"w":279,"h":5,"text":"合计：{{doc.itemCount}} 项   进价金额 {{doc.costAmount}}   零售金额 {{doc.retailAmount}}   进销差 {{doc.diffAmount}}","fontSize":8.5,"bold":false,"align":"left"},{"id":"e5","type":"text","x":9,"y":193,"w":279,"h":5,"text":"制单：{{doc.makerName}}        审核：{{doc.reviewerName}}        验收：________        保管：________","fontSize":8.5,"bold":false,"align":"left"},{"id":"e6","type":"text","x":9,"y":201,"w":279,"h":5,"text":"第 {{page}} / {{pages}} 页","fontSize":8,"bold":false,"align":"center"}]}',
 1, 1);

-- ---------------------------------------------------------------- 权限
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (9300,'store',               '库房管理',     'Stores',                 'MENU',  NULL,    NULL,              'Box', 19, 'BUSINESS'),
 (9301,'store:supplier',      '供应商',       'Suppliers',              'MENU',  'store', '/store/suppliers', NULL, 1, 'BUSINESS'),
 (9302,'store:supplier:edit', '维护供应商',   'Edit Suppliers',         'BUTTON','store', NULL,              NULL, 2, 'BUSINESS'),
 (9303,'store:in',            '采购入库',     'Purchase Receipts',      'MENU',  'store', '/store/in',        NULL, 3, 'BUSINESS'),
 (9304,'store:in:edit',       '入库制单',     'Draft Receipts',         'BUTTON','store', NULL,              NULL, 4, 'BUSINESS'),
 (9305,'store:in:review',     '入库审核',     'Approve Receipts',        'BUTTON','store', NULL,              NULL, 5, 'BUSINESS'),
 (9306,'store:stock',         '库房库存',     'Store Stock',            'MENU',  'store', '/store/stock',     NULL, 6, 'BUSINESS');

INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (17,'store'), (17,'store:supplier'), (17,'store:supplier:edit'), (17,'store:in'), (17,'store:in:edit'), (17,'store:in:review'), (17,'store:stock'),
 (19,'store'), (19,'store:supplier'), (19,'store:in'), (19,'store:in:review'), (19,'store:stock'),   -- 财务：核对发票、审核入库
 (20,'store'), (20,'store:supplier'), (20,'store:in'), (20,'store:stock');                          -- 院领导：只看
