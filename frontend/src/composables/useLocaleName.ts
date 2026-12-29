import { useI18n } from 'vue-i18n'

interface Named { name?: string; nameEn?: string | null }

/** 双语名称：英文界面优先显示英文名，没有英文名时回退中文（I18N-04）。 */
export function useLocaleName() {
  const { locale } = useI18n()
  const ln = (o?: Named | null) => {
    if (!o) return ''
    return locale.value === 'en-US' && o.nameEn ? o.nameEn : (o.name ?? '')
  }
  return { ln, locale }
}
