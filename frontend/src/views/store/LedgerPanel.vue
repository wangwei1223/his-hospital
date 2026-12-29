<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { storeApi } from '@/api'
import type { LedgerCell, LedgerReport, LedgerRow } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'
import { num } from '@/views/opd/clinic/useClinic'
import { money } from './useStore'

/** 进销存台账（MAT-03 报表）：期初 + 各类收发 + 期末，数量与成本金额；药库 base=store、药房 base=pharmacy 共用。 */
const props = defineProps<{ base: 'store' | 'pharmacy'; deptId: string; kind: string }>()
const { t } = useI18n()
const { ln } = useLocaleName()

const fmt = (d: Date) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
const today = new Date()
const q = reactive({ range: [fmt(new Date(today.getFullYear(), today.getMonth(), 1)), fmt(today)] as string[], keyword: '', moved: false })
const data = ref<LedgerReport | null>(null)
const loading = ref(false)
const exporting = ref(false)

const params = () => ({ [props.base === 'store' ? 'storeId' : 'pharmacyId']: props.deptId, kind: props.kind, from: q.range[0], to: q.range[1] })
async function load() {
  if (!props.deptId || !q.range?.length) return
  loading.value = true
  try { data.value = props.base === 'store' ? await storeApi.ledger(params()) : await storeApi.pharmLedger(params()) } finally { loading.value = false }
}
async function exportXlsx() {
  exporting.value = true
  try { await (props.base === 'store' ? storeApi.ledgerExport(params()) : storeApi.pharmLedgerExport(params())) } finally { exporting.value = false }
}
watch(() => [props.deptId, props.kind], load, { immediate: true })

const cats = computed(() => data.value?.categories ?? [])
const zero = (c?: LedgerCell) => !c || (Number(c.qty) === 0 && Number(c.cost) === 0)
const rows = computed(() => {
  const k = q.keyword.trim().toLowerCase()
  return (data.value?.rows ?? []).filter((r) => (!k || (r.itemCode ?? '').toLowerCase().startsWith(k) || (r.itemName ?? '').toLowerCase().includes(k))
    && (!q.moved || Object.values(r.moves).some((c) => !zero(c))))
})
const cell = (r: LedgerRow, key: string) => r.moves[key]
const qtyOf = (c?: LedgerCell) => (zero(c) ? '' : num(c!.qty))
const costOf = (c?: LedgerCell) => (zero(c) ? '' : money(c!.cost))

/** 合计行只汇总金额（不同品种数量单位不同，不相加）。 */
function summary() {
  const tot = data.value?.total
  if (!tot) return []
  const out: string[] = [t('ledger.total'), '', '', '', money(tot.open.cost)]
  for (const c of cats.value) out.push('', costOf(tot.moves[c.key]))
  out.push('', money(tot.close.cost))
  return out
}
</script>

<template>
  <div>
    <div class="toolbar">
      <el-date-picker v-model="q.range" type="daterange" value-format="YYYY-MM-DD" :clearable="false" style="width: 240px" data-test="ledger-range" />
      <el-button type="primary" :loading="loading" data-test="ledger-query" @click="load">{{ t('common.search') }}</el-button>
      <el-input v-model="q.keyword" clearable :placeholder="t('store.itemSearch')" style="width: 200px" data-test="ledger-keyword" />
      <el-checkbox v-model="q.moved" data-test="ledger-moved">{{ t('store.ledgerMovedOnly') }}</el-checkbox>
      <span class="flex1" />
      <el-button icon="Download" :loading="exporting" :disabled="!data" data-test="ledger-export" @click="exportXlsx">{{ t('store.exportExcel') }}</el-button>
    </div>
    <div class="hint">{{ t('store.ledgerHint') }}</div>
    <el-table v-loading="loading" :data="rows" border size="small" max-height="62vh" show-summary :summary-method="summary" data-test="ledger-table">
      <el-table-column :label="t('store.itemCode')" prop="itemCode" width="100" fixed />
      <el-table-column :label="t('store.item')" min-width="170" fixed>
        <template #default="{ row }">{{ row?.itemCode ? ln({ name: row.itemName ?? '', nameEn: row.itemNameEn }) : '' }}</template>
      </el-table-column>
      <el-table-column :label="t('store.spec')" prop="spec" width="110" show-overflow-tooltip />
      <el-table-column :label="t('store.unit')" prop="unit" width="60" />
      <el-table-column :label="t('ledger.open')" align="center">
        <el-table-column :label="t('ledger.qty')" width="90" align="right"><template #default="{ row }">{{ row?.itemCode ? num(row.open.qty) : '' }}</template></el-table-column>
        <el-table-column :label="t('ledger.cost')" width="100" align="right"><template #default="{ row }">{{ row?.itemCode ? money(row.open.cost) : '' }}</template></el-table-column>
      </el-table-column>
      <el-table-column v-for="c in cats" :key="c.key" :label="t(`ledger.cat.${c.key}`)" align="center">
        <el-table-column :label="t('ledger.qty')" width="80" align="right"><template #default="{ row }">{{ row?.itemCode ? qtyOf(cell(row, c.key)) : '' }}</template></el-table-column>
        <el-table-column :label="t('ledger.cost')" width="96" align="right"><template #default="{ row }">{{ row?.itemCode ? costOf(cell(row, c.key)) : '' }}</template></el-table-column>
      </el-table-column>
      <el-table-column :label="t('ledger.close')" align="center">
        <el-table-column :label="t('ledger.qty')" width="90" align="right"><template #default="{ row }">{{ row?.itemCode ? num(row.close.qty) : '' }}</template></el-table-column>
        <el-table-column :label="t('ledger.cost')" width="100" align="right"><template #default="{ row }">{{ row?.itemCode ? money(row.close.cost) : '' }}</template></el-table-column>
      </el-table-column>
    </el-table>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 8px; flex-wrap: wrap; }
.flex1 { flex: 1; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; margin-bottom: 8px; }
</style>
