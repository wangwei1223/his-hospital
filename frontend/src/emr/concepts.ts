/**
 * 病历数据元（原型）。conceptId 是结构化数据的键，服务端按它提取、质控按它检查。
 * 正式版需逐项对应 WS 445《电子病历基本数据集》的数据元标识符（DE 编码）——由病案科评审后补充到 wsCode。
 */
export type ConceptType = 'text' | 'number' | 'select' | 'checkbox' | 'date'
export interface Concept {
  id: string
  zh: string
  en: string
  type: ConceptType
  valueSets?: { code: string; zh: string; en: string }[]
  required?: boolean
  min?: number
  max?: number
  precision?: number
  unit?: string
  /** 由系统填入，医生不可编辑（患者信息、医师签名等） */
  auto?: boolean
  wsCode?: string
}

const yn = [{ code: '0', zh: '无', en: 'No' }, { code: '1', zh: '有', en: 'Yes' }]

export const CONCEPTS: Concept[] = [
  { id: 'HOSPITAL_NAME', zh: '医院名称', en: 'Hospital', type: 'text', auto: true },
  { id: 'PATIENT_NAME', zh: '姓名', en: 'Name', type: 'text', auto: true },
  { id: 'PATIENT_GENDER', zh: '性别', en: 'Sex', type: 'text', auto: true },
  { id: 'PATIENT_AGE', zh: '年龄', en: 'Age', type: 'text', auto: true },
  { id: 'PATIENT_NO', zh: '病历号', en: 'Record No.', type: 'text', auto: true },
  { id: 'DEPT_NAME', zh: '科室', en: 'Department', type: 'text', auto: true },
  { id: 'VISIT_TIME', zh: '就诊时间', en: 'Visit time', type: 'date', auto: true },
  { id: 'CHIEF_COMPLAINT', zh: '主诉', en: 'Chief complaint', type: 'text', required: true },
  { id: 'PRESENT_ILLNESS', zh: '现病史', en: 'History of present illness', type: 'text', required: true },
  { id: 'PAST_HISTORY', zh: '既往史', en: 'Past history', type: 'text' },
  { id: 'ALLERGY_FLAG', zh: '过敏史', en: 'Allergy', type: 'select', valueSets: yn, required: true },
  { id: 'ALLERGY_DETAIL', zh: '过敏物及反应', en: 'Allergen and reaction', type: 'text' },
  { id: 'TEMPERATURE', zh: '体温', en: 'Temperature', type: 'number', min: 34, max: 43, precision: 1, unit: '℃' },
  { id: 'PULSE', zh: '脉搏', en: 'Pulse', type: 'number', min: 20, max: 250, precision: 0, unit: '次/分' },
  { id: 'RESPIRATION', zh: '呼吸', en: 'Respiration', type: 'number', min: 5, max: 80, precision: 0, unit: '次/分' },
  { id: 'SBP', zh: '收缩压', en: 'Systolic BP', type: 'number', min: 40, max: 300, precision: 0, unit: 'mmHg' },
  { id: 'DBP', zh: '舒张压', en: 'Diastolic BP', type: 'number', min: 20, max: 200, precision: 0, unit: 'mmHg' },
  { id: 'HEIGHT', zh: '身高', en: 'Height', type: 'number', min: 30, max: 250, precision: 0, unit: 'cm' },
  { id: 'WEIGHT', zh: '体重', en: 'Weight', type: 'number', min: 1, max: 300, precision: 1, unit: 'kg' },
  { id: 'BMI', zh: '体重指数', en: 'BMI', type: 'number', precision: 1, auto: true },
  { id: 'PHYSICAL_EXAM', zh: '体格检查', en: 'Physical examination', type: 'text' },
  { id: 'AUX_EXAM', zh: '辅助检查', en: 'Investigations', type: 'text' },
  { id: 'DIAGNOSIS', zh: '初步诊断', en: 'Preliminary diagnosis', type: 'text', required: true },
  {
    id: 'TREATMENT_TYPE', zh: '处理方式', en: 'Disposition', type: 'checkbox',
    valueSets: [
      { code: 'MED', zh: '药物治疗', en: 'Medication' }, { code: 'EXAM', zh: '检查检验', en: 'Investigations' },
      { code: 'ADMIT', zh: '收入院', en: 'Admission' }, { code: 'REFER', zh: '转诊', en: 'Referral' },
    ],
  },
  { id: 'TREATMENT', zh: '处理意见', en: 'Plan', type: 'text', required: true },
  { id: 'DOCTOR_SIGN', zh: '医师签名', en: 'Physician', type: 'text', auto: true },
  // ---- 住院病历（1D） ----
  { id: 'ADMISSION_NO', zh: '住院号', en: 'Admission No.', type: 'text', auto: true },
  { id: 'WARD_NAME', zh: '病区', en: 'Ward', type: 'text', auto: true },
  { id: 'BED_NO', zh: '床号', en: 'Bed', type: 'text', auto: true },
  { id: 'ADMIT_TIME', zh: '入院时间', en: 'Admission time', type: 'text', auto: true },
  { id: 'ETHNICITY', zh: '民族', en: 'Ethnicity', type: 'text', auto: true },
  { id: 'MARITAL', zh: '婚姻状况', en: 'Marital status', type: 'text', auto: true },
  { id: 'OCCUPATION', zh: '职业', en: 'Occupation', type: 'text', auto: true },
  { id: 'BIRTHPLACE', zh: '出生地', en: 'Place of birth', type: 'text' },
  { id: 'RECORD_TIME', zh: '记录时间', en: 'Recorded at', type: 'date', required: true },
  { id: 'HISTORIAN', zh: '病史陈述者', en: 'Informant', type: 'text', required: true },
  { id: 'PERSONAL_HISTORY', zh: '个人史', en: 'Personal history', type: 'text' },
  { id: 'MARITAL_HISTORY', zh: '婚育史', en: 'Marital and obstetric history', type: 'text' },
  { id: 'MENSTRUAL_HISTORY', zh: '月经史', en: 'Menstrual history', type: 'text' },
  { id: 'FAMILY_HISTORY', zh: '家族史', en: 'Family history', type: 'text' },
  { id: 'SPECIALIST_EXAM', zh: '专科检查', en: 'Specialty examination', type: 'text' },
  { id: 'CASE_FEATURES', zh: '病例特点', en: 'Case summary', type: 'text', required: true },
  { id: 'DIAG_BASIS', zh: '诊断依据', en: 'Basis of diagnosis', type: 'text', required: true },
  { id: 'DIFF_DIAGNOSIS', zh: '鉴别诊断', en: 'Differential diagnosis', type: 'text', required: true },
  { id: 'TREATMENT_PLAN', zh: '诊疗计划', en: 'Treatment plan', type: 'text', required: true },
  { id: 'REVISED_DIAGNOSIS', zh: '修正诊断', en: 'Revised diagnosis', type: 'text' },
  { id: 'COURSE_CONTENT', zh: '病程内容', en: 'Progress note', type: 'text', required: true },
  { id: 'ROUND_DOCTOR', zh: '查房医师', en: 'Rounding physician', type: 'text', required: true },
  { id: 'ROUND_OPINION', zh: '查房意见', en: 'Rounding opinion', type: 'text', required: true },
  { id: 'TRANSFER_TYPE', zh: '记录类型', en: 'Record type', type: 'select', required: true,
    valueSets: [{ code: 'OUT', zh: '转出记录', en: 'Transfer-out note' }, { code: 'IN', zh: '转入记录', en: 'Transfer-in note' }] },
  { id: 'TRANSFER_REASON', zh: '转科目的', en: 'Reason for transfer', type: 'text', required: true },
  { id: 'ADMIT_CONDITION', zh: '入院情况', en: 'Condition on admission', type: 'text', required: true },
  { id: 'ADMIT_DIAGNOSIS', zh: '入院诊断', en: 'Admission diagnosis', type: 'text', required: true },
  { id: 'TREATMENT_COURSE', zh: '诊疗经过', en: 'Hospital course', type: 'text', required: true },
  { id: 'CURRENT_CONDITION', zh: '目前情况', en: 'Current condition', type: 'text', required: true },
  { id: 'DISCHARGE_TIME', zh: '出院时间', en: 'Discharge time', type: 'date', required: true },
  { id: 'STAY_DAYS', zh: '住院天数', en: 'Length of stay', type: 'number', min: 0, max: 9999, precision: 0, unit: '天' },
  { id: 'DISCHARGE_DIAGNOSIS', zh: '出院诊断', en: 'Discharge diagnosis', type: 'text', required: true },
  { id: 'DISCHARGE_CONDITION', zh: '出院情况', en: 'Condition on discharge', type: 'text', required: true },
  { id: 'DISCHARGE_ORDER', zh: '出院医嘱', en: 'Discharge instructions', type: 'text', required: true },
  { id: 'DEATH_TIME', zh: '死亡时间', en: 'Time of death', type: 'date', required: true },
  { id: 'RESCUE_COURSE', zh: '抢救经过', en: 'Resuscitation', type: 'text', required: true },
  { id: 'DEATH_CAUSE', zh: '死亡原因', en: 'Cause of death', type: 'text', required: true },
  { id: 'DEATH_DIAGNOSIS', zh: '死亡诊断', en: 'Diagnosis at death', type: 'text', required: true },
  { id: 'CONSENT_ITEM', zh: '拟施项目', en: 'Proposed procedure', type: 'text', required: true },
  { id: 'CONSENT_PURPOSE', zh: '目的', en: 'Purpose', type: 'text', required: true },
  { id: 'CONSENT_RISK', zh: '风险及并发症', en: 'Risks and complications', type: 'text', required: true },
  { id: 'CONSENT_ALTERNATIVE', zh: '替代方案', en: 'Alternatives', type: 'text' },
  { id: 'PATIENT_OPINION', zh: '患方意见', en: "Patient's decision", type: 'select', required: true,
    valueSets: [{ code: 'AGREE', zh: '同意', en: 'Agree' }, { code: 'REFUSE', zh: '拒绝', en: 'Refuse' }] },
  { id: 'SIGNER_RELATION', zh: '签字人与患者关系', en: 'Relationship to patient', type: 'text', required: true },
  { id: 'REVIEWER_SIGN', zh: '上级医师签名', en: 'Senior physician', type: 'text', auto: true },
]

export const conceptById = (id: string) => CONCEPTS.find((c) => c.id === id)
