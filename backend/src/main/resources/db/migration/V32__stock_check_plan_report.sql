-- 1E 第 4 步：按批次盘点（药库 / 药房，制单 + 审核，不冻结库存，审核时按"实盘 − 账面"调整）、库存上下限与预警、
-- 采购计划（按下限生成建议，审核后入库单引用）、调价损益（调价生效时按各库房 / 药房结存计算）、进销存汇总（按流水计算，无新表）。

-- ---------------------------------------------------------------- 盘点单（药库与药房共用：dept_kind STORE 库房 / PHARMACY 药房）
CREATE TABLE sto_check (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    check_no        varchar(20)   NOT NULL,
    dept_kind       varchar(10)   NOT NULL,               -- STORE / PHARMACY
    dept_id         bigint        NOT NULL,               -- 库房或药房（部门 id）
    item_kind       varchar(10)   NOT NULL,               -- DRUG / MATERIAL（药房只有 DRUG）
    scope           varchar(10)   NOT NULL,               -- ALL 全盘 / PART 抽盘
    status          varchar(10)   NOT NULL,               -- DRAFT 盘点中 / SUBMITTED 待审核 / REVIEWED 已审核 / CANCELLED 已作废
    item_count      integer       NOT NULL DEFAULT 0,
    counted_count   integer       NOT NULL DEFAULT 0,     -- 已录实盘数的行数
    diff_count      integer       NOT NULL DEFAULT 0,     -- 有差异的行数
    gain_cost       numeric(12,2) NOT NULL DEFAULT 0,     -- 盘盈进价金额
    loss_cost       numeric(12,2) NOT NULL DEFAULT 0,     -- 盘亏进价金额（正数）
    gain_retail     numeric(12,2) NOT NULL DEFAULT 0,
    loss_retail     numeric(12,2) NOT NULL DEFAULT 0,
    remark          varchar(200),
    maker_id        bigint,
    maker_name      varchar(50),
    submitted_at    timestamp,
    reviewer_id     bigint,
    reviewer_name   varchar(50),
    reviewed_at     timestamp,
    reject_reason   varchar(200),
    cancel_reason   varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_sto_check_no ON sto_check (org_id, check_no);
CREATE INDEX idx_sto_check_dept ON sto_check (dept_kind, dept_id, status, created_at);

CREATE TABLE sto_check_item (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    check_id        bigint        NOT NULL,
    line_no         integer       NOT NULL,
    lot_id          bigint        NOT NULL,               -- 库房批次 sto_stock.id 或药房批次 pha_stock_lot.id
    item_code       varchar(16)   NOT NULL,
    item_name       varchar(200)  NOT NULL,
    spec            varchar(100),
    manufacturer    varchar(200),
    unit            varchar(20),
    pack_unit       varchar(20),
    pack_qty        numeric(10,2),
    batch_no        varchar(40)   NOT NULL,
    expiry_date     date,
    location        varchar(30),
    cost_price      numeric(12,6) NOT NULL,               -- 最小单位进价
    retail_price    numeric(12,4),                        -- 最小单位零售价（生成时取现行价，审核时再取一次）
    book_qty        numeric(14,4) NOT NULL,               -- 生成盘点单时的账面数（最小单位）
    actual_qty      numeric(14,4),                        -- 实盘数（未录入为空）
    diff_qty        numeric(14,4),                        -- 实盘 − 账面
    cost_amount     numeric(12,2),                        -- 差异进价金额（带符号）
    retail_amount   numeric(12,2),
    remark          varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_sto_check_item ON sto_check_item (check_id, line_no);

-- ---------------------------------------------------------------- 库存上下限（库房按品种；药房沿用 pha_stock.low_limit）
CREATE TABLE sto_item_limit (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    store_id        bigint        NOT NULL,
    item_kind       varchar(10)   NOT NULL,
    item_code       varchar(16)   NOT NULL,
    low_limit       numeric(14,4),                        -- 下限（最小单位），低于下限预警并进入采购建议
    high_limit      numeric(14,4),                        -- 上限（最小单位），采购建议补到上限；超过上限提示超储
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_sto_item_limit ON sto_item_limit (store_id, item_kind, item_code);

-- ---------------------------------------------------------------- 采购计划
CREATE TABLE sto_plan (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    plan_no         varchar(20)   NOT NULL,
    store_id        bigint        NOT NULL,
    item_kind       varchar(10)   NOT NULL,
    status          varchar(10)   NOT NULL,               -- DRAFT / SUBMITTED / REVIEWED 已审核（采购中）/ DONE 已到齐 / CLOSED 已关闭 / CANCELLED 已作废
    item_count      integer       NOT NULL DEFAULT 0,
    est_amount      numeric(12,2) NOT NULL DEFAULT 0,     -- 预计金额（按预计进价）
    remark          varchar(200),
    maker_id        bigint,
    maker_name      varchar(50),
    submitted_at    timestamp,
    reviewer_id     bigint,
    reviewer_name   varchar(50),
    reviewed_at     timestamp,
    reject_reason   varchar(200),
    cancel_reason   varchar(200),
    closed_name     varchar(50),
    closed_at       timestamp,
    close_reason    varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_sto_plan_no ON sto_plan (org_id, plan_no);
CREATE INDEX idx_sto_plan_store ON sto_plan (store_id, status, created_at);

CREATE TABLE sto_plan_item (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    plan_id         bigint        NOT NULL,
    line_no         integer       NOT NULL,
    item_code       varchar(16)   NOT NULL,
    item_name       varchar(200)  NOT NULL,
    spec            varchar(100),
    manufacturer    varchar(200),
    unit            varchar(20),
    pack_unit       varchar(20),
    pack_qty        numeric(10,2),
    unit_type       varchar(4)    NOT NULL,               -- PACK / BASE
    qty             numeric(14,4) NOT NULL,
    base_qty        numeric(14,4) NOT NULL,
    est_price       numeric(12,4),                        -- 预计进价（按 unit_type）
    est_amount      numeric(12,2),
    supplier_id     bigint,
    supplier_name   varchar(100),
    stock_qty       numeric(14,4),                        -- 制单时的库存、在途、药房待发请领、上下限（最小单位，供审核参考）
    on_order_qty    numeric(14,4),
    demand_qty      numeric(14,4),
    low_limit       numeric(14,4),
    high_limit      numeric(14,4),
    remark          varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_sto_plan_item ON sto_plan_item (plan_id, line_no);

ALTER TABLE sto_doc ADD COLUMN plan_id bigint;                     -- IN：引用的采购计划
CREATE INDEX idx_sto_doc_plan ON sto_doc (plan_id);

-- ---------------------------------------------------------------- 调价损益（每条生效的药品 / 耗材新价格一行，按库房 / 药房分行）
CREATE TABLE sto_price_adj (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    price_id        bigint        NOT NULL,               -- 生效的新价格 dict_price.id
    item_kind       varchar(10)   NOT NULL,
    item_code       varchar(16)   NOT NULL,
    item_name       varchar(200)  NOT NULL,
    spec            varchar(100),
    unit            varchar(20),
    old_price       numeric(12,4) NOT NULL,               -- 最小单位零售价
    new_price       numeric(12,4) NOT NULL,
    effective_at    timestamp     NOT NULL,
    total_qty       numeric(14,4) NOT NULL,               -- 生效时全院结存（最小单位）
    amount          numeric(12,2) NOT NULL,               -- 损益 =（新价 − 原价）× 结存，正为增值
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_sto_price_adj ON sto_price_adj (price_id);
CREATE INDEX idx_sto_price_adj_time ON sto_price_adj (effective_at);

CREATE TABLE sto_price_adj_item (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    adj_id          bigint        NOT NULL,
    dept_kind       varchar(10)   NOT NULL,               -- STORE / PHARMACY
    dept_id         bigint        NOT NULL,
    qty             numeric(14,4) NOT NULL,
    amount          numeric(12,2) NOT NULL,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_sto_price_adj_item ON sto_price_adj_item (adj_id);

-- ---------------------------------------------------------------- 单号
INSERT INTO sys_seq (seq_name, prefix, cur_value, width, remark) VALUES
 ('STO_CHECK_NO', 'PC', 0, 10, '批次盘点单号（药库 / 药房）'),
 ('STO_PLAN_NO',  'JH', 0, 10, '采购计划单号');

-- ---------------------------------------------------------------- 打印：盘点表、采购计划
INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (2903,'PRINT_BIZ_TYPE','STORE_CHECK','盘点表','Stocktaking Sheet',28),
 (2904,'PRINT_BIZ_TYPE','STORE_PLAN','采购计划','Purchase Plan',29);

INSERT INTO print_template (id, org_id, code, name, name_en, biz_type, paper_width, paper_height, content, is_default, revision) VALUES
 (32,1,'STORE_CHECK_DEFAULT','盘点表（A4 横向）','Stocktaking Sheet (A4 landscape)','STORE_CHECK',297,210,
 '{"elements":[{"id":"e1","type":"text","x":9,"y":7,"w":279,"h":8,"text":"{{org.name}} {{doc.title}}","fontSize":14,"bold":true,"align":"center"},{"id":"e2","type":"text","x":9,"y":17,"w":279,"h":5,"text":"单号：{{doc.checkNo}}   盘点部门：{{doc.deptName}}   范围：{{doc.scope}}   状态：{{doc.status}}   日期：{{doc.date}}","fontSize":8.5,"bold":false,"align":"left"},{"id":"e3","type":"table","x":9,"y":23,"w":279,"h":160,"field":"rows","fontSize":7.5,"header":true,"headerHeight":7,"rowHeight":7,"columns":[{"title":"序号","width":9,"text":"{{lineNo}}","align":"center"},{"title":"品名","width":52,"text":"{{itemName}}","align":"left"},{"title":"规格","width":32,"text":"{{spec}}","align":"left"},{"title":"单位","width":10,"text":"{{unit}}","align":"center"},{"title":"批号","width":28,"text":"{{batchNo}}","align":"center"},{"title":"有效期","width":20,"text":"{{expiryDate}}","align":"center"},{"title":"货位","width":18,"text":"{{location}}","align":"center"},{"title":"账面数","width":20,"text":"{{bookQty}}","align":"right"},{"title":"实盘数","width":20,"text":"{{actualQty}}","align":"right"},{"title":"差异","width":18,"text":"{{diffQty}}","align":"right"},{"title":"差异进价金额","width":24,"text":"{{costAmount}}","align":"right"},{"title":"备注","width":28,"text":"{{remark}}","align":"left"}]},{"id":"e4","type":"text","x":9,"y":186,"w":279,"h":5,"text":"合计：{{doc.itemCount}} 项，有差异 {{doc.diffCount}} 项   盘盈进价 {{doc.gainCost}}   盘亏进价 {{doc.lossCost}}   盘盈零售 {{doc.gainRetail}}   盘亏零售 {{doc.lossRetail}}","fontSize":8.5,"bold":false,"align":"left"},{"id":"e5","type":"text","x":9,"y":193,"w":279,"h":5,"text":"盘点人：{{doc.makerName}}        复核人：                审核：{{doc.reviewerName}}","fontSize":8.5,"bold":false,"align":"left"},{"id":"e6","type":"text","x":9,"y":201,"w":279,"h":5,"text":"第 {{page}} / {{pages}} 页","fontSize":8,"bold":false,"align":"center"}]}',
 1, 1),
 (33,1,'STORE_PLAN_DEFAULT','采购计划（A4 横向）','Purchase Plan (A4 landscape)','STORE_PLAN',297,210,
 '{"elements":[{"id":"e1","type":"text","x":9,"y":7,"w":279,"h":8,"text":"{{org.name}} {{doc.title}}","fontSize":14,"bold":true,"align":"center"},{"id":"e2","type":"text","x":9,"y":17,"w":279,"h":5,"text":"单号：{{doc.planNo}}   库房：{{doc.storeName}}   状态：{{doc.status}}   日期：{{doc.date}}","fontSize":8.5,"bold":false,"align":"left"},{"id":"e3","type":"table","x":9,"y":23,"w":279,"h":160,"field":"rows","fontSize":7.5,"header":true,"headerHeight":7,"rowHeight":7,"columns":[{"title":"序号","width":9,"text":"{{lineNo}}","align":"center"},{"title":"品名","width":55,"text":"{{itemName}}","align":"left"},{"title":"规格","width":34,"text":"{{spec}}","align":"left"},{"title":"生产厂家","width":40,"text":"{{manufacturer}}","align":"left"},{"title":"单位","width":12,"text":"{{unit}}","align":"center"},{"title":"数量","width":18,"text":"{{qty}}","align":"right"},{"title":"预计单价","width":20,"text":"{{estPrice}}","align":"right"},{"title":"预计金额","width":24,"text":"{{estAmount}}","align":"right"},{"title":"供应商","width":45,"text":"{{supplierName}}","align":"left"},{"title":"备注","width":22,"text":"{{remark}}","align":"left"}]},{"id":"e4","type":"text","x":9,"y":186,"w":279,"h":5,"text":"合计：{{doc.itemCount}} 项   预计金额 {{doc.estAmount}}   {{doc.remark}}","fontSize":8.5,"bold":false,"align":"left"},{"id":"e5","type":"text","x":9,"y":193,"w":279,"h":5,"text":"制单：{{doc.makerName}}        审核：{{doc.reviewerName}}","fontSize":8.5,"bold":false,"align":"left"},{"id":"e6","type":"text","x":9,"y":201,"w":279,"h":5,"text":"第 {{page}} / {{pages}} 页","fontSize":8,"bold":false,"align":"center"}]}',
 1, 1);

-- ---------------------------------------------------------------- 权限
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (9313,'store:check',          '库房盘点',   'Store Stocktaking',     'MENU',  'store', '/store/check',  NULL, 13, 'BUSINESS'),
 (9314,'store:check:edit',     '盘点制单',   'Draft Stocktaking',     'BUTTON','store', NULL,            NULL, 14, 'BUSINESS'),
 (9315,'store:check:review',   '盘点审核',   'Approve Stocktaking',   'BUTTON','store', NULL,            NULL, 15, 'BUSINESS'),
 (9316,'store:plan',           '采购计划',   'Purchase Plans',        'MENU',  'store', '/store/plan',   NULL, 16, 'BUSINESS'),
 (9317,'store:plan:edit',      '计划制单 / 上下限','Draft Plans & Stock Limits','BUTTON','store', NULL,  NULL, 17, 'BUSINESS'),
 (9318,'store:plan:review',    '计划审核',   'Approve Plans',         'BUTTON','store', NULL,            NULL, 18, 'BUSINESS'),
 (9319,'store:alert',          '库存预警',   'Stock Alerts',          'MENU',  'store', '/store/alerts', NULL, 19, 'BUSINESS'),
 (9320,'store:report',         '进销存与调价','Stock Reports',        'MENU',  'store', '/store/report', NULL, 20, 'BUSINESS'),
 (9009,'pharmacy:check',       '药房盘点',   'Pharmacy Stocktaking',  'MENU',  'pharmacy', '/pharmacy/check',  NULL, 11, 'BUSINESS'),
 (9010,'pharmacy:check:review','盘点审核',   'Approve Stocktaking',   'BUTTON','pharmacy', NULL,               NULL, 12, 'BUSINESS'),
 (9011,'pharmacy:report',      '药房进销存', 'Pharmacy Stock Report', 'MENU',  'pharmacy', '/pharmacy/report', NULL, 13, 'BUSINESS');

INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (17,'store:check'), (17,'store:check:edit'), (17,'store:check:review'), (17,'store:plan'), (17,'store:plan:edit'), (17,'store:alert'), (17,'store:report'),
 (19,'store:check'), (19,'store:check:review'), (19,'store:plan'), (19,'store:plan:review'), (19,'store:alert'), (19,'store:report'),
 (20,'store:check'), (20,'store:plan'), (20,'store:plan:review'), (20,'store:alert'), (20,'store:report'),
 (16,'pharmacy:check'), (16,'pharmacy:check:review'), (16,'pharmacy:report');
