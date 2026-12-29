import { http } from '@/api/http'
import { orgApi } from '@/api'
import { buildDocument, parseLayout, printHtml, renderPages } from './engine'
import type { PrintTemplateDto, Scope } from './types'
import { ElMessage } from 'element-plus'
import { i18n } from '@/i18n'
import { agent, AgentError, hasCapability } from '@/agent'

let orgCache: Scope | undefined
async function org(): Promise<Scope> {
  if (!orgCache) {
    const i = await orgApi.institution()
    orgCache = { name: i?.name ?? '', nameEn: i?.nameEn ?? '', address: i?.address ?? '', phone: i?.phone ?? '' }
  }
  return orgCache
}

export const printApi = {
  resolve: (bizType: string, code?: string) => http.get<PrintTemplateDto>('/print/resolve', { bizType, code }),
  log: (f: { bizType: string; bizId?: string; templateId?: string; copies?: number }) => http.post<string>('/print/log', f, { silent: true }),
}

/**
 * 业务打印入口：取模板 → 渲染 → 打印 → 记审计。
 * 本机装了本地助手且给该单据配置了打印机时静默打印；否则（或静默打印失败）调起浏览器打印对话框。
 */
export async function printDocument(bizType: string, data: Scope, opts: { code?: string; bizId?: string } = {}): Promise<'agent' | 'browser'> {
  return printDocuments(bizType, [data], opts)
}

/** 批量打印同一种单据（如一批瓶贴、标本条码）：合成一个文档，只调起一次打印。 */
export async function printDocuments(bizType: string, list: Scope[], opts: { code?: string; bizId?: string } = {}): Promise<'agent' | 'browser'> {
  const tpl = await printApi.resolve(bizType, opts.code)
  const paper = { w: Number(tpl.paperWidth), h: Number(tpl.paperHeight) }
  const layout = parseLayout(tpl.content)
  const o = await org()
  const parts: string[] = []
  for (const data of list) parts.push(await renderPages(layout, paper, { org: o, ...data }))
  const doc = buildDocument(parts.join(''), paper, tpl.name)
  let mode: 'agent' | 'browser' = 'browser'
  if (await hasCapability('print')) {
    try {
      const r = await agent.print({ bizType, title: tpl.name, html: doc })
      mode = 'agent'
      ElMessage.success(i18n.global.t('agent.printed', { printer: r.printer, pages: r.pages }))
    } catch (e) {
      // 未配置打印机是正常情况，静默回退；其他错误提示后回退
      if (!(e instanceof AgentError && e.errorCode === 'NO_PRINTER'))
        ElMessage.warning(i18n.global.t('agent.printFallback', { msg: e instanceof Error ? e.message : String(e) }))
    }
  }
  if (mode === 'browser') await printHtml(doc)
  printApi.log({ bizType, bizId: opts.bizId, templateId: tpl.id, copies: list.length }).catch(() => undefined)
  return mode
}
