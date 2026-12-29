/** 书写时限与内容检查结果的显示（EMR-06/08）：状态标签、规则名称、截止与超时说明。 */
import dayjs from 'dayjs'
import { useI18n } from 'vue-i18n'
import type { EmrTlItem, EmrTlState } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'
import { CONCEPTS } from './concepts'

type Tag = 'success' | 'warning' | 'info' | 'danger' | 'primary'
export const TL_TAG: Record<EmrTlState, Tag> = { DONE: 'success', LATE: 'warning', DUE: 'info', SOON: 'warning', OVERDUE: 'danger', DEFECT: 'danger' }
/** 显示顺序：超时未完成、即将到期、待完成、内容缺陷、超时完成、按时完成 */
const ORDER: EmrTlState[] = ['OVERDUE', 'SOON', 'DUE', 'DEFECT', 'LATE', 'DONE']
export const byUrgency = (a: EmrTlItem, b: EmrTlItem) =>
  ORDER.indexOf(a.state) - ORDER.indexOf(b.state) || (a.deadline ?? '9').localeCompare(b.deadline ?? '9')

export function useTimeLimit() {
  const { t, locale } = useI18n()
  const { ln } = useLocaleName()
  const md = (v?: string | null) => (v ? dayjs(v).format('MM-DD HH:mm') : '')
  /** 时长：不足 1 小时按分钟，不足 2 天按小时，否则按天 */
  function span(from: string, to: string) {
    const m = Math.max(0, dayjs(to).diff(dayjs(from), 'minute'))
    if (m < 60) return t('emr.tl.minutes', { n: m })
    if (m < 48 * 60) return t('emr.tl.hours', { n: Math.floor(m / 60) })
    return t('emr.tl.days', { n: Math.floor(m / 1440) })
  }
  const ruleName = (i: EmrTlItem) => ln({ name: i.name, nameEn: i.nameEn })
  const concept = (id?: string | null) => {
    const c = CONCEPTS.find((x) => x.id === id)
    return c ? (locale.value === 'en-US' ? c.en : c.zh) : (id ?? '')
  }
  /** 一行说明：截止时间与剩余 / 超出时长，或内容缺陷 */
  function detail(i: EmrTlItem, now = dayjs().toISOString()) {
    if (i.kind === 'FIELD')
      return i.length ? t('emr.tl.tooLong', { field: concept(i.conceptId), n: i.length, max: i.maxLen }) : t('emr.tl.empty', { field: concept(i.conceptId) })
    if (!i.deadline) return t('emr.tl.beforeEvent')
    switch (i.state) {
      case 'DONE': return t('emr.tl.doneAt', { at: md(i.doneAt) })
      case 'LATE': return t('emr.tl.lateBy', { at: md(i.doneAt), d: md(i.deadline), late: span(i.deadline, i.doneAt!) })
      case 'OVERDUE': return t('emr.tl.overdueBy', { d: md(i.deadline), late: span(i.deadline, now) })
      default: return t('emr.tl.dueIn', { d: md(i.deadline), left: span(now, i.deadline) })
    }
  }
  const stateLabel = (s: EmrTlState) => t(`emr.tl.state.${s}`)
  return { ruleName, detail, stateLabel, concept, md }
}
