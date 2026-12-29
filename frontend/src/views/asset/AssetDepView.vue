<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { assetApi as api } from '@/api'
import type { AssetCategory, AssetDepDetail, AssetDepLog, AssetDepPeriod, AssetDepSummary, DeptOption } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useAuthStore } from '@/stores/auth'
import { amt, thisMonth } from './useAsset'

/**
 * 折旧计提：平均年限法按月计提，选择期间后“计提”把所有未提足、未报废的设备补提到该期间（漏提的月份一并补上，可重复执行）。
 * 只能撤销最近一期；已报废设备的折旧随报废定案，不撤销。按科室、类别汇总（供成本核算），明细可导出。
 */
const { t } = useI18n()
const { enumLabel, dateTime } = useFormat()
const { ln } = useLocaleName()
const auth = useAuthStore()
const canRun = computed(() => auth.has('asset:dep:run'))

const period = ref(thisMonth())
const periods = ref<AssetDepPeriod[]>([])
const sum = ref<AssetDepSummary>()
const depts = ref<DeptOption[]>([])
const cats = ref<AssetCategory[]>([])
const logs = ref<AssetDepLog[]>([])
const tab = ref<'dept' | 'cat' | 'detail' | 'log'>('dept')
const dq = reactive({ deptId: '', categoryId: '', page: 1, size: 20 })
const details = ref<AssetDepDetail[]>([])
const dtotal = ref(0)
const loading = ref(false)
const busy = ref(false)
const exporting = ref(false)

async function loadDetails() {
  const r = await api.depDetails({ period: period.value, deptId: dq.deptId || undefined, categoryId: dq.categoryId || undefined, page: dq.page, size: dq.size })
  details.value = r.records
  dtotal.value = r.total
}
async function load() {
  if (!period.value) return
  loading.value = true
  try {
    ;[sum.value, periods.value, logs.value] = await Promise.all([api.depSummary(period.value), api.depPeriods(), api.depLogs()])
    dq.page = 1
    await loadDetails()
  } finally { loading.value = false }
}
function drill(r: { deptId?: string | null; categoryId?: string | null }, by: 'dept' | 'cat') {
  dq.deptId = by === 'dept' ? (r.deptId ?? '') : ''
  dq.categoryId = by === 'cat' ? (r.categoryId ?? '') : ''
  dq.page = 1
  tab.value = 'detail'
  loadDetails()
}
async function run() {
  await ElMessageBox.confirm(t('asset.runConfirm', { p: period.value }), t('asset.run'))
  busy.value = true
  try {
    const r = await api.depRun(period.value)
    ElMessage.success(r.assetCount ? t('asset.runDone', { n: r.assetCount, rows: r.rowCount, amount: amt(r.amount) }) : t('asset.runNothing'))
    load()
  } finally { busy.value = false }
}
async function undo() {
  await ElMessageBox.confirm(t('asset.undoConfirm', { p: period.value }), t('asset.undo'), { type: 'warning' })
  busy.value = true
  try {
    const r = await api.depUndo(period.value)
    ElMessage.success(t('asset.undoDone', { n: r.assetCount, amount: amt(r.amount) }))
    load()
  } finally { busy.value = false }
}
async function exportXlsx() {
  exporting.value = true
  try { await api.depExport({ period: period.value, deptId: dq.deptId || undefined, categoryId: dq.categoryId || undefined }) } finally { exporting.value = false }
}
const pick = (p: string) => { period.value = p; load() }
const share = (a: number | string) => (sum.value && Number(sum.value.amount) > 0 ? `${((Number(a) / Number(sum.value.amount)) * 100).toFixed(1)}%` : '')

onMounted(async () => {
  ;[depts.value, cats.value] = await Promise.all([api.depts(), api.categories()])
  load()
})
</script>

<template>
  <div class="page">
    <div class="layout">
      <div class="card side">
        <div class="side-title">{{ t('asset.periods') }}</div>
        <div v-for="p in periods" :key="p.period" class="period" :class="{ on: p.period === period }" data-test="dep-period" @click="pick(p.period)">
          <div><b>{{ p.period }}</b><span class="muted ml8">{{ t('asset.units', { n: p.assetCount }) }}</span></div>
          <div class="amt">{{ amt(p.amount) }}</div>
        </div>
        <div v-if="!periods.length" class="muted">{{ t('common.noData') }}</div>
      </div>
      <div class="card main">
        <div class="toolbar">
          <el-date-picker v-model="period" type="month" value-format="YYYY-MM" :clearable="false" style="width: 140px" data-test="dep-month" @change="load" />
          <el-button v-if="canRun" type="primary" :loading="busy" :disabled="!sum?.canRun" data-test="dep-run" @click="run">{{ t('asset.run') }}</el-button>
          <el-button v-if="canRun" type="danger" plain :loading="busy" :disabled="!sum?.latest" data-test="dep-undo" @click="undo">{{ t('asset.undo') }}</el-button>
          <span class="flex1" />
          <el-button :loading="exporting" :disabled="!sum || !Number(sum.count)" data-test="dep-export" @click="exportXlsx">{{ t('asset.exportDetail') }}</el-button>
        </div>
        <el-alert type="info" :closable="false" class="mb8" :title="t('asset.depHint')" />
        <div v-if="sum" v-loading="loading" class="summary" data-test="dep-summary">
          <span>{{ t('asset.period') }}：<b>{{ sum.period }}</b></span>
          <span>{{ t('asset.depUnits') }}：<b data-test="dep-count">{{ sum.count }}</b></span>
          <span>{{ t('asset.depTotal') }}：<b data-test="dep-amount">{{ amt(sum.amount) }}</b></span>
        </div>
        <el-tabs v-model="tab">
          <el-tab-pane :label="t('asset.byDept')" name="dept">
            <el-table :data="sum?.byDept ?? []" border size="small" data-test="dep-by-dept" show-summary :summary-method="() => ['', t('asset.total'), String(sum?.count ?? ''), amt(sum?.amount), '']">
              <el-table-column type="index" width="50" />
              <el-table-column :label="t('asset.depDept')" min-width="160"><template #default="{ row }">{{ row?.deptName ?? t('asset.noDept') }}</template></el-table-column>
              <el-table-column :label="t('asset.depUnits')" prop="count" width="100" align="right" />
              <el-table-column :label="t('asset.depAmount')" width="140" align="right"><template #default="{ row }"><el-link type="primary" @click="drill(row, 'dept')">{{ amt(row?.amount) }}</el-link></template></el-table-column>
              <el-table-column :label="t('asset.share')" width="90" align="right"><template #default="{ row }">{{ row ? share(row.amount) : '' }}</template></el-table-column>
            </el-table>
          </el-tab-pane>
          <el-tab-pane :label="t('asset.byCategory')" name="cat">
            <el-table :data="sum?.byCategory ?? []" border size="small" data-test="dep-by-cat">
              <el-table-column type="index" width="50" />
              <el-table-column :label="t('asset.category')" prop="categoryName" min-width="160" />
              <el-table-column :label="t('asset.depUnits')" prop="count" width="100" align="right" />
              <el-table-column :label="t('asset.depAmount')" width="140" align="right"><template #default="{ row }"><el-link type="primary" @click="drill(row, 'cat')">{{ amt(row?.amount) }}</el-link></template></el-table-column>
              <el-table-column :label="t('asset.share')" width="90" align="right"><template #default="{ row }">{{ row ? share(row.amount) : '' }}</template></el-table-column>
            </el-table>
          </el-tab-pane>
          <el-tab-pane :label="t('asset.detail')" name="detail">
            <div class="toolbar">
              <el-select v-model="dq.deptId" clearable filterable :placeholder="t('asset.allDepts')" style="width: 170px" data-test="dep-detail-dept" @change="dq.page = 1; loadDetails()">
                <el-option v-for="d in depts" :key="d.id" :value="d.id" :label="`${d.code} ${ln(d)}`" />
              </el-select>
              <el-select v-model="dq.categoryId" clearable :placeholder="t('asset.allCategories')" style="width: 150px" @change="dq.page = 1; loadDetails()">
                <el-option v-for="c in cats" :key="c.id" :value="c.id" :label="ln(c)" />
              </el-select>
            </div>
            <el-table :data="details" border size="small" data-test="dep-detail">
              <el-table-column :label="t('asset.assetNo')" prop="assetNo" width="130" />
              <el-table-column :label="t('asset.name')" prop="assetName" min-width="160" show-overflow-tooltip />
              <el-table-column :label="t('asset.category')" prop="categoryName" width="110" />
              <el-table-column :label="t('asset.depDept')" prop="deptName" width="110" show-overflow-tooltip />
              <el-table-column :label="t('asset.originalValue')" width="120" align="right"><template #default="{ row }">{{ amt(row?.originalValue) }}</template></el-table-column>
              <el-table-column :label="t('asset.depAmount')" width="110" align="right"><template #default="{ row }"><b>{{ amt(row?.amount) }}</b></template></el-table-column>
              <el-table-column :label="t('asset.accDep')" width="120" align="right"><template #default="{ row }">{{ amt(row?.accAfter) }}</template></el-table-column>
              <el-table-column :label="t('asset.netValue')" width="120" align="right"><template #default="{ row }">{{ amt(row?.netAfter) }}</template></el-table-column>
              <el-table-column :label="t('asset.monthNo')" width="90" align="center"><template #default="{ row }">{{ row ? `${row.monthNo}/${row.lifeMonths}` : '' }}</template></el-table-column>
            </el-table>
            <el-pagination v-model:current-page="dq.page" v-model:page-size="dq.size" class="pager" layout="total, sizes, prev, pager, next" :total="dtotal"
                           :page-sizes="[20, 50, 100]" @current-change="loadDetails" @size-change="dq.page = 1; loadDetails()" />
          </el-tab-pane>
          <el-tab-pane :label="t('asset.logs')" name="log">
            <el-table :data="logs" border size="small" data-test="dep-logs">
              <el-table-column :label="t('asset.recordedAt')" width="170"><template #default="{ row }">{{ dateTime(row?.createdAt) }}</template></el-table-column>
              <el-table-column :label="t('asset.period')" prop="period" width="100" />
              <el-table-column :label="t('asset.action')" width="90"><template #default="{ row }"><el-tag v-if="row" :type="row.action === 'RUN' ? 'success' : 'warning'" size="small">{{ enumLabel('depAction', row.action) }}</el-tag></template></el-table-column>
              <el-table-column :label="t('asset.depUnits')" prop="assetCount" width="100" align="right" />
              <el-table-column :label="t('asset.depAmount')" width="130" align="right"><template #default="{ row }">{{ amt(row?.amount) }}</template></el-table-column>
              <el-table-column :label="t('asset.operator')" prop="operatorName" min-width="100" />
            </el-table>
          </el-tab-pane>
        </el-tabs>
      </div>
    </div>
  </div>
</template>

<style scoped>
.layout { display: flex; gap: 12px; align-items: flex-start; }
.side { width: 210px; flex-shrink: 0; }
.main { flex: 1; min-width: 0; }
.side-title { font-weight: 600; margin-bottom: 8px; }
.period { padding: 6px 8px; border-radius: 4px; cursor: pointer; margin-bottom: 4px; }
.period:hover { background: var(--el-fill-color-light); }
.period.on { background: var(--el-color-primary-light-9); }
.amt { text-align: right; font-variant-numeric: tabular-nums; }
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 12px; flex-wrap: wrap; }
.flex1 { flex: 1; }
.mb8 { margin-bottom: 8px; }
.ml8 { margin-left: 8px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.summary { display: flex; gap: 24px; margin-bottom: 8px; }
.pager { margin-top: 12px; justify-content: flex-end; }
</style>
