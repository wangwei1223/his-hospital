import type { StockCheck, StockCheckLine } from '@/api/types'
import { printDocument } from '@/print'
import { num } from '@/views/opd/clinic/useClinic'
import { batchText, money } from './useStore'

type T = (k: string, a?: Record<string, unknown>) => string

/** 打印盘点表（模板 STORE_CHECK）：盘点中打印时实盘数、差异为空，供手工填写。 */
export async function printCheck(t: T, c: StockCheck, lines: StockCheckLine[]) {
  await printDocument('STORE_CHECK', {
    doc: { title: t('store.checkSheet'), checkNo: c.checkNo, deptName: c.deptName ?? '', scope: t(`enums.checkScope.${c.scope}`),
      status: t(`enums.checkStatus.${c.status}`), date: (c.reviewedAt ?? c.createdAt ?? '').slice(0, 10), itemCount: c.itemCount, diffCount: c.diffCount,
      gainCost: money(c.gainCost), lossCost: money(c.lossCost), gainRetail: money(c.gainRetail), lossRetail: money(c.lossRetail),
      makerName: c.makerName ?? '', reviewerName: c.reviewerName ?? '' },
    rows: lines.map((l) => ({ lineNo: l.lineNo, itemName: l.itemName, spec: l.spec ?? '', unit: l.unit ?? '', batchNo: batchText(l.batchNo, t('pharmacy.initBatch')),
      expiryDate: l.expiryDate ?? '', location: l.location ?? '', bookQty: num(l.bookQty), actualQty: l.actualQty == null ? '' : num(l.actualQty),
      diffQty: l.diffQty == null ? '' : num(l.diffQty), costAmount: l.costAmount == null ? '' : money(l.costAmount), remark: l.remark ?? '' })),
  }, { bizId: c.id })
}
