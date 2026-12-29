import { useI18n } from 'vue-i18n'
import type { DrugReqDetail } from '@/api/types'
import { printDocument } from '@/print'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { num } from '@/views/opd/clinic/useClinic'

type Tag = 'success' | 'warning' | 'info' | 'danger' | 'primary'
export const REQ_TAG: Record<string, Tag> = { SUBMITTED: 'warning', DISPENSED: 'success', CANCELLED: 'info' }
export const ITEM_TAG: Record<string, Tag> = { PENDING: 'warning', DISPENSED: 'success', SHORT: 'danger', CANCELLED: 'info' }
export const RET_TAG: Record<string, Tag> = { SUBMITTED: 'warning', CONFIRMED: 'success', REJECTED: 'danger', CANCELLED: 'info' }

/** 数量去掉多余的 0：1.5000 → 1.5。 */
export const nq = (v: number | string | null | undefined) => num(Number(v ?? 0))

/** 住院领药公用：药品名称（含规格）、打印发药汇总单 / 摆药单。 */
export function useDrugReq() {
  const { enumLabel } = useFormat()
  const { ln } = useLocaleName()
  const { t } = useI18n()

  /** 发药汇总单（IP_DISPENSE_SUMMARY）或摆药单（IP_DISPENSE_DETAIL，按床号）。 */
  async function printReq(d: DrugReqDetail, detail: boolean) {
    const r = d.req
    const head = {
      reqNo: r.reqNo, wardName: ln({ name: r.wardName ?? '', nameEn: r.wardNameEn ?? undefined }),
      pharmacyName: ln({ name: r.pharmacyName ?? '', nameEn: r.pharmacyNameEn ?? undefined }), kindName: enumLabel('drugReqKind', r.kind),
      planDate: r.planDate ?? '', submittedName: r.submittedName ?? '', submittedAt: r.submittedAt, dispensedName: r.dispensedName ?? '',
      dispensedAt: r.dispensedAt, patientCount: r.patientCount, amount: r.amount ?? 0,
    }
    const name = (x: { drugName: string; drugNameEn?: string | null }) => ln({ name: x.drugName, nameEn: x.drugNameEn ?? undefined })
    if (detail) {
      const rows = d.items.map((i) => ({
        bedNo: i.bedNo ?? '', patientName: i.patientName, admissionNo: i.admissionNo, name: name(i), spec: i.spec ?? '', usage: i.usage ?? '',
        qtyText: `${nq(i.qty)}${i.unit ?? ''}`, statusName: i.status ? enumLabel('drugReqItemStatus', i.status) : '',
      }))
      await printDocument('IP_DISPENSE_DETAIL', { req: { ...head, rows } })
    } else {
      const rows = d.summary.map((s, i) => ({
        no: i + 1, name: name(s), spec: s.spec ?? '', qty: nq(s.qty), unit: s.unit ?? '', location: s.location ?? '',
        remark: s.enough ? '' : t('ipr.notEnough'),
      }))
      await printDocument('IP_DISPENSE_SUMMARY', { req: { ...head, rows } })
    }
  }
  /** 药品名称（按界面语言）+ 规格（名称已含规格时不重复）。 */
  function drugText(x: { drugName: string; drugNameEn?: string | null; spec?: string | null }) {
    const n = ln({ name: x.drugName, nameEn: x.drugNameEn ?? undefined })
    return x.spec && !n.includes(x.spec) ? `${n} ${x.spec}` : n
  }
  return { printReq, drugText }
}
