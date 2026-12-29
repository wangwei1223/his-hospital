-- 演示数据：设备资产（虚构品牌和序列号）。幂等：按 id / 资产编号判断，已存在的不覆盖（测试人员可能已领用、调拨或报废）。
-- 期初累计折旧按平均年限法算到 2026-11（残值率 5%），所以演示环境从 2026-12 开始计提；
-- ZC0000009009 灭菌器已提足；ZC0000009014 输液泵本月新购在库（次月开始提）；ZC0000009006 监护仪有一张待接单的报修单。
INSERT INTO eqp_asset (id, org_id, asset_no, name, name_en, category_id, model, brand, serial_no, supplier_name, purchase_date, start_date,
                       warranty_until, original_value, residual_rate, life_months, init_dep_amount, init_dep_months, init_dep_period,
                       acc_dep, dep_months, last_dep_period, status, use_dept_id, keeper, location, remark)
SELECT v.id, 1, v.no, v.name, v.en, c.id, v.model, v.brand, v.serial, v.supplier, CAST(v.start AS date), CAST(v.start AS date),
       CAST(v.war AS date), v.val, 0.05, v.life, v.acc, v.months, v.period, v.acc, v.months, v.period, v.status, d.id, v.keeper, v.loc, '演示设备'
FROM (VALUES
 (2995001, 'ZC0000009001', '彩色多普勒超声诊断仪', 'Color Doppler Ultrasound System', 'EQ01', 'DS-US80', '演示医疗', 'US80-23-0315', '演示供应商', '2023-03-15', '2026-03-14', 680000.00, 72, 394777.68, 44, '2026-11', 'IN_USE', 'D0302', '王超', '超声科 1 号诊室'),
 (2995002, 'ZC0000009002', '数字化X射线摄影系统（DR）', 'Digital Radiography System (DR)', 'EQ01', 'DS-DR600', '演示影像', 'DR6-22-0701', '演示供应商', '2022-07-01', '2025-06-30', 1250000.00, 72, 857639.12, 52, '2026-11', 'IN_USE', 'D0301', '赵影', '放射科 DR 室'),
 (2995003, 'ZC0000009003', '全自动生化分析仪', 'Automatic Biochemistry Analyzer', 'EQ02', 'DS-BC400', '演示检验', 'BC4-24-0110', '演示供应商', '2024-01-10', '2027-01-09', 420000.00, 60, 226100.00, 34, '2026-11', 'IN_USE', 'D0300', '孙检', '检验科生化室'),
 (2995004, 'ZC0000009004', '全自动血细胞分析仪', 'Automatic Hematology Analyzer', 'EQ02', 'DS-HA5', '演示检验', 'HA5-24-0520', '演示供应商', '2024-05-20', '2027-05-19', 168000.00, 60, 79800.00, 30, '2026-11', 'IN_USE', 'D0300', '孙检', '检验科临检室'),
 (2995005, 'ZC0000009005', '多参数监护仪', 'Multi-parameter Patient Monitor', 'EQ04', 'DS-PM12', '演示医疗', 'PM12-25-0212A', '演示供应商', '2025-02-12', '2028-02-11', 38000.00, 60, 12635.07, 21, '2026-11', 'IN_USE', 'W0201', '刘婷', '内科病区 3 床'),
 (2995006, 'ZC0000009006', '多参数监护仪', 'Multi-parameter Patient Monitor', 'EQ04', 'DS-PM12', '演示医疗', 'PM12-25-0212B', '演示供应商', '2025-02-12', '2028-02-11', 38000.00, 60, 12635.07, 21, '2026-11', 'IN_USE', 'W0201', '刘婷', '内科病区 5 床'),
 (2995007, 'ZC0000009007', '除颤监护仪', 'Defibrillator Monitor', 'EQ03', 'DS-DF3', '演示急救', 'DF3-23-0901', '演示供应商', '2023-09-01', '2026-08-31', 86000.00, 60, 51743.46, 38, '2026-11', 'IN_USE', 'D0105', '钱急', '急诊抢救室'),
 (2995008, 'ZC0000009008', '麻醉机', 'Anesthesia Machine', 'EQ03', 'DS-AM7', '演示医疗', 'AM7-22-1118', '演示供应商', '2022-11-18', '2025-11-17', 360000.00, 60, 273600.00, 48, '2026-11', 'IN_USE', 'D0304', '周麻', '1 号手术间'),
 (2995009, 'ZC0000009009', '脉动真空灭菌器', 'Pulsating Vacuum Sterilizer', 'EQ05', 'DS-SV360', '演示消毒', 'SV360-19-0601', '演示供应商', '2019-06-01', NULL, 120000.00, 72, 114000.00, 72, '2026-11', 'IN_USE', 'D0304', '周麻', '消毒供应间'),
 (2995010, 'ZC0000009010', '十二导心电图机', '12-lead Electrocardiograph', 'EQ06', 'DS-ECG12', '演示医疗', 'ECG12-24-0808', '演示供应商', '2024-08-08', '2026-08-07', 26000.00, 60, 11115.09, 27, '2026-11', 'IN_USE', 'D0303', '吴功', '心电图室'),
 (2995011, 'ZC0000009011', '台式计算机', 'Desktop Computer', 'EQ07', 'DS-PC5', '演示电子', 'PC5-25-0630', '演示供应商', '2025-06-30', '2028-06-29', 5200.00, 72, 1166.37, 17, '2026-11', 'IN_USE', 'C0500', NULL, '门诊收费 1 号窗'),
 (2995012, 'ZC0000009012', '激光打印机', 'Laser Printer', 'EQ08', 'DS-LP2', '演示电子', 'LP2-25-0630', '演示供应商', '2025-06-30', '2026-06-29', 2600.00, 72, 583.27, 17, '2026-11', 'IN_USE', 'C0500', NULL, '门诊收费 1 号窗'),
 (2995013, 'ZC0000009013', '电动护理床', 'Electric Nursing Bed', 'EQ09', 'DS-NB3', '演示家具', 'NB3-24-0301', '演示供应商', '2024-03-01', '2026-02-28', 15000.00, 180, 2533.44, 32, '2026-11', 'IN_USE', 'W0202', NULL, '外科病区 12 床'),
 (2995014, 'ZC0000009014', '输液泵', 'Infusion Pump', 'EQ04', 'DS-IP1', '演示医疗', 'IP1-26-1205', '演示供应商', '2026-12-05', '2029-12-04', 9800.00, 60, 0.00, 0, NULL, 'IDLE', NULL, NULL, '设备科库房')
) AS v(id, no, name, en, cat, model, brand, serial, supplier, start, war, val, life, acc, months, period, status, dept, keeper, loc)
JOIN eqp_category c ON c.org_id = 1 AND c.code = v.cat
LEFT JOIN org_dept d ON d.org_id = 1 AND d.code = v.dept
WHERE NOT EXISTS (SELECT 1 FROM eqp_asset a WHERE a.id = v.id OR (a.org_id = 1 AND a.asset_no = v.no));

-- 建卡记录（期初导入）
INSERT INTO eqp_move (id, org_id, asset_id, move_type, to_dept_id, to_keeper, move_date, remark, operator_name)
SELECT a.id + 1000, 1, a.id, 'IMPORT', a.use_dept_id, a.keeper, a.start_date, '演示期初', '系统'
FROM eqp_asset a
WHERE a.id BETWEEN 2995001 AND 2995014
  AND NOT EXISTS (SELECT 1 FROM eqp_move m WHERE m.id = a.id + 1000);

-- 一张待接单的报修单（内科病区监护仪）
INSERT INTO eqp_repair (id, org_id, repair_no, asset_id, dept_id, status, urgent, fault_desc, contact, reporter_name, reported_at)
SELECT 2995501, 1, 'WX0000009001', a.id, a.use_dept_id, 'REPORTED', 0, '血氧模块读数偶尔跳变，重新插拔探头后恢复', '内科病区护士站', '刘婷',
       CURRENT_TIMESTAMP
FROM eqp_asset a
WHERE a.id = 2995006 AND a.status = 'IN_USE'
  AND NOT EXISTS (SELECT 1 FROM eqp_repair r WHERE r.id = 2995501 OR (r.org_id = 1 AND r.repair_no = 'WX0000009001'));

UPDATE eqp_asset SET repairing = 1
WHERE id = 2995006 AND repairing = 0
  AND EXISTS (SELECT 1 FROM eqp_repair r WHERE r.asset_id = 2995006 AND r.status IN ('REPORTED', 'REPAIRING') AND r.deleted = 0);
