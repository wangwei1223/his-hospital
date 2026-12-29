import dayjs from 'dayjs'
import JsBarcode from 'jsbarcode'
import QRCode from 'qrcode'
import type { PrintElement, PrintLayout, Scope } from './types'

/**
 * 打印渲染：模板 + 数据 → 分页 HTML。设计器画布、预览、打印共用，保证所见即所得。
 * 所有数据值都做 HTML 转义；图片只接受 data:image/ 内嵌图片。
 */
const ESC: Record<string, string> = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }
export const escapeHtml = (s: string) => s.replace(/[&<>"']/g, (c) => ESC[c]!)

export function getPath(obj: unknown, path: string): unknown {
  return path.split('.').reduce<unknown>((o, k) => (o != null && typeof o === 'object' ? (o as Record<string, unknown>)[k] : undefined), obj)
}

function format(v: unknown, fmt?: string): string {
  if (v === undefined || v === null || v === '') return ''
  switch (fmt) {
    case 'date': return dayjs(String(v)).format('YYYY-MM-DD')
    case 'datetime': return dayjs(String(v)).format('YYYY-MM-DD HH:mm')
    case 'time': return dayjs(String(v)).format('HH:mm')
    case 'money': return Number(v).toFixed(2)
    default: return String(v)
  }
}

/** 替换 {{path}} / {{path|date}}，返回纯文本。 */
export function interpolate(tpl: string, scope: Scope): string {
  return tpl.replace(/\{\{\s*([\w.]+)\s*(?:\|\s*(\w+)\s*)?\}\}/g, (_, p: string, f?: string) => format(getPath(scope, p), f))
}

/** 表格每页可容纳的行数。 */
export function rowsPerPage(el: PrintElement): number {
  const body = el.h - (el.header ? (el.headerHeight ?? 6) : 0)
  return Math.max(1, Math.floor(body / Math.max(el.rowHeight ?? 6, 1)))
}

export function pageCount(layout: PrintLayout, scope: Scope): number {
  let pages = 1
  for (const el of layout.elements) {
    if (el.type !== 'table' || !el.field) continue
    const rows = getPath(scope, el.field)
    if (Array.isArray(rows)) pages = Math.max(pages, Math.ceil(rows.length / rowsPerPage(el)))
  }
  return pages
}

function barcodeSvg(value: string, showText: boolean): string {
  if (!value) return ''
  try {
    const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg')
    JsBarcode(svg, value, { format: 'CODE128', displayValue: showText, margin: 0, fontSize: 14, height: 40, textMargin: 1 })
    svg.setAttribute('preserveAspectRatio', 'none')
    svg.setAttribute('style', 'width:100%;height:100%')
    return svg.outerHTML
  } catch {
    return `<span style="color:#c00">${escapeHtml(value)}</span>`
  }
}

const qrCache = new Map<string, string>()
async function qrSvg(value: string): Promise<string> {
  if (!value) return ''
  if (!qrCache.has(value)) {
    const s = await QRCode.toString(value, { type: 'svg', margin: 0, errorCorrectionLevel: 'M' })
    qrCache.set(value, s.replace('<svg ', '<svg style="width:100%;height:100%" '))
  }
  return qrCache.get(value)!
}

const textStyle = (el: PrintElement) =>
  `font-size:${el.fontSize ?? 9}pt;font-weight:${el.bold ? 700 : 400};text-align:${el.align ?? 'left'};`

/** 渲染元素内部内容（不含定位）。page 从 1 开始。 */
export async function renderInner(el: PrintElement, scope: Scope, page = 1): Promise<string> {
  switch (el.type) {
    case 'text':
      return `<div style="${textStyle(el)}white-space:pre-wrap;word-break:break-all">${escapeHtml(interpolate(el.text ?? '', scope))}</div>`
    case 'barcode':
      return barcodeSvg(format(getPath(scope, el.field ?? '')), el.showText !== false)
    case 'qrcode':
      return qrSvg(format(getPath(scope, el.field ?? '')))
    case 'line':
      return `<div style="width:100%;height:100%;background:#000"></div>`
    case 'rect':
      return `<div style="width:100%;height:100%;border:${el.border ?? 0.3}mm solid #000;box-sizing:border-box"></div>`
    case 'image':
      return el.src?.startsWith('data:image/') ? `<img src="${escapeHtml(el.src)}" style="width:100%;height:100%;object-fit:contain">` : ''
    case 'table': {
      const all = getPath(scope, el.field ?? '')
      const per = rowsPerPage(el)
      const rows = Array.isArray(all) ? all.slice((page - 1) * per, page * per) : []
      const cols = el.columns ?? []
      // 列宽用 colgroup 按比例分配（内边距含在列宽内），表格不会超出元素宽度而裁掉最后一列
      const total = cols.reduce((n, c) => n + (c.width > 0 ? c.width : 0), 0) || 1
      const colgroup = `<colgroup>${cols.map((c) => `<col style="width:${((c.width > 0 ? c.width : 0) / total * 100).toFixed(3)}%">`).join('')}</colgroup>`
      const cell = (c: { width: number; align?: string }, h: number, content: string, bold = false) =>
        `<td style="height:${h}mm;box-sizing:border-box;text-align:${c.align ?? 'left'};font-weight:${bold ? 700 : 400};overflow:hidden;word-break:break-all;padding:0 0.5mm;vertical-align:middle">${content}</td>`
      const head = el.header ? `<tr>${cols.map((c) => cell(c, el.headerHeight ?? 6, escapeHtml(c.title), true)).join('')}</tr>` : ''
      const body = rows.map((r) => `<tr>${cols.map((c) => cell(c, el.rowHeight ?? 6,
        escapeHtml(interpolate(c.text ?? '', { ...scope, ...(r as Scope) })))).join('')}</tr>`).join('')
      return `<table style="border-collapse:collapse;table-layout:fixed;font-size:${el.fontSize ?? 9}pt;width:100%">${colgroup}${head}${body}</table>`
    }
  }
  return ''
}

const box = (el: PrintElement, inner: string) =>
  `<div class="el" style="left:${el.x}mm;top:${el.y}mm;width:${el.w}mm;height:${Math.max(el.h, 0.1)}mm">${inner}</div>`

export const PRINT_CSS = `.page{position:relative;overflow:hidden;background:#fff;color:#000;
font-family:"PingFang SC","Microsoft YaHei","Noto Sans CJK SC",SimSun,sans-serif}
.el{position:absolute;box-sizing:border-box;overflow:hidden;line-height:1.25}`

/** 渲染全部页面。 */
export async function renderPages(layout: PrintLayout, paper: { w: number; h: number }, data: Scope): Promise<string> {
  const base: Scope = { now: new Date().toISOString(), ...data }
  const pages = pageCount(layout, base)
  const out: string[] = []
  for (let p = 1; p <= pages; p++) {
    const scope = { ...base, page: p, pages }
    const inner = await Promise.all(layout.elements.map(async (el) => box(el, await renderInner(el, scope, p))))
    out.push(`<div class="page" style="width:${paper.w}mm;height:${paper.h}mm">${inner.join('')}</div>`)
  }
  return out.join('')
}

/** 完整打印文档（@page 设为纸张尺寸、零边距）。 */
export function buildDocument(pagesHtml: string, paper: { w: number; h: number }, title = 'print'): string {
  return `<!DOCTYPE html><html><head><meta charset="utf-8"><title>${escapeHtml(title)}</title><style>
@page{size:${paper.w}mm ${paper.h}mm;margin:0}html,body{margin:0;padding:0}
${PRINT_CSS}.page{page-break-after:always;break-after:page}.page:last-child{page-break-after:auto;break-after:auto}
@media screen{body{background:#e5e7eb;padding:8px}.page{margin:0 auto 8px;box-shadow:0 1px 4px rgba(0,0,0,.2)}}
</style></head><body>${pagesHtml}</body></html>`
}

/** 通过隐藏 iframe 调起浏览器打印。 */
export function printHtml(doc: string): Promise<void> {
  return new Promise((resolve) => {
    const iframe = document.createElement('iframe')
    iframe.setAttribute('style', 'position:fixed;right:0;bottom:0;width:0;height:0;border:0;visibility:hidden')
    iframe.srcdoc = doc
    iframe.onload = () => {
      const w = iframe.contentWindow!
      setTimeout(() => {
        w.focus()
        w.print()
        setTimeout(() => { iframe.remove(); resolve() }, 1000)
      }, 50)
    }
    document.body.appendChild(iframe)
  })
}

export function parseLayout(content?: string | null): PrintLayout {
  try {
    const l = JSON.parse(content || '{"elements":[]}') as PrintLayout
    return Array.isArray(l.elements) ? l : { elements: [] }
  } catch {
    return { elements: [] }
  }
}
