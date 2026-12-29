import type { IEditorData, IElement } from '@hufe921/canvas-editor'
import { CONCEPTS, conceptById } from './concepts'

/** 遍历文档中所有控件（含表格单元格内的）。与服务端 StructuredExtractor 的遍历方式一致。 */
export function eachControl(data: Partial<IEditorData>, fn: (el: IElement) => void) {
  const walk = (n: unknown): void => {
    if (Array.isArray(n)) { n.forEach(walk); return }
    if (!n || typeof n !== 'object') return
    const el = n as IElement
    if (el.type === 'control' && el.control) { fn(el); return }
    Object.values(n).forEach(walk)
  }
  walk([data.header, data.main, data.footer])
}

const textOf = (v: IElement[] | null | undefined) => (v ?? []).map((e) => e.value).join('').replace(/\u200b/g, '').trim()

export interface PreviewValue { conceptId: string; text: string; code?: string | null; required: boolean; hidden: boolean }

/** 界面预览用：提取数据元的当前值（权威值以服务端提取为准）。 */
export function extract(data: Partial<IEditorData>): PreviewValue[] {
  const out = new Map<string, PreviewValue>()
  eachControl(data, (el) => {
    const c = el.control!
    if (!c.conceptId) return
    // 选择类控件的 value 含全部选项文字（复选框），以选中代码对应的选项为准（与服务端一致）
    const choice = ['select', 'checkbox', 'radio'].includes(c.type)
    const codes = c.code ? String(c.code).split(',') : []
    const text = choice ? (c.valueSets ?? []).filter((s) => codes.includes(s.code)).map((s) => s.value).join('、') : textOf(c.value)
    const prev = out.get(c.conceptId)
    if (!prev || (!prev.text && text)) out.set(c.conceptId, { conceptId: c.conceptId, text, code: c.code, required: !!c.required, hidden: !!c.hide })
  })
  return [...out.values()]
}

/** 必填未填的数据元。 */
export const missingRequired = (data: Partial<IEditorData>) => extract(data).filter((v) => v.required && !v.hidden && !v.text && !v.code)

/** 把系统数据（患者信息、科室、医师等）写入对应控件。在创建编辑器之前对 JSON 操作，不受控件"禁止编辑"限制。 */
export function fillValues(data: IEditorData, values: Record<string, string | undefined>): IEditorData {
  eachControl(data, (el) => {
    const id = el.control!.conceptId
    if (id && values[id] !== undefined) el.control!.value = values[id] ? [{ value: values[id]! }] : null
  })
  return data
}

/** 在控件已有文字（模板预置的常用语）前插入一段文字；控件为空时直接填入。 */
export function prependValues(data: IEditorData, values: Record<string, string>): IEditorData {
  eachControl(data, (el) => {
    const c = el.control!
    const v = c.conceptId ? values[c.conceptId] : undefined
    if (!v) return
    c.value = [{ value: v }, ...(c.value ?? [])]
  })
  return data
}

/** 设置选择类控件的选中代码（如转科记录的"转出 / 转入"），显示文字取对应选项。 */
export function fillCodes(data: IEditorData, codes: Record<string, string>): IEditorData {
  eachControl(data, (el) => {
    const c = el.control!
    const code = c.conceptId ? codes[c.conceptId] : undefined
    if (!code) return
    const opt = c.valueSets?.find((v) => v.code === code)
    if (!opt) return
    c.code = code
    c.value = [{ value: opt.value }]
  })
  return data
}

/** 另存为模板前清除患者相关的系统数据，保留医生预置的常用文字。 */
export function clearAuto(data: IEditorData): IEditorData {
  const auto = new Set(CONCEPTS.filter((c) => c.auto && c.id !== 'HOSPITAL_NAME').map((c) => c.id))
  eachControl(data, (el) => { if (el.control!.conceptId && auto.has(el.control!.conceptId)) el.control!.value = null })
  return data
}

export const conceptLabel = (id: string, locale: string) => {
  const c = conceptById(id)
  return c ? (locale === 'en-US' ? c.en : c.zh) : id
}
