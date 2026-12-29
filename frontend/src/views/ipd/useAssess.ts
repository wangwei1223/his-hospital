import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import { assessApi } from '@/api'
import type { AssessScale, AssessScaleCode, AssessState, Assessment, ScaleLevel } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'
import { useDictStore } from '@/stores/dict'

export const RISK_SCALES: AssessScaleCode[] = ['BARTHEL', 'BRADEN', 'MORSE', 'PAIN']
export const ALL_SCALES: AssessScaleCode[] = ['ADMISSION', ...RISK_SCALES]
export const TRIGGERS = ['ROUTINE', 'TRANSFER_IN', 'CHANGE', 'POST_OP', 'INTERVENTION', 'DISCHARGE']
export const MEASURE_DICTS = ['NUR_MEASURE_BRADEN', 'NUR_MEASURE_MORSE', 'NUR_MEASURE_PAIN']
export const ADMISSION_DICTS = ['NUR_ADMIT_MODE', 'NUR_COMMUNICATION', 'NUR_APPETITE', 'NUR_SLEEP', 'NUR_URINE', 'NUR_STOOL', 'NUR_SKIN', 'NUR_TUBE',
  'NUR_MOOD', 'NUR_HABIT', 'NUR_EDU', 'NUR_PAIN_NATURE']
export const STATE_TAG: Record<AssessState, 'danger' | 'warning' | 'info' | 'success'> = { OVERDUE: 'danger', DUE: 'warning', PLANNED: 'info', DONE: 'success' }
/** 风险等级颜色：risk 0 无 / 1 低 / 2 中 / 3 高 / 4 极高。 */
export const riskTag = (risk?: number | null): 'danger' | 'warning' | 'primary' | 'success' | 'info' =>
  risk == null ? 'info' : risk >= 3 ? 'danger' : risk === 2 ? 'warning' : risk === 1 ? 'primary' : 'success'

const cache = ref<AssessScale[]>([])
let pending: Promise<AssessScale[]> | null = null

/** 量表定义（缓存）与显示辅助。 */
export function useAssess() {
  const { t } = useI18n()
  const { ln } = useLocaleName()
  const dict = useDictStore()

  async function loadScales(force = false) {
    if (force || !cache.value.length) {
      pending ??= assessApi.scales()
      try { cache.value = await pending } finally { pending = null }
    }
    return cache.value
  }
  const setScales = (list: AssessScale[]) => { cache.value = list }
  const scale = (code?: string | null) => cache.value.find((s) => s.code === code)
  const level = (code?: string | null, lv?: string | null): ScaleLevel | undefined => scale(code)?.levels.find((l) => l.code === lv)
  const levelFor = (code: string, score: number) => scale(code)?.levels.find((l) => score >= l.min && score <= l.max)
  const levelName = (code?: string | null, lv?: string | null) => { const l = level(code, lv); return l ? ln(l) : '' }
  const scaleName = (code: string) => t(`nas.scale.${code}`)
  const fullName = (code: string) => t(`nas.scaleFull.${code}`)
  const time = (v?: string | null) => (v ? dayjs(v).format('MM-DD HH:mm') : '')
  const timeFull = (v?: string | null) => (v ? dayjs(v).format('YYYY-MM-DD HH:mm') : '')
  const triggerLabel = (v?: string | null) => (v ? t(`nas.trigger.${v}`) : '')
  const score = (v?: number | null) => (v == null ? '' : String(Number(v)))
  const dictText = (type: string, codes?: unknown) =>
    (Array.isArray(codes) ? codes : codes ? [codes] : []).map((c) => {
      const it = (dict.items[type] ?? []).find((x) => x.itemCode === c)
      return it ? ln(it) : String(c)
    }).join('、')

  /** 各条目得分明细（打印、列表用）。 */
  function detail(a: Assessment) {
    const s = scale(a.scaleCode)
    if (!s) return ''
    if (a.scaleCode === 'PAIN') {
      const x = a.extra ?? {}
      return [x.tool ? t(`nas.pain.${x.tool}`) : '', x.location ? `${t('nas.pain.location')}：${x.location}` : '',
        x.nature ? `${t('nas.pain.nature')}：${dictText('NUR_PAIN_NATURE', x.nature)}` : ''].filter(Boolean).join('；')
    }
    return s.items.map((it) => `${ln(it)} ${a.answers?.[it.code] ?? '-'}`).join('、')
  }
  function measuresText(a: Assessment) {
    const s = scale(a.scaleCode)
    return [s?.measureDict ? dictText(s.measureDict, a.measures) : '', a.measureNote ?? ''].filter(Boolean).join('；')
  }
  return { loadScales, setScales, scales: cache, scale, level, levelFor, levelName, scaleName, fullName, time, timeFull, triggerLabel, score, dictText, detail, measuresText }
}
