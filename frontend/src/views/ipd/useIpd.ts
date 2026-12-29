import { useI18n } from 'vue-i18n'
import { patientApi } from '@/api'
import type { Admission, AdmitNotice, DepositRow, FeeCategoryRow, Patient, SettlementVO } from '@/api/types'
import { printDocument } from '@/print'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { amountInWords } from '@/utils/money'

export const money = (v?: number | null) => (v == null ? '' : Number(v).toFixed(2))
export const ACTIVE: string[] = ['REGISTERED', 'IN_WARD', 'TRANSFERRING', 'DISCHARGED']
export const CONDITIONS = ['GENERAL', 'URGENT', 'CRITICAL'] as const
export const SOURCES = ['OUTPATIENT', 'EMERGENCY', 'TRANSFER', 'OTHER'] as const

export const statusTag = (s: string) =>
  ({ REGISTERED: 'warning', IN_WARD: 'success', TRANSFERRING: 'warning', DISCHARGED: 'info', SETTLED: 'info', CANCELLED: 'danger' } as Record<string, 'warning' | 'success' | 'info' | 'danger'>)[s] ?? 'info'
export const conditionTag = (s?: string | null) => (s === 'CRITICAL' ? 'danger' : s === 'URGENT' ? 'warning' : 'info')

/** 住院页面公用：名称显示、打印腕带 / 押金收据 / 入院证。 */
export function useIpd() {
  const { t } = useI18n()
  const { dictLabel, enumLabel, payLabel, age } = useFormat()
  const { ln } = useLocaleName()

  const deptName = (a: { deptName: string; deptNameEn?: string | null }) => ln({ name: a.deptName, nameEn: a.deptNameEn ?? undefined })
  const wardName = (a: { wardName?: string | null; wardNameEn?: string | null }) => (a.wardName ? ln({ name: a.wardName, nameEn: a.wardNameEn ?? undefined }) : '')
  const staffName = (name?: string | null, nameEn?: string | null) => (name ? ln({ name, nameEn: nameEn ?? undefined }) : '')
  const bedLabel = (a: { bedNo?: string | null }) => (a.bedNo ? t('ipd.bedNoFmt', { no: a.bedNo }) : t('ipd.noBed'))

  async function patientOf(id: string) {
    const d = await patientApi.detail(id)
    const allergyText = d.patient.allergyStatus === 'HAS' ? d.allergies.map((a) => a.allergenName).join('、')
      : d.patient.allergyStatus === 'UNKNOWN' ? t('patient.allergyStatusOpt.UNKNOWN') : ''
    return printPatient(d.patient, allergyText)
  }
  const printPatient = (p: Patient, allergyText = '') => ({
    name: p.name, genderName: dictLabel('GENDER', p.genderCode), ageText: age(p.age), patientNo: p.patientNo, birthDate: p.birthDate,
    phoneMasked: p.phoneMasked, idNoMasked: p.idNoMasked, allergyText,
  })
  const inpatient = (a: Admission) => ({
    admissionNo: a.admissionNo, deptName: deptName(a), wardName: wardName(a), bedNo: a.bedNo ?? '', doctorName: staffName(a.doctorName, a.doctorNameEn),
    admitTime: a.admittedAt,
  })

  /** 腕带（模板 WRISTBAND）：含过敏提示。 */
  async function printWristband(a: Admission) {
    await printDocument('WRISTBAND', { patient: await patientOf(a.patientId), inpatient: inpatient(a) }, { bizId: a.id })
  }

  /** 预交金收据（模板 DEPOSIT_RECEIPT）。 */
  async function printDeposit(a: Admission, d: DepositRow) {
    await printDocument('DEPOSIT_RECEIPT', {
      patient: await patientOf(a.patientId), inpatient: inpatient(a),
      deposit: { receiptNo: d.settleNo, amount: d.amount, amountInWords: amountInWords(d.amount), payMethodName: payLabel(d.payMethod, d.payChannel),
        cashierName: d.cashierName ?? '', time: d.settledAt ?? d.createdAt },
    }, { bizId: d.id })
  }

  /** 入院证（模板 ADMIT_NOTICE）。p 已在手时直接用（医生站），否则查患者。 */
  async function printNotice(n: AdmitNotice, p?: Patient) {
    await printDocument('ADMIT_NOTICE', {
      patient: p ? printPatient(p) : await patientOf(n.patientId),
      notice: { noticeNo: n.noticeNo, visitNo: n.visitNo ?? '', deptName: deptName(n), wardName: wardName(n),
        diagnosis: n.diagName, conditionName: enumLabel('admitCondition', n.admitCondition), suggestedDeposit: n.suggestedDeposit,
        doctorName: n.doctorName ?? '', issuedAt: n.issuedAt, remark: n.remark ?? '' },
    }, { bizId: n.id })
  }

  /** 出院结算单（模板 IPD_SETTLE）：按收费类别、医保分担、押金冲抵与多退少补。 */
  async function printSettle(a: Admission, s: SettlementVO, rows: FeeCategoryRow[], days: number) {
    const sum = (m: string[]) => s.payments.filter((p) => p.status === 'SUCCESS' && m.includes(p.method)).reduce((x, p) => x + Number(p.amount), 0)
    const deposit = sum(['DEPOSIT'])
    const cash = sum(['CASH', 'MOBILE'])
    const methods = [...new Set(s.payments.filter((p) => p.status === 'SUCCESS' && ['CASH', 'MOBILE'].includes(p.method)).map((p) => payLabel(p.method, p.channel)))]
    const inv = s.invoices.find((i) => i.invoiceType === 'BLUE' && i.status === 'ISSUED')
    await printDocument('IPD_SETTLE', {
      patient: await patientOf(a.patientId), inpatient: inpatient(a),
      settle: {
        settleNo: s.settleNo, settleTypeName: enumLabel('settleType', s.settleType), dischargeTime: a.dischargedAt ?? '', days,
        rows: rows.map((r) => ({ feeCategory: ln({ name: r.name, nameEn: r.nameEn ?? undefined }), amount: money(r.amount) })),
        total: money(s.totalAmount), fundPay: money(s.fundPay), acctPay: money(s.acctPay), selfPay: money(s.selfPay), deposit: money(deposit),
        balanceLabel: cash < 0 ? t('ips.refundLabel') : t('ips.collectLabel'), balanceAmount: money(Math.abs(cash)),
        payText: methods.join('、'), invoiceNo: inv?.invoiceNo ?? '', cashierName: s.cashierName ?? '', time: s.settledAt ?? '',
      },
    }, { bizId: s.id })
  }

  return { deptName, wardName, staffName, bedLabel, printWristband, printDeposit, printNotice, printSettle }
}
