-- 医保模拟演示数据（仅开发/演示环境）：可重复执行。
-- 1. 院内字典 → 医保编码映射（SIM 开头的虚构医保码，版本 SIM）
-- 2. 未设置医保类别的收费项目/药品/耗材按固定规则补上甲/乙/丙类（已人工设置的不覆盖）
-- 3. 医保模拟服务的目录与参保人员（虚构人员，身份证号仅校验位合法，不对应真实个人）

-- ---------------------------------------------------------------- 医保类别
UPDATE dict_charge_item SET insurance_class = CASE
        WHEN fee_category = 'CONSULT' AND code <> '90000004' THEN 'A'
        WHEN code = '90000004' THEN 'B'
        WHEN MOD(CAST(code AS bigint), 10) = 9 THEN 'C'
        WHEN MOD(CAST(code AS bigint), 10) IN (3, 7) THEN 'B'
        ELSE 'A' END
 WHERE insurance_class IS NULL AND org_id = 1 AND LENGTH(code) = 8 AND code BETWEEN '90000001' AND '90999999';

UPDATE dict_drug SET insurance_class = CASE
        WHEN code IN ('82000006','82000007','82000009') THEN 'B'
        WHEN code IN ('82000015','82000016') THEN 'C'
        ELSE 'A' END
 WHERE insurance_class IS NULL AND org_id = 1 AND code BETWEEN '82000001' AND '82000016';

UPDATE dict_material SET insurance_class = CASE
        WHEN code IN ('83000003','83000007') THEN 'B'
        WHEN code = '83000008' THEN 'C'
        ELSE 'A' END
 WHERE insurance_class IS NULL AND org_id = 1 AND code BETWEEN '83000001' AND '83000009';

-- ---------------------------------------------------------------- 医保编码映射
INSERT INTO dict_code_map (id, org_id, entity_type, internal_code, code_system, code_version, external_code, external_name, is_default, remark)
SELECT 8600000000000 + CAST(c.code AS bigint), 1, 'CHARGE', c.code, 'NHSA-SERVICE', 'SIM', 'SIMS' || c.code, c.name, 1, '模拟医保码（演示）'
  FROM dict_charge_item c
 WHERE c.org_id = 1 AND c.deleted = 0 AND LENGTH(c.code) = 8 AND c.code BETWEEN '90000001' AND '90999999'
   AND NOT EXISTS (SELECT 1 FROM dict_code_map m WHERE m.org_id = 1 AND m.entity_type = 'CHARGE' AND m.internal_code = c.code
                      AND m.code_system = 'NHSA-SERVICE' AND m.deleted = 0);

INSERT INTO dict_code_map (id, org_id, entity_type, internal_code, code_system, code_version, external_code, external_name, is_default, remark)
SELECT 8600000000000 + CAST(d.code AS bigint), 1, 'DRUG', d.code, 'NHSA-DRUG', 'SIM', 'SIMD' || d.code, d.name, 1, '模拟医保码（演示）'
  FROM dict_drug d
 WHERE d.org_id = 1 AND d.deleted = 0 AND d.code BETWEEN '82000001' AND '82000016'
   AND NOT EXISTS (SELECT 1 FROM dict_code_map m WHERE m.org_id = 1 AND m.entity_type = 'DRUG' AND m.internal_code = d.code
                      AND m.code_system = 'NHSA-DRUG' AND m.deleted = 0);

INSERT INTO dict_code_map (id, org_id, entity_type, internal_code, code_system, code_version, external_code, external_name, is_default, remark)
SELECT 8600000000000 + CAST(t.code AS bigint), 1, 'MATERIAL', t.code, 'NHSA-MATERIAL', 'SIM', 'SIMC' || t.code, t.name, 1, '模拟医保码（演示）'
  FROM dict_material t
 WHERE t.org_id = 1 AND t.deleted = 0 AND t.code BETWEEN '83000001' AND '83000009'
   AND NOT EXISTS (SELECT 1 FROM dict_code_map m WHERE m.org_id = 1 AND m.entity_type = 'MATERIAL' AND m.internal_code = t.code
                      AND m.code_system = 'NHSA-MATERIAL' AND m.deleted = 0);

-- ---------------------------------------------------------------- 医保模拟目录（乙类自付比例：药品 10%、服务 10%、耗材 20%）
INSERT INTO sim_ins_catalog (id, org_id, med_list_codg, name, list_type, chrgitm_lv, selfpay_prop, pric_uplmt_amt)
SELECT 8700000000000 + CAST(c.code AS bigint), 1, 'SIMS' || c.code, c.name, '201',
       CASE c.insurance_class WHEN 'A' THEN '01' WHEN 'B' THEN '02' ELSE '03' END,
       CASE c.insurance_class WHEN 'A' THEN 0 WHEN 'B' THEN 0.10 ELSE 1 END,
       CASE c.code WHEN '90000004' THEN 30 ELSE NULL END
  FROM dict_charge_item c
 WHERE c.org_id = 1 AND c.deleted = 0 AND LENGTH(c.code) = 8 AND c.code BETWEEN '90000001' AND '90999999'
ON CONFLICT (med_list_codg) DO NOTHING;

INSERT INTO sim_ins_catalog (id, org_id, med_list_codg, name, list_type, chrgitm_lv, selfpay_prop, pric_uplmt_amt)
SELECT 8700000000000 + CAST(d.code AS bigint), 1, 'SIMD' || d.code, d.name, '101',
       CASE d.insurance_class WHEN 'A' THEN '01' WHEN 'B' THEN '02' ELSE '03' END,
       CASE d.insurance_class WHEN 'A' THEN 0 WHEN 'B' THEN 0.10 ELSE 1 END, NULL
  FROM dict_drug d
 WHERE d.org_id = 1 AND d.deleted = 0 AND d.code BETWEEN '82000001' AND '82000016'
ON CONFLICT (med_list_codg) DO NOTHING;

INSERT INTO sim_ins_catalog (id, org_id, med_list_codg, name, list_type, chrgitm_lv, selfpay_prop, pric_uplmt_amt)
SELECT 8700000000000 + CAST(t.code AS bigint), 1, 'SIMC' || t.code, t.name, '301',
       CASE t.insurance_class WHEN 'A' THEN '01' WHEN 'B' THEN '02' ELSE '03' END,
       CASE t.insurance_class WHEN 'A' THEN 0 WHEN 'B' THEN 0.20 ELSE 1 END,
       CASE t.code WHEN '83000003' THEN 8 ELSE NULL END
  FROM dict_material t
 WHERE t.org_id = 1 AND t.deleted = 0 AND t.code BETWEEN '83000001' AND '83000009'
ON CONFLICT (med_list_codg) DO NOTHING;

-- ---------------------------------------------------------------- 模拟参保人员（虚构）
INSERT INTO sim_ins_person (id, org_id, psn_no, certno, card_sn, ecard_no, psn_name, gend, brdy, insutype, psn_type, insuplc_admdvs,
                            emp_name, acct_balc, insu_stas, remark) VALUES
 (8800000000001,1,'44030500000000000001','44030519750312901X','SIMCARD000001','SIMEC0000000000000001','张建国','1','1975-03-12','310','11','440305','演示科技有限公司',2580.00,'1','在职职工，个人账户有余额'),
 (8800000000002,1,'44030500000000000002','440305195508209028','SIMCARD000002','SIMEC0000000000000002','李秀英','2','1955-08-20','310','21','440305','演示纺织厂',6320.50,'1','退休职工'),
 (8800000000003,1,'44030500000000000003','440305199011059130','SIMCARD000003','SIMEC0000000000000003','王小明','1','1990-11-05','390','1501','440305',NULL,0.00,'1','城乡居民'),
 (8800000000004,1,'44030500000000000004','440305201206189242','SIMCARD000004','SIMEC0000000000000004','陈思琪','2','2012-06-18','390','1502','440305',NULL,0.00,'1','中小学生'),
 (8800000000005,1,'44030500000000000005','440305198201309351','SIMCARD000005','SIMEC0000000000000005','刘志强','1','1982-01-30','310','11','440305','演示物流有限公司',1200.00,'2','暂停参保：测试参保状态异常'),
 (8800000000006,1,'44030500000000000006','440305198804099461','SIMCARD000006','SIMEC0000000000000006','赵敏','2','1988-04-09','310','11','440305','演示商贸有限公司',0.00,'1','个人账户余额为 0'),
 (8800000000007,1,'44030500000000000007','440305195608154028','SIMCARD000007','SIMEC0000000000000007','周建芳','2','1956-08-15','310','21','440305','演示机械厂',5000.00,'1','退休职工（开发自动化联调专用，测试人员请用其他人员）')
ON CONFLICT (psn_no) DO NOTHING;
