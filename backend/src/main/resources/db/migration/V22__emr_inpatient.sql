-- 1D 第 1 步：住院病历文书（EMR-03/04）与上级医师审签
-- 文书关联住院记录；新增状态 PENDING_SIGN（待审签）：住院医师提交须审签的文书后由主治及以上医师审阅签名，审签前可修改（留痕）或退回。

ALTER TABLE emr_document ADD COLUMN admission_id bigint;
ALTER TABLE emr_document ADD COLUMN dept_id bigint;              -- 书写时患者所在科室（住院病历 = 住院科室；审签按科室）
ALTER TABLE emr_document ADD COLUMN record_at timestamp;         -- 记录时间（病程记录按此排序，书写时限按此判断）
ALTER TABLE emr_document ADD COLUMN author_title varchar(8);     -- 书写医师职称代码（GB/T 8561）
ALTER TABLE emr_document ADD COLUMN signer_id bigint;            -- 审签医师（用户 ID）
ALTER TABLE emr_document ADD COLUMN signer_name varchar(50);
ALTER TABLE emr_document ADD COLUMN signer_title varchar(8);
ALTER TABLE emr_document ADD COLUMN signed_at timestamp;
ALTER TABLE emr_document ADD COLUMN sign_comment varchar(500);   -- 审签退回意见
CREATE INDEX idx_emr_document_admission ON emr_document (admission_id, doc_type);
CREATE INDEX idx_emr_document_sign ON emr_document (status, dept_id);
COMMENT ON COLUMN emr_document.status IS 'DRAFT 书写中 / PENDING_SIGN 待上级医师审签 / SUBMITTED 已完成（锁定）';

UPDATE sys_permission SET name = '病历书写', name_en = 'Medical Records' WHERE code = 'emr:write';

INSERT INTO sys_param (param_key, param_value, value_type, category, name, name_en) VALUES
 ('emr.signDocTypes', 'ADMISSION_RECORD,FIRST_COURSE,WARD_ROUND,TRANSFER_NOTE,DISCHARGE_RECORD,DEATH_RECORD', 'STRING', 'SYSTEM',
  '需上级医师审签的住院文书类型（逗号分隔）', 'Inpatient record types that need countersignature by a senior physician (comma-separated)'),
 ('emr.signMinTitle', '233', 'STRING', 'SYSTEM',
  '审签医师最低职称（231 主任 / 232 副主任 / 233 主治）；低于此职称的医师书写上述文书须审签',
  'Minimum title to countersign (231 chief / 232 associate chief / 233 attending); records by physicians below it need countersignature');
