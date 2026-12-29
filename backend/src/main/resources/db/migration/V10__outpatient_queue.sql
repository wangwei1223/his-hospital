-- 1B-2：分诊叫号（OPD-04）：诊室、签到、候诊队列、叫号、过号、复呼、叫号屏
-- 仅使用 PostgreSQL 与人大金仓共同支持的语法

-- 诊室（叫号屏显示"请到 X 诊室就诊"）
CREATE TABLE opd_room (
    id          bigint       PRIMARY KEY,
    org_id      bigint       NOT NULL,
    dept_id     bigint       NOT NULL,
    code        varchar(20)  NOT NULL,
    name        varchar(50)  NOT NULL,
    name_en     varchar(100),
    location    varchar(100),
    sort_no     integer      NOT NULL DEFAULT 0,
    status      smallint     NOT NULL DEFAULT 1,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_opd_room_code ON opd_room (org_id, code) WHERE deleted = 0;

ALTER TABLE opd_schedule_template ADD COLUMN room_id bigint;
ALTER TABLE opd_schedule ADD COLUMN room_id bigint;

-- 就诊状态增加：WAITING 候诊（已签到）/ CALLED 已叫号 / MISSED 过号；
-- 接诊、完成等状态在医生站阶段加入
ALTER TABLE opd_visit ADD COLUMN checked_in_at timestamp;
ALTER TABLE opd_visit ADD COLUMN checked_in_by bigint;
ALTER TABLE opd_visit ADD COLUMN sort_key      bigint;          -- 候诊排序：按时到达 = 序号×1000；过号重排、优先插队另算
ALTER TABLE opd_visit ADD COLUMN priority      smallint NOT NULL DEFAULT 0;   -- 1 优先（老人、急症等，护士标记）
ALTER TABLE opd_visit ADD COLUMN called_at     timestamp;
ALTER TABLE opd_visit ADD COLUMN call_count    integer  NOT NULL DEFAULT 0;
ALTER TABLE opd_visit ADD COLUMN missed_at     timestamp;
CREATE INDEX idx_opd_visit_queue ON opd_visit (schedule_id, status, sort_key);

-- 叫号记录：叫号屏只读这张表（患者姓名入表时已脱敏），不读患者档案
CREATE TABLE opd_call (
    id           bigint       PRIMARY KEY,
    org_id       bigint       NOT NULL,
    visit_id     bigint       NOT NULL,
    schedule_id  bigint       NOT NULL,
    dept_id      bigint       NOT NULL,
    room_id      bigint,
    room_name    varchar(50),
    room_name_en varchar(100),
    queue_no     integer      NOT NULL,
    name_masked  varchar(50)  NOT NULL,
    kind         varchar(10)  NOT NULL,     -- CALL 叫号 / RECALL 复呼
    called_at    timestamp    NOT NULL,
    called_by    bigint,
    created_by bigint, created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by bigint, updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted smallint NOT NULL DEFAULT 0, version integer NOT NULL DEFAULT 0
);
CREATE INDEX idx_opd_call_dept_time ON opd_call (dept_id, called_at);

INSERT INTO sys_param (param_key, param_value, value_type, category, name, name_en) VALUES
 ('opd.checkInRequired',   'true', 'BOOL', 'SYSTEM', '挂号后须到分诊台签到才进入候诊队列', 'Patients must check in at triage before joining the queue'),
 ('opd.missedRejoinAfter', '3',    'INT',  'SYSTEM', '过号或迟到患者重新签到后，排在几位候诊患者之后', 'Missed or late patients rejoin after this many waiting patients'),
 ('opd.emergencyDeptCodes', 'D0105', 'STRING', 'SYSTEM', '急诊科室编码（多个用逗号分隔），排班默认急诊号', 'Emergency department codes (comma-separated); sessions default to emergency registration');

-- 叫号屏专用角色：只能看叫号屏（大屏电脑用此类账号登录）
INSERT INTO sys_role (id, org_id, code, name, name_en, role_kind, builtin, remark) VALUES
 (23, 1, 'QUEUE_SCREEN', '叫号屏', 'Queue Screen', 'BUSINESS', 1, '候诊区叫号屏终端登录用，只能查看叫号屏');

INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (8006,'opd:triage', '分诊叫号', 'Triage & Queue', 'MENU', 'opd', '/opd/triage', NULL, 5,'BUSINESS'),
 (8007,'opd:screen', '叫号屏',   'Queue Screen',   'MENU', 'opd', '/opd/screen', NULL, 6,'BUSINESS');

INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (14,'opd:triage'),(14,'opd:screen'),
 (22,'opd:screen'),
 (23,'opd'),(23,'opd:screen');
