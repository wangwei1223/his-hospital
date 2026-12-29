import dayjs from 'dayjs'
import { useI18n } from 'vue-i18n'
import { useDictStore } from '@/stores/dict'
import { useLocaleName } from './useLocaleName'

/** 日期、年龄、字典代码按界面语言显示（I18N-05）。 */
export function useFormat() {
  const { t } = useI18n()
  const dict = useDictStore()
  const { ln } = useLocaleName()

  const date = (v?: string | null) => (v ? dayjs(v).format('YYYY-MM-DD') : '')
  const dateTime = (v?: string | null) => (v ? dayjs(v).format('YYYY-MM-DD HH:mm:ss') : '')
  const age = (v?: string | null) => {
    if (!v) return ''
    const m = v.match(/^(\d+)([YMD])$/)
    return m ? t(`age.${m[2]}`, { n: Number(m[1]) }) : v
  }
  const dictLabel = (type: string, code?: string | null) => {
    if (!code) return ''
    const item = dict.items[type]?.find((i) => i.itemCode === code)
    return item ? ln(item) : code
  }
  const enumLabel = (group: string, v?: string | null) => (v ? t(`enums.${group}.${v}`) : '')
  /** 支付方式，移动支付带渠道：移动支付（微信）。 */
  const payLabel = (method?: string | null, channel?: string | null) =>
    !method ? '' : method === 'MOBILE' && channel ? `${enumLabel('payMethod', method)}（${t(`billing.channel.${channel}`)}）` : enumLabel('payMethod', method)
  return { date, dateTime, age, dictLabel, enumLabel, payLabel }
}
