import type { StoreXDoc, StoreXLine } from '@/api/types'
import { printDocument } from '@/print'
import { num } from '@/views/opd/clinic/useClinic'
import { batchText, money, unitOfLine } from './useStore'

type T = (k: string, a?: Record<string, unknown>) => string

/** 打印出库 / 退库 / 退供应商 / 报损 / 科室领用 / 科室退库单（模板 STORE_DOC）。 */
export async function printXDoc(t: T, d: StoreXDoc, lines: StoreXLine[], reasonLabel = '') {
  const back = d.docType === 'RET' || d.docType === 'DRET'
  const from = back ? d.targetDeptName : d.storeName
  const to = d.docType === 'OUT' || d.docType === 'DOUT' ? d.targetDeptName : back ? d.storeName : d.docType === 'SRET' ? d.supplierName : ''
  const extra = d.docType === 'LOSS' ? `${t('store.lossReason')}：${reasonLabel}` : d.reqNo ? `${t(d.docType === 'DOUT' ? 'material.reqNo' : 'store.reqNo')}：${d.reqNo}` : ''
  const date = (d.receivedAt ?? d.reviewedAt ?? d.submittedAt ?? d.createdAt ?? '').slice(0, 10)
  await printDocument('STORE_DOC', {
    doc: { title: t(`store.printTitle.${d.docType}`), docNo: d.docNo, fromLabel: t(`store.fromLabel.${d.docType}`), fromName: from ?? '',
      toLabel: d.docType === 'LOSS' ? '' : t(`store.toLabel.${d.docType}`), toName: to ?? '', extra, date, itemCount: d.itemCount,
      costAmount: money(d.costAmount), retailAmount: money(d.retailAmount), makerName: d.makerName ?? '', reviewerName: d.reviewerName ?? '',
      receiverLabel: d.docType !== 'SRET' && d.docType !== 'LOSS' ? t('store.receiver') : '', receiverName: d.receiverName ?? '' },
    rows: lines.map((l) => ({ lineNo: l.lineNo, itemName: l.itemName, spec: l.spec ?? '', manufacturer: l.manufacturer ?? '', unit: unitOfLine(l),
      qty: num(Number(l.qty)), batchNo: batchText(l.batchNo, t('pharmacy.initBatch')), expiryDate: l.expiryDate ?? '', costAmount: money(l.costAmount),
      retailAmount: money(l.retailAmount), remark: l.remark ?? '' })),
  }, { bizId: d.id })
}
