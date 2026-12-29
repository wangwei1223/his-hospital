-- 1F 第 6 步：离线应急（EMG-01..04）
-- 应急服务器与主系统用同一程序、同一套表结构：应急服务器上 emg_snap_* 存主系统快照，emg_patient/visit/bill 存应急期间业务；
-- 主系统上 emg_patient/visit/bill 存回传的数据（src_id 为应急服务器上的原 ID），入账后建档、扣库存、计入收入。

-- ---------------------------------------------------------------- 菜单与权限
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (9700, 'emg',                '应急管理',          'Emergency Fallback',          'MENU',   NULL,        NULL,            'Warning',     42, 'BUSINESS'),
 (9701, 'emg:admin',          '应急回传与对账',     'Upload & Reconcile',          'MENU',   'emg',       '/emg/admin',    NULL,          1,  'BUSINESS'),
 (9702, 'emg:admin:post',     '应急回传 · 入账',    'Upload & Reconcile · Post',   'BUTTON', 'emg:admin', NULL,            NULL,          1,  'BUSINESS'),
 (9710, 'emg:local',          '应急业务',          'Emergency Operations',        'MENU',   NULL,        NULL,            'FirstAidKit', 43, 'BUSINESS'),
 (9711, 'emg:local:reg',      '应急挂号',          'Emergency Registration',      'MENU',   'emg:local', '/emg/reg',      NULL,          1,  'BUSINESS'),
 (9712, 'emg:local:charge',   '应急收费',          'Emergency Billing',           'MENU',   'emg:local', '/emg/charge',   NULL,          2,  'BUSINESS'),
 (9713, 'emg:local:dispense', '应急发药',          'Emergency Dispensing',        'MENU',   'emg:local', '/emg/dispense', NULL,          3,  'BUSINESS'),
 (9714, 'emg:local:upload',   '同步与上传',        'Sync & Upload',               'MENU',   'emg:local', '/emg/upload',   NULL,          4,  'BUSINESS');

INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (11, 'emg:local'), (11, 'emg:local:reg'), (11, 'emg:local:charge'), (11, 'emg:local:upload'),
 (14, 'emg:local'), (14, 'emg:local:reg'),
 (16, 'emg:local'), (16, 'emg:local:dispense'),
 (19, 'emg'), (19, 'emg:admin'), (19, 'emg:admin:post'),
 (22, 'emg'), (22, 'emg:admin'), (22, 'emg:admin:post'),
 (20, 'emg'), (20, 'emg:admin');

-- 应急单据号：YJ（收费）/ YG（挂号）+ 服务器编码 + 6 位流水，由程序拼接
INSERT INTO sys_seq (seq_name, prefix, cur_value, width, remark) VALUES
 ('EMG_BILL', '', 0, 6, '应急收费单号流水'),
 ('EMG_VISIT', '', 0, 6, '应急挂号流水'),
 ('EMG_BATCH', '', 0, 4, '应急上传批次流水');

-- ---------------------------------------------------------------- 同步 / 上传日志（两端共用）
CREATE TABLE emg_sync_log (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    kind            varchar(24)   NOT NULL,   -- SNAPSHOT_SERVED 主系统下发快照 / SNAPSHOT_PULLED 应急拉取 / UPLOAD_SENT 应急上传 / UPLOAD_RECEIVED 主系统接收
    server_code     varchar(8),
    ok              smallint      NOT NULL,
    generated_at    timestamp,                -- 快照生成时刻
    counts          varchar(500),
    message         varchar(500),
    client_ip       varchar(64),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_emg_sync_log_kind ON emg_sync_log (kind, created_at);

-- ---------------------------------------------------------------- 快照（只在应急服务器上有数据；每次同步整表替换，是缓存不是业务数据）
CREATE TABLE emg_snap_dept (
    id bigint PRIMARY KEY, code varchar(32), name varchar(100) NOT NULL, name_en varchar(200), unit_type varchar(16), parent_id bigint
);
CREATE TABLE emg_snap_staff (
    id bigint PRIMARY KEY, code varchar(32), name varchar(50) NOT NULL, name_en varchar(100), dept_id bigint, staff_type varchar(16), title_code varchar(16)
);
CREATE TABLE emg_snap_dict (
    id bigint PRIMARY KEY, type_code varchar(50) NOT NULL, item_code varchar(50) NOT NULL, name varchar(100) NOT NULL, name_en varchar(200), sort_no integer
);
CREATE TABLE emg_snap_item (
    id bigint PRIMARY KEY, item_type varchar(16) NOT NULL, code varchar(32) NOT NULL, name varchar(200) NOT NULL, name_en varchar(300),
    pinyin varchar(200), spec varchar(100), unit varchar(20), fee_category varchar(16), drug_category varchar(16), qty_decimals integer,
    price numeric(12,4) NOT NULL
);
CREATE UNIQUE INDEX uk_emg_snap_item ON emg_snap_item (item_type, code);
CREATE TABLE emg_snap_stock (
    id bigint PRIMARY KEY, pharmacy_id bigint NOT NULL, drug_code varchar(32) NOT NULL, qty numeric(14,4) NOT NULL
);
CREATE UNIQUE INDEX uk_emg_snap_stock ON emg_snap_stock (pharmacy_id, drug_code);
CREATE TABLE emg_snap_patient (
    id bigint PRIMARY KEY, patient_no varchar(32), name varchar(50) NOT NULL, pinyin varchar(100), gender_code varchar(8), birth_date date,
    id_no_hash varchar(128), phone_hash varchar(128), id_no_masked varchar(32), phone_masked varchar(32), insurance_no varchar(64),
    allergy smallint NOT NULL DEFAULT 0, temporary smallint NOT NULL DEFAULT 0
);
CREATE INDEX idx_emg_snap_patient_id ON emg_snap_patient (id_no_hash);
CREATE INDEX idx_emg_snap_patient_phone ON emg_snap_patient (phone_hash);
CREATE INDEX idx_emg_snap_patient_no ON emg_snap_patient (patient_no);
CREATE TABLE emg_snap_schedule (
    id bigint PRIMARY KEY, dept_id bigint NOT NULL, doctor_id bigint, work_date date NOT NULL, period varchar(8), start_time varchar(5),
    end_time varchar(5), clinic_type varchar(16), charge_item_code varchar(32), fee numeric(12,2), capacity integer, used integer, status varchar(16)
);

-- ---------------------------------------------------------------- 应急业务（应急服务器产生；主系统存回传数据）
CREATE TABLE emg_patient (
    id                  bigint        PRIMARY KEY,
    org_id              bigint        NOT NULL,
    server_code         varchar(8)    NOT NULL,
    src_id              bigint,                    -- 主系统：应急服务器上的原 ID
    batch_id            bigint,                    -- 主系统：首次回传的批次
    main_patient_id     bigint,                    -- 应急时从主索引选中的患者
    name                varchar(50)   NOT NULL,
    gender_code         varchar(8),
    birth_date          date,
    id_no_enc           varchar(256),
    id_no_hash          varchar(128),
    phone_enc           varchar(256),
    phone_hash          varchar(128),
    resolve_action      varchar(8),                -- 主系统：LINK 关联已有 / NEW 新建
    resolved_patient_id bigint,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_emg_patient_src ON emg_patient (server_code, src_id);
CREATE INDEX idx_emg_patient_main ON emg_patient (main_patient_id);

CREATE TABLE emg_visit (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    server_code     varchar(8)    NOT NULL,
    src_id          bigint,
    batch_id        bigint,
    visit_no        varchar(32)   NOT NULL,
    patient_id      bigint        NOT NULL,        -- emg_patient.id
    dept_id         bigint        NOT NULL,
    doctor_id       bigint,
    schedule_id     bigint,
    clinic_type     varchar(16),
    visit_at        timestamp     NOT NULL,
    operator_id     bigint,
    operator_name   varchar(50),
    status          varchar(16)   NOT NULL,        -- VALID / CANCELLED（挂号费退费）
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_emg_visit_no ON emg_visit (server_code, visit_no);

CREATE TABLE emg_bill (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    server_code     varchar(8)    NOT NULL,
    src_id          bigint,
    batch_id        bigint,
    bill_no         varchar(32)   NOT NULL,
    patient_id      bigint        NOT NULL,        -- emg_patient.id
    visit_id        bigint,                        -- emg_visit.id
    dept_id         bigint,                        -- 开单科室（挂号科室）
    doctor_id       bigint,
    total           numeric(12,2) NOT NULL,
    pay_method      varchar(16)   NOT NULL,        -- CASH / MOBILE / CARD / OTHER
    pay_ref         varchar(64),
    status          varchar(16)   NOT NULL,        -- PAID / REFUNDED
    paid_at         timestamp     NOT NULL,
    cashier_id      bigint,
    cashier_name    varchar(50),
    refunded_at     timestamp,
    refund_by_name  varchar(50),
    refund_reason   varchar(200),
    dispense_status varchar(16)   NOT NULL,        -- NONE 无药品 / PENDING 待发药 / DONE 已发
    upload_status   varchar(16)   NOT NULL,        -- 应急服务器：LOCAL / UPLOADED；主系统：RECEIVED
    uploaded_at     timestamp,
    post_status     varchar(16),                   -- 主系统：PENDING / POSTED
    posted_at       timestamp,
    posted_by_name  varchar(50),
    checksum        varchar(64),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_emg_bill_no ON emg_bill (server_code, bill_no);
CREATE INDEX idx_emg_bill_paid ON emg_bill (paid_at);
CREATE INDEX idx_emg_bill_batch ON emg_bill (batch_id);

CREATE TABLE emg_bill_item (
    id                bigint        PRIMARY KEY,
    org_id            bigint        NOT NULL,
    src_id            bigint,
    bill_id           bigint        NOT NULL,
    kind              varchar(8)    NOT NULL,      -- REG 挂号费 / CHARGE 收费项目 / DRUG 药品
    item_code         varchar(32)   NOT NULL,
    item_name         varchar(200)  NOT NULL,
    item_name_en      varchar(300),
    spec              varchar(100),
    unit              varchar(20),
    fee_category      varchar(16),
    price             numeric(12,4) NOT NULL,
    qty               numeric(12,4) NOT NULL,
    amount            numeric(12,2) NOT NULL,
    pharmacy_id       bigint,
    dispensed         smallint      NOT NULL DEFAULT 0,
    dispensed_at      timestamp,
    dispensed_by_name varchar(50),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_emg_bill_item_bill ON emg_bill_item (bill_id);

CREATE TABLE emg_batch (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    server_code     varchar(8)    NOT NULL,
    batch_no        varchar(40)   NOT NULL,
    bill_count      integer       NOT NULL,
    paid_amount     numeric(12,2) NOT NULL,        -- 本批已收（不含已退）
    refund_amount   numeric(12,2) NOT NULL,        -- 本批已退
    issued_count    integer,                       -- 上传时应急服务器累计开出的收费单数
    bill_min        varchar(32),
    bill_max        varchar(32),
    status          varchar(16)   NOT NULL,        -- 应急：SENT；主系统：RECEIVED / POSTED
    sent_at         timestamp,
    uploader_name   varchar(50),
    received_at     timestamp,
    posted_at       timestamp,
    posted_by_name  varchar(50),
    message         varchar(500),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_emg_batch_no ON emg_batch (server_code, batch_no);

-- 应急端申报：上传时应急服务器全部收费单按收费员 × 支付方式的汇总（对账基准）
CREATE TABLE emg_manifest (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    batch_id        bigint        NOT NULL,
    cashier_id      bigint,
    cashier_name    varchar(50),
    pay_method      varchar(16)   NOT NULL,
    paid_count      integer       NOT NULL,
    paid_amount     numeric(12,2) NOT NULL,
    refund_count    integer       NOT NULL,
    refund_amount   numeric(12,2) NOT NULL,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_emg_manifest_batch ON emg_manifest (batch_id);
