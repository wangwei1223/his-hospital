-- 1F 第 5 步：人事排班（OPS-04）
-- 人员档案：在组织机构人员（org_staff，含职称、执业证书）之外，补充学历、用工形式、合同期、护士层级、各类证书，合同与证书到期预警。
-- 护士排班：班次定义；按科室（病区、急诊等）按周排班，护士长编辑草稿、发布后护士可见；冲突（同一时段两个班、请假又上班）禁止，
-- 人数不足、休息不足、周工时超标给出提醒。医生出诊排班见 OPD-01。

-- ---------------------------------------------------------------- 角色
INSERT INTO sys_role (id, org_id, code, name, name_en, role_kind, builtin, remark) VALUES
 (25, 1, 'NURSE_HEAD', '护士长',   'Head Nurse',   'BUSINESS', 1, '本科室护士排班（与病区护士角色同时授予）'),
 (26, 1, 'HR',         '人事专员', 'HR Officer',   'BUSINESS', 1, '人员档案、证书与合同到期、查看全院排班');

-- ---------------------------------------------------------------- 菜单与权限
INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (9640, 'hr',              '人事排班',         'HR & Rostering',          'MENU',   NULL,        NULL,          'Calendar', 41, 'BUSINESS'),
 (9641, 'hr:profile',      '人员档案',         'Staff Profiles',           'MENU',   'hr',        '/hr/profile', NULL,       1,  'BUSINESS'),
 (9642, 'hr:profile:edit', '人员档案 · 维护',  'Staff Files · Edit',      'BUTTON', 'hr:profile', NULL,         NULL,       1,  'BUSINESS'),
 (9643, 'hr:roster',       '护士排班',         'Nurse Rostering',         'MENU',   'hr',        '/hr/roster',  NULL,       2,  'BUSINESS'),
 (9644, 'hr:roster:edit',  '护士排班 · 编排',  'Nurse Rostering · Edit',  'BUTTON', 'hr:roster', NULL,          NULL,       1,  'BUSINESS'),
 (9645, 'hr:shift:edit',   '班次设置',         'Shift Settings',          'BUTTON', 'hr:roster', NULL,          NULL,       2,  'BUSINESS');

INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (26, 'hr'), (26, 'hr:profile'), (26, 'hr:profile:edit'), (26, 'hr:roster'), (26, 'hr:shift:edit'),
 (25, 'hr'), (25, 'hr:roster'), (25, 'hr:roster:edit'), (25, 'hr:shift:edit'),
 (15, 'hr'), (15, 'hr:roster'),
 (14, 'hr'), (14, 'hr:roster'),
 (20, 'hr'), (20, 'hr:profile'), (20, 'hr:roster');

-- ---------------------------------------------------------------- 参数
INSERT INTO sys_param (param_key, param_value, value_type, category, name, name_en) VALUES
 ('hr.warnDays',     '30', 'INT', 'HR', '合同、证书到期预警天数', 'Days before contract / certificate expiry to warn'),
 ('hr.maxWeekHours', '40', 'INT', 'HR', '每周工时上限（超出提醒）', 'Weekly working hours limit (warn when exceeded)'),
 ('hr.minRestHours', '8',  'INT', 'HR', '两个班之间最少休息小时数（不足提醒）', 'Minimum rest hours between shifts (warn when shorter)');

-- ---------------------------------------------------------------- 字典
INSERT INTO dict_type (type_code, name, name_en, standard_ref, editable, sort_no) VALUES
 ('HR_EDUCATION',   '学历',     'Education',        'GB/T 4658', 1, 400),
 ('HR_DEGREE',      '学位',     'Degree',           'GB/T 6864', 1, 401),
 ('HR_EMPLOY_TYPE', '用工形式', 'Employment Type',  NULL,        1, 402),
 ('HR_CERT_TYPE',   '证书类别', 'Certificate Type', NULL,        1, 403),
 ('HR_NURSE_LEVEL', '护士层级', 'Nurse Level',      NULL,        1, 404);
INSERT INTO dict_item (id, type_code, item_code, name, name_en, sort_no) VALUES
 (4801,'HR_EDUCATION','10','研究生','Postgraduate',1),
 (4802,'HR_EDUCATION','20','大学本科','Bachelor''s',2),
 (4803,'HR_EDUCATION','30','大学专科','Associate',3),
 (4804,'HR_EDUCATION','40','中等专科','Secondary Vocational',4),
 (4805,'HR_EDUCATION','90','其他','Other',9),
 (4811,'HR_DEGREE','2','博士','Doctorate',1),
 (4812,'HR_DEGREE','3','硕士','Master''s',2),
 (4813,'HR_DEGREE','4','学士','Bachelor''s',3),
 (4814,'HR_DEGREE','9','无','None',9),
 (4821,'HR_EMPLOY_TYPE','FULL','全职合同','Full-time Contract',1),
 (4822,'HR_EMPLOY_TYPE','PART','兼职','Part-time',2),
 (4823,'HR_EMPLOY_TYPE','REHIRE','退休返聘','Rehired Retiree',3),
 (4824,'HR_EMPLOY_TYPE','MULTI','多点执业','Multi-site Practice',4),
 (4825,'HR_EMPLOY_TYPE','DISPATCH','劳务派遣','Agency Staff',5),
 (4826,'HR_EMPLOY_TYPE','INTERN','实习 / 规培','Intern / Resident Trainee',6),
 (4831,'HR_CERT_TYPE','PRACTICE','执业证书','Practising Certificate',1),
 (4832,'HR_CERT_TYPE','QUALIFICATION','资格证书','Qualification Certificate',2),
 (4833,'HR_CERT_TYPE','TITLE','职称证书','Professional Title Certificate',3),
 (4834,'HR_CERT_TYPE','POST','岗位证书','Post Certificate',4),
 (4835,'HR_CERT_TYPE','TRAINING','培训合格证','Training Certificate',5),
 (4836,'HR_CERT_TYPE','OTHER','其他','Other',9),
 (4841,'HR_NURSE_LEVEL','N0','N0','N0',1),
 (4842,'HR_NURSE_LEVEL','N1','N1','N1',2),
 (4843,'HR_NURSE_LEVEL','N2','N2','N2',3),
 (4844,'HR_NURSE_LEVEL','N3','N3','N3',4),
 (4845,'HR_NURSE_LEVEL','N4','N4','N4',5);

-- ---------------------------------------------------------------- 人员档案
CREATE TABLE hr_profile (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    staff_id        bigint        NOT NULL,
    education       varchar(8),
    degree          varchar(8),
    school          varchar(100),
    major           varchar(100),
    grad_date       date,
    employ_type     varchar(16),
    work_start      date,                       -- 参加工作日期
    contract_start  date,
    contract_end    date,
    title_date      date,                       -- 现职称取得日期
    nurse_level     varchar(8),
    remark          varchar(500),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_hr_profile_staff ON hr_profile (org_id, staff_id);

CREATE TABLE hr_cert (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    staff_id        bigint        NOT NULL,
    cert_type       varchar(16)   NOT NULL,
    cert_name       varchar(100),
    cert_no         varchar(64),
    issuer          varchar(100),
    issued_on       date,
    expires_on      date,                       -- 空 = 长期有效
    remark          varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_hr_cert_staff ON hr_cert (org_id, staff_id);

-- ---------------------------------------------------------------- 排班
CREATE TABLE hr_shift (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    code            varchar(8)    NOT NULL,     -- 编码（字母数字）
    abbr            varchar(4)    NOT NULL,     -- 排班表中显示的简称（中文）
    abbr_en         varchar(4),                 -- 英文简称
    name            varchar(30)   NOT NULL,
    name_en         varchar(60),
    kind            varchar(8)    NOT NULL,     -- WORK 上班 / REST 休息 / LEAVE 请假
    start_time      varchar(5),                 -- HH:mm；结束早于开始表示跨午夜
    end_time        varchar(5),
    hours           numeric(4,2)  NOT NULL DEFAULT 0,
    color           varchar(16),
    min_staff       integer       NOT NULL DEFAULT 0,   -- 每科室每天最少人数（0 = 不检查）
    sort_no         integer       NOT NULL DEFAULT 0,
    status          smallint      NOT NULL DEFAULT 1,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_hr_shift_code ON hr_shift (org_id, code);

CREATE TABLE hr_roster_week (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    dept_id         bigint        NOT NULL,
    week_start      date          NOT NULL,     -- 周一
    status          varchar(16)   NOT NULL,     -- DRAFT / PUBLISHED
    published_at    timestamp,
    published_name  varchar(50),
    remark          varchar(200),
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_hr_roster_week ON hr_roster_week (org_id, dept_id, week_start);

CREATE TABLE hr_roster_item (
    id              bigint        PRIMARY KEY,
    org_id          bigint        NOT NULL,
    dept_id         bigint        NOT NULL,
    week_start      date          NOT NULL,
    duty_date       date          NOT NULL,
    staff_id        bigint        NOT NULL,
    shift_id        bigint        NOT NULL,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_hr_roster_item_week ON hr_roster_item (org_id, dept_id, week_start);
CREATE INDEX idx_hr_roster_item_staff ON hr_roster_item (org_id, staff_id, duty_date);

-- 默认班次（可在界面修改）
INSERT INTO hr_shift (id, org_id, code, abbr, abbr_en, name, name_en, kind, start_time, end_time, hours, color, min_staff, sort_no) VALUES
 (9650, 1, 'A',  '白', 'A',  '白班',   'Day',            'WORK',  '08:00', '16:00', 8, '#409EFF', 2, 1),
 (9651, 1, 'P',  '小', 'P',  '小夜',   'Evening',        'WORK',  '16:00', '00:00', 8, '#E6A23C', 1, 2),
 (9652, 1, 'N',  '大', 'N',  '大夜',   'Night',          'WORK',  '00:00', '08:00', 8, '#7B61FF', 1, 3),
 (9653, 1, 'D',  '办', 'D',  '办公班', 'Office',         'WORK',  '08:00', '17:30', 8, '#67C23A', 0, 4),
 (9654, 1, 'R',  '休', 'R',  '休息',   'Off',            'REST',  NULL,    NULL,    0, '#909399', 0, 5),
 (9655, 1, 'AL', '年', 'AL', '年假',   'Annual Leave',   'LEAVE', NULL,    NULL,    0, '#F56C6C', 0, 6),
 (9656, 1, 'SL', '病', 'SL', '病假',   'Sick Leave',     'LEAVE', NULL,    NULL,    0, '#F56C6C', 0, 7),
 (9657, 1, 'PL', '事', 'PL', '事假',   'Personal Leave', 'LEAVE', NULL,    NULL,    0, '#F56C6C', 0, 8);
