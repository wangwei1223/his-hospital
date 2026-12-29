<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { storeApi } from '@/api'
import type { StoreItem, StoreLimit, StorePlan } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useAuthStore } from '@/stores/auth'
import { num } from '@/views/opd/clinic/useClinic'
import { qtyText } from '@/views/pharmacy/usePharmacy'
import PlanDialog from './PlanDialog.vue'
import { PLAN_TAG, money, useStores } from './useStore'

/** 采购计划（MAT-01）：计划单列表 + 库存上下限设置（生成建议的依据）。 */
const { t } = useI18n()
const { enumLabel, dateTime } = useFormat()
const { ln } = useLocaleName()
const auth = useAuthStore()
const canEdit = computed(() => auth.has('store:plan:edit'))
const canReview = computed(() => auth.has('store:plan:review'))
const { list: stores, current, kind, kinds, load: loadStores } = useStores()
const tab = ref<'plans' | 'limits'>('plans')
const dlg = ref<InstanceType<typeof PlanDialog>>()

// ---------------------------------------------------------------- 计划单
const q = reactive({ status: '', keyword: '', range: [] as string[], page: 1, size: 20 })
const rows = ref<StorePlan[]>([])
const total = ref(0)
const loading = ref(false)
async function load() {
  if (!current.value) return
  loading.value = true
  try {
    const r = await storeApi.plans({ storeId: current.value, kind: kind.value, status: q.status || undefined, keyword: q.keyword.trim() || undefined,
      from: q.range[0], to: q.range[1], page: q.page, size: q.size })
    rows.value = r.records
    total.value = r.total
  } finally { loading.value = false }
}
function search() { q.page = 1; load() }

// ---------------------------------------------------------------- 上下限
const lim = reactive({ keyword: '', loading: false, rows: [] as StoreLimit[] })
async function loadLimits() {
  if (!current.value) return
  lim.loading = true
  try { lim.rows = await storeApi.limits(current.value, kind.value, lim.keyword.trim() || undefined) } finally { lim.loading = false }
}
const le = reactive({ show: false, busy: false, itemCode: '', item: undefined as StoreItem | undefined, options: [] as StoreItem[],
  low: null as number | null, high: null as number | null, fixed: false })
async function searchItem(k: string) { if (k?.trim()) le.options = await storeApi.items(kind.value, k.trim()) }
function pickItem(code: string) { le.itemCode = code; le.item = le.options.find((o) => o.code === code) }
function openLimit(r?: StoreLimit) {
  if (r) {
    const item: StoreItem = { kind: kind.value, code: r.itemCode, name: r.itemName, spec: r.spec, unit: r.unit, packUnit: r.packUnit, packQty: r.packQty, qtyDecimals: 4, status: 1 }
    Object.assign(le, { show: true, busy: false, itemCode: r.itemCode, item, options: [item], fixed: true,
      low: r.lowLimit == null ? null : Number(r.lowLimit), high: r.highLimit == null ? null : Number(r.highLimit) })
  } else Object.assign(le, { show: true, busy: false, itemCode: '', item: undefined, options: [], low: null, high: null, fixed: false })
}
async function saveLimit(clear = false) {
  if (!le.itemCode) return ElMessage.warning(t('store.pickItem'))
  if (!clear && le.low == null && le.high == null) return ElMessage.warning(t('store.limitEmpty'))
  le.busy = true
  try {
    await storeApi.saveLimit({ storeId: current.value, itemKind: kind.value, itemCode: le.itemCode, lowLimit: clear ? null : le.low, highLimit: clear ? null : le.high })
    le.show = false
    ElMessage.success(t(clear ? 'store.limitCleared' : 'common.saved'))
    loadLimits()
  } finally { le.busy = false }
}
const LIMIT_TAG: Record<string, 'danger' | 'warning' | 'success'> = { LOW: 'danger', OVER: 'warning', OK: 'success' }
const stockText = (r: StoreLimit) => qtyText(r.stockQty, r.unit, r.packQty, r.packUnit)

function reload() { if (tab.value === 'plans') search(); else loadLimits() }
watch([current, kind], reload)
watch(tab, reload)
onMounted(async () => { await loadStores(); load() })
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-select v-model="current" style="width: 180px" data-test="plan-store">
          <el-option v-for="s in stores" :key="s.id" :value="s.id" :label="ln(s)" />
        </el-select>
        <el-select v-if="kinds.length > 1" v-model="kind" style="width: 100px" data-test="plan-kind">
          <el-option v-for="k in kinds" :key="k" :value="k" :label="enumLabel('storeKind', k)" />
        </el-select>
        <el-radio-group v-model="tab" data-test="plan-tab">
          <el-radio-button value="plans">{{ t('store.planTab') }}</el-radio-button>
          <el-radio-button value="limits">{{ t('store.limitTab') }}</el-radio-button>
        </el-radio-group>
      </div>
      <el-alert v-if="!stores.length" type="info" :closable="false" :title="t('store.noStore')" />

      <template v-if="tab === 'plans'">
        <div class="toolbar">
          <el-select v-model="q.status" clearable :placeholder="t('common.status')" style="width: 120px" data-test="plan-status" @change="search">
            <el-option v-for="s in ['DRAFT', 'SUBMITTED', 'REVIEWED', 'DONE', 'CLOSED', 'CANCELLED']" :key="s" :value="s" :label="enumLabel('planStatus', s)" />
          </el-select>
          <el-input v-model="q.keyword" clearable :placeholder="t('store.planKeyword')" style="width: 200px" @keyup.enter="search" @clear="search" />
          <el-date-picker v-model="q.range" type="daterange" value-format="YYYY-MM-DD" style="width: 240px" @change="search" />
          <el-button @click="search">{{ t('common.search') }}</el-button>
          <span class="flex1" />
          <template v-if="canEdit">
            <el-button type="primary" plain icon="MagicStick" data-test="plan-new-suggest" @click="dlg?.openNew(true)">{{ t('store.newPlanSuggest') }}</el-button>
            <el-button type="primary" data-test="plan-new" @click="dlg?.openNew(false)">{{ t('store.newPlan') }}</el-button>
          </template>
        </div>
        <el-table v-loading="loading" :data="rows" border stripe data-test="plan-table">
          <el-table-column :label="t('store.planNo')" width="150">
            <template #default="{ row }"><el-link v-if="row?.id" type="primary" data-test="plan-open" @click="dlg?.open(row.id)">{{ row.planNo }}</el-link></template>
          </el-table-column>
          <el-table-column :label="t('store.lineCount')" prop="itemCount" width="80" align="right" />
          <el-table-column :label="t('store.estAmount')" width="110" align="right"><template #default="{ row }">{{ row?.id ? money(row.estAmount) : '' }}</template></el-table-column>
          <el-table-column :label="t('common.status')" width="130">
            <template #default="{ row }">
              <template v-if="row?.id">
                <el-tag :type="PLAN_TAG[row.status]" size="small" data-test="plan-row-status">{{ enumLabel('planStatus', row.status) }}</el-tag>
                <el-tag v-if="row.status === 'DRAFT' && row.rejectReason" type="danger" size="small" effect="plain" class="ml4">{{ t('store.rejected') }}</el-tag>
              </template>
            </template>
          </el-table-column>
          <el-table-column :label="t('common.remarks')" prop="remark" min-width="140" show-overflow-tooltip />
          <el-table-column :label="t('store.maker')" prop="makerName" width="90" />
          <el-table-column :label="t('store.reviewer')" prop="reviewerName" width="90" />
          <el-table-column :label="t('common.createdAt')" width="150"><template #default="{ row }">{{ row?.id ? dateTime(row.createdAt) : '' }}</template></el-table-column>
          <el-table-column :label="t('store.reviewedAt')" width="150"><template #default="{ row }">{{ row?.reviewedAt ? dateTime(row.reviewedAt) : '' }}</template></el-table-column>
        </el-table>
        <el-pagination v-model:current-page="q.page" v-model:page-size="q.size" class="pager" layout="total, sizes, prev, pager, next"
                       :total="total" :page-sizes="[20, 50, 100]" @current-change="load" @size-change="search" />
      </template>

      <template v-else>
        <div class="toolbar">
          <el-input v-model="lim.keyword" clearable :placeholder="t('store.itemSearch')" style="width: 220px" data-test="limit-keyword"
                    @keyup.enter="loadLimits" @clear="loadLimits" />
          <el-button @click="loadLimits">{{ t('common.search') }}</el-button>
          <span class="hint">{{ t('store.limitHint') }}</span>
          <span class="flex1" />
          <el-button v-if="canEdit" type="primary" data-test="limit-new" @click="openLimit()">{{ t('store.newLimit') }}</el-button>
        </div>
        <el-table v-loading="lim.loading" :data="lim.rows" border stripe data-test="limit-table">
          <el-table-column :label="t('store.item')" min-width="220">
            <template #default="{ row }"><template v-if="row?.id">{{ ln({ name: row.itemName, nameEn: row.itemNameEn }) }} <span class="muted">{{ row.spec }}</span></template></template>
          </el-table-column>
          <el-table-column :label="t('store.lowLimit')" width="110" align="right">
            <template #default="{ row }">{{ row?.id && row.lowLimit != null ? `${num(row.lowLimit)}${row.unit ?? ''}` : '' }}</template>
          </el-table-column>
          <el-table-column :label="t('store.highLimit')" width="110" align="right">
            <template #default="{ row }">{{ row?.id && row.highLimit != null ? `${num(row.highLimit)}${row.unit ?? ''}` : '' }}</template>
          </el-table-column>
          <el-table-column :label="t('store.usableQty')" width="150" align="right"><template #default="{ row }">{{ row?.id ? stockText(row) : '' }}</template></el-table-column>
          <el-table-column :label="t('common.status')" width="90">
            <template #default="{ row }"><el-tag v-if="row?.id" :type="LIMIT_TAG[row.state]" size="small" data-test="limit-state">{{ enumLabel('limitState', row.state) }}</el-tag></template>
          </el-table-column>
          <el-table-column v-if="canEdit" :label="t('common.actions')" width="90">
            <template #default="{ row }"><el-button v-if="row?.id" link type="primary" data-test="limit-edit" @click="openLimit(row)">{{ t('common.edit') }}</el-button></template>
          </el-table-column>
        </el-table>
      </template>
    </div>

    <PlanDialog v-if="current" ref="dlg" :key="current + kind" :store-id="current" :kind="kind" :can-edit="canEdit" :can-review="canReview" @changed="load" />

    <el-dialog v-model="le.show" :title="t('store.limitTitle')" width="480px" data-test="limit-dialog">
      <el-form label-width="auto">
        <el-form-item :label="t('store.item')">
          <el-select :model-value="le.itemCode" filterable remote :remote-method="searchItem" :disabled="le.fixed" style="width: 100%"
                     :placeholder="t('store.itemSearch')" data-test="limit-item" @change="pickItem">
            <el-option v-for="o in le.options" :key="o.code" :value="o.code" :label="`${o.name} ${o.spec ?? ''}`" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('store.lowLimit')">
          <el-input-number v-model="le.low" :min="0" :controls="false" style="width: 160px" data-test="limit-low" /> <span class="ml4">{{ le.item?.unit }}</span>
        </el-form-item>
        <el-form-item :label="t('store.highLimit')">
          <el-input-number v-model="le.high" :min="0" :controls="false" style="width: 160px" data-test="limit-high" /> <span class="ml4">{{ le.item?.unit }}</span>
        </el-form-item>
      </el-form>
      <div class="hint">{{ t('store.limitUnitHint') }}</div>
      <template #footer>
        <el-button v-if="le.fixed" type="danger" plain :loading="le.busy" data-test="limit-clear" @click="saveLimit(true)">{{ t('store.clearLimit') }}</el-button>
        <el-button @click="le.show = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="le.busy" data-test="limit-save" @click="saveLimit()">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 10px; flex-wrap: wrap; }
.flex1 { flex: 1; }
.pager { margin-top: 10px; justify-content: flex-end; }
.ml4 { margin-left: 4px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; }
</style>
