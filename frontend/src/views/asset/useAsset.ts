type Tag = 'success' | 'warning' | 'info' | 'danger' | 'primary'
export const ASSET_TAG: Record<string, Tag> = { IDLE: 'info', IN_USE: 'success', SCRAPPED: 'danger' }
export const REPAIR_TAG: Record<string, Tag> = { REPORTED: 'warning', REPAIRING: 'primary', DONE: 'success', CANCELLED: 'info' }
export const SCRAP_TAG: Record<string, Tag> = { SUBMITTED: 'warning', APPROVED: 'success', REJECTED: 'danger', CANCELLED: 'info' }
export const REPAIR_MODES = ['SELF', 'VENDOR', 'THIRD'] as const
export const DISPOSALS = ['SELL', 'DESTROY', 'DONATE', 'OTHER'] as const
/** 金额千分位两位小数。 */
export const amt = (v: number | string | null | undefined) =>
  v == null || v === '' ? '' : Number(v).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
export const pct = (v: number | string | null | undefined) => (v == null || v === '' ? '' : `${+(Number(v) * 100).toFixed(2)}%`)
export const thisMonth = () => { const d = new Date(); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}` }
export const todayStr = () => { const d = new Date(); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}` }
export const assetLabel = (a: { assetNo?: string | null; name?: string | null; nameEn?: string | null; model?: string | null }, ln: (x: { name: string; nameEn?: string | null }) => string) =>
  `${a.assetNo ?? ''} ${ln({ name: a.name ?? '', nameEn: a.nameEn })}${a.model ? ' · ' + a.model : ''}`
