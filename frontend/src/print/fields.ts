/** 各单据类型可用的打印字段与示例数据（设计器预览用）。字段名称见语言包 printField.*。 */
export interface ListField { path: string; rowFields: string[] }
export interface BizFields { fields: string[]; lists: ListField[]; sample: () => Record<string, unknown> }

const patientFields = ['patient.name', 'patient.genderName', 'patient.ageText', 'patient.patientNo', 'patient.birthDate',
  'patient.phoneMasked', 'patient.idNoMasked', 'patient.allergyText']
const inpatientFields = ['inpatient.admissionNo', 'inpatient.deptName', 'inpatient.wardName', 'inpatient.bedNo',
  'inpatient.doctorName', 'inpatient.admitTime']
const visitFields = ['visit.visitNo', 'visit.deptName', 'visit.doctorName', 'visit.regTypeName', 'visit.queueNo', 'visit.fee', 'visit.regTime', 'visit.slotTime']
const common = ['org.name', 'org.address', 'org.phone', 'now', 'page', 'pages']
const ipReqHead = { reqNo: 'LY0000000012', wardName: '内科病区', pharmacyName: '住院西药房', kindName: '长期领药', planDate: '2026-12-24', submittedName: '刘婷',
  submittedAt: '2026-12-23T15:20:00', dispensedName: '陈静', dispensedAt: '2026-12-23T16:05:00', patientCount: 6, amount: 486.3 }

const patient = { name: '张三', genderName: '男', ageText: '35岁', patientNo: '0000000001', birthDate: '1990-03-07',
  phoneMasked: '139****9000', idNoMasked: '1101**********3234', allergyText: '青霉素过敏' }
const inpatient = { admissionNo: 'ZY2026000123', deptName: '内科', wardName: '内科病区', bedNo: '12', doctorName: '赵磊', admitTime: '2026-12-18T09:30:00' }
const visit = { visitNo: 'MZ2026122000015', deptName: '内科', doctorName: '张明', regTypeName: '普通号', queueNo: '15', fee: 12, regTime: '2026-12-20T08:15:00', slotTime: '08:30-09:00' }

export const BIZ_FIELDS: Record<string, BizFields> = {
  PATIENT_LABEL: { fields: [...patientFields, ...common], lists: [], sample: () => ({ patient }) },
  WRISTBAND: { fields: [...patientFields, ...inpatientFields, ...common], lists: [], sample: () => ({ patient, inpatient }) },
  REG_SLIP: { fields: [...patientFields, ...visitFields, ...common], lists: [], sample: () => ({ patient, visit }) },
  PRESCRIPTION: {
    fields: [...patientFields, ...visitFields, 'rx.rxNo', 'rx.typeName', 'rx.diagnosis', 'rx.time', 'rx.doctorName', 'rx.reviewerName', 'rx.dispenserName', 'rx.amount', ...common],
    lists: [{ path: 'rx.items', rowFields: ['group', 'name', 'spec', 'qty', 'unit', 'usage'] }],
    sample: () => ({
      patient, visit,
      rx: { rxNo: 'CF0000000021', typeName: '普通', diagnosis: '急性上呼吸道感染', time: '2026-12-20T09:02:00', doctorName: '张明', reviewerName: '吴刚', dispenserName: '吴刚', amount: 23.6,
        items: [
          { group: '1', name: '0.9% 氯化钠注射液（250 mL）', spec: '250mL*20袋', qty: 1, unit: '袋', usage: '250mL 静脉滴注 每日一次 3天' },
          { group: '1', name: '注射用头孢曲松钠（1 g）', spec: '1g/支', qty: 3, unit: '支', usage: '1g 静脉滴注 每日一次 3天' },
          { group: '', name: '氯雷他定片', spec: '10mg*10片', qty: 1, unit: '盒', usage: '10mg 口服 每日一次' },
        ] },
    }),
  },
  DRUG_LABEL: {
    fields: ['patient.name', 'patient.genderName', 'patient.ageText', 'patient.patientNo', 'label.drugName', 'label.spec', 'label.qty', 'label.usage',
      'label.remark', 'label.pharmacyName', ...common],
    lists: [],
    sample: () => ({ patient, label: { drugName: '阿莫西林胶囊', spec: '0.25g*24粒', qty: '18粒', usage: '0.5g 口服 每日三次', remark: '饭后服用', pharmacyName: '门诊药房' } }),
  },
  CHARGE_LIST: {
    fields: [...patientFields, 'settle.settleNo', 'settle.total', 'settle.insurancePay', 'settle.selfPay', 'settle.discount', 'settle.payMethodName',
      'settle.cashierName', 'settle.time', 'settle.invoiceNo', ...common],
    lists: [{ path: 'settle.items', rowFields: ['name', 'qty', 'price', 'amount'] }],
    sample: () => ({
      patient,
      settle: { settleNo: 'JS2026122000008', total: 47.6, insurancePay: 20, selfPay: 27.6, discount: 0, payMethodName: '移动支付', cashierName: '周敏', time: '2026-12-20T09:10:00',
        invoiceNo: '26110000000000012345',
        items: [
          { name: '普通门诊诊查', qty: 1, price: 12, amount: 12 },
          { name: '血常规（五分类）', qty: 1, price: 18, amount: 18 },
          { name: '对乙酰氨基酚片', qty: 12, price: 0.4167, amount: 5 },
          { name: '氯雷他定片', qty: 10, price: 0.75, amount: 7.5 },
          { name: '蒙脱石散', qty: 4, price: 1.28, amount: 5.12 },
        ] },
    }),
  },
  DAILY_CLOSE: {
    fields: ['close.closeNo', 'close.cashierName', 'close.startAt', 'close.endAt', 'close.chargeCount', 'close.refundCount', 'close.totalAmount',
      'close.discountAmount', 'close.fundPay', 'close.acctPay', 'close.mobileAmount', 'close.cashAmount', 'close.cashHanded', 'close.cashDiff',
      'close.invoiceCount', 'close.redCount', 'close.remark', ...common],
    lists: [{ path: 'close.items', rowFields: ['name', 'count', 'amount'] }],
    sample: () => ({
      close: { closeNo: 'RJ0000000003', cashierName: '周敏', startAt: '2026-12-20T07:55:00', endAt: '2026-12-20T17:32:00', chargeCount: 58, refundCount: 2,
        totalAmount: 4826.5, discountAmount: 12.4, fundPay: 1530.2, acctPay: 410.8, mobileAmount: 2105.1, cashAmount: 768, cashHanded: 768, cashDiff: 0,
        invoiceCount: 58, redCount: 2, remark: '',
        items: [
          { name: '挂号', count: 41, amount: 492 }, { name: '门诊收费', count: 17, amount: 4380.5 }, { name: '门诊收费退费', count: 2, amount: -46 },
          { name: '现金', count: 22, amount: 768 }, { name: '移动支付', count: 36, amount: 2105.1 },
        ] },
    }),
  },
  LAB_REPORT: {
    fields: ['patient.name', 'patient.genderName', 'patient.ageText', 'patient.patientNo', 'report.reqNo', 'report.barcode', 'report.specimenName',
      'report.items', 'report.deptName', 'report.doctorName', 'report.reporter', 'report.verifier', 'report.reportedAt', ...common],
    lists: [{ path: 'report.results', rowFields: ['name', 'value', 'flagText', 'unit', 'refRange'] }],
    sample: () => ({
      patient,
      report: { reqNo: 'SQ0000000012', barcode: '1000000012', specimenName: '血清', items: '血钾测定、血钠测定', deptName: '内科', doctorName: '张明',
        reporter: '程立', verifier: '欧阳琪', reportedAt: '2026-12-20T10:40:00',
        results: [
          { name: '钾', value: '5.86', flagText: '↑', unit: 'mmol/L', refRange: '3.50-5.30' },
          { name: '钠', value: '140.2', flagText: '', unit: 'mmol/L', refRange: '137.0-147.0' },
        ] },
    }),
  },
  EXAM_REPORT: {
    fields: ['patient.name', 'patient.genderName', 'patient.ageText', 'patient.patientNo', 'report.reqNo', 'report.accessionNo', 'report.items',
      'report.deptName', 'report.doctorName', 'report.findings', 'report.impression', 'report.reporter', 'report.verifier', 'report.reportedAt', ...common],
    lists: [],
    sample: () => ({
      patient,
      report: { reqNo: 'SQ0000000013', accessionNo: 'P2612200001', items: 'X线摄影（胸部）', deptName: '内科', doctorName: '张明',
        findings: '两肺纹理清晰，肺野透亮度正常，未见明确实质性病变。心影大小形态正常。', impression: '心肺膈未见明显异常。',
        reporter: '秦朗', verifier: '顾远航', reportedAt: '2026-12-20T11:20:00' },
    }),
  },
  REQUEST_SLIP: {
    fields: [...patientFields, ...visitFields, 'req.reqNo', 'req.typeName', 'req.diagnosis', 'req.clinicalNote', 'req.execDeptName',
      'req.specimenName', 'req.amount', 'req.doctorName', 'req.time', ...common],
    lists: [{ path: 'req.items', rowFields: ['name', 'qty', 'amount'] }],
    sample: () => ({
      patient, visit,
      req: { reqNo: 'SQ0000000012', typeName: '检验', diagnosis: '急性上呼吸道感染', clinicalNote: '发热 3 天，最高 38.9℃', execDeptName: '检验科',
        specimenName: '全血', amount: 18, doctorName: '张明', time: '2026-12-20T09:05:00', items: [{ name: '血常规（五分类）', qty: 1, amount: 18 }] },
    }),
  },
  SPECIMEN_LABEL: {
    fields: [...patientFields, 'specimen.barcode', 'specimen.itemNames', 'specimen.specimenName', 'specimen.container', 'specimen.deptName', 'specimen.reqNo',
      'specimen.collectTime', ...common],
    lists: [],
    sample: () => ({ patient, specimen: { barcode: '1000000012', itemNames: '血常规（五分类）', specimenName: '全血', container: '紫头管（EDTA）', deptName: '内科',
      reqNo: 'SQ0000000012', collectTime: '2026-12-20T09:20:00' } }),
  },
  INFUSION_LABEL: {
    fields: [...patientFields, ...inpatientFields, 'infusion.barcode', 'infusion.groupNo', 'infusion.drugs', 'infusion.route', 'infusion.frequency',
      'infusion.execTime', ...common],
    lists: [{ path: 'infusion.items', rowFields: ['name', 'dose'] }],
    sample: () => ({ patient, inpatient, infusion: { barcode: 'P0000000012', groupNo: '1', drugs: '0.9% 氯化钠注射液 250mL；注射用头孢曲松钠 2g',
      route: '静脉滴注', frequency: '每日两次', execTime: '2026-12-20T08:00:00',
      items: [{ name: '0.9% 氯化钠注射液（250 mL）', dose: '250mL' }, { name: '注射用头孢曲松钠（1 g）', dose: '2g' }] } }),
  },
  EXEC_SHEET: {
    fields: ['sheet.title', 'sheet.wardName', 'sheet.date', ...common],
    lists: [{ path: 'sheet.rows', rowFields: ['bedNo', 'name', 'planTime', 'content', 'usage', 'execTime', 'execName'] }],
    sample: () => ({ sheet: { title: '输液执行单', wardName: '内科病区', date: '2026-12-20', rows: [
      { bedNo: '1', name: '张三', planTime: '08:00', content: '0.9% 氯化钠注射液（250 mL） 250mL', usage: '静脉滴注 每日两次', execTime: '08:05', execName: '刘婷' },
      { bedNo: '1', name: '张三', planTime: '08:00', content: '注射用头孢曲松钠（1 g） 2g', usage: '', execTime: '08:05', execName: '刘婷' },
      { bedNo: '3', name: '李四', planTime: '08:00', content: '氨氯地平片（5 mg） 5mg', usage: '口服 每日一次', execTime: '', execName: '' },
    ] } }),
  },
  LONG_ORDER_SHEET: {
    fields: [...patientFields, ...inpatientFields, ...common],
    lists: [{ path: 'sheet.rows', rowFields: ['startAt', 'content', 'doctorName', 'nurseName', 'stopAt', 'stopDoctor', 'stopNurse'] }],
    sample: () => ({ patient, inpatient, sheet: { rows: [
      { startAt: '12-18 09:40', content: 'Ⅱ级护理', doctorName: '赵磊', nurseName: '刘婷', stopAt: '', stopDoctor: '', stopNurse: '' },
      { startAt: '12-18 09:40', content: '┏ 0.9% 氯化钠注射液（250 mL） 250mL 静脉滴注 每日两次', doctorName: '赵磊', nurseName: '刘婷', stopAt: '12-21 10:00', stopDoctor: '赵磊', stopNurse: '刘婷' },
      { startAt: '12-18 09:40', content: '┗ 注射用头孢曲松钠（1 g） 2g', doctorName: '赵磊', nurseName: '刘婷', stopAt: '12-21 10:00', stopDoctor: '赵磊', stopNurse: '刘婷' },
    ] } }),
  },
  TEMP_ORDER_SHEET: {
    fields: [...patientFields, ...inpatientFields, ...common],
    lists: [{ path: 'sheet.rows', rowFields: ['startAt', 'content', 'doctorName', 'execTime', 'execName', 'nurseName'] }],
    sample: () => ({ patient, inpatient, sheet: { rows: [
      { startAt: '12-18 09:45', content: '血常规（五分类）', doctorName: '赵磊', execTime: '12-18 10:10', execName: '刘婷', nurseName: '刘婷' },
      { startAt: '12-18 09:45', content: '对乙酰氨基酚片（0.5 g） 0.5g 口服 立即', doctorName: '赵磊', execTime: '12-18 09:50', execName: '刘婷', nurseName: '刘婷' },
    ] } }),
  },
  NURSING_RECORD: {
    fields: [...patientFields, ...inpatientFields, 'inpatient.diagnosis', ...common],
    lists: [{ path: 'sheet.rows', rowFields: ['recordAt', 'temperature', 'pulse', 'respiration', 'bp', 'spo2', 'consciousness', 'intake', 'output', 'content', 'nurseName'] }],
    sample: () => ({ patient, inpatient: { ...inpatient, diagnosis: '社区获得性肺炎' }, sheet: { rows: [
      { recordAt: '12-18 10:00', temperature: '38.6', pulse: '102', respiration: '22', bp: '135/85', spo2: '93', consciousness: '清醒', intake: '', output: '',
        content: '患者神志清，咳嗽咳黄痰，予低流量吸氧 2 L/min，指导有效咳嗽。', nurseName: '刘婷' },
    ] } }),
  },
  DAILY_LIST: {
    fields: [...patientFields, ...inpatientFields, 'list.date', 'list.days', 'list.settleTypeName', 'list.dayTotal', 'list.total', 'list.deposit',
      'list.balance', 'list.categoryText', ...common],
    lists: [{ path: 'list.rows', rowFields: ['feeCategory', 'name', 'spec', 'unit', 'qty', 'price', 'amount', 'remark'] }],
    sample: () => ({ patient, inpatient, list: { date: '2026-12-20', days: 3, settleTypeName: '自费', dayTotal: 152.7, total: 466.2, deposit: 3000, balance: 2533.8,
      categoryText: '床位费 62.00；护理费 24.00；诊察费 15.00；材料费 51.70', rows: [
        { feeCategory: '床位费', name: '双人间床位费', spec: '', unit: '日', qty: '1', price: '62.00', amount: '62.00', remark: '' },
        { feeCategory: '护理费', name: 'Ⅱ级护理', spec: '', unit: '日', qty: '1', price: '24.00', amount: '24.00', remark: '' },
        { feeCategory: '诊察费', name: '住院诊查', spec: '', unit: '日', qty: '1', price: '15.00', amount: '15.00', remark: '' },
        { feeCategory: '材料费', name: '一次性使用静脉留置针', spec: '24G', unit: '支', qty: '2', price: '9.25', amount: '18.50', remark: '' },
      ] } }),
  },
  IP_DISPENSE_SUMMARY: {
    fields: ['req.reqNo', 'req.wardName', 'req.pharmacyName', 'req.kindName', 'req.planDate', 'req.submittedName', 'req.submittedAt', 'req.dispensedName',
      'req.dispensedAt', 'req.patientCount', 'req.amount', ...common],
    lists: [{ path: 'req.rows', rowFields: ['no', 'name', 'spec', 'qty', 'unit', 'location', 'remark'] }],
    sample: () => ({ req: { ...ipReqHead, rows: [
      { no: 1, name: '氨氯地平片（5 mg）', spec: '5mg*14片', qty: '6', unit: '片', location: 'A-03', remark: '' },
      { no: 2, name: '0.9% 氯化钠注射液（250 mL）', spec: '250mL', qty: '12', unit: '袋', location: 'C-01', remark: '' },
    ] } }),
  },
  IP_DISPENSE_DETAIL: {
    fields: ['req.reqNo', 'req.wardName', 'req.pharmacyName', 'req.kindName', 'req.planDate', 'req.submittedName', 'req.submittedAt', ...common],
    lists: [{ path: 'req.rows', rowFields: ['bedNo', 'patientName', 'admissionNo', 'name', 'spec', 'usage', 'qtyText', 'statusName'] }],
    sample: () => ({ req: { ...ipReqHead, rows: [
      { bedNo: '3', patientName: '王建国', admissionNo: 'ZY2026120001', name: '氨氯地平片（5 mg）', spec: '5mg*14片', usage: '2.5mg PO QD', qtyText: '1片', statusName: '已发药' },
      { bedNo: '5', patientName: '李秀英', admissionNo: 'ZY2026120004', name: '0.9% 氯化钠注射液（250 mL）', spec: '250mL', usage: '250mL IVGTT BID', qtyText: '2袋', statusName: '已发药' },
    ] } }),
  },
  DEPOSIT_RECEIPT: {
    fields: [...patientFields, ...inpatientFields, 'deposit.receiptNo', 'deposit.amount', 'deposit.amountInWords', 'deposit.payMethodName', 'deposit.cashierName', 'deposit.time', ...common],
    lists: [],
    sample: () => ({ patient, inpatient, deposit: { receiptNo: 'JS2026121800021', amount: 3000, amountInWords: '叁仟元整', payMethodName: '现金', cashierName: '周敏', time: '2026-12-18T09:40:00' } }),
  },
  IPD_SETTLE: {
    fields: [...patientFields, ...inpatientFields, 'settle.settleNo', 'settle.settleTypeName', 'settle.dischargeTime', 'settle.days', 'settle.total',
      'settle.fundPay', 'settle.acctPay', 'settle.selfPay', 'settle.deposit', 'settle.balanceLabel', 'settle.balanceAmount', 'settle.payText',
      'settle.invoiceNo', 'settle.cashierName', 'settle.time', ...common],
    lists: [{ path: 'settle.rows', rowFields: ['feeCategory', 'amount'] }],
    sample: () => ({ patient, inpatient, settle: { settleNo: 'JS2026122300031', settleTypeName: '自费', dischargeTime: '2026-12-23T10:20:00', days: 5,
      rows: [{ feeCategory: '床位费', amount: '240.00' }, { feeCategory: '护理费', amount: '120.00' }, { feeCategory: '西药费', amount: '386.50' },
        { feeCategory: '化验费', amount: '95.00' }],
      total: '841.50', fundPay: '0.00', acctPay: '0.00', selfPay: '841.50', deposit: '2000.00', balanceLabel: '应退', balanceAmount: '1158.50',
      payText: '现金', invoiceNo: '20261223000031', cashierName: '潘洁', time: '2026-12-23T10:35:00' } }),
  },
  ADMIT_NOTICE: {
    fields: [...patientFields, 'notice.noticeNo', 'notice.visitNo', 'notice.deptName', 'notice.wardName', 'notice.diagnosis', 'notice.conditionName',
      'notice.suggestedDeposit', 'notice.doctorName', 'notice.issuedAt', 'notice.remark', ...common],
    lists: [],
    sample: () => ({
      patient,
      notice: { noticeNo: 'RZ0000000012', visitNo: 'MZ2026122000015', deptName: '内科', wardName: '内科病区', diagnosis: '社区获得性肺炎',
        conditionName: '急', suggestedDeposit: 3000, doctorName: '张明', issuedAt: '2026-12-20T10:12:00', remark: '' },
    }),
  },
  MEDICAL_CERT: {
    fields: [...patientFields, ...visitFields, 'cert.diagnosis', 'cert.advice', 'cert.doctorName', 'cert.date', ...common],
    lists: [],
    sample: () => ({ patient, visit, cert: { diagnosis: '急性上呼吸道感染', advice: '建议休息 3 天。', doctorName: '张明', date: '2026-12-20' } }),
  },
}

export const sampleOrg = { name: '演示综合医院', address: '示例市示例路 1 号', phone: '0000-0000000' }
