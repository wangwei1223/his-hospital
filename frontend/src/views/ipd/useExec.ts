import dayjs from 'dayjs'
import { useI18n } from 'vue-i18n'
import type { Admission, ExecLabels, ExecStatus, ExecType, IpExec, PatientExecs } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { num } from '@/views/opd/clinic/useClinic'
import { printDocument, printDocuments } from '@/print'
import { useOrders } from './useOrders'

type Tag = 'success' | 'warning' | 'info' | 'danger' | 'primary'
export const EXEC_TAG: Record<ExecStatus, Tag> = { PENDING: 'warning', DONE: 'success', SKIPPED: 'info', CANCELLED: 'info' }
export const TYPE_TAG: Record<ExecType, Tag> = { IV: 'danger', INJ: 'warning', ORAL: 'success', DRUG: 'success', TREAT: 'primary', LAB: 'info', TEXT: 'info' }
/** 必须扫码执行的类型。 */
export const SCAN_TYPES: ExecType[] = ['IV', 'INJ']

/** 错误响应里的提示文字（silent 请求不会自动弹出）。 */
export const errMsg = (e: unknown) => (e as { response?: { data?: { message?: string } } }).response?.data?.message ?? String(e)

/** 医嘱执行公用：内容、用法、打印。 */
export function useExec() {
  const { t } = useI18n()
  const { dictLabel, enumLabel, age } = useFormat()
  const { ln } = useLocaleName()
  const { freqName } = useOrders()

  const name = (e: IpExec) => (e.category === 'TEXT' ? e.remark || e.itemName : ln({ name: e.itemName, nameEn: e.itemNameEn ?? undefined }))
  /** 第一行：名称 剂量。 */
  function content(e: IpExec) {
    const dose = e.category === 'DRUG' && e.dose != null ? `${num(e.dose)}${e.doseUnit ?? ''}` : ''
    return [name(e), dose].filter(Boolean).join(' ')   // 包装规格对执行没有意义，药名里已含规格
  }
  /** 第二行：途径 频次（中药用法；检查检验临床摘要）。 */
  function usage(e: IpExec) {
    if (e.category === 'HERBAL') return [e.herbDoses ? `${e.herbDoses}${t('clinic.herbDosesUnit')}` : '', e.herbUsage].filter(Boolean).join(' ')
    if (e.category === 'EXAM') return e.clinicalNote ?? ''
    return [dictLabel('ROUTE', e.route), freqName(e.frequency), e.orderType === 'TEMP' ? enumLabel('orderType', 'TEMP') : ''].filter(Boolean).join(' ')
  }
  /** 同一瓶贴的成组标记。 */
  function groupMark(list: IpExec[], i: number) {
    const e = list[i]!
    if (!e.barcode) return ''
    const prev = list[i - 1]?.barcode === e.barcode, next = list[i + 1]?.barcode === e.barcode
    return !prev && next ? '┓' : prev && next ? '┃' : prev && !next ? '┛' : ''
  }
  const patientScope = (a: Admission) => ({
    patient: { name: a.patientName, patientNo: a.patientNo, genderName: dictLabel('GENDER', a.genderCode), ageText: age(a.age) },
    inpatient: { admissionNo: a.admissionNo, deptName: ln({ name: a.deptName ?? '', nameEn: a.deptNameEn ?? undefined }),
      wardName: ln({ name: a.wardName ?? '', nameEn: a.wardNameEn ?? undefined }), bedNo: a.bedNo ?? '', doctorName: a.doctorName ?? '',
      admitTime: a.admittedAt, diagnosis: a.diagName ?? '' },
  })

  /** 打印瓶贴（INFUSION_LABEL）与标本条码（SPECIMEN_LABEL），各合成一次打印。 */
  async function printLabels(labels: ExecLabels, admissions: Map<string, Admission>) {
    if (labels.infusions.length)
      await printDocuments('INFUSION_LABEL', labels.infusions.map((l) => {
        const a = admissions.get(l.admissionId)!
        const items = l.items.map((x) => ({ name: ln({ name: x.name, nameEn: x.nameEn ?? undefined }), dose: x.dose != null ? `${num(x.dose)}${x.doseUnit ?? ''}` : '' }))
        return { ...patientScope(a), infusion: { barcode: l.barcode, execTime: l.planAt, route: dictLabel('ROUTE', l.route), frequency: freqName(l.frequency),
          items, drugs: items.map((x) => `${x.name} ${x.dose}`).join('；') } }
      }))
    if (labels.specimens.length)
      await printDocuments('SPECIMEN_LABEL', labels.specimens.map((s) => {
        const a = admissions.get(s.admissionId)!
        return { ...patientScope(a), specimen: { barcode: s.label.barcode, container: enumLabel('specimenContainer', s.label.container),
          specimenName: dictLabel('SPECIMEN', s.label.specimen), deptName: ln({ name: a.deptName ?? '', nameEn: a.deptNameEn ?? undefined }),
          itemNames: s.label.items.map((x) => ln({ name: x.itemName, nameEn: x.itemNameEn ?? undefined })).join('、'), reqNo: s.label.reqNo,
          collectTime: new Date().toISOString() } }
      }))
  }

  /** 执行单（EXEC_SHEET）：当前列表，按床号、时间。 */
  async function printSheet(title: string, wardName: string, date: string, list: PatientExecs[]) {
    const rows = list.flatMap((p) => p.execs.map((e, i) => ({
      bedNo: i === 0 ? p.admission.bedNo ?? '' : '', name: i === 0 ? p.admission.patientName : '', planTime: dayjs(e.planAt).format('MM-DD HH:mm'),
      content: `${groupMark(p.execs, i)}${content(e)}`, usage: usage(e),
      execTime: e.execAt ? dayjs(e.execAt).format('HH:mm') : e.status === 'SKIPPED' ? t('enums.execStatus.SKIPPED') : '', execName: e.execName ?? '',
    })))
    await printDocument('EXEC_SHEET', { sheet: { title, wardName, date, rows } })
  }

  return { name, content, usage, groupMark, patientScope, printLabels, printSheet }
}
