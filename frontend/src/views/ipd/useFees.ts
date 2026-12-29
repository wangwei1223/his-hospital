import { useI18n } from 'vue-i18n'
import type { DailyList, FeeRow } from '@/api/types'
import { printDocuments } from '@/print'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { money, useIpd } from './useIpd'

/** 费用来源标签：自动计费、医嘱、病区补记；负数行显示为冲账。 */
export const sourceKey = (r: Pick<FeeRow, 'sourceType' | 'qty'>) => (Number(r.qty) < 0 ? 'REVERSE' : r.sourceType)
export const sourceTag = (k: string) =>
  ({ DAY: 'info', IPO: 'primary', WARD: 'warning', IPR: 'success', REVERSE: 'danger' } as Record<string, 'info' | 'primary' | 'warning' | 'danger' | 'success'>)[k] ?? 'info'
export const qtyText = (v: number | string) => String(Number(v))

/** 住院费用公用：项目名称、打印一日清单。 */
export function useFees() {
  const { t } = useI18n()
  const { dictLabel, enumLabel, age } = useFormat()
  const { ln } = useLocaleName()
  const { deptName, wardName, staffName } = useIpd()

  const itemName = (r: { itemName?: string; name?: string; nameEn?: string | null; itemNameEn?: string | null }) =>
    ln({ name: r.itemName ?? r.name ?? '', nameEn: (r.itemNameEn ?? r.nameEn) ?? undefined })
  const categoryName = (c?: string | null) => (c ? dictLabel('FEE_CATEGORY', c) : '')

  /** 一日清单（模板 DAILY_LIST），多位患者合成一次打印。 */
  async function printDailyLists(lists: DailyList[]) {
    const data = lists.map((l) => {
      const a = l.admission
      return {
        patient: { name: a.patientName, genderName: dictLabel('GENDER', a.genderCode), ageText: age(a.age), patientNo: a.patientNo },
        inpatient: { admissionNo: a.admissionNo, deptName: deptName(a), wardName: wardName(a), bedNo: a.bedNo ?? '',
          doctorName: staffName(a.doctorName, a.doctorNameEn), admitTime: a.admittedAt },
        list: {
          date: l.date, days: l.days, settleTypeName: enumLabel('settleType', a.settleType),
          dayTotal: l.dayTotal, total: l.total, deposit: l.deposit, balance: l.balance,
          categoryText: l.byCategory.map((s) => `${categoryName(s.key)} ${money(s.amount)}`).join('；'),
          rows: l.rows.map((r) => ({
            feeCategory: categoryName(r.feeCategory), name: itemName(r), spec: r.spec ?? '', unit: r.unit ?? '',
            qty: qtyText(r.qty), price: money(r.unitPrice), amount: money(r.amount), remark: r.remark === 'REVERSE' ? t('ipc.hasReverse') : '',
          })),
        },
      }
    })
    if (data.length) await printDocuments('DAILY_LIST', data)
  }

  return { itemName, categoryName, printDailyLists }
}
