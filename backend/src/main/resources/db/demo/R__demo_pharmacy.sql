-- 演示数据：药房期初库存（幂等）。门诊药房 P0400 放西药、中成药；中药房 P0402 放中药饮片、配方颗粒；住院药房 P0401 同门诊药房备一份。
-- 主键按药品主键推算（药品主键 * 10 + 药房序号），重复执行不会重复插入；已有库存（发药、入库后）不覆盖。
-- 少数药品库存偏低，便于演示预警与"库存不足禁止签发"。

INSERT INTO pha_stock (id, org_id, pharmacy_id, drug_code, qty, location, low_limit)
SELECT d.id * 10, 1, 400, d.code,
       CASE d.code WHEN '82000006' THEN 10 WHEN '82000007' THEN 5 ELSE d.pack_qty * 20 END,
       'A-' || substr(d.code, 6, 3), d.pack_qty * 3
FROM dict_drug d
WHERE d.org_id = 1 AND d.deleted = 0 AND d.id < 100000000 AND d.drug_category IN ('WESTERN', 'PATENT')
  AND NOT EXISTS (SELECT 1 FROM pha_stock s WHERE s.org_id = 1 AND s.pharmacy_id = 400 AND s.drug_code = d.code);

INSERT INTO pha_stock (id, org_id, pharmacy_id, drug_code, qty, location, low_limit)
SELECT d.id * 10 + 1, 1, 401, d.code, d.pack_qty * 30, 'B-' || substr(d.code, 6, 3), d.pack_qty * 5
FROM dict_drug d
WHERE d.org_id = 1 AND d.deleted = 0 AND d.id < 100000000 AND d.drug_category IN ('WESTERN', 'PATENT')
  AND NOT EXISTS (SELECT 1 FROM pha_stock s WHERE s.org_id = 1 AND s.pharmacy_id = 401 AND s.drug_code = d.code);

INSERT INTO pha_stock (id, org_id, pharmacy_id, drug_code, qty, location, low_limit)
SELECT d.id * 10 + 2, 1, 402, d.code,
       CASE WHEN d.code = (SELECT min(x.code) FROM dict_drug x WHERE x.org_id = 1 AND x.deleted = 0 AND x.id < 100000000
                                                            AND x.drug_category = 'HERB_PIECE') THEN 150 ELSE 3000 END,
       CASE WHEN d.drug_category = 'HERB_PIECE' THEN 'Z-' ELSE 'K-' END || substr(d.code, 6, 3), 300
FROM dict_drug d
WHERE d.org_id = 1 AND d.deleted = 0 AND d.id < 100000000 AND d.drug_category IN ('HERB_PIECE', 'HERB_GRANULE')
  AND NOT EXISTS (SELECT 1 FROM pha_stock s WHERE s.org_id = 1 AND s.pharmacy_id = 402 AND s.drug_code = d.code);

-- 期初流水（每条库存一行，已有的不重复）
INSERT INTO pha_stock_log (id, org_id, pharmacy_id, drug_code, change_type, qty_change, qty_after, remark, operator_name)
SELECT s.id + 5, 1, s.pharmacy_id, s.drug_code, 'INIT', s.qty, s.qty, '期初库存（演示数据）', '系统'
FROM pha_stock s
WHERE s.org_id = 1 AND s.id < 1000000000 AND s.pharmacy_id IN (400, 401, 402)
  AND NOT EXISTS (SELECT 1 FROM pha_stock_log l WHERE l.id = s.id + 5);

-- 1E：药房库存按批次管理。没有批次的演示库存补一个“期初”批次（新库上 V30 先于本脚本执行）。
INSERT INTO pha_stock_lot (id, org_id, pharmacy_id, drug_code, batch_no, cost_price, qty, source)
SELECT s.id, s.org_id, s.pharmacy_id, s.drug_code, 'INIT', 0, s.qty, 'INIT'
FROM pha_stock s
WHERE s.deleted = 0 AND s.qty > 0
  AND NOT EXISTS (SELECT 1 FROM pha_stock_lot l WHERE l.pharmacy_id = s.pharmacy_id AND l.drug_code = s.drug_code AND l.deleted = 0);

-- 1E 第 3 步：没有批次的流水（期初流水）归入期初批次（新库上 V31 先于本脚本执行）。
UPDATE pha_stock_log SET
  lot_id = (SELECT t.id FROM pha_stock_lot t WHERE t.pharmacy_id = pha_stock_log.pharmacy_id AND t.drug_code = pha_stock_log.drug_code
            AND t.batch_no = 'INIT' AND t.cost_price = 0),
  batch_no = 'INIT'
WHERE lot_id IS NULL
  AND EXISTS (SELECT 1 FROM pha_stock_lot t WHERE t.pharmacy_id = pha_stock_log.pharmacy_id AND t.drug_code = pha_stock_log.drug_code
              AND t.batch_no = 'INIT' AND t.cost_price = 0);
