import { useI18n } from 'vue-i18n'
import { billingApi } from '@/api'
import type { DailyClose, InvoiceVO, SettlementVO } from '@/api/types'
import { printDocument } from '@/print'
import { useFormat } from '@/composables/useFormat'

export const money = (v?: number | null) => (v == null ? '' : Number(v).toFixed(2))

type Tag = 'primary' | 'success' | 'warning' | 'danger' | 'info'
export const SETTLE_TAG: Record<string, Tag> = {
  PENDING: 'warning', SETTLING: 'warning', SETTLED: 'success', PARTIAL: 'primary', REFUNDING: 'danger', REFUNDED: 'info', CANCELLED: 'info',
}
export const INVOICE_TAG: Record<string, Tag> = { PENDING: 'warning', ISSUED: 'success', FAILED: 'danger', RED: 'info', VOID: 'info' }
export const REFUND_TAG: Record<string, Tag> = { PENDING: 'warning', APPROVED: 'primary', REJECTED: 'danger', DONE: 'success', CANCELLED: 'info' }
export const CLOSE_TAG: Record<string, Tag> = { SUBMITTED: 'warning', CONFIRMED: 'success' }

/** 当前有效的蓝票（已开具或开票中）。 */
export const liveInvoice = (list?: InvoiceVO[]) =>
  [...(list ?? [])].reverse().find((i) => i.invoiceType === 'BLUE' && (i.status === 'ISSUED' || i.status === 'PENDING'))

interface PrintPatient { name: string; patientNo: string; genderCode?: string; age?: string; birthDate?: string }

/** 收费公用：打印费用清单、日结单。 */
export function useBilling() {
  const { t } = useI18n()
  const { enumLabel, payLabel, dictLabel, age } = useFormat()

  /** 打印门诊费用清单（模板 CHARGE_LIST）：只列未退的明细，金额为折后、扣除已退部分。 */
  async function printCharge(s: SettlementVO, p?: PrintPatient) {
    let patient = p
    // 收费记录处（财务等）可能没有患者档案权限：患者抬头从结算单接口取（DEF-017）
    if (!patient) {
      try { patient = await billingApi.printPatient(s.id) } catch { patient = { name: '', patientNo: '' } }
    }
    const live = s.charges.filter((c) => c.status !== 'REFUNDED' && c.status !== 'CANCELLED')
    const methods = [...new Set(s.payments.filter((x) => x.status === 'SUCCESS').map((x) => payLabel(x.method, x.channel)))].join('、')
    await printDocument('CHARGE_LIST', {
      patient: { name: patient.name, patientNo: patient.patientNo, genderName: dictLabel('GENDER', patient.genderCode), ageText: age(patient.age),
        birthDate: patient.birthDate },
      settle: {
        settleNo: s.settleNo, total: s.totalAmount, insurancePay: Number(s.fundPay) + Number(s.acctPay), selfPay: s.selfPay,
        discount: s.discountAmount, payMethodName: methods, cashierName: s.cashierName ?? '', time: s.settledAt,
        invoiceNo: liveInvoice(s.invoices)?.invoiceNo ?? t('billing.invoicePending'),
        items: live.map((c) => ({ name: c.itemName, qty: c.qty, price: c.unitPrice, amount: c.amount })),
      },
    }, { bizId: s.id })
  }

  /** 打印收费日结单（模板 DAILY_CLOSE）。 */
  async function printClose(c: DailyClose) {
    const items = c.lines.filter((l) => l.group !== 'FEE').map((l) => ({ name: lineLabel(l.group, l.key), count: l.count, amount: l.amount }))
    await printDocument('DAILY_CLOSE', { close: { ...c, items } }, { bizId: c.id })
  }

  /** 结算状态：退费单"已结算"显示为"已退款"。 */
  const statusLabel = (x: { kind: string; status: string }) =>
    x.kind === 'REFUND' && x.status === 'SETTLED' ? enumLabel('refundStatus', 'DONE') : enumLabel('settleStatus', x.status)

  /** 日结分组行的名称：业务类型（含退费）、支付方式、费用类别。 */
  function lineLabel(group: string, key: string) {
    if (group === 'METHOD') return enumLabel('payMethod', key)
    if (group === 'BIZ') {
      const refund = key.endsWith('_REFUND')
      const biz = enumLabel('bizType', refund ? key.slice(0, -7) : key)
      return refund ? t('billing.refundOf', { biz }) : biz
    }
    const fee = dictLabel('FEE_CATEGORY', key)
    return fee !== key ? fee : enumLabel('itemType', key)
  }

  return { printCharge, printClose, lineLabel, statusLabel }
}
