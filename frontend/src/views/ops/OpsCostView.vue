<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { opsApi as api } from '@/api'
import type { OpsCostCategory, OpsCostClass, OpsCostDept, OpsCostItem, OpsCostReport, OpsCostUnit } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'
import { useAuthStore } from '@/stores/auth'
import { amt, pct } from '@/views/asset/useAsset'

/**
 * 成本核算（OPS-02）：按月归集科室直接成本（药品、卫生材料、折旧自动取数；人员经费等手工录入），
 * 三级分摊得到临床科室全成本，与开单收入比较；期间可锁定。
 */
const { t } = useI18n()
const { ln } = useLocaleName()
const auth = useAuthStore()
const canEdit = computed(() => auth.has('ops:cost:edit'))
const CATS: OpsCostCategory[] = ['PERSONNEL', 'MATERIAL', 'DRUG', 'DEPRECIATION', 'AMORTIZATION', 'RISK', 'OTHER']
const CLASSES: OpsCostClass[] = ['CLINICAL', 'MEDTECH', 'LOGISTICS', 'ADMIN']
const AUTO = new Set<OpsCostCategory>(['MATERIAL', 'DRUG', 'DEPRECIATION'])

const pad = (n: number) => String(n).padStart(2, '0')
const lastMonth = () => { const d = new Date(); d.setDate(1); d.setMonth(d.getMonth() - 1); return `${d.getFullYear()}-${pad(d.getMonth() + 1)}` }
const thisMonthStr = () => { const d = new Date(); return `${d.getFullYear()}-${pad(d.getMonth() + 1)}` }
const period = ref(lastMonth())
const data = ref<OpsCostReport>()
const loading = ref(false)
const busy = ref(false)
const exporting = ref(false)
const tab = ref<'direct' | 'full' | 'manual'>('direct')
const showCats = ref(false)

const locked = computed(() => data.value?.state?.status === 'LOCKED')
const calculated = computed(() => !!data.value?.state?.calcAt)
const editable = computed(() => canEdit.value && !locked.value)
const nm = (x: { name?: string | null; nameEn?: string | null }) => (x.name ? ln({ name: x.name, nameEn: x.nameEn }) : '')
const dt = (s?: string | null) => (s ? s.replace('T', ' ').slice(0, 16) : '')
const disabledMonth = (d: Date) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}` > thisMonthStr()

async function load() {
  loading.value = true
  try { data.value = await api.costReport(period.value) } finally { loading.value = false }
}
async function act(fn: () => Promise<unknown>, msg = t('common.operationDone')) {
  busy.value = true
  try { await fn(); ElMessage.success(msg); await load() } finally { busy.value = false }
}
async function calc() {
  if (calculated.value) await ElMessageBox.confirm(t('ops.c.recalcConfirm', { p: period.value }), t('common.confirmTitle'), { type: 'warning' })
  await act(() => api.costCalc(period.value), t('ops.c.calcDone'))
}
async function lock() {
  await ElMessageBox.confirm(t('ops.c.lockConfirm', { p: period.value }), t('common.confirmTitle'), { type: 'warning' })
  await act(() => api.costLock(period.value), t('ops.c.lockDone'))
}
async function unlock() {
  const { value } = await ElMessageBox.prompt(t('ops.c.unlockPrompt', { p: period.value }), t('ops.c.unlock'), {
    type: 'warning', inputValidator: (x: string) => (!!x?.trim() && x.trim().length <= 200) || t('common.required', { field: t('common.reason') }),
  })
  await act(() => api.costUnlock(period.value, value.trim()), t('ops.c.unlockDone'))
}
async function exportXlsx() {
  exporting.value = true
  try { await api.costExport(period.value) } finally { exporting.value = false }
}

// ---------------------------------------------------------------- 表格
const directRows = computed(() => (data.value?.units ?? []).filter((u) => Number(u.directTotal) !== 0 || u.cls === 'CLINICAL'))
const clinical = computed(() => (data.value?.units ?? []).filter((u) => u.cls === 'CLINICAL'))
const sumOf = (rows: OpsCostUnit[], f: (u: OpsCostUnit) => string | null | undefined) => rows.reduce((s, u) => s + Number(f(u) ?? 0), 0)
const unitLabel = (u: OpsCostUnit) => nm(u) || u.deptId
const directSummary = () => {
  const d = data.value!
  return [t('ops.total'), '', '', ...CATS.map((c) => amt(d.directByCategory[c])), amt(d.directTotal)]
}
const fullSummary = () => {
  const d = data.value!, r = clinical.value
  const rev = Number(d.clinicalRevenue)
  return [t('ops.total'), amt(sumOf(r, (u) => u.directTotal)), amt(sumOf(r, (u) => u.fromAdmin)), amt(sumOf(r, (u) => u.fromLogistics)),
    amt(sumOf(r, (u) => u.fromMedtech)), ...(showCats.value ? CATS.map((c) => amt(sumOf(r, (u) => u.full?.[c]))) : []),
    amt(d.clinicalFullTotal), amt(d.clinicalRevenue), amt(sumOf(r, (u) => u.balance)), rev > 0 ? pct(Number(d.clinicalFullTotal) / rev) : '']
}

// ---------------------------------------------------------------- 手工录入
const depts = ref<OpsCostDept[]>([])
const deptGroups = computed(() => CLASSES.map((c) => ({ cls: c, items: depts.value.filter((d) => d.cls === c) })).filter((g) => g.items.length))
const dlg = reactive({ visible: false, id: '' as string, deptId: '', category: 'PERSONNEL' as OpsCostCategory, amount: undefined as number | undefined, remark: '' })
function openAdd() { Object.assign(dlg, { visible: true, id: '', deptId: '', category: 'PERSONNEL', amount: undefined, remark: '' }) }
function openEdit(i: OpsCostItem) { Object.assign(dlg, { visible: true, id: i.id, deptId: i.deptId, category: i.category, amount: Number(i.amount), remark: i.remark ?? '' }) }
async function saveManual() {
  if (!dlg.deptId) return ElMessage.warning(t('common.required', { field: t('ops.c.dept') }))
  if (!dlg.amount) return ElMessage.warning(t('ops.c.amountRequired'))
  const f = { period: period.value, deptId: dlg.deptId, category: dlg.category, amount: dlg.amount, remark: dlg.remark || null }
  busy.value = true
  try {
    if (dlg.id) await api.costUpdate(dlg.id, f); else await api.costAdd(f)
    ElMessage.success(t('common.saved'))
    dlg.visible = false
    await load()
  } finally { busy.value = false }
}
async function del(i: OpsCostItem) {
  await ElMessageBox.confirm(t('ops.c.deleteConfirm', { d: nm({ name: i.deptName, nameEn: i.deptNameEn }), c: t('ops.c.cat.' + i.category), a: amt(i.amount) }),
    t('common.confirmTitle'), { type: 'warning' })
  await act(() => api.costDelete(i.id), t('common.deleted'))
}
async function copyLast() { await act(() => api.costCopy(period.value), t('ops.c.copyDone')) }

onMounted(async () => {
  await load()
  depts.value = await api.costDepts()
})
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-date-picker v-model="period" type="month" value-format="YYYY-MM" :clearable="false" :disabled-date="disabledMonth" style="width: 130px"
          data-test="cost-period" @change="load" />
        <template v-if="data">
          <el-tag v-if="locked" type="success" data-test="cost-status">{{ t('ops.c.st.LOCKED') }}</el-tag>
          <el-tag v-else-if="calculated" type="primary" data-test="cost-status">{{ t('ops.c.st.CALC') }}</el-tag>
          <el-tag v-else type="info" data-test="cost-status">{{ t('ops.c.st.NONE') }}</el-tag>
          <span v-if="data.state?.calcAt" class="muted">{{ t('ops.c.calcBy', { n: data.state.calcName, t: dt(data.state.calcAt) }) }}</span>
          <span v-if="locked" class="muted">{{ t('ops.c.lockedBy', { n: data.state?.lockedName, t: dt(data.state?.lockedAt) }) }}</span>
        </template>
        <span class="flex1" />
        <template v-if="canEdit">
          <el-button v-if="!locked" type="primary" :loading="busy" data-test="cost-calc" @click="calc">{{ calculated ? t('ops.c.recalc') : t('ops.c.calc') }}</el-button>
          <el-button v-if="!locked" :disabled="!calculated" :loading="busy" data-test="cost-lock" @click="lock">{{ t('ops.c.lock') }}</el-button>
          <el-button v-else :loading="busy" data-test="cost-unlock" @click="unlock">{{ t('ops.c.unlock') }}</el-button>
        </template>
        <el-button :loading="exporting" data-test="cost-export" @click="exportXlsx">{{ t('ops.export') }}</el-button>
      </div>
      <el-alert type="info" :closable="false" class="mb8" :title="t('ops.c.hint')" />

      <div v-loading="loading">
        <template v-if="data">
          <el-alert v-if="!calculated" type="warning" :closable="false" class="mb8" :title="t('ops.c.notCalculated')" data-test="cost-not-calc" />
          <el-alert v-else-if="data.depreciationMissing" type="warning" :closable="false" class="mb8" :title="t('ops.c.depMissing')" data-test="cost-dep-missing" />
          <el-alert v-if="Number(data.unallocated) !== 0" type="warning" :closable="false" class="mb8" :title="t('ops.c.unallocatedHint', { a: amt(data.unallocated) })" />
          <el-alert v-if="locked && data.state?.remark" type="info" :closable="false" class="mb8" :title="t('ops.c.lastUnlock', { r: data.state.remark })" />
          <div v-else-if="!locked && data.state?.remark" class="muted mb8">{{ t('ops.c.lastUnlock', { r: data.state.remark }) }}</div>

          <div class="kpis" data-test="cost-kpis">
            <div class="kpi strong"><div class="k">{{ t('ops.c.directTotal') }}</div><div class="v" data-test="cost-direct-total">{{ amt(data.directTotal) }}</div></div>
            <div v-for="c in CLASSES" :key="c" class="kpi"><div class="k">{{ t('ops.c.cls.' + c) }}</div><div class="v">{{ amt(data.directByClass[c]) }}</div></div>
            <div class="kpi strong"><div class="k">{{ t('ops.c.clinicalFull') }}</div><div class="v" data-test="cost-full-total">{{ amt(data.clinicalFullTotal) }}</div></div>
            <div class="kpi"><div class="k">{{ t('ops.c.revenue') }}</div><div class="v">{{ amt(data.clinicalRevenue) }}</div></div>
            <div class="kpi"><div class="k">{{ t('ops.c.balance') }}</div><div class="v">{{ amt(Number(data.clinicalRevenue) - Number(data.clinicalFullTotal)) }}</div></div>
          </div>

          <el-tabs v-model="tab" data-test="cost-tabs">
            <el-tab-pane :label="t('ops.c.tabDirect')" name="direct" />
            <el-tab-pane :label="t('ops.c.tabFull')" name="full" />
            <el-tab-pane :label="t('ops.c.tabManual', { n: data.manual.length })" name="manual" />
          </el-tabs>

          <!-- 直接成本 -->
          <el-table v-if="tab === 'direct'" :data="directRows" border size="small" class="wrap-head" show-summary :summary-method="directSummary"
            data-test="cost-direct" :empty-text="t('common.noData')">
            <el-table-column :label="t('ops.c.class')" width="80"><template #default="{ row }">{{ row?.cls ? t('ops.c.cls.' + row.cls) : '' }}</template></el-table-column>
            <el-table-column :label="t('ops.c.dept')" min-width="130">
              <template #default="{ row }">
                <template v-if="row">
                  {{ unitLabel(row) }}
                  <el-tooltip v-if="row.merged?.length" :content="t('ops.c.mergedHint', { w: row.merged.join(t('common.listSep')) })">
                    <el-tag size="small" type="info" class="ml4">{{ t('ops.c.merged') }}</el-tag>
                  </el-tooltip>
                </template>
              </template>
            </el-table-column>
            <el-table-column :label="t('ops.c.headcount')" prop="headcount" align="right" width="64" />
            <el-table-column v-for="c in CATS" :key="c" align="right" min-width="104">
              <template #header>{{ t('ops.c.cat.' + c) }}<span v-if="AUTO.has(c)" class="auto">{{ t('ops.c.auto') }}</span></template>
              <template #default="{ row }">{{ row && Number(row.direct[c]) ? amt(row.direct[c]) : '' }}</template>
            </el-table-column>
            <el-table-column :label="t('ops.c.directTotal')" align="right" min-width="116"><template #default="{ row }"><b>{{ amt(row?.directTotal) }}</b></template></el-table-column>
          </el-table>

          <!-- 全成本 -->
          <template v-else-if="tab === 'full'">
            <div class="toolbar sm">
              <el-checkbox v-model="showCats" data-test="cost-show-cats">{{ t('ops.c.showCats') }}</el-checkbox>
              <span class="muted">{{ t('ops.c.fullHint') }}</span>
            </div>
            <el-table :key="String(showCats)" :data="clinical" border size="small" class="wrap-head" show-summary :summary-method="fullSummary"
              data-test="cost-full" :empty-text="t('common.noData')">
              <el-table-column :label="t('ops.c.dept')" min-width="110" fixed><template #default="{ row }">{{ row ? unitLabel(row) : '' }}</template></el-table-column>
              <el-table-column :label="t('ops.c.directTotal')" align="right" min-width="104"><template #default="{ row }">{{ amt(row?.directTotal) }}</template></el-table-column>
              <el-table-column :label="t('ops.c.fromAdmin')" align="right" min-width="104"><template #default="{ row }">{{ amt(row?.fromAdmin) }}</template></el-table-column>
              <el-table-column :label="t('ops.c.fromLogistics')" align="right" min-width="104"><template #default="{ row }">{{ amt(row?.fromLogistics) }}</template></el-table-column>
              <el-table-column :label="t('ops.c.fromMedtech')" align="right" min-width="104"><template #default="{ row }">{{ amt(row?.fromMedtech) }}</template></el-table-column>
              <template v-if="showCats">
                <el-table-column v-for="c in CATS" :key="c" :label="t('ops.c.cat.' + c)" align="right" min-width="104">
                  <template #default="{ row }">{{ amt(row?.full?.[c]) }}</template>
                </el-table-column>
              </template>
              <el-table-column :label="t('ops.c.fullTotal')" align="right" min-width="116"><template #default="{ row }"><b>{{ amt(row?.fullTotal) }}</b></template></el-table-column>
              <el-table-column :label="t('ops.c.revenue')" align="right" min-width="116"><template #default="{ row }">{{ amt(row?.revenue) }}</template></el-table-column>
              <el-table-column :label="t('ops.c.balance')" align="right" min-width="116">
                <template #default="{ row }"><span :class="{ neg: row && Number(row.balance) < 0 }">{{ amt(row?.balance) }}</span></template>
              </el-table-column>
              <el-table-column :label="t('ops.c.costRate')" align="right" min-width="90"><template #default="{ row }">{{ pct(row?.costRate) }}</template></el-table-column>
            </el-table>
          </template>

          <!-- 手工录入 -->
          <template v-else>
            <div class="toolbar sm">
              <el-button v-if="editable" type="primary" data-test="cost-add" @click="openAdd">{{ t('common.add') }}</el-button>
              <el-button v-if="editable && !data.manual.length" :loading="busy" data-test="cost-copy" @click="copyLast">{{ t('ops.c.copyLast') }}</el-button>
              <span class="muted">{{ t('ops.c.manualHint') }}</span>
            </div>
            <el-table :data="data.manual" border size="small" data-test="cost-manual" :empty-text="t('ops.c.noManual')" show-summary
              :summary-method="() => [t('ops.total'), '', amt(data!.manual.reduce((s, i) => s + Number(i.amount), 0)), '', '', '']">
              <el-table-column :label="t('ops.c.dept')" min-width="130"><template #default="{ row }">{{ row ? nm({ name: row.deptName, nameEn: row.deptNameEn }) : '' }}</template></el-table-column>
              <el-table-column :label="t('ops.c.category')" min-width="140"><template #default="{ row }">{{ row?.category ? t('ops.c.cat.' + row.category) : '' }}</template></el-table-column>
              <el-table-column :label="t('ops.money')" align="right" min-width="110"><template #default="{ row }">{{ amt(row?.amount) }}</template></el-table-column>
              <el-table-column :label="t('common.remarks')" prop="remark" min-width="200" show-overflow-tooltip />
              <el-table-column :label="t('ops.c.updatedAt')" width="140"><template #default="{ row }">{{ dt(row?.updatedAt) }}</template></el-table-column>
              <el-table-column v-if="editable" :label="t('common.actions')" width="120">
                <template #default="{ row }">
                  <template v-if="row?.id">
                    <el-button link type="primary" data-test="cost-edit" @click="openEdit(row)">{{ t('common.edit') }}</el-button>
                    <el-button link type="danger" data-test="cost-del" @click="del(row)">{{ t('common.delete') }}</el-button>
                  </template>
                </template>
              </el-table-column>
            </el-table>
          </template>
        </template>
      </div>
    </div>

    <el-dialog v-model="dlg.visible" :title="dlg.id ? t('ops.c.editManual') : t('ops.c.addManual')" width="480px" data-test="cost-dialog">
      <el-form label-width="96px">
        <el-form-item :label="t('ops.c.period')">{{ period }}</el-form-item>
        <el-form-item :label="t('ops.c.dept')" required>
          <el-select v-model="dlg.deptId" filterable style="width: 100%" data-test="cost-f-dept">
            <el-option-group v-for="g in deptGroups" :key="g.cls" :label="t('ops.c.cls.' + g.cls)">
              <el-option v-for="d in g.items" :key="d.id" :value="d.id" :label="`${ln({ name: d.name, nameEn: d.nameEn })} (${d.code})`" />
            </el-option-group>
          </el-select>
        </el-form-item>
        <el-form-item :label="t('ops.c.category')" required>
          <el-select v-model="dlg.category" style="width: 100%" data-test="cost-f-cat">
            <el-option v-for="c in CATS" :key="c" :value="c" :label="t('ops.c.cat.' + c) + (AUTO.has(c) ? t('ops.c.adjustSuffix') : '')" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('ops.money')" required>
          <el-input-number v-model="dlg.amount" :precision="2" :step="100" :min="-9999999999.99" :max="9999999999.99" controls-position="right"
            style="width: 100%" data-test="cost-f-amount" />
          <div class="muted">{{ t('ops.c.amountTip') }}</div>
        </el-form-item>
        <el-form-item :label="t('common.remarks')">
          <el-input v-model="dlg.remark" maxlength="200" show-word-limit data-test="cost-f-remark" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dlg.visible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="busy" data-test="cost-f-save" @click="saveManual">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 12px; flex-wrap: wrap; }
.toolbar.sm { margin-bottom: 8px; }
.flex1 { flex: 1; }
.mb8 { margin-bottom: 8px; }
.ml4 { margin-left: 4px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.kpis { display: grid; grid-template-columns: repeat(auto-fill, minmax(150px, 1fr)); gap: 8px; margin-bottom: 8px; }
.kpi { border: 1px solid var(--el-border-color-lighter); border-radius: 6px; padding: 8px 10px; min-width: 0; }
.kpi .k { color: var(--el-text-color-secondary); font-size: 12px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.kpi .v { font-size: 18px; font-weight: 600; font-variant-numeric: tabular-nums; margin-top: 2px; }
.kpi.strong { background: var(--el-color-primary-light-9); }
.auto { display: block; font-weight: normal; font-size: 11px; color: var(--el-text-color-secondary); }
.neg { color: var(--el-color-danger); }
.wrap-head :deep(th.el-table__cell .cell) { white-space: normal; word-break: normal; overflow-wrap: anywhere; line-height: 16px; text-overflow: clip; }
</style>
