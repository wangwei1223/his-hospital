import type { HistoryCategory } from '@/api/types'

/** 各类病史的录入方式：名称从哪个字典选、是否有关系/慢性病字段、常用项提示。 */
export interface CategoryConfig {
  key: HistoryCategory
  catalog?: 'diagnoses' | 'procedures'
  relation?: boolean
  chronic?: boolean
  suggestions?: { zh: string; en: string }[]
}

export const RELATIONS = ['FATHER', 'MOTHER', 'SIBLING', 'CHILD', 'GRANDPARENT', 'OTHER'] as const

export const CATEGORIES: CategoryConfig[] = [
  { key: 'DISEASE', catalog: 'diagnoses', chronic: true },
  { key: 'SURGERY', catalog: 'procedures' },
  { key: 'TRAUMA', suggestions: [
    { zh: '骨折', en: 'Fracture' }, { zh: '颅脑外伤', en: 'Head injury' }, { zh: '烧伤', en: 'Burn' }, { zh: '交通事故伤', en: 'Road traffic injury' },
  ] },
  { key: 'TRANSFUSION', suggestions: [
    { zh: '悬浮红细胞', en: 'Red blood cells' }, { zh: '新鲜冰冻血浆', en: 'Fresh frozen plasma' }, { zh: '血小板', en: 'Platelets' },
    { zh: '冷沉淀', en: 'Cryoprecipitate' }, { zh: '全血', en: 'Whole blood' },
  ] },
  { key: 'FAMILY', catalog: 'diagnoses', relation: true },
  { key: 'INFECTIOUS', suggestions: [
    { zh: '乙型病毒性肝炎', en: 'Hepatitis B' }, { zh: '丙型病毒性肝炎', en: 'Hepatitis C' }, { zh: '肺结核', en: 'Pulmonary tuberculosis' },
    { zh: '梅毒', en: 'Syphilis' }, { zh: '艾滋病', en: 'HIV/AIDS' }, { zh: '伤寒', en: 'Typhoid' }, { zh: '血吸虫病', en: 'Schistosomiasis' },
  ] },
  { key: 'VACCINATION', suggestions: [
    { zh: '乙肝疫苗', en: 'Hepatitis B vaccine' }, { zh: '卡介苗', en: 'BCG vaccine' }, { zh: '流感疫苗', en: 'Influenza vaccine' },
    { zh: '新冠病毒疫苗', en: 'COVID-19 vaccine' }, { zh: '肺炎球菌疫苗', en: 'Pneumococcal vaccine' }, { zh: '狂犬病疫苗', en: 'Rabies vaccine' },
    { zh: '破伤风疫苗', en: 'Tetanus vaccine' }, { zh: 'HPV 疫苗', en: 'HPV vaccine' },
  ] },
]

export const categoryConfig = (k: HistoryCategory) => CATEGORIES.find((c) => c.key === k)!

/** 时间可只填年或年月：2015、2015-06、2015-06-30 */
export const OCCUR_TIME = /^\d{4}(-(0[1-9]|1[0-2])(-(0[1-9]|[12]\d|3[01]))?)?$/
