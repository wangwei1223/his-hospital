-- 规则英文名与界面文书类型一致：首次病程记录 = Initial Progress Note
UPDATE emr_qc_rule SET name_en = 'Initial progress note within 8 h of admission' WHERE code = 'T_FIRST_COURSE';
UPDATE emr_qc_rule SET name_en = 'Initial progress note: differential diagnosis required' WHERE code = 'F_FC_DIFF';
UPDATE emr_qc_rule SET name_en = 'Initial progress note: treatment plan required' WHERE code = 'F_FC_PLAN';
