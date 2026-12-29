-- 1E 第 3 步：发药 / 退药按批次追溯。
-- 发药流水记下发药明细（门诊处方明细 / 住院领药明细），退药按该明细实际发出的批次退回原批次。
-- 批次管理之前的流水全部归入“期初”批次，使每个批次的数量都能由流水累加得到（库存对账依据）。

ALTER TABLE pha_stock_log ADD COLUMN item_id bigint;   -- 发药明细 id；退药行记原发药明细
CREATE INDEX idx_pha_stock_log_item ON pha_stock_log (item_id);
CREATE INDEX idx_pha_stock_log_lot ON pha_stock_log (lot_id);
CREATE INDEX idx_pha_stock_log_ref ON pha_stock_log (ref_type, ref_id);

-- 已用完（数量 0）的库存行也补一个期初批次，承接它的历史流水
INSERT INTO pha_stock_lot (id, org_id, pharmacy_id, drug_code, batch_no, cost_price, qty, source)
SELECT s.id, s.org_id, s.pharmacy_id, s.drug_code, 'INIT', 0, 0, 'INIT'
FROM pha_stock s
WHERE s.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM pha_stock_lot l WHERE l.pharmacy_id = s.pharmacy_id AND l.drug_code = s.drug_code AND l.batch_no = 'INIT')
  AND NOT EXISTS (SELECT 1 FROM pha_stock_lot l WHERE l.id = s.id);

UPDATE pha_stock_log SET
  lot_id = (SELECT t.id FROM pha_stock_lot t WHERE t.pharmacy_id = pha_stock_log.pharmacy_id AND t.drug_code = pha_stock_log.drug_code
            AND t.batch_no = 'INIT' AND t.cost_price = 0),
  batch_no = 'INIT'
WHERE lot_id IS NULL;
