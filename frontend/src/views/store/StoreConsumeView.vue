<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { deptMaterialApi as api } from '@/api'
import type { ConsumeReport, ConsumeRow, DeptOption, StoreVO } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'
import { num } from '@/views/opd/clinic/useClinic'
import { money } from './useStore'

/**
 * 科室耗材消耗与计费对照：领用（出库审核即计入）− 退库 = 净消耗，与同期该科室（执行科室，没有则开单科室）的耗材计费数量对比。
 * 计费不扣库存，差异只作核对提示（漏计费 / 多计费 / 领而未用）。
 */
const { t } = useI18n()
const { ln } = useLocaleName()
const today = new Date()
const ymd = (d: Date) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
const q = reactive({ storeId: '', deptId: '', range: [ymd(new Date(today.getFullYear(), today.getMonth(), 1)), ymd(today)] as string[],
  billableOnly: false, diffOnly: false, keyword: '' })
const stores = ref<StoreVO[]>([])
const depts = ref<DeptOption[]>([])
const report = ref<ConsumeReport>()
const loading = ref(false)
const exporting = ref(false)

const params = () => ({ storeId: q.storeId || undefined, deptId: q.deptId || undefined, from: q.range?.[0], to: q.range?.[1] })
async function load() {
  if (!q.range?.[0]) return
  loading.value = true
  try { report.value = await api.consume(params()) } finally { loading.value = false }
}
async function exportXlsx() {
  exporting.value = true
  try { await api.consumeExport(params()) } finally { exporting.value = false }
}
const hasDiff = (r: ConsumeRow) => r.diffQty != null && Number(r.diffQty) !== 0
const rows = computed(() => {
  const k = q.keyword.trim().toLowerCase()
  return (report.value?.rows ?? []).filter((r) => (!q.billableOnly || r.billable) && (!q.diffOnly || hasDiff(r))
    && (!k || r.itemCode.toLowerCase().startsWith(k) || r.itemName.toLowerCase().includes(k) || (r.itemNameEn ?? '').toLowerCase().includes(k)))
})
const netCost = computed(() => rows.value.reduce((s, r) => s + Number(r.netCost), 0))
const charged = computed(() => rows.value.reduce((s, r) => s + Number(r.chargedAmount), 0))
const q4 = (v: number | string | null | undefined) => (v == null ? '' : num(Number(v)))
const diffText = (r: ConsumeRow) => (r.diffQty == null ? '-' : Number(r.diffQty) > 0 ? `+${q4(r.diffQty)}` : q4(r.diffQty))
const diffHint = (r: ConsumeRow) => (!hasDiff(r) ? '' : Number(r.diffQty) > 0 ? t('consume.hintMore') : t('consume.hintLess'))

onMounted(async () => {
  ;[stores.value, depts.value] = await Promise.all([api.consumeStores(), api.consumers()])
  load()
})
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-select v-model="q.storeId" clearable :placeholder="t('consume.allStores')" style="width: 180px" data-test="consume-store" @change="load">
          <el-option v-for="s in stores" :key="s.id" :value="s.id" :label="ln(s)" />
        </el-select>
        <el-select v-model="q.deptId" clearable filterable :placeholder="t('consume.allDepts')" style="width: 200px" data-test="consume-dept" @change="load">
          <el-option v-for="d in depts" :key="d.id" :value="d.id" :label="`${d.code} ${ln(d)}`" />
        </el-select>
        <el-date-picker v-model="q.range" type="daterange" value-format="YYYY-MM-DD" :clearable="false" style="width: 240px" @change="load" />
        <el-button type="primary" :loading="loading" data-test="consume-search" @click="load">{{ t('common.search') }}</el-button>
        <el-input v-model="q.keyword" :placeholder="t('consume.keyword')" clearable style="width: 140px" data-test="consume-keyword" />
        <el-checkbox v-model="q.billableOnly" data-test="consume-billable">{{ t('consume.billableOnly') }}</el-checkbox>
        <el-checkbox v-model="q.diffOnly" data-test="consume-diff">{{ t('consume.diffOnly') }}</el-checkbox>
        <span class="flex1" />
        <el-button :loading="exporting" :disabled="!report" data-test="consume-export" @click="exportXlsx">{{ t('consume.export') }}</el-button>
      </div>
      <el-alert type="info" :closable="false" class="mb8" :title="t('consume.hint')" />
      <div v-if="report" class="summary" data-test="consume-summary">
        <span>{{ t('consume.rowCount') }}：<b>{{ rows.length }}</b></span>
        <span>{{ t('consume.netCost') }}：<b>{{ money(netCost) }}</b></span>
        <span>{{ t('consume.chargedAmount') }}：<b>{{ money(charged) }}</b></span>
        <span>{{ t('consume.diffCount') }}：<b :class="{ danger: report.diffCount > 0 }" data-test="consume-diffcount">{{ report.diffCount }}</b></span>
      </div>
      <el-table v-loading="loading" :data="rows" border stripe size="small" max-height="620" data-test="consume-table"
                :row-class-name="({ row }: { row: ConsumeRow }) => (row && hasDiff(row) ? 'diff-row' : '')">
        <el-table-column :label="t('consume.dept')" prop="deptName" min-width="150" show-overflow-tooltip />
        <el-table-column :label="t('consume.code')" prop="itemCode" width="90" />
        <el-table-column :label="t('consume.name')" min-width="150">
          <template #default="{ row }"><template v-if="row?.itemCode">{{ ln({ name: row.itemName, nameEn: row.itemNameEn }) }} <span class="muted">{{ row.spec }}</span></template></template>
        </el-table-column>
        <el-table-column :label="t('consume.unit')" prop="unit" width="60" />
        <el-table-column :label="t('consume.billable')" width="76" align="center">
          <template #default="{ row }"><el-tag v-if="row?.itemCode" :type="row.billable ? 'success' : 'info'" size="small">{{ row.billable ? t('consume.yes') : t('consume.no') }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('consume.issuedQty')" width="80" align="right"><template #default="{ row }">{{ q4(row?.issuedQty) }}</template></el-table-column>
        <el-table-column :label="t('consume.returnedQty')" width="80" align="right"><template #default="{ row }">{{ q4(row?.returnedQty) }}</template></el-table-column>
        <el-table-column :label="t('consume.netQty')" width="84" align="right"><template #default="{ row }"><b>{{ q4(row?.netQty) }}</b></template></el-table-column>
        <el-table-column :label="t('consume.netCost')" width="100" align="right"><template #default="{ row }">{{ row?.itemCode ? money(row.netCost) : '' }}</template></el-table-column>
        <el-table-column :label="t('consume.chargedQty')" width="96" align="right"><template #default="{ row }">{{ q4(row?.chargedQty) }}</template></el-table-column>
        <el-table-column :label="t('consume.chargedAmount')" width="124" align="right"><template #default="{ row }">{{ row?.itemCode ? money(row.chargedAmount) : '' }}</template></el-table-column>
        <el-table-column :label="t('consume.diffQty')" width="110" align="right">
          <template #default="{ row }">
            <template v-if="row?.itemCode">
              <el-tooltip v-if="hasDiff(row)" :content="diffHint(row)"><b class="danger" data-test="consume-row-diff">{{ diffText(row) }}</b></el-tooltip>
              <span v-else class="muted">{{ diffText(row) }}</span>
            </template>
          </template>
        </el-table-column>
      </el-table>
    </div>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 12px; flex-wrap: wrap; }
.flex1 { flex: 1; }
.mb8 { margin-bottom: 8px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.danger { color: var(--el-color-danger); }
.summary { display: flex; gap: 24px; margin-bottom: 8px; }
:deep(.diff-row) td { background: var(--el-color-danger-light-9) !important; }
</style>
