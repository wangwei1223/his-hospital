-- 演示诊室（幂等：按 id 补建，已存在的不改）
INSERT INTO opd_room (id, org_id, dept_id, code, name, name_en, location, sort_no, status)
SELECT v.id, 1, v.dept_id, v.code, v.name, v.name_en, v.location, v.sort_no, 1
FROM (VALUES
  (9101, 100, 'R0101', '内科1诊室',   'Internal Medicine Room 1', '门诊楼二层 201', 1),
  (9102, 100, 'R0102', '内科2诊室',   'Internal Medicine Room 2', '门诊楼二层 202', 2),
  (9103, 101, 'R0103', '外科诊室',    'Surgery Room',             '门诊楼一层 105', 3),
  (9104, 102, 'R0104', '妇产科诊室',  'Obstetrics & Gynecology Room', '门诊楼三层 301', 4),
  (9105, 103, 'R0105', '儿科诊室',    'Pediatrics Room',          '门诊楼一层 110', 5),
  (9106, 104, 'R0106', '中医科诊室',  'TCM Room',                 '门诊楼三层 305', 6),
  (9107, 105, 'R0107', '急诊诊室',    'Emergency Room',           '急诊楼一层',     7),
  (9108, 106, 'R0108', '康复科诊室',  'Rehabilitation Room',      '门诊楼四层 401', 8),
  (9109, 107, 'R0109', '五官科诊室',  'ENT & Eye Room',           '门诊楼三层 310', 9)
) AS v(id, dept_id, code, name, name_en, location, sort_no)
WHERE NOT EXISTS (SELECT 1 FROM opd_room r WHERE r.id = v.id);
