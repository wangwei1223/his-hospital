import type { IEditorData } from '@hufe921/canvas-editor'
import type { Allergy, AllergyStatus, HistoryCategory, HistoryEntry, PatientHealth } from '@/api/types'
import { eachControl } from './document'

/**
 * 患者档案（过敏史、病史）→ 病历控件的值。病历正文用医院语言（中文）书写，与界面语言无关。
 * 档案里没有信息的项不返回（不覆盖模板预置文字，也不替医生下结论）；"未询问"的过敏史留空，由医生询问后填写。
 */
export type ArchiveValue = { text: string; code?: string }
export type ArchiveKey = 'ALLERGY_FLAG' | 'ALLERGY_DETAIL' | 'PAST_HISTORY' | 'PERSONAL_HISTORY' | 'MARITAL_HISTORY' | 'MENSTRUAL_HISTORY' | 'FAMILY_HISTORY'
export type ArchiveValues = Partial<Record<ArchiveKey, ArchiveValue>>

const SEVERITY: Record<string, string> = { MILD: '轻度', MODERATE: '中度', SEVERE: '重度' }
/** 既往史中各类病史的书写顺序与称谓 */
const ORDER: { key: HistoryCategory; label: string; denied: string }[] = [
  { key: 'DISEASE', label: '疾病史', denied: '重大疾病史' },
  { key: 'INFECTIOUS', label: '传染病史', denied: '传染病史' },
  { key: 'SURGERY', label: '手术史', denied: '手术史' },
  { key: 'TRAUMA', label: '外伤史', denied: '外伤史' },
  { key: 'TRANSFUSION', label: '输血史', denied: '输血史' },
  { key: 'VACCINATION', label: '预防接种史', denied: '预防接种史' },
]

/** 2015 → 2015年；2015-06 → 2015年6月；完整日期原样 */
function when(t?: string | null) {
  if (!t) return ''
  const [y, m, d] = t.split('-')
  return d ? t : m ? `${y}年${+m!}月` : `${y}年`
}

function item(e: HistoryEntry) {
  const extra = [when(e.occurTime), e.chronic ? '慢性病' : '', e.detail ?? ''].filter(Boolean)
  return extra.length ? `${e.itemName}（${extra.join('，')}）` : e.itemName
}

export function pastHistoryText(h: PatientHealth | null): string | undefined {
  if (!h) return undefined
  const sentences: string[] = []
  const denied: string[] = []
  for (const c of ORDER) {
    const list = h.history.filter((e) => e.category === c.key)
    if (list.length) sentences.push(`${c.label}：${list.map(item).join('；')}。`)
    else if (h.denied.includes(c.key)) denied.push(c.denied)
  }
  if (denied.length) sentences.push(`否认${denied.join('、')}。`)
  return sentences.length ? sentences.join('') : undefined
}

const SMOKING: Record<string, string> = { NEVER: '不吸烟', CURRENT: '吸烟', FORMER: '已戒烟' }
const DRINKING: Record<string, string> = { NEVER: '不饮酒', OCCASIONAL: '偶尔饮酒', REGULAR: '经常饮酒', FORMER: '已戒酒' }
const RELATION: Record<string, string> = { FATHER: '父亲', MOTHER: '母亲', SIBLING: '兄弟姐妹', CHILD: '子女', GRANDPARENT: '祖父母/外祖父母', OTHER: '其他亲属' }
const sentence = (parts: (string | null | undefined | false)[]) => {
  const p = parts.filter(Boolean) as string[]
  return p.length ? `${p.join('，')}。` : undefined
}

/** 个人史：吸烟、饮酒及其他 */
export function personalText(h: PatientHealth | null): string | undefined {
  const p = h?.profile
  if (!p) return undefined
  return sentence([
    p.smoking ? (p.smokingDetail && p.smoking !== 'NEVER' ? `${SMOKING[p.smoking]}（${p.smokingDetail}）` : SMOKING[p.smoking]) : '',
    p.drinking ? (p.drinkingDetail && p.drinking !== 'NEVER' ? `${DRINKING[p.drinking]}（${p.drinkingDetail}）` : DRINKING[p.drinking]) : '',
    p.personalNote,
  ])
}

/** 婚育史：孕产次及婚育情况 */
export function maritalText(h: PatientHealth | null): string | undefined {
  const p = h?.profile
  if (!p) return undefined
  const gp = p.pregnancies != null || p.births != null ? `孕${p.pregnancies ?? '-'}产${p.births ?? '-'}` : ''
  return sentence([gp, p.obstetricNote])
}

/** 月经史：初潮年龄 经期/周期 末次月经或绝经年龄（月经史公式的文字写法） */
export function menstrualText(h: PatientHealth | null): string | undefined {
  const p = h?.profile
  if (!p) return undefined
  const parts = [
    p.menarcheAge != null ? `初潮${p.menarcheAge}岁` : '',
    p.periodDays || p.cycleDays ? `经期${p.periodDays ?? '-'}天，周期${p.cycleDays ?? '-'}天` : '',
    p.menopause ? `已绝经${p.menopauseAge != null ? `（${p.menopauseAge}岁）` : ''}` : (p.lmp ? `末次月经${p.lmp}` : ''),
    p.menstrualNote,
  ]
  return sentence(parts)
}

/** 家族史：家族病史条目；明确否认时写"否认家族遗传病史" */
export function familyText(h: PatientHealth | null): string | undefined {
  if (!h) return undefined
  const list = h.history.filter((e) => e.category === 'FAMILY')
  if (list.length) return `${list.map((e) => (e.relation ? `${RELATION[e.relation] ?? e.relation}：${item(e)}` : item(e))).join('；')}。`
  return h.denied.includes('FAMILY') ? '否认家族遗传病史。' : undefined
}

export function allergyValues(status: AllergyStatus | undefined, allergies: Allergy[]): ArchiveValues {
  if (status === 'HAS' && allergies.length) {
    const text = allergies.map((a) => {
      const extra = [a.reaction, a.severity ? SEVERITY[a.severity] : ''].filter(Boolean)
      return extra.length ? `${a.allergenName}（${extra.join('，')}）` : a.allergenName
    }).join('；')
    return { ALLERGY_FLAG: { code: '1', text: '有' }, ALLERGY_DETAIL: { text } }
  }
  if (status === 'NONE') return { ALLERGY_FLAG: { code: '0', text: '无' }, ALLERGY_DETAIL: { text: '' } }
  return {}
}

export function archiveValues(status: AllergyStatus | undefined, allergies: Allergy[], health: PatientHealth | null, female = false): ArchiveValues {
  const v = allergyValues(status, allergies)
  const texts: [ArchiveKey, string | undefined][] = [
    ['PAST_HISTORY', pastHistoryText(health)], ['PERSONAL_HISTORY', personalText(health)], ['MARITAL_HISTORY', maritalText(health)],
    ['MENSTRUAL_HISTORY', female ? menstrualText(health) : undefined], ['FAMILY_HISTORY', familyText(health)],
  ]
  for (const [k, x] of texts) if (x) v[k] = { text: x }
  return v
}

/** 新建病历时写入文档 JSON（创建编辑器之前）。选择类控件同时写选项代码与显示文字。 */
export function fillArchive(data: IEditorData, values: ArchiveValues): IEditorData {
  eachControl(data, (el) => {
    const c = el.control!
    const v = c.conceptId ? values[c.conceptId as keyof ArchiveValues] : undefined
    if (!v) return
    if (v.code !== undefined) {
      c.code = v.code
      const label = c.valueSets?.find((s) => s.code === v.code)?.value ?? v.text
      c.value = label ? [{ value: label }] : null
    } else {
      c.value = v.text ? [{ value: v.text }] : null
    }
  })
  return data
}
