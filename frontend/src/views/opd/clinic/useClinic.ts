import { useI18n } from 'vue-i18n'
import { printDocument } from '@/print'
import { currentLocale } from '@/i18n'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import type { ClinicWorkspace, RequestVO, RuleAlert, RxItemVO, RxVO } from '@/api/types'

/** 行内数字：去掉多余的 0（2.500 → 2.5）。 */
export const num = (v?: number | string | null) => (v == null || v === '' ? '' : String(Number(v)))

/** 医生站公用：用药提示文字、用法用量、打印处方与申请单。 */
export function useClinic() {
  const { t } = useI18n()
  const { dictLabel, enumLabel, age } = useFormat()
  const { ln } = useLocaleName()

  /** nameOf：按药品编码取界面语言的名称（服务端提示里的药名是中文）。 */
  function alertText(a: RuleAlert, nameOf?: (code: string) => string | undefined): string {
    const args: Record<string, unknown> = { ...a.args, drug: (a.drugCode && nameOf?.(a.drugCode)) || a.drugName || '' }
    // 两药相关的提示：key = 类型:编码A:编码B
    const parts = a.key.split(':')
    if (nameOf && parts.length === 3 && args.other) {
      const otherCode = parts[1] === a.drugCode ? parts[2] : parts[1]
      args.other = nameOf(otherCode!) || args.other
    }
    if (a.type === 'ABX') {
      args.level = enumLabel('antibacterial', String(a.args.level))
      args.mine = enumLabel('antibacterial', String(a.args.mine))
    }
    if (a.type === 'INTERACTION' && currentLocale() === 'en-US') args.description = a.args.descriptionEn ?? a.args.description
    const key = a.type === 'DAYS' && !a.drugCode ? 'DAYS_HERB' : a.type
    return t(`rule.${key}`, args)
  }
  const ALERT_TAG = { DENY: 'danger', BLOCK: 'danger', WARN: 'warning' } as const

  /** 西药用法用量：0.5g 口服 每日三次 3天 */
  const usage = (i: RxItemVO, freqName: (c?: string | null) => string) =>
    [`${num(i.dose)}${i.doseUnit ?? ''}`, dictLabel('ROUTE', i.route), freqName(i.frequency), i.days ? t('clinic.daysN', { n: i.days }) : '']
      .filter(Boolean).join(' ')

  const patientScope = (w: ClinicWorkspace) => ({
    name: w.patient.name, genderName: dictLabel('GENDER', w.patient.genderCode), ageText: age(w.patient.age), patientNo: w.patient.patientNo,
    birthDate: w.patient.birthDate,
    allergyText: w.patient.allergyStatus === 'HAS' ? w.allergies.map((a) => a.allergenName).join('、') : t(`patient.allergyStatusOpt.${w.patient.allergyStatus}`),
  })
  const visitScope = (w: ClinicWorkspace) => ({
    visitNo: w.visit.visitNo, deptName: ln({ name: w.visit.deptName, nameEn: w.visit.deptNameEn ?? undefined }),
    doctorName: ln({ name: w.doctor.name, nameEn: w.doctor.nameEn ?? undefined }), regTypeName: enumLabel('clinicType', w.visit.clinicType),
    queueNo: w.visit.queueNo == null ? '' : String(w.visit.queueNo),
  })

  /** 打印处方（模板 PRESCRIPTION）。中药处方每味药一行，最后一行写剂数和用法。 */
  async function printRx(w: ClinicWorkspace, rx: RxVO, freqName: (c?: string | null) => string) {
    const herbal = rx.rxKind === 'HERBAL'
    // 同组（两个及以上药品共用组号，如同一组输液）的药品在"组"列显示组号
    const groupSize = new Map<number, number>()
    for (const i of rx.items) if (i.groupNo != null) groupSize.set(i.groupNo, (groupSize.get(i.groupNo) ?? 0) + 1)
    const items = rx.items.map((i) => ({
      group: !herbal && i.groupNo != null && (groupSize.get(i.groupNo) ?? 0) > 1 ? String(i.groupNo) : '',
      name: ln({ name: i.drugName, nameEn: i.drugNameEn ?? undefined }), spec: i.spec ?? '', qty: num(i.qty), unit: i.unit,
      usage: herbal ? [`${num(i.dose)}${i.doseUnit ?? ''}`, dictLabel('DECOCT_METHOD', i.decoctMethod)].filter(Boolean).join(' ') : usage(i, freqName),
    }))
    if (herbal) {
      items.push({
        group: '',
        name: `${t('clinic.herbDoses')}：${rx.herbDoses}${t('clinic.herbDosesUnit')}`, spec: enumLabel('decoction', rx.decoction), qty: '', unit: '',
        usage: [freqName(rx.herbFrequency), rx.herbUsage].filter(Boolean).join(' '),
      })
    }
    await printDocument('PRESCRIPTION', {
      patient: patientScope(w), visit: visitScope(w),
      rx: { rxNo: rx.rxNo, typeName: enumLabel('rxType', rx.rxType), diagnosis: rx.diagnosisText ?? '', time: rx.submittedAt ?? rx.createdAt,
        doctorName: rx.doctorName, reviewerName: rx.pharmacy?.reviewerName ?? '', dispenserName: rx.pharmacy?.dispensedName ?? '', amount: rx.totalAmount, items },
    }, { bizId: rx.id })
  }

  /** 打印申请单（模板 REQUEST_SLIP，申请号打成条码）。 */
  async function printRequest(w: ClinicWorkspace, r: RequestVO) {
    await printDocument('REQUEST_SLIP', {
      patient: patientScope(w), visit: visitScope(w),
      req: { reqNo: r.reqNo, typeName: enumLabel('requestType', r.requestType), diagnosis: r.diagnosisText ?? '', clinicalNote: r.clinicalNote ?? '',
        execDeptName: r.execDeptName ? ln({ name: r.execDeptName, nameEn: r.execDeptNameEn ?? undefined }) : '',
        specimenName: dictLabel('SPECIMEN', r.specimen), amount: r.totalAmount, doctorName: r.doctorName, time: r.submittedAt,
        items: r.items.map((i) => ({ name: ln({ name: i.itemName, nameEn: i.itemNameEn ?? undefined }), qty: num(i.qty), amount: i.amount })) },
    }, { bizId: r.id })
  }

  /** 频次下拉文字：英文名称已含代码时不再重复。 */
  const freqLabel = (f: { code?: string; name: string; nameEn?: string | null }) => {
    const n = ln(f as { name: string; nameEn?: string })
    return f.code && n.startsWith(f.code) ? n : `${f.code} ${n}`
  }

  return { alertText, ALERT_TAG, usage, printRx, printRequest, freqLabel }
}
