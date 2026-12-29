import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { catalogApi } from '@/api'
import type { CatalogRow, IpOrder, OrderCategory, OrderStatus } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { num } from '@/views/opd/clinic/useClinic'

type Tag = 'success' | 'warning' | 'info' | 'danger' | 'primary'
export const CATEGORIES: OrderCategory[] = ['DRUG', 'HERBAL', 'TREAT', 'NURSING', 'DIET', 'CONDITION', 'EXAM', 'TEXT', 'TRANSFER', 'DISCHARGE']
export const ORDER_TAG: Record<OrderStatus, Tag> = {
  DRAFT: 'info', SUBMITTED: 'warning', VERIFIED: 'success', REJECTED: 'danger', STOP_PENDING: 'warning', STOPPED: 'info', CANCELLED: 'info', COMPLETED: 'info',
}
export const PHARM_TAG: Record<string, Tag> = { PENDING: 'warning', APPROVED: 'success', REJECTED: 'danger' }
/** 已结束（不再执行）的医嘱：灰显。 */
export const ended = (o: IpOrder) => ['STOPPED', 'CANCELLED', 'COMPLETED'].includes(o.status)

/** 频次目录（全局缓存一份）。 */
const freqs = ref<CatalogRow[]>([])
let loading: Promise<void> | null = null
export function loadFreqs() {
  loading ??= catalogApi('frequencies').options({ limit: 100 }).then((l) => { freqs.value = l })
  return loading
}

/** 住院医嘱公用：名称、用法、状态说明。 */
export function useOrders() {
  const { t } = useI18n()
  const { dictLabel, enumLabel, dateTime } = useFormat()
  const { ln } = useLocaleName()

  const freqName = (c?: string | null) => {
    if (!c) return ''
    const f = freqs.value.find((x) => x.code === c)
    return f ? ln(f) : c
  }
  const itemName = (o: IpOrder) => (o.category === 'DIET' ? dictLabel('DIET', o.itemCode) || o.itemName
    : o.category === 'CONDITION' ? dictLabel('ILL_STATE', o.itemCode) || o.itemName : ln({ name: o.itemName, nameEn: o.itemNameEn ?? undefined }))
  const herbName = (h: IpOrder['herbs'][number]) => ln({ name: h.drugName, nameEn: h.drugNameEn ?? undefined })

  /** 医嘱内容（第一行）：药名 规格 / 中药明细 / 项目名称。 */
  function content(o: IpOrder) {
    if (o.category === 'HERBAL')
      return o.herbs.map((h) => `${herbName(h)} ${num(h.dose)}${h.unit}${h.decoctMethod ? `(${dictLabel('DECOCT_METHOD', h.decoctMethod)})` : ''}`).join('　')
    return [itemName(o), o.category === 'DRUG' ? o.spec : ''].filter(Boolean).join(' ')
  }
  /** 用法（第二行）：剂量 途径 频次；中药为剂数、煎法、用法。 */
  function usage(o: IpOrder) {
    switch (o.category) {
      case 'DRUG':
        return [`${num(o.dose)}${o.doseUnit ?? ''}`, dictLabel('ROUTE', o.route), freqName(o.frequency), o.days ? t('clinic.daysN', { n: o.days }) : '']
          .filter(Boolean).join(' ')
      case 'HERBAL':
        return [enumLabel('drugCategory', o.herbForm), `${o.herbDoses}${t('clinic.herbDosesUnit')}`, enumLabel('decoction', o.decoction),
          freqName(o.herbFrequency), o.herbUsage].filter(Boolean).join(' ')
      case 'TREAT': case 'TEXT':
        return freqName(o.frequency)
      case 'EXAM':
        return o.clinicalNote ?? ''
      default:
        return ''
    }
  }
  /** 临时医嘱的数量列。 */
  const qtyText = (o: IpOrder) => (o.orderType === 'TEMP' && o.qty != null ? `${num(o.qty)}${o.unit ?? ''}` : '')
  const execDept = (o: IpOrder) => (o.execDeptName ? ln({ name: o.execDeptName, nameEn: o.execDeptNameEn ?? undefined }) : '')
  const short = (v?: string | null) => (v ? dateTime(v).slice(5, 16) : '')

  /** 状态补充说明：退回原因、事后审核意见、停止时间等。 */
  function note(o: IpOrder) {
    if (o.status === 'REJECTED')
      return t('ipo.rejectedBy', { src: enumLabel('rejectSource', o.rejectSource), name: o.rejectedName ?? '', reason: o.rejectReason ?? '' })
    if (o.status === 'CANCELLED') return t('ipo.cancelledNote', { name: o.cancelName ?? '', reason: o.cancelReason ?? '' })
    if (o.status === 'STOP_PENDING' || o.status === 'STOPPED') return t('ipo.stopNote', { at: short(o.stopAt), name: o.stopName ?? '', reason: stopReason(o.stopReason) })
    if (o.pharmStatus === 'REJECTED' && o.pharmPost) return t('ipo.postRejected', { name: o.pharmName ?? '', reason: o.pharmComment ?? '' })
    return ''
  }

  /** 停止原因：自动停止的存为 AUTO:新医嘱号。 */
  const stopReason = (r?: string | null) => (r?.startsWith('AUTO:') ? t('ipo.autoStopReason', { no: r.slice(5) }) : (r ?? ''))
  /** 操作记录说明：重新下达存 R{修改次数}，停止存停止时间。 */
  function logComment(l: { action: string; comment?: string | null }) {
    const c = l.comment ?? ''
    if (l.action === 'SUBMIT' && /^R\d+$/.test(c)) return t('ipo.logResubmit', { n: c.slice(1) })
    if (l.action === 'STOP' && c) return t('ipo.logStopAt', { at: c })
    return c
  }

  /** 成组标记：组首 ┓、组中 ┃、组尾 ┛。list 为已排序的同一张表。 */
  function groupMark(list: IpOrder[], i: number) {
    const o = list[i]!
    if (!o.groupId) return ''
    const prev = list[i - 1]?.groupId === o.groupId, next = list[i + 1]?.groupId === o.groupId
    return !prev && next ? '┓' : prev && next ? '┃' : prev && !next ? '┛' : ''
  }

  return { freqs, freqName, itemName, content, usage, qtyText, execDept, short, note, groupMark, logComment }
}
