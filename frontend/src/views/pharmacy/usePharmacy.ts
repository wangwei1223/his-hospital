import { ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { pharmacyApi } from '@/api'
import type { PharmacyVO, PharmTaskDetail } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { printDocument } from '@/print'
import { num, useClinic } from '@/views/opd/clinic/useClinic'

type Tag = 'success' | 'warning' | 'info' | 'danger' | 'primary'
export const REVIEW_TAG: Record<string, Tag> = { PENDING: 'warning', APPROVED: 'success', REJECTED: 'danger' }
export const TASK_TAG: Record<string, Tag> = { ACTIVE: 'primary', DISPENSED: 'success', CLOSED: 'info' }
export const PAY_TAG: Record<string, Tag> = { UNPAID: 'warning', PARTIAL: 'warning', PAID: 'success', REFUNDED: 'info' }
export const ITEM_TAG: Record<string, Tag> = { RESERVED: 'primary', RELEASED: 'info', DISPENSED: 'success', RETURNED: 'warning' }
export const CHANGE_TAG: Record<string, Tag> = { INIT: 'info', IN: 'success', IMPORT: 'success', CHECK: 'warning', DISPENSE: 'primary', RETURN: 'danger', IP_DISPENSE: 'primary', IP_RETURN: 'danger', STORE_IN: 'success', STORE_RET: 'warning', RET_BACK: 'info' }

const KEY = 'his.pharmacyId'

/** 当前用户可操作的药房（按数据范围），记住上次选择。 */
export function usePharmacies() {
  const list = ref<PharmacyVO[]>([])
  const current = ref(localStorage.getItem(KEY) ?? '')
  async function load() {
    list.value = await pharmacyApi.pharmacies()
    if (!list.value.some((p) => p.id === current.value)) current.value = list.value[0]?.id ?? ''
  }
  watch(current, (v) => { if (v) localStorage.setItem(KEY, v) })
  return { list, current, load }
}

/** 最小单位数量，能整除包装数量时附带包装数，如 "28片（2盒）"。 */
export function qtyText(qty: number | string | null | undefined, unit?: string | null, packQty?: number | string | null, packUnit?: string | null) {
  const q = Number(qty ?? 0)
  const base = `${num(q)}${unit ?? ''}`
  const p = Number(packQty ?? 0)
  if (!p || p === 1 || !packUnit || packUnit === unit || q === 0) return base
  const packs = q / p
  return Number.isInteger(packs) ? `${base}（${num(packs)}${packUnit}）` : base
}

export function usePharmacyPrint() {
  const { t } = useI18n()
  const { dictLabel, enumLabel, age } = useFormat()
  const { ln } = useLocaleName()
  const { usage } = useClinic()

  /** 用药标签（模板 DRUG_LABEL）：西药每个药品一张；中药整张处方一张。 */
  async function printLabels(d: PharmTaskDetail) {
    const p = d.patient.patient
    const patient = { name: p.name, patientNo: p.patientNo, genderName: dictLabel('GENDER', p.genderCode), ageText: age(p.age) }
    const pharmacyName = ln({ name: d.task.pharmacyName ?? '', nameEn: d.task.pharmacyNameEn ?? undefined })
    if (d.rx.rxKind === 'HERBAL') {
      await printDocument('DRUG_LABEL', { patient, label: {
        drugName: `${enumLabel('drugCategory', d.rx.herbForm)} ${d.rx.herbDoses ?? ''}${t('clinic.herbDosesUnit')}`,
        spec: enumLabel('decoction', d.rx.decoction), qty: `${d.rx.items.length}`, usage: d.rx.herbUsage ?? '', remark: d.rx.herbFrequency ?? '', pharmacyName,
      } }, { bizId: d.task.id })
      return
    }
    const live = new Set(d.items.filter((i) => i.status !== 'RELEASED').map((i) => i.rxItemId))
    for (const i of d.rx.items.filter((x) => x.id && live.has(x.id))) {
      await printDocument('DRUG_LABEL', { patient, label: {
        drugName: ln({ name: i.drugName, nameEn: i.drugNameEn ?? undefined }), spec: i.spec ?? '', qty: `${num(i.qty)}${i.unit}`,
        usage: usage(i, (c) => c ?? ''), remark: i.remark ?? '', pharmacyName,
      } }, { bizId: d.task.id })
    }
  }
  return { printLabels }
}
