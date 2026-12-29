/**
 * 提交病历时比对病历中的过敏史与患者档案，找出需要更新到档案的内容。
 * 病历中的过敏详情是医生书写的自由文本（如"阿莫西林胶囊（0.25 g）（皮疹，中度）；海鲜；青霉素过敏"），
 * 这里只做尽力拆分，结果交给医生在对话框里确认和修正，不自动写入档案。
 * 本文件不依赖 Vue，可直接用 node 运行测试。
 */
import type { Allergy, AllergyStatus } from '@/api/types'

export interface ParsedAllergy { allergenName: string; reaction: string; severity: string }

export interface AllergySync {
  /** 病历中有、档案中没有的过敏原 */
  newAllergies: ParsedAllergy[]
  /** 病历写"无"，档案为"未询问"：可把档案标记为无已知过敏 */
  markNone: boolean
  /** 病历写"无"，档案却有过敏记录：需要医生注意（不自动作废档案记录） */
  conflict: Allergy[]
}

const SEVERITY: Record<string, string> = { 轻度: 'MILD', 轻: 'MILD', 中度: 'MODERATE', 中: 'MODERATE', 重度: 'SEVERE', 重: 'SEVERE', 严重: 'SEVERE' }
/** 括号内是药品规格（如 0.25 g、500mg）时属于名称，不是过敏反应 */
const SPEC = /\d+(\.\d+)?\s*(g|mg|μg|ug|ml|mL|l|L|万?U|IU|%|片|粒|支)\b|\d+(\.\d+)?\s*(万?单位|毫克|克|毫升)/

/** 按分隔符拆分，括号内的分隔符不拆（"皮疹、瘙痒"是一条过敏的反应）。 */
export function splitOutsideParens(text: string): string[] {
  const out: string[] = []
  let depth = 0
  let cur = ''
  for (const ch of text) {
    if (ch === '（' || ch === '(') depth++
    if ((ch === '）' || ch === ')') && depth > 0) depth--
    if (depth === 0 && /[；;、，,。\n]/.test(ch)) {
      if (cur.trim()) out.push(cur.trim())
      cur = ''
    } else cur += ch
  }
  if (cur.trim()) out.push(cur.trim())
  return out
}

/** 一段文字 → 过敏原、反应、严重程度。末尾括号是规格时保留在名称里。 */
export function parseSegment(seg: string): ParsedAllergy {
  let name = seg.trim()
  let reaction = ''
  let severity = ''
  const m = name.match(/^(.*?)[（(]([^（）()]*)[）)]\s*$/)
  if (m && m[1]!.trim() && !SPEC.test(m[2]!)) {
    name = m[1]!.trim()
    const parts = m[2]!.split(/[，,、；;\s]+/).filter(Boolean)
    const rest: string[] = []
    for (const p of parts) {
      if (SEVERITY[p]) severity = SEVERITY[p]!
      else rest.push(p)
    }
    reaction = rest.join('、')
  }
  name = name.replace(/(药物)?过敏(史)?$/, '').trim()
  return { allergenName: name, reaction, severity }
}

const norm = (s: string) => s.replace(/[\s（）()]/g, '').toLowerCase()

/** 病历中这一项是否已在档案里（名称相同，或一方是另一方的开头，如"阿莫西林"与"阿莫西林胶囊（0.25 g）"）。 */
function inArchive(name: string, archive: Allergy[]) {
  const n = norm(name)
  return archive.some((a) => {
    const x = norm(a.allergenName)
    return n === x || x.startsWith(n) || n.startsWith(x)
  })
}

const NOTHING = /^(无|否认|没有|不详|未知|-|—)$/

export function diffAllergies(recordFlag: string | null | undefined, recordDetail: string | null | undefined,
                              status: AllergyStatus | undefined, archive: Allergy[]): AllergySync {
  const result: AllergySync = { newAllergies: [], markNone: false, conflict: [] }
  if (recordFlag === '0') {
    if (archive.length) result.conflict = archive
    else if (status !== 'NONE') result.markNone = true
    return result
  }
  if (recordFlag !== '1' || !recordDetail?.trim()) return result
  const seen = new Set<string>()
  for (const seg of splitOutsideParens(recordDetail)) {
    const p = parseSegment(seg)
    if (!p.allergenName || NOTHING.test(p.allergenName)) continue
    const key = norm(p.allergenName)
    if (seen.has(key) || inArchive(p.allergenName, archive)) continue
    seen.add(key)
    result.newAllergies.push(p)
  }
  return result
}

export const hasChanges = (s: AllergySync) => s.newAllergies.length > 0 || s.markNone || s.conflict.length > 0
