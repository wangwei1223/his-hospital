-- 演示数据：人事排班（OPS-04）。幂等。
-- 内科病区护士长曹红（nurse_hn_nk）增加"护士长"角色（新库由 DemoDataInitializer 创建账号时直接授予）
INSERT INTO sys_user_role (user_id, role_id)
SELECT u.id, 25 FROM sys_user u
WHERE u.username = 'nurse_hn_nk' AND u.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_user_role r WHERE r.user_id = u.id AND r.role_id = 25);

-- 几位演示护士的档案：学历、用工形式、合同、层级；其中一份合同、一张证书即将到期，用于演示预警
INSERT INTO hr_profile (id, org_id, staff_id, education, degree, school, major, grad_date, employ_type, work_start, contract_start, contract_end,
                        title_date, nurse_level)
SELECT v.id, 1, u.staff_id, v.edu, v.deg, v.school, v.major, CAST(v.grad AS date), v.emp, CAST(v.ws AS date), CAST(v.cs AS date),
       CASE WHEN v.ce_days IS NULL THEN NULL ELSE CURRENT_DATE + v.ce_days END, CAST(v.td AS date), v.lvl
FROM (VALUES
  (9660001, 'nurse_hn_nk',  '20', '4', '示例医学院',     '护理学', '2008-07-01', 'FULL', '2008-08-01', '2023-01-01', 20,   '2019-06-01', 'N4'),
  (9660002, 'nurse_ward',   '20', '4', '示例医学院',     '护理学', '2015-07-01', 'FULL', '2015-08-01', '2024-01-01', 730,  '2020-06-01', 'N2'),
  (9660003, 'nurse_wk',     '30', '9',     '示例卫生职业学院', '护理',   '2017-07-01', 'FULL', '2017-08-01', '2024-07-01', 900,  '2021-06-01', 'N2'),
  (9660004, 'nurse_fe',     '30', '9',     '示例卫生职业学院', '助产',   '2019-07-01', 'PART', '2019-08-01', '2025-01-01', 400,  '2022-06-01', 'N1'),
  (9660005, 'nurse_jz',     '30', '9',     '示例卫生职业学院', '护理',   '2021-07-01', 'DISPATCH', '2021-08-01', '2025-08-01', -5, NULL,   'N1'),
  (9660006, 'nurse_triage', '20', '4', '示例医学院',     '护理学', '2016-07-01', 'FULL', '2016-08-01', '2024-01-01', 1000, '2020-06-01', 'N2')
) AS v(id, uname, edu, deg, school, major, grad, emp, ws, cs, ce_days, td, lvl)
JOIN sys_user u ON u.username = v.uname AND u.deleted = 0 AND u.staff_id IS NOT NULL
WHERE NOT EXISTS (SELECT 1 FROM hr_profile p WHERE p.id = v.id OR (p.org_id = 1 AND p.staff_id = u.staff_id));

INSERT INTO hr_cert (id, org_id, staff_id, cert_type, cert_name, cert_no, issuer, issued_on, expires_on)
SELECT v.id, 1, u.staff_id, v.ct, v.cn, v.no, v.iss, CAST(v.io AS date), CASE WHEN v.exp_days IS NULL THEN NULL ELSE CURRENT_DATE + v.exp_days END
FROM (VALUES
  (9660101, 'nurse_hn_nk', 'TRAINING', '护理管理岗位培训合格证', 'DEMO-T-0001', '示例市护理学会', '2022-05-01', 25),
  (9660102, 'nurse_hn_nk', 'TITLE',    '主管护师资格证',        'DEMO-Q-0001', '示例省卫生健康委', '2019-06-01', NULL),
  (9660103, 'nurse_ward',  'TRAINING', 'BLS 基础生命支持证书',  'DEMO-B-0001', '示例市急救中心', '2024-03-01', 430),
  (9660104, 'nurse_jz',    'TRAINING', 'ACLS 高级心血管生命支持', 'DEMO-A-0001', '示例市急救中心', '2023-01-10', -10)
) AS v(id, uname, ct, cn, no, iss, io, exp_days)
JOIN sys_user u ON u.username = v.uname AND u.deleted = 0 AND u.staff_id IS NOT NULL
WHERE NOT EXISTS (SELECT 1 FROM hr_cert c WHERE c.id = v.id);
