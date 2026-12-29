import { ControlType, ElementType, FlexDirection, RowFlex, type IEditorData, type IElement } from '@hufe921/canvas-editor'
import { conceptById, type Concept } from './concepts'

/**
 * 内置门诊病历模板（按《病历书写基本规范》门诊病历的书写内容），作为原型的起点；
 * 医生可在"模板设计"中修改后另存为全院/科室/个人模板。
 */
const br = (): IElement => ({ value: '\n' })
const text = (value: string, style: Partial<IElement> = {}): IElement => ({ value, ...style })
const label = (value: string): IElement => ({ value, bold: true })

/** 按数据元生成控件。auto 控件禁止编辑（由系统填入）；数值控件带范围校验和单位。 */
export function control(id: string, zhOrEn: 'zh' | 'en' = 'zh', extra: Record<string, unknown> = {}): IElement {
  const c = conceptById(id) as Concept
  const name = zhOrEn === 'zh' ? c.zh : c.en
  const base: Record<string, unknown> = {
    conceptId: c.id,
    value: null,
    placeholder: c.auto ? name : `${name}`,
    disabled: !!c.auto,
    deletable: false,
    required: !!c.required,
  }
  switch (c.type) {
    case 'number':
      Object.assign(base, {
        type: ControlType.NUMBER, minWidth: 40, postText: c.unit ? ` ${c.unit}` : undefined,
        validation: { min: c.min, max: c.max, precision: c.precision },
      })
      break
    case 'select':
      Object.assign(base, { type: ControlType.SELECT, code: null, valueSets: c.valueSets!.map((v) => ({ code: v.code, value: v[zhOrEn] })) })
      break
    case 'checkbox':
      Object.assign(base, { type: ControlType.CHECKBOX, code: null, flexDirection: FlexDirection.ROW, valueSets: c.valueSets!.map((v) => ({ code: v.code, value: v[zhOrEn] })) })
      break
    case 'date':
      Object.assign(base, { type: ControlType.DATE, dateFormat: 'yyyy-MM-dd hh:mm' })
      break
    default:
      Object.assign(base, { type: ControlType.TEXT, minWidth: c.auto ? 60 : 120 })
  }
  return { type: ElementType.CONTROL, value: '', control: { ...base, ...extra } as unknown as IElement["control"] }
}

export function outpatientTemplate(): IEditorData {
  const header: IElement[] = [
    { ...control('HOSPITAL_NAME', 'zh', { minWidth: 10, border: false }), rowFlex: RowFlex.CENTER, size: 20, bold: true }, br(),
    text('门 诊 病 历', { size: 16, bold: true, rowFlex: RowFlex.CENTER }), br(),
    label('姓名：'), control('PATIENT_NAME'), text('    '), label('性别：'), control('PATIENT_GENDER'), text('    '),
    label('年龄：'), control('PATIENT_AGE'), text('    '), label('病历号：'), control('PATIENT_NO'), br(),
    label('科室：'), control('DEPT_NAME'), text('    '), label('就诊时间：'), control('VISIT_TIME'),
  ]
  const main: IElement[] = [
    label('主诉：'), control('CHIEF_COMPLAINT', 'zh', { placeholder: '症状 + 持续时间' }), br(),
    label('现病史：'), control('PRESENT_ILLNESS', 'zh', { placeholder: '发病经过、主要症状特点及演变、诊治经过' }), br(),
    label('既往史：'), control('PAST_HISTORY', 'zh', { placeholder: '重要既往病史、手术外伤史' }), br(),
    label('过敏史：'), control('ALLERGY_FLAG'), text('  '),
    // 选择"有"时才显示并必填过敏详情——控件条件规则
    control('ALLERGY_DETAIL', 'zh', {
      placeholder: '过敏物及反应',
      rules: [{ expression: "getValue('ALLERGY_FLAG') == '1'", effects: { hide: false, required: true }, elseEffects: { hide: true, required: false } }],
    }), br(),
    label('体格检查：'), text('T '), control('TEMPERATURE'), text('  P '), control('PULSE'), text('  R '), control('RESPIRATION'),
    text('  BP '), control('SBP'), text('/'), control('DBP'), br(),
    text('身高 '), control('HEIGHT'), text('  体重 '), control('WEIGHT'), text('  BMI '),
    // 自动计算：体重(kg) / 身高(m)²
    control('BMI', 'zh', { compute: "round(getValue('WEIGHT') / ((getValue('HEIGHT') / 100) * (getValue('HEIGHT') / 100)), 1)" }), br(),
    control('PHYSICAL_EXAM', 'zh', { placeholder: '阳性体征及有鉴别意义的阴性体征' }), br(),
    label('辅助检查：'), control('AUX_EXAM', 'zh', { placeholder: '已有的检查检验结果' }), br(),
    label('初步诊断：'), control('DIAGNOSIS'), br(),
    label('处理：'), control('TREATMENT_TYPE'), br(),
    control('TREATMENT', 'zh', { placeholder: '用药、检查、建议、复诊时间' }), br(), br(),
    { value: '医师签名：', bold: true, rowFlex: RowFlex.RIGHT }, { ...control('DOCTOR_SIGN'), rowFlex: RowFlex.RIGHT },
  ]
  return { header, main, footer: [] }
}

/** 自由文本病程记录（不含结构化控件，验证自由编辑模式）。 */
export function progressNoteTemplate(): IEditorData {
  return {
    header: [
      { ...control('HOSPITAL_NAME', 'zh', { minWidth: 10, border: false }), rowFlex: RowFlex.CENTER, size: 18, bold: true }, br(),
      label('姓名：'), control('PATIENT_NAME'), text('    '), label('病历号：'), control('PATIENT_NO'),
    ],
    main: [text('病程记录', { size: 16, bold: true, rowFlex: RowFlex.CENTER }), br(), text('')],
    footer: [],
  }
}

// ================================================================ 住院病历（《病历书写基本规范》第三章）

const sp = (n = 4) => text(' '.repeat(n))
/** 住院文书页眉：医院名称、文书名称、患者与床位 */
function ipdHeader(): IElement[] {
  return [
    { ...control('HOSPITAL_NAME', 'zh', { minWidth: 10, border: false }), rowFlex: RowFlex.CENTER, size: 18, bold: true }, br(),
    label('姓名：'), control('PATIENT_NAME'), sp(), label('科室：'), control('DEPT_NAME'), sp(),
    label('病区：'), control('WARD_NAME'), sp(), label('床号：'), control('BED_NO'), sp(), label('住院号：'), control('ADMISSION_NO'),
  ]
}
const docTitle = (v: string) => text(v, { size: 16, bold: true, rowFlex: RowFlex.CENTER })
/** 医师签名（右对齐）；须审签的文书带上级医师签名（审签时由系统填入） */
function signs(reviewer: boolean): IElement[] {
  const out: IElement[] = [br(), { value: '医师签名：', bold: true, rowFlex: RowFlex.RIGHT }, { ...control('DOCTOR_SIGN'), rowFlex: RowFlex.RIGHT }]
  if (reviewer) out.push(br(), { value: '上级医师签名：', bold: true, rowFlex: RowFlex.RIGHT }, { ...control('REVIEWER_SIGN'), rowFlex: RowFlex.RIGHT })
  return out
}
const recordTime = (): IElement[] => [label('记录时间：'), control('RECORD_TIME')]
const vitals = (): IElement[] => [
  text('T '), control('TEMPERATURE'), text('  P '), control('PULSE'), text('  R '), control('RESPIRATION'),
  text('  BP '), control('SBP'), text('/'), control('DBP'), text('  体重 '), control('WEIGHT'),
]

/** 入院记录：患者入院后 24 小时内完成 */
export function admissionRecordTemplate(): IEditorData {
  const main: IElement[] = [
    docTitle('入 院 记 录'), br(),
    label('姓名：'), control('PATIENT_NAME'), sp(), label('性别：'), control('PATIENT_GENDER'), sp(), label('年龄：'), control('PATIENT_AGE'), sp(),
    label('民族：'), control('ETHNICITY'), br(),
    label('婚姻：'), control('MARITAL'), sp(), label('职业：'), control('OCCUPATION'), sp(), label('出生地：'), control('BIRTHPLACE'), br(),
    label('入院时间：'), control('ADMIT_TIME'), sp(), ...recordTime(), br(),
    label('病史陈述者：'), control('HISTORIAN', 'zh', { placeholder: '患者本人 / 家属（关系），可靠程度' }), br(),
    label('主诉：'), control('CHIEF_COMPLAINT', 'zh', { placeholder: '主要症状或体征 + 持续时间' }), br(),
    label('现病史：'), control('PRESENT_ILLNESS', 'zh', { placeholder: '发病情况、主要症状特点及发展变化、伴随症状、诊治经过及结果、一般情况' }), br(),
    label('既往史：'), control('PAST_HISTORY', 'zh', { placeholder: '既往健康状况、疾病史、传染病史、预防接种史、手术外伤史、输血史' }), br(),
    label('过敏史：'), control('ALLERGY_FLAG'), text('  '),
    control('ALLERGY_DETAIL', 'zh', {
      placeholder: '过敏物及反应',
      rules: [{ expression: "getValue('ALLERGY_FLAG') == '1'", effects: { hide: false, required: true }, elseEffects: { hide: true, required: false } }],
    }), br(),
    label('个人史：'), control('PERSONAL_HISTORY', 'zh', { placeholder: '出生地及长期居留地、生活习惯、烟酒嗜好、职业与工作条件、毒物接触史、冶游史' }), br(),
    label('婚育史：'), control('MARITAL_HISTORY', 'zh', { placeholder: '婚姻状况、结婚年龄、配偶健康状况、子女情况' }), br(),
    label('月经史：'), control('MENSTRUAL_HISTORY', 'zh', { placeholder: '女性患者：初潮年龄、行经期天数、间隔天数、末次月经时间（或闭经年龄）' }), br(),
    label('家族史：'), control('FAMILY_HISTORY', 'zh', { placeholder: '父母、兄弟、姐妹健康状况，有无与患者类似疾病，有无家族遗传倾向的疾病' }), br(),
    text('体 格 检 查', { bold: true, rowFlex: RowFlex.CENTER }), br(),
    ...vitals(), br(),
    control('PHYSICAL_EXAM', 'zh', { placeholder: '一般情况、皮肤黏膜、淋巴结、头颈、胸部（肺、心）、腹部、脊柱四肢、神经系统' }), br(),
    label('专科情况：'), control('SPECIALIST_EXAM', 'zh', { placeholder: '专科检查情况' }), br(),
    label('辅助检查：'), control('AUX_EXAM', 'zh', { placeholder: '入院前所作的与本次疾病相关的主要检查及其结果（注明检查日期、机构）' }), br(),
    label('初步诊断：'), control('DIAGNOSIS'), br(),
    ...signs(true),
  ]
  return { header: ipdHeader(), main, footer: [] }
}

/** 首次病程记录：入院 8 小时内完成 */
export function firstCourseTemplate(): IEditorData {
  const main: IElement[] = [
    docTitle('首 次 病 程 记 录'), br(),
    ...recordTime(), br(),
    label('病例特点：'), control('CASE_FEATURES', 'zh', { placeholder: '对病史、体格检查和辅助检查进行全面分析、归纳和整理后写出本病例特征' }), br(),
    label('拟诊讨论（诊断依据及鉴别诊断）：'), br(),
    label('诊断依据：'), control('DIAG_BASIS', 'zh', { placeholder: '根据病例特点，提出初步诊断的依据' }), br(),
    label('鉴别诊断：'), control('DIFF_DIAGNOSIS', 'zh', { placeholder: '对诊断不明的写出鉴别诊断并进行分析' }), br(),
    label('初步诊断：'), control('DIAGNOSIS'), br(),
    label('诊疗计划：'), control('TREATMENT_PLAN', 'zh', { placeholder: '具体的检查及治疗措施安排' }), br(),
    ...signs(true),
  ]
  return { header: ipdHeader(), main, footer: [] }
}

/** 日常病程记录：病危至少每天一次、病重至少 2 天一次、病情稳定至少 3 天一次 */
export function dailyCourseTemplate(): IEditorData {
  const main: IElement[] = [
    docTitle('日 常 病 程 记 录'), br(),
    ...recordTime(), br(),
    control('COURSE_CONTENT', 'zh', { placeholder: '患者自觉症状、情绪、心理状态、饮食、睡眠、大小便；病情变化及分析；重要检查结果及判读；诊疗措施及效果；医嘱更改及理由；向患者及家属告知的内容' }), br(),
    ...signs(false),
  ]
  return { header: ipdHeader(), main, footer: [] }
}

/** 上级医师查房记录：主治医师首次查房应在入院 48 小时内 */
export function wardRoundTemplate(): IEditorData {
  const main: IElement[] = [
    docTitle('上 级 医 师 查 房 记 录'), br(),
    ...recordTime(), sp(), label('查房医师：'), control('ROUND_DOCTOR', 'zh', { placeholder: '姓名 + 职称' }), br(),
    label('查房意见：'), control('ROUND_OPINION', 'zh', { placeholder: '补充的病史和体征、诊断依据与鉴别诊断的分析、诊疗计划' }), br(),
    label('修正诊断：'), control('REVISED_DIAGNOSIS', 'zh', { placeholder: '诊断有修正时填写' }), br(),
    ...signs(true),
  ]
  return { header: ipdHeader(), main, footer: [] }
}

/** 转科记录：转出记录由转出科室医师在转出前书写；转入记录由转入科室医师于转入后 24 小时内完成 */
export function transferNoteTemplate(): IEditorData {
  const main: IElement[] = [
    docTitle('转 科 记 录'), br(),
    control('TRANSFER_TYPE'), sp(), ...recordTime(), br(),
    label('入院时间：'), control('ADMIT_TIME'), br(),
    label('主诉：'), control('CHIEF_COMPLAINT', 'zh', { required: false }), br(),
    label('入院情况：'), control('ADMIT_CONDITION', 'zh', { placeholder: '入院时主要症状、体征及辅助检查' }), br(),
    label('入院诊断：'), control('ADMIT_DIAGNOSIS'), br(),
    label('诊疗经过：'), control('TREATMENT_COURSE', 'zh', { placeholder: '住院期间主要诊疗经过' }), br(),
    label('目前情况：'), control('CURRENT_CONDITION'), br(),
    label('目前诊断：'), control('DIAGNOSIS'), br(),
    label('转科目的及注意事项 / 转入诊疗计划：'), control('TRANSFER_REASON'), br(),
    ...signs(true),
  ]
  return { header: ipdHeader(), main, footer: [] }
}

/** 出院记录：出院后 24 小时内完成 */
export function dischargeRecordTemplate(): IEditorData {
  const main: IElement[] = [
    docTitle('出 院 记 录'), br(),
    label('入院时间：'), control('ADMIT_TIME'), sp(), label('出院时间：'), control('DISCHARGE_TIME'), sp(),
    label('住院天数：'), control('STAY_DAYS'), br(),
    ...recordTime(), br(),
    label('入院情况：'), control('ADMIT_CONDITION', 'zh', { placeholder: '入院时主要症状、体征及辅助检查' }), br(),
    label('入院诊断：'), control('ADMIT_DIAGNOSIS'), br(),
    label('诊疗经过：'), control('TREATMENT_COURSE', 'zh', { placeholder: '住院期间主要检查、治疗及效果' }), br(),
    label('出院诊断：'), control('DISCHARGE_DIAGNOSIS'), br(),
    label('出院情况：'), control('DISCHARGE_CONDITION', 'zh', { placeholder: '出院时症状、体征、检查结果' }), br(),
    label('出院医嘱：'), control('DISCHARGE_ORDER', 'zh', { placeholder: '出院带药（名称、用法、用量）、注意事项、复诊时间' }), br(),
    ...signs(true),
  ]
  return { header: ipdHeader(), main, footer: [] }
}

/** 死亡记录：死亡后 24 小时内完成 */
export function deathRecordTemplate(): IEditorData {
  const main: IElement[] = [
    docTitle('死 亡 记 录'), br(),
    label('入院时间：'), control('ADMIT_TIME'), sp(), label('死亡时间：'), control('DEATH_TIME'), br(),
    ...recordTime(), br(),
    label('入院情况：'), control('ADMIT_CONDITION'), br(),
    label('入院诊断：'), control('ADMIT_DIAGNOSIS'), br(),
    label('诊疗经过：'), control('TREATMENT_COURSE', 'zh', { placeholder: '住院期间主要诊疗经过及病情演变' }), br(),
    label('抢救经过：'), control('RESCUE_COURSE', 'zh', { placeholder: '病情变化情况、抢救措施及经过' }), br(),
    label('死亡原因：'), control('DEATH_CAUSE'), br(),
    label('死亡诊断：'), control('DEATH_DIAGNOSIS'), br(),
    ...signs(true),
  ]
  return { header: ipdHeader(), main, footer: [] }
}

/** 知情同意书（特殊检查、特殊治疗、输血等）；患方签字为纸质手签 */
export function consentTemplate(): IEditorData {
  const main: IElement[] = [
    docTitle('知 情 同 意 书'), br(),
    label('性别：'), control('PATIENT_GENDER'), sp(), label('年龄：'), control('PATIENT_AGE'), sp(), ...recordTime(), br(),
    label('临床诊断：'), control('DIAGNOSIS', 'zh', { placeholder: '目前诊断' }), br(),
    label('拟施项目：'), control('CONSENT_ITEM', 'zh', { placeholder: '特殊检查 / 特殊治疗 / 输血等项目名称' }), br(),
    label('目的：'), control('CONSENT_PURPOSE'), br(),
    label('可能出现的风险及并发症：'), control('CONSENT_RISK'), br(),
    label('替代方案：'), control('CONSENT_ALTERNATIVE', 'zh', { placeholder: '其他可选择的诊疗方案及利弊' }), br(),
    text('医师已向患方告知上述内容，患方已充分理解，并对相关问题得到了解答。'), br(),
    label('患方意见：'), control('PATIENT_OPINION'), sp(), label('签字人与患者关系：'), control('SIGNER_RELATION', 'zh', { placeholder: '本人 / 配偶 / 子女…' }), br(), br(),
    text('患者（或授权委托人）签名：____________        日期：____年____月____日 ____时____分'), br(),
    ...signs(false),
  ]
  return { header: ipdHeader(), main, footer: [] }
}

export const BUILTIN: Record<string, () => IEditorData> = {
  OUTPATIENT_RECORD: outpatientTemplate,
  PROGRESS_NOTE: progressNoteTemplate,
  ADMISSION_RECORD: admissionRecordTemplate,
  FIRST_COURSE: firstCourseTemplate,
  DAILY_COURSE: dailyCourseTemplate,
  WARD_ROUND: wardRoundTemplate,
  TRANSFER_NOTE: transferNoteTemplate,
  DISCHARGE_RECORD: dischargeRecordTemplate,
  DEATH_RECORD: deathRecordTemplate,
  CONSENT: consentTemplate,
}
export const OPD_TYPES = ['OUTPATIENT_RECORD', 'PROGRESS_NOTE']
export const IPD_TYPES = ['ADMISSION_RECORD', 'FIRST_COURSE', 'DAILY_COURSE', 'WARD_ROUND', 'TRANSFER_NOTE', 'DISCHARGE_RECORD', 'DEATH_RECORD', 'CONSENT']
/** 每次住院只能有一份 */
export const SINGLE_TYPES = ['ADMISSION_RECORD', 'FIRST_COURSE', 'DISCHARGE_RECORD', 'DEATH_RECORD']
