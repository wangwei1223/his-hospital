import { ElMessage } from 'element-plus'
import { agent, AgentError, hasCapability } from '@/agent'
import { currentLocale, i18n } from '@/i18n'
import type { EmgBill } from '@/api/types'
import { amountInWords } from '@/utils/money'

const esc = (s: unknown) => String(s ?? '').replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[c]!)
const money = (v: number | null | undefined) => Number(v ?? 0).toFixed(2)

/** 应急收费收据（80mm 热敏或 A5）：抬头标"应急"，单号为应急号段，便于事后对账。 */
export function receiptHtml(b: EmgBill, hospital: string): string {
  const t = i18n.global.t
  const en = currentLocale().startsWith('en')
  const rows = (b.items ?? []).map((i) => `<tr><td>${esc(en && i.nameEn ? i.nameEn : i.name)}${i.spec ? ' ' + esc(i.spec) : ''}</td>` +
    `<td class="r">${esc(i.qty)}${esc(i.unit ?? '')}</td><td class="r">${money(i.price)}</td><td class="r">${money(i.amount)}</td></tr>`).join('')
  return '<!DOCTYPE html><html><head><meta charset="utf-8"><style>' +
    '@page{size:80mm auto;margin:4mm}body{font:12px/1.5 sans-serif;margin:0;width:72mm}h3{text-align:center;margin:0 0 4px}' +
    '.tag{text-align:center;font-weight:bold;border:1px solid #000;margin:4px 0;padding:2px}table{width:100%;border-collapse:collapse}' +
    'td,th{padding:1px 0;text-align:left}.r{text-align:right}.line{border-top:1px dashed #000;margin:4px 0}</style></head><body>' +
    `<h3>${esc(hospital)}</h3><div class="tag">${esc(t('emg.receipt.tag'))}</div>` +
    `<div>${esc(t('emg.receipt.billNo'))}：${esc(b.billNo)}</div>` +
    `<div>${esc(t('emg.receipt.patient'))}：${esc(b.patientName)}${b.patientNo ? ' (' + esc(b.patientNo) + ')' : ''}</div>` +
    (b.visitNo ? `<div>${esc(t('emg.receipt.visitNo'))}：${esc(b.visitNo)}</div>` : '') +
    (b.deptName ? `<div>${esc(t('emg.receipt.dept'))}：${esc(en && b.deptNameEn ? b.deptNameEn : b.deptName)}${b.doctorName ? ' / ' + esc(en && b.doctorNameEn ? b.doctorNameEn : b.doctorName) : ''}</div>` : '') +
    `<div class="line"></div><table><tr><th>${esc(t('emg.receipt.item'))}</th><th class="r">${esc(t('emg.receipt.qty'))}</th>` +
    `<th class="r">${esc(t('emg.receipt.price'))}</th><th class="r">${esc(t('emg.receipt.amount'))}</th></tr>${rows}</table><div class="line"></div>` +
    `<div><b>${esc(t('emg.receipt.total'))}：${money(b.total)}</b>${en ? '' : '（' + esc(amountInWords(b.total)) + '）'}</div>` +
    `<div>${esc(t('emg.receipt.pay'))}：${esc(t('emg.pay.' + b.payMethod))}${b.payRef ? ' ' + esc(b.payRef) : ''}</div>` +
    `<div>${esc(t('emg.receipt.cashier'))}：${esc(b.cashierName)}　${esc(b.paidAt?.replace('T', ' ').slice(0, 19))}</div>` +
    `<div class="line"></div><div>${esc(t('emg.receipt.note'))}</div></body></html>`
}

/** 有本地助手则静默打印，否则用浏览器打印（隐藏 iframe）。应急模式下不写打印日志（主系统接口不可用）。 */
export async function printReceipt(b: EmgBill, hospital: string) {
  const t = i18n.global.t
  const html = receiptHtml(b, hospital)
  if (await hasCapability('print')) {
    try {
      const r = await agent.print({ bizType: 'EMG_RECEIPT', title: b.billNo, html })
      ElMessage.success(t('agent.printed', { printer: r.printer, pages: r.pages }))
      return
    } catch (err) {
      if (!(err instanceof AgentError && err.errorCode === 'NO_PRINTER'))
        ElMessage.warning(t('agent.printFallback', { msg: err instanceof Error ? err.message : String(err) }))
    }
  }
  const f = document.createElement('iframe')
  f.style.cssText = 'position:fixed;width:0;height:0;border:0;right:0;bottom:0'
  document.body.appendChild(f)
  f.contentDocument!.open()
  f.contentDocument!.write(html)
  f.contentDocument!.close()
  setTimeout(() => {
    f.contentWindow?.focus()
    f.contentWindow?.print()
    setTimeout(() => f.remove(), 1000)
  }, 100)
}
