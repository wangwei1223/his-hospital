-- 演示数据：库房供应商（虚构企业）。幂等：按编码判断，已存在的不覆盖（测试人员可能改过）。
-- G9001～G9003 正常；G9004 许可证临近到期（演示提醒）；G9005 许可证已过期（演示不能入库）。
INSERT INTO sto_supplier (id, org_id, code, name, pinyin, kind, credit_code, license_no, license_expiry, contact, phone, address, status, remark)
SELECT v.id, 1, v.code, v.name, v.pinyin, v.kind, v.credit, v.lic, CAST(v.exp AS date), v.contact, v.phone, v.addr, 1, '演示供应商（虚构）'
FROM (VALUES
 (2990001, 'G9001', '康衡医药有限公司',       'KHYYYXGS',   'DRUG',     '91440300DEMO00001X', '粤AA7550001', '2029-12-31', '林可', '0755-80000001', '演示市康衡路 1 号'),
 (2990002, 'G9002', '瑞禾医疗器械有限公司',   'RHYLQXYXGS', 'MATERIAL', '91440300DEMO00002X', '粤深食药监械经营许20290002号', '2029-06-30', '周宁', '0755-80000002', '演示市瑞禾路 2 号'),
 (2990003, 'G9003', '安和医药供应链有限公司', 'AHYYGYLYXGS','BOTH',     '91440300DEMO00003X', '粤AA7550003', '2028-12-31', '吴迪', '0755-80000003', '演示市安和大道 3 号'),
 (2990004, 'G9004', '泰清药业有限公司',       'TQYYYXGS',   'DRUG',     '91440300DEMO00004X', '粤AA7550004', '2027-01-10', '郑原', '0755-80000004', '演示市泰清街 4 号'),
 (2990005, 'G9005', '旧城医药有限公司',       'JCYYYXGS',   'DRUG',     '91440300DEMO00005X', '粤AA7550005', '2026-06-30', '何川', '0755-80000005', '演示市旧城路 5 号')
) AS v(id, code, name, pinyin, kind, credit, lic, exp, contact, phone, addr)
WHERE NOT EXISTS (SELECT 1 FROM sto_supplier s WHERE s.org_id = 1 AND s.code = v.code);

-- 1E 第 4 步：库存上下限（最小单位）。药库 K0410、物资库 K0411 的几个常用品种；演示库房初始无库存，因此都会进入低库存预警和采购建议。
-- 幂等：已有设置（可能被测试人员改过）不覆盖；品种或库房不存在时跳过。
INSERT INTO sto_item_limit (id, org_id, store_id, item_kind, item_code, low_limit, high_limit)
SELECT v.id, 1, d.id, v.kind, v.code, v.low, v.high
FROM (VALUES
 (2991001, 'K0410', 'DRUG',     '82000003', 300,  900),
 (2991002, 'K0410', 'DRUG',     '82000109', 120,  600),
 (2991003, 'K0410', 'DRUG',     '82000101', 500,  2000),
 (2991004, 'K0410', 'DRUG',     '82000138', 240,  960),
 (2991005, 'K0410', 'DRUG',     '82000134', 900,  3600),
 (2991011, 'K0411', 'MATERIAL', '83000001', 200,  1000),
 (2991012, 'K0411', 'MATERIAL', '83000002', 100,  500)
) AS v(id, dept, kind, code, low, high)
JOIN org_dept d ON d.code = v.dept AND d.org_id = 1
WHERE NOT EXISTS (SELECT 1 FROM sto_item_limit l WHERE l.store_id = d.id AND l.item_kind = v.kind AND l.item_code = v.code)
  AND NOT EXISTS (SELECT 1 FROM sto_item_limit l WHERE l.id = v.id)
  AND ((v.kind = 'DRUG' AND EXISTS (SELECT 1 FROM dict_drug x WHERE x.code = v.code))
    OR (v.kind = 'MATERIAL' AND EXISTS (SELECT 1 FROM dict_material x WHERE x.code = v.code)));
