-- 1F 第 2 步：运营管理 · 经营报表（OPS-05）
-- 门急诊量、住院量、床位使用率、平均住院日、次均费用、收入构成（药占比、耗占比等），按科室、医生、病区分析。

INSERT INTO sys_permission (id, code, name, name_en, perm_type, parent_code, path, icon, sort_no, grant_kind) VALUES
 (9602, 'ops:report', '经营报表', 'Operations Reports', 'MENU', 'ops', '/ops/report', NULL, 2, 'BUSINESS');

INSERT INTO sys_role_permission (role_id, perm_code) VALUES
 (19, 'ops:report'), (20, 'ops:report');

INSERT INTO sys_param (param_key, param_value, value_type, category, name, name_en) VALUES
 ('ops.emergencyDepts', 'D0105', 'STRING', 'OPS', '急诊科室（部门编码，逗号分隔；这些科室的挂号计为急诊人次，急诊号别也计入）',
  'Emergency departments (dept codes, comma-separated; their registrations count as emergency visits, as do emergency-type registrations)');

CREATE INDEX idx_ipd_admission_admitted ON ipd_admission (admitted_at);
CREATE INDEX idx_ipd_bed_stay_time ON ipd_bed_stay (start_at, end_at);
