import { computed, ref, watch } from 'vue'
import { storeApi } from '@/api'
import type { StoreKind, StoreVO } from '@/api/types'

type Tag = 'success' | 'warning' | 'info' | 'danger' | 'primary'
export const DOC_TAG: Record<string, Tag> = { DRAFT: 'info', SUBMITTED: 'warning', REVIEWED: 'success', CANCELLED: 'danger' }
export const LICENSE_TAG: Record<string, Tag> = { OK: 'success', EXPIRING: 'warning', EXPIRED: 'danger', NONE: 'info' }
export const EXPIRY_TAG: Record<string, Tag> = { OK: 'success', NEAR: 'warning', EXPIRED: 'danger', NONE: 'info' }
export const STORE_CHANGE_TAG: Record<string, Tag> = { IN: 'success' }

const KEY = 'his.storeId'
const KIND_KEY = 'his.storeKind'

/** 当前用户可操作的库房（按数据范围）与物品类别，记住上次选择。 */
export function useStores() {
  const list = ref<StoreVO[]>([])
  const current = ref(localStorage.getItem(KEY) ?? '')
  const kind = ref<StoreKind>((localStorage.getItem(KIND_KEY) as StoreKind) || 'DRUG')
  const store = computed(() => list.value.find((s) => s.id === current.value))
  const kinds = computed<StoreKind[]>(() => store.value?.kinds ?? [])
  async function load() {
    list.value = await storeApi.stores()
    if (!list.value.some((s) => s.id === current.value)) current.value = list.value[0]?.id ?? ''
    fixKind()
  }
  function fixKind() { if (kinds.value.length && !kinds.value.includes(kind.value)) kind.value = kinds.value[0]! }
  watch(current, (v) => { if (v) localStorage.setItem(KEY, v); fixKind() })
  watch(kind, (v) => localStorage.setItem(KIND_KEY, v))
  return { list, current, kind, kinds, store, load }
}

/** 金额两位小数（空值显示空）。 */
export const money = (v: number | string | null | undefined) => (v == null || v === '' ? '' : Number(v).toFixed(2))
/** 单价最多 4 位小数，去掉末尾 0（至少保留 2 位）。 */
export function price(v: number | string | null | undefined, max = 4) {
  if (v == null || v === '') return ''
  const s = Number(v).toFixed(max)
  return s.replace(/(\.\d\d\d*?)0+$/, '$1')
}

// ---------------------------------------------------------------- 1E 第 2 步
export const REQ_TAG: Record<string, Tag> = { DRAFT: 'info', SUBMITTED: 'warning', PARTIAL: 'primary', DONE: 'success', CLOSED: 'info', CANCELLED: 'danger' }
export const PLAN_TAG: Record<string, Tag> = { DRAFT: 'info', SUBMITTED: 'warning', REVIEWED: 'primary', DONE: 'success', CLOSED: 'info', CANCELLED: 'danger' }
export const CHECK_TAG: Record<string, Tag> = { DRAFT: 'info', SUBMITTED: 'warning', REVIEWED: 'success', CANCELLED: 'danger' }
export const XDOC_TAG: Record<string, Tag> = { DRAFT: 'info', SUBMITTED: 'warning', REVIEWED: 'primary', RECEIVED: 'success', REFUSED: 'danger', CANCELLED: 'danger' }
Object.assign(STORE_CHANGE_TAG, { OUT: 'primary', OUT_BACK: 'info', RET: 'warning', SRET: 'danger', LOSS: 'danger' })

/** 单位：PACK 用包装单位，BASE 用最小单位。 */
export const unitOfLine = (l: { unitType: string; packUnit?: string | null; unit?: string | null }) => (l.unitType === 'PACK' ? (l.packUnit ?? '') : (l.unit ?? ''))
/** 批号显示：期初批次显示“期初”。 */
export const batchText = (b: string | null | undefined, initLabel: string) => (b === 'INIT' ? initLabel : (b ?? ''))
