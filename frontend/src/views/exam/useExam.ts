import dayjs from 'dayjs'
import { useI18n } from 'vue-i18n'
import type { ExamDetail, ExamItem, ExamOrderRow, SpecimenLabel } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { printDocument } from '@/print'

type Tag = 'success' | 'warning' | 'info' | 'danger' | 'primary'
export const EXAM_TAG: Record<string, Tag> = {
  NEW: 'warning', WAIT_COLLECT: 'warning', WAIT_EXAM: 'warning', COLLECTED: 'primary', RECEIVED: 'primary', REPORTED: 'success',
  REVOKED: 'danger', CANCELLED: 'info',
}
/** 结果提示：↑ 偏高 ↓ 偏低，↑↑/↓↓ 危急，定性异常 ※。 */
export const FLAG_TEXT: Record<string, string> = { H: '↑', L: '↓', HH: '↑↑', LL: '↓↓', A: '※', AA: '※※' }

/** 采集容器（同后端 CollectService.container）。 */
export function containerOf(specimen?: string | null) {
  const m: Record<string, string> = { BLOOD: 'EDTA', SERUM: 'SST', PLASMA: 'CITRATE', URINE: 'URINE_CUP', STOOL: 'STOOL_BOX', TISSUE: 'FORMALIN', CELL: 'LBC' }
  return (specimen && m[specimen]) || 'OTHER'
}

/** 年龄代码（同后端 PatientService.age）：1 岁以上 nY，1 月以上 nM，否则 nD。 */
export function ageCode(birth?: string | null) {
  if (!birth) return ''
  const b = dayjs(birth), now = dayjs()
  const y = now.diff(b, 'year')
  if (y >= 1) return `${y}Y`
  const m = now.diff(b, 'month')
  return m >= 1 ? `${m}M` : `${Math.max(now.diff(b, 'day'), 0)}D`
}

export function useExam() {
  const { t } = useI18n()
  const { dictLabel, enumLabel, age } = useFormat()
  const { ln } = useLocaleName()

  /** 状态名称：已签收（检验）/ 已检查（检查）。 */
  const statusText = (status: string, requestType?: string | null) =>
    status === 'RECEIVED' && requestType === 'EXAM' ? t('enums.examStatus.EXAMINED') : enumLabel('examStatus', status)

  const itemName = (i: ExamItem) => ln({ name: i.itemName, nameEn: i.itemNameEn ?? undefined })
  const itemsText = (items: ExamItem[], all = false) => items.filter((i) => all || i.status === 'ACTIVE').map(itemName).join(t('common.listSep'))
  const flagText = (f?: string | null) => (f ? FLAG_TEXT[f] ?? f : '')

  /** 标本条码（模板 SPECIMEN_LABEL），每张申请一张。 */
  async function printLabels(labels: SpecimenLabel[]) {
    for (const l of labels) {
      const p = l.patient
      await printDocument('SPECIMEN_LABEL', {
        patient: { name: p.name, patientNo: p.patientNo, genderName: dictLabel('GENDER', p.genderCode), ageText: age(p.age) },
        specimen: { barcode: l.barcode, container: enumLabel('specimenContainer', l.container), specimenName: dictLabel('SPECIMEN', l.specimen),
          deptName: ln({ name: l.deptName ?? '', nameEn: l.deptNameEn ?? undefined }), itemNames: itemsText(l.items), reqNo: l.reqNo,
          collectTime: new Date().toISOString() },
      }, { bizId: l.orderId })
    }
  }

  /** 报告单：检验 LAB_REPORT，检查 / 病理 EXAM_REPORT。 */
  async function printReport(d: ExamDetail) {
    const o: ExamOrderRow = d.order, r = d.report
    if (!r) return
    const patient = { name: o.patientName, patientNo: o.patientNo, genderName: dictLabel('GENDER', o.genderCode), ageText: age(ageCode(o.birthDate)) }
    const report = {
      reqNo: o.reqNo, barcode: o.barcode ?? '', specimenName: dictLabel('SPECIMEN', o.specimen), items: itemsText(o.items),
      deptName: ln({ name: o.deptName ?? '', nameEn: o.deptNameEn ?? undefined }), doctorName: o.doctorName, reporter: r.reporter ?? '',
      verifier: r.verifier ?? '', reportedAt: r.reportedAt, accessionNo: r.accessionNo ?? '', findings: r.findings ?? '', impression: r.impression ?? '',
      results: r.results.map((x) => ({ name: ln({ name: x.name, nameEn: x.nameEn ?? undefined }), value: x.value ?? '', flagText: flagText(x.flag),
        unit: x.unit ?? '', refRange: x.refRange ?? '' })),
    }
    await printDocument(r.kind === 'RESULT' ? 'LAB_REPORT' : 'EXAM_REPORT', { patient, report }, { bizId: o.id })
  }

  return { statusText, itemName, itemsText, flagText, printLabels, printReport }
}
