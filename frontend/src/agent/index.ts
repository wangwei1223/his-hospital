/**
 * 本地助手客户端（INT-05）。本地助手运行在工作站上，监听 127.0.0.1，负责静默打印、读卡、扫码。
 * 没装或没启动时，各调用方回退到浏览器打印、手工录入。地址可在"本地助手"设置里修改（存本机浏览器）。
 */
export const AGENT_URL_KEY = 'his.agentUrl'
export const DEFAULT_AGENT_URL = 'http://127.0.0.1:18620'

export interface AgentInfo {
  name: string; version: string; os: string; port: number; browser: string | null; cardReader: string | null
  capabilities: string[]; printers: number; home: string
}
export interface AgentPrinter { name: string; isDefault: boolean; virtual: boolean }
export interface AgentConfig { defaultPrinter: string | null; printerMap: Record<string, string>; allowedOrigins: string[]; cardReader: string }
export interface IdCard {
  name: string; genderCode: string; ethnicityCode: string; birthDate: string; address: string; idNo: string
  issuer: string; validFrom: string; validTo: string; photo: string | null
}
export interface SsCard { cardSn: string; certNo: string; name: string }
export interface PrintResult { printer: string; pages: number; ms: number; file: string | null }

/** 本地助手返回的错误；errorCode 如 NO_PRINTER、PRINTER_NOT_FOUND、NO_CARD。 */
export class AgentError extends Error {
  constructor(message: string, readonly errorCode?: string, readonly status?: number) { super(message) }
}

export function agentUrl(): string {
  return (localStorage.getItem(AGENT_URL_KEY) || DEFAULT_AGENT_URL).replace(/\/+$/, '')
}
export function setAgentUrl(url: string) {
  const u = url.trim()
  if (!u || u === DEFAULT_AGENT_URL) localStorage.removeItem(AGENT_URL_KEY)
  else localStorage.setItem(AGENT_URL_KEY, u)
  statusCache = undefined
}

async function call<T>(method: string, path: string, body?: unknown, timeoutMs = 10000): Promise<T> {
  const ctrl = new AbortController()
  const timer = setTimeout(() => ctrl.abort(), timeoutMs)
  let res: Response
  try {
    res = await fetch(agentUrl() + path, {
      method,
      headers: body === undefined ? undefined : { 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: ctrl.signal,
    })
  } catch {
    statusCache = undefined
    throw new AgentError('offline', 'OFFLINE')
  } finally {
    clearTimeout(timer)
  }
  let json: { code: number; message: string; data: unknown }
  try { json = await res.json() } catch { throw new AgentError(`HTTP ${res.status}`, 'BAD_RESPONSE', res.status) }
  if (json.code !== 0) throw new AgentError(json.message, (json.data as { errorCode?: string } | null)?.errorCode, res.status)
  return json.data as T
}

let statusCache: { at: number; info: AgentInfo | null } | undefined

/** 检测本地助手（结果缓存 30 秒；离线时很快返回 null）。 */
export async function agentStatus(force = false): Promise<AgentInfo | null> {
  if (!force && statusCache && Date.now() - statusCache.at < 30000) return statusCache.info
  let info: AgentInfo | null = null
  try { info = await call<AgentInfo>('GET', '/api/info', undefined, 1500) } catch { info = null }
  statusCache = { at: Date.now(), info }
  return info
}

export async function hasCapability(cap: 'print' | 'idcard' | 'sscard' | 'scan'): Promise<boolean> {
  return !!(await agentStatus())?.capabilities.includes(cap)
}

export const agent = {
  printers: () => call<AgentPrinter[]>('GET', '/api/printers'),
  getConfig: () => call<AgentConfig>('GET', '/api/config'),
  saveConfig: (c: { defaultPrinter: string | null; printerMap: Record<string, string> }) => call<AgentConfig>('PUT', '/api/config', c),
  print: (r: { bizType: string; title: string; html: string; copies?: number }) => call<PrintResult>('POST', '/api/print', r, 60000),
  readIdCard: () => call<IdCard>('POST', '/api/card/id', {}, 15000),
  readSsCard: () => call<SsCard>('POST', '/api/card/ss', {}, 15000),
  simulateScan: (code: string) => call<{ subscribers: number }>('POST', '/api/scan/simulate', { code }),
  /** 订阅本地助手推送的扫码事件；返回取消订阅函数。 */
  onScan(cb: (code: string) => void): () => void {
    const es = new EventSource(agentUrl() + '/api/events')
    es.addEventListener('scan', (e) => {
      try { cb(JSON.parse((e as MessageEvent).data).code) } catch { /* 忽略格式错误的事件 */ }
    })
    return () => es.close()
  },
}
