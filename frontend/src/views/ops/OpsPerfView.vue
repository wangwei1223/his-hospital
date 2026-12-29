<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { opsApi as api } from '@/api'
import type { OpsCostClass, OpsCostDept, OpsPerfAdjust, OpsPerfCell, OpsPerfCol, OpsPerfDeptRow, OpsPerfIndicator, OpsPerfRule, OpsPerfSheet,
  OpsPerfStaffOption, OpsPerfTarget } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'
import { useAuthStore } from '@/stores/auth'
import { amt } from '@/views/asset/useAsset'

/**
 * 绩效（OPS-03）：规则可配置（指标 × 单价 / 比例，作用于科室或医生），按月生成科室与医生绩效表；
 * 科室考核得分、奖惩可调整；可锁定、导出。指标不含药品、耗材、检查、化验收入（九项准则）。
 */
const { t } = useI18n()
const { ln } = useLocaleName()
const auth = useAuthStore()
const canEdit = computed(() => auth.has('ops:perf:edit'))
const INDICATORS: OpsPerfIndicator[] = ['OP_VISITS', 'DISCHARGES', 'BED_DAYS', 'SERVICE_REVENUE', 'MEDTECH_ITEMS', 'SURPLUS']
const PERCENT = new Set<OpsPerfIndicator>(['SERVICE_REVENUE', 'SURPLUS'])
const DOCTOR_OK = new Set<OpsPerfIndicator>(['OP_VISITS', 'DISCHARGES', 'SERVICE_REVENUE'])
const CLASSES: OpsCostClass[] = ['CLINICAL', 'MEDTECH', 'LOGISTICS', 'ADMIN']

const pad = (n: number) => String(n).padStart(2, '0')
const lastMonth = () => { const d = new Date(); d.setDate(1); d.setMonth(d.getMonth() - 1); return `${d.getFullYear()}-${pad(d.getMonth() + 1)}` }
const thisMonthStr = () => { const d = new Date(); return `${d.getFullYear()}-${pad(d.getMonth() + 1)}` }
const disabledMonth = (d: Date) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}` > thisMonthStr()
const period = ref(lastMonth())
const data = ref<OpsPerfSheet>()
const loading = ref(false)
const busy = ref(false)
const exporting = ref(false)
const tab = ref<'dept' | 'staff' | 'adjust' | 'rules'>('dept')

const locked = computed(() => data.value?.state?.status === 'LOCKED')
const calculated = computed(() => !!data.value?.state?.calcAt)
const editable = computed(() => canEdit.value && !locked.value)
const nm = (name?: string | null, nameEn?: string | null) => (name ? ln({ name, nameEn }) : '')
const dt = (s?: string | null) => (s ? s.replace('T', ' ').slice(0, 16) : '')
const num = (v?: string | number | null) => (v == null || v === '' ? '' : Number(v).toLocaleString('en-US', { maximumFractionDigits: 2 }))
const rateText = (ind: OpsPerfIndicator, rate: string | number) => (PERCENT.has(ind) ? `${num(rate)}%` : `${num(rate)} ${t('ops.p.unit.' + ind)}`)
const cellBase = (c: OpsPerfCol, cell?: OpsPerfCell) => (cell ? `${PERCENT.has(c.indicator) ? amt(cell.base) : num(cell.base)} × ${PERCENT.has(c.indicator) ? num(c.rate) + '%' : num(c.rate)}` : '')

async function load() {
  loading.value = true
  try { data.value = await api.perfSheet(period.value) } finally { loading.value = false }
}
async function act(fn: () => Promise<unknown>, msg = t('common.operationDone')) {
  busy.value = true
  try { await fn(); ElMessage.success(msg); await load() } finally { busy.value = false }
}
async function calc() {
  if (calculated.value) await ElMessageBox.confirm(t('ops.p.recalcConfirm', { p: period.value }), t('common.confirmTitle'), { type: 'warning' })
  await act(() => api.perfCalc(period.value), t('ops.p.calcDone'))
}
async function lock() {
  await ElMessageBox.confirm(t('ops.p.lockConfirm', { p: period.value }), t('common.confirmTitle'), { type: 'warning' })
  await act(() => api.perfLock(period.value), t('ops.c.lockDone'))
}
async function unlock() {
  const { value } = await ElMessageBox.prompt(t('ops.p.unlockPrompt', { p: period.value }), t('ops.c.unlock'), {
    type: 'warning', inputValidator: (x: string) => (!!x?.trim() && x.trim().length <= 200) || t('common.required', { field: t('common.reason') }),
  })
  await act(() => api.perfUnlock(period.value, value.trim()), t('ops.c.unlockDone'))
}
async function exportXlsx() {
  exporting.value = true
  try { await api.perfExport(period.value) } finally { exporting.value = false }
}

// ---------------------------------------------------------------- 考核得分（行内修改）
async function setScore(row: OpsPerfDeptRow, v: number | undefined | null) {
  if (v == null || Number(row.score) === v) return
  busy.value = true
  try { data.value = await api.perfScore(period.value, row.deptId, v); ElMessage.success(t('common.saved')) } finally { busy.value = false }
}
const deptSummary = () => {
  const d = data.value!
  const s = (f: (r: OpsPerfDeptRow) => string) => amt(d.depts.reduce((x, r) => x + Number(f(r)), 0))
  return [t('ops.total'), '', ...d.deptCols.map((c) => amt(d.depts.reduce((x, r) => x + Number(r.cells[c.ruleId]?.amount ?? 0), 0))),
    s((r) => r.subtotal), '', s((r) => r.scored), s((r) => r.adjust), amt(d.deptTotal), amt(d.personalTotal), amt(d.total)]
}

// ---------------------------------------------------------------- 奖惩
const depts = ref<OpsCostDept[]>([])
const staffOpts = ref<OpsPerfStaffOption[]>([])
const deptGroups = computed(() => CLASSES.map((c) => ({ cls: c, items: depts.value.filter((d) => d.cls === c && d.unitType !== 'WARD') })).filter((g) => g.items.length))
const amountAdjusts = computed(() => (data.value?.adjusts ?? []).filter((a) => a.kind === 'AMOUNT'))
const scoreAdjusts = computed(() => (data.value?.adjusts ?? []).filter((a) => a.kind === 'SCORE'))
const adj = reactive({ visible: false, id: '', deptId: '', staffId: '' as string, value: undefined as number | undefined, reason: '' })
const deptStaff = computed(() => staffOpts.value.filter((s) => s.deptId === adj.deptId))
async function openAdjust(a?: OpsPerfAdjust) {
  if (!staffOpts.value.length) staffOpts.value = await api.perfStaff()
  Object.assign(adj, a ? { visible: true, id: a.id, deptId: a.deptId, staffId: a.staffId ?? '', value: Number(a.value), reason: a.reason ?? '' }
    : { visible: true, id: '', deptId: '', staffId: '', value: undefined, reason: '' })
}
async function saveAdjust() {
  if (!adj.deptId) return ElMessage.warning(t('common.required', { field: t('ops.c.dept') }))
  if (!adj.value) return ElMessage.warning(t('ops.c.amountRequired'))
  if (!adj.reason.trim()) return ElMessage.warning(t('common.required', { field: t('common.reason') }))
  const f = { period: period.value, deptId: adj.deptId, staffId: adj.staffId || null, value: adj.value, reason: adj.reason.trim() }
  busy.value = true
  try {
    if (adj.id) await api.perfAdjustUpdate(adj.id, f); else await api.perfAdjustAdd(f)
    ElMessage.success(t('common.saved')); adj.visible = false; await load()
  } finally { busy.value = false }
}
async function delAdjust(a: OpsPerfAdjust) {
  await ElMessageBox.confirm(t('ops.p.adjustDeleteConfirm', { d: nm(a.staffName, a.staffNameEn) || nm(a.deptName, a.deptNameEn), a: amt(a.value) }),
    t('common.confirmTitle'), { type: 'warning' })
  await act(() => api.perfAdjustDelete(a.id), t('common.deleted'))
}

// ---------------------------------------------------------------- 规则
const rules = ref<OpsPerfRule[]>([])
async function loadRules() { rules.value = await api.perfRules() }
const rf = reactive({ visible: false, id: '', code: '', name: '', nameEn: '', indicator: 'OP_VISITS' as OpsPerfIndicator, target: 'DEPT' as OpsPerfTarget,
  deptClass: 'CLINICAL' as string, deptIds: [] as string[], rate: 0 as number | undefined, sortNo: 0, status: 1, remark: '' })
function openRule(r?: OpsPerfRule) {
  Object.assign(rf, r ? { visible: true, id: r.id, code: r.code, name: r.name, nameEn: r.nameEn ?? '', indicator: r.indicator, target: r.target,
    deptClass: r.deptClass ?? '', deptIds: [...r.deptIds], rate: Number(r.rate), sortNo: r.sortNo, status: r.status, remark: r.remark ?? '' }
    : { visible: true, id: '', code: '', name: '', nameEn: '', indicator: 'OP_VISITS', target: 'DEPT', deptClass: 'CLINICAL', deptIds: [], rate: undefined,
      sortNo: (rules.value.at(-1)?.sortNo ?? 0) + 1, status: 1, remark: '' })
}
function onIndicator() { if (!DOCTOR_OK.has(rf.indicator)) rf.target = 'DEPT' }
async function saveRule() {
  if (!rf.code.trim() || !rf.name.trim()) return ElMessage.warning(t('ops.p.ruleRequired'))
  if (rf.rate == null) return ElMessage.warning(t('common.required', { field: t('ops.p.rate') }))
  const f = { code: rf.code.trim(), name: rf.name.trim(), nameEn: rf.nameEn.trim() || null, indicator: rf.indicator, target: rf.target,
    deptClass: rf.deptClass || null, deptIds: rf.deptIds, rate: rf.rate, sortNo: rf.sortNo, status: rf.status, remark: rf.remark || null }
  busy.value = true
  try {
    if (rf.id) await api.perfRuleUpdate(rf.id, f); else await api.perfRuleAdd(f)
    ElMessage.success(t('common.saved')); rf.visible = false; await loadRules()
  } finally { busy.value = false }
}
async function toggleRule(r: OpsPerfRule) {
  busy.value = true
  try {
    await api.perfRuleUpdate(r.id, { code: r.code, name: r.name, nameEn: r.nameEn, indicator: r.indicator, target: r.target, deptClass: r.deptClass,
      deptIds: r.deptIds, rate: Number(r.rate), sortNo: r.sortNo, status: r.status === 1 ? 0 : 1, remark: r.remark })
    await loadRules()
  } finally { busy.value = false }
}
const scopeText = (r: OpsPerfRule) => (r.deptNames.length ? r.deptNames.join(t('common.listSep')) : r.deptClass ? t('ops.c.cls.' + r.deptClass) : t('ops.p.allDepts'))

onMounted(async () => {
  await Promise.all([load(), loadRules()])
  depts.value = await api.costDepts()
})
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-date-picker v-model="period" type="month" value-format="YYYY-MM" :clearable="false" :disabled-date="disabledMonth" style="width: 130px"
          data-test="perf-period" @change="load" />
        <template v-if="data">
          <el-tag v-if="locked" type="success" data-test="perf-status">{{ t('ops.c.st.LOCKED') }}</el-tag>
          <el-tag v-else-if="calculated" type="primary" data-test="perf-status">{{ t('ops.p.st.CALC') }}</el-tag>
          <el-tag v-else type="info" data-test="perf-status">{{ t('ops.p.st.NONE') }}</el-tag>
          <span v-if="data.state?.calcAt" class="muted">{{ t('ops.p.calcBy', { n: data.state.calcName, t: dt(data.state.calcAt) }) }}</span>
          <span v-if="locked" class="muted">{{ t('ops.c.lockedBy', { n: data.state?.lockedName, t: dt(data.state?.lockedAt) }) }}</span>
        </template>
        <span class="flex1" />
        <template v-if="canEdit">
          <el-button v-if="!locked" type="primary" :loading="busy" data-test="perf-calc" @click="calc">{{ calculated ? t('ops.p.recalc') : t('ops.p.calc') }}</el-button>
          <el-button v-if="!locked" :disabled="!calculated" :loading="busy" data-test="perf-lock" @click="lock">{{ t('ops.c.lock') }}</el-button>
          <el-button v-else :loading="busy" data-test="perf-unlock" @click="unlock">{{ t('ops.c.unlock') }}</el-button>
        </template>
        <el-button :loading="exporting" data-test="perf-export" @click="exportXlsx">{{ t('ops.export') }}</el-button>
      </div>
      <el-alert type="info" :closable="false" class="mb8" :title="t('ops.p.hint')" />

      <div v-loading="loading">
        <template v-if="data">
          <el-alert v-if="!calculated" type="warning" :closable="false" class="mb8" :title="t('ops.p.notCalculated')" data-test="perf-not-calc" />
          <el-alert v-if="data.usesSurplus && !data.costCalculated" type="warning" :closable="false" class="mb8" :title="t('ops.p.costMissing')" data-test="perf-cost-missing" />
          <div v-if="data.state?.remark" class="muted mb8">{{ t('ops.c.lastUnlock', { r: data.state.remark }) }}</div>
          <div class="kpis" data-test="perf-kpis">
            <div class="kpi"><div class="k">{{ t('ops.p.deptTotal') }}</div><div class="v">{{ amt(data.deptTotal) }}</div></div>
            <div class="kpi"><div class="k">{{ t('ops.p.personalTotal') }}</div><div class="v">{{ amt(data.personalTotal) }}</div></div>
            <div class="kpi strong"><div class="k">{{ t('ops.p.total') }}</div><div class="v" data-test="perf-total">{{ amt(data.total) }}</div></div>
            <div class="kpi"><div class="k">{{ t('ops.p.deptCount') }}</div><div class="v">{{ data.depts.length }}</div></div>
            <div class="kpi"><div class="k">{{ t('ops.p.staffCount') }}</div><div class="v">{{ data.staff.length }}</div></div>
          </div>
        </template>

        <el-tabs v-model="tab" data-test="perf-tabs">
          <el-tab-pane :label="t('ops.p.tabDept')" name="dept" />
          <el-tab-pane :label="t('ops.p.tabStaff')" name="staff" />
          <el-tab-pane :label="t('ops.p.tabAdjust', { n: amountAdjusts.length })" name="adjust" />
          <el-tab-pane :label="t('ops.p.tabRules')" name="rules" />
        </el-tabs>

        <!-- 科室绩效 -->
        <el-table v-if="tab === 'dept' && data" :data="data.depts" border size="small" class="wrap-head" show-summary :summary-method="deptSummary"
          data-test="perf-dept" :empty-text="t('ops.p.empty')">
          <el-table-column :label="t('ops.c.class')" width="76" fixed show-overflow-tooltip><template #default="{ row }">{{ row?.cls ? t('ops.c.cls.' + row.cls) : '' }}</template></el-table-column>
          <el-table-column :label="t('ops.c.dept')" min-width="110" fixed show-overflow-tooltip><template #default="{ row }">{{ row ? nm(row.name, row.nameEn) : '' }}</template></el-table-column>
          <el-table-column v-for="c in data.deptCols" :key="c.ruleId" :label="nm(c.name, c.nameEn)" align="right" min-width="118">
            <template #default="{ row }">
              <template v-if="row?.cells?.[c.ruleId]">
                <div>{{ amt(row.cells[c.ruleId].amount) }}</div>
                <div class="muted">{{ cellBase(c, row.cells[c.ruleId]) }}</div>
              </template>
            </template>
          </el-table-column>
          <el-table-column :label="t('ops.p.subtotal')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.subtotal) }}</template></el-table-column>
          <el-table-column :label="t('ops.p.score')" align="center" width="118">
            <template #default="{ row }">
              <template v-if="row?.deptId">
                <el-input-number v-if="editable" :model-value="Number(row.score)" :min="0" :max="200" :precision="2" :step="5" size="small" controls-position="right"
                  style="width: 100px" data-test="perf-score" @change="(v: number | undefined) => setScore(row, v)" />
                <span v-else>{{ num(row.score) }}</span>
              </template>
            </template>
          </el-table-column>
          <el-table-column :label="t('ops.p.scored')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.scored) }}</template></el-table-column>
          <el-table-column :label="t('ops.p.adjust')" align="right" min-width="90"><template #default="{ row }">{{ row && Number(row.adjust) ? amt(row.adjust) : '' }}</template></el-table-column>
          <el-table-column :label="t('ops.p.deptPay')" align="right" fixed="right" min-width="104"><template #default="{ row }"><b>{{ amt(row?.deptTotal) }}</b></template></el-table-column>
          <el-table-column :label="t('ops.p.personal')" align="right" fixed="right" min-width="100"><template #default="{ row }">{{ amt(row?.personal) }}</template></el-table-column>
          <el-table-column :label="t('ops.total')" align="right" fixed="right" min-width="110"><template #default="{ row }"><b>{{ amt(row?.total) }}</b></template></el-table-column>
        </el-table>

        <!-- 医生绩效 -->
        <template v-else-if="tab === 'staff' && data">
          <div class="muted mb8">{{ t('ops.p.staffHint') }}</div>
          <el-table :data="data.staff" border size="small" class="wrap-head" data-test="perf-staff" :empty-text="t('ops.p.empty')" max-height="560">
            <el-table-column type="index" width="50" />
            <el-table-column :label="t('ops.dim.DOCTOR')" min-width="90"><template #default="{ row }">{{ row ? nm(row.name, row.nameEn) : '' }}</template></el-table-column>
            <el-table-column :label="t('ops.c.dept')" min-width="110"><template #default="{ row }">{{ row ? nm(row.deptName, row.deptNameEn) : '' }}</template></el-table-column>
            <el-table-column v-for="c in data.staffCols" :key="c.ruleId" :label="nm(c.name, c.nameEn)" align="right" min-width="120">
              <template #default="{ row }">
                <template v-if="row?.cells?.[c.ruleId]">
                  <div>{{ amt(row.cells[c.ruleId].amount) }}</div>
                  <div class="muted">{{ cellBase(c, row.cells[c.ruleId]) }}</div>
                </template>
              </template>
            </el-table-column>
            <el-table-column :label="t('ops.p.subtotal')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.subtotal) }}</template></el-table-column>
            <el-table-column :label="t('ops.p.adjust')" align="right" min-width="90"><template #default="{ row }">{{ row && Number(row.adjust) ? amt(row.adjust) : '' }}</template></el-table-column>
            <el-table-column :label="t('ops.total')" align="right" min-width="110"><template #default="{ row }"><b>{{ amt(row?.total) }}</b></template></el-table-column>
          </el-table>
        </template>

        <!-- 考核与奖惩 -->
        <template v-else-if="tab === 'adjust' && data">
          <div class="toolbar sm">
            <el-button v-if="editable" type="primary" data-test="perf-adjust-add" @click="openAdjust()">{{ t('ops.p.addAdjust') }}</el-button>
            <span class="muted">{{ t('ops.p.adjustHint') }}</span>
          </div>
          <el-table :data="amountAdjusts" border size="small" data-test="perf-adjusts" :empty-text="t('ops.p.noAdjust')">
            <el-table-column :label="t('ops.c.dept')" min-width="120"><template #default="{ row }">{{ row ? nm(row.deptName, row.deptNameEn) : '' }}</template></el-table-column>
            <el-table-column :label="t('ops.p.person')" min-width="100"><template #default="{ row }">{{ row?.staffId ? nm(row.staffName, row.staffNameEn) : t('ops.p.deptLevel') }}</template></el-table-column>
            <el-table-column :label="t('ops.money')" align="right" min-width="100">
              <template #default="{ row }"><span :class="{ neg: row && Number(row.value) < 0 }">{{ amt(row?.value) }}</span></template>
            </el-table-column>
            <el-table-column :label="t('common.reason')" prop="reason" min-width="220" show-overflow-tooltip />
            <el-table-column :label="t('ops.c.updatedAt')" width="140"><template #default="{ row }">{{ dt(row?.updatedAt) }}</template></el-table-column>
            <el-table-column v-if="editable" :label="t('common.actions')" width="120">
              <template #default="{ row }">
                <template v-if="row?.id">
                  <el-button link type="primary" data-test="perf-adjust-edit" @click="openAdjust(row)">{{ t('common.edit') }}</el-button>
                  <el-button link type="danger" data-test="perf-adjust-del" @click="delAdjust(row)">{{ t('common.delete') }}</el-button>
                </template>
              </template>
            </el-table-column>
          </el-table>
          <div v-if="scoreAdjusts.length" class="muted mt8" data-test="perf-scores">
            {{ t('ops.p.scoreList') }}
            <span v-for="s in scoreAdjusts" :key="s.id" class="ml8">{{ nm(s.deptName, s.deptNameEn) }} {{ num(s.value) }}%</span>
          </div>
        </template>

        <!-- 规则设置 -->
        <template v-else-if="tab === 'rules'">
          <div class="toolbar sm">
            <el-button v-if="canEdit" type="primary" data-test="perf-rule-add" @click="openRule()">{{ t('ops.p.addRule') }}</el-button>
            <span class="muted">{{ t('ops.p.ruleHint') }}</span>
          </div>
          <el-table :data="rules" border size="small" data-test="perf-rules">
            <el-table-column :label="t('ops.p.code')" prop="code" width="70" />
            <el-table-column :label="t('ops.p.rule')" min-width="140"><template #default="{ row }">{{ row ? nm(row.name, row.nameEn) : '' }}</template></el-table-column>
            <el-table-column :label="t('ops.p.indicator')" min-width="150"><template #default="{ row }">{{ row?.indicator ? t('ops.p.ind.' + row.indicator) : '' }}</template></el-table-column>
            <el-table-column :label="t('ops.p.target')" width="80"><template #default="{ row }">{{ row?.target ? t('ops.p.target_.' + row.target) : '' }}</template></el-table-column>
            <el-table-column :label="t('ops.p.scope')" min-width="120"><template #default="{ row }">{{ row ? scopeText(row) : '' }}</template></el-table-column>
            <el-table-column :label="t('ops.p.rate')" align="right" min-width="120"><template #default="{ row }">{{ row?.indicator ? rateText(row.indicator, row.rate) : '' }}</template></el-table-column>
            <el-table-column :label="t('common.status')" width="80">
              <template #default="{ row }"><el-tag v-if="row" :type="row.status === 1 ? 'success' : 'info'" size="small">{{ row.status === 1 ? t('common.enabled') : t('common.disabled') }}</el-tag></template>
            </el-table-column>
            <el-table-column v-if="canEdit" :label="t('common.actions')" width="130">
              <template #default="{ row }">
                <template v-if="row?.id">
                  <el-button link type="primary" data-test="perf-rule-edit" @click="openRule(row)">{{ t('common.edit') }}</el-button>
                  <el-button link :type="row.status === 1 ? 'warning' : 'success'" data-test="perf-rule-toggle" @click="toggleRule(row)">
                    {{ row.status === 1 ? t('common.disable') : t('common.enable') }}
                  </el-button>
                </template>
              </template>
            </el-table-column>
          </el-table>
        </template>
      </div>
    </div>

    <!-- 奖惩对话框 -->
    <el-dialog v-model="adj.visible" :title="adj.id ? t('ops.p.editAdjust') : t('ops.p.addAdjust')" width="480px" data-test="perf-adjust-dialog">
      <el-form label-width="96px">
        <el-form-item :label="t('ops.c.period')">{{ period }}</el-form-item>
        <el-form-item :label="t('ops.c.dept')" required>
          <el-select v-model="adj.deptId" filterable style="width: 100%" data-test="perf-a-dept" @change="adj.staffId = ''">
            <el-option-group v-for="g in deptGroups" :key="g.cls" :label="t('ops.c.cls.' + g.cls)">
              <el-option v-for="d in g.items" :key="d.id" :value="d.id" :label="`${ln({ name: d.name, nameEn: d.nameEn })} (${d.code})`" />
            </el-option-group>
          </el-select>
        </el-form-item>
        <el-form-item :label="t('ops.p.person')">
          <el-select v-model="adj.staffId" filterable clearable :placeholder="t('ops.p.deptLevel')" style="width: 100%" data-test="perf-a-staff">
            <el-option v-for="s in deptStaff" :key="s.id" :value="s.id" :label="`${ln({ name: s.name, nameEn: s.nameEn })} (${s.code})`" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('ops.money')" required>
          <el-input-number v-model="adj.value" :precision="2" :step="100" :min="-9999999999.99" :max="9999999999.99" controls-position="right" style="width: 100%"
            data-test="perf-a-value" />
          <div class="muted">{{ t('ops.p.adjustTip') }}</div>
        </el-form-item>
        <el-form-item :label="t('common.reason')" required>
          <el-input v-model="adj.reason" maxlength="200" show-word-limit data-test="perf-a-reason" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="adj.visible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="busy" data-test="perf-a-save" @click="saveAdjust">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>

    <!-- 规则对话框 -->
    <el-dialog v-model="rf.visible" :title="rf.id ? t('ops.p.editRule') : t('ops.p.addRule')" width="560px" data-test="perf-rule-dialog">
      <el-form label-width="110px">
        <el-form-item :label="t('ops.p.code')" required><el-input v-model="rf.code" maxlength="20" data-test="perf-r-code" /></el-form-item>
        <el-form-item :label="t('ops.p.rule')" required><el-input v-model="rf.name" maxlength="50" data-test="perf-r-name" /></el-form-item>
        <el-form-item :label="t('common.nameEn')"><el-input v-model="rf.nameEn" maxlength="100" /></el-form-item>
        <el-form-item :label="t('ops.p.indicator')" required>
          <el-select v-model="rf.indicator" style="width: 100%" data-test="perf-r-ind" @change="onIndicator">
            <el-option v-for="i in INDICATORS" :key="i" :value="i" :label="t('ops.p.ind.' + i)" />
          </el-select>
          <div class="muted">{{ t('ops.p.indHint.' + rf.indicator) }}</div>
        </el-form-item>
        <el-form-item :label="t('ops.p.target')" required>
          <el-radio-group v-model="rf.target" data-test="perf-r-target">
            <el-radio-button value="DEPT">{{ t('ops.p.target_.DEPT') }}</el-radio-button>
            <el-radio-button value="DOCTOR" :disabled="!DOCTOR_OK.has(rf.indicator)">{{ t('ops.p.target_.DOCTOR') }}</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('ops.p.deptClass')">
          <el-select v-model="rf.deptClass" clearable :placeholder="t('ops.p.allDepts')" style="width: 100%" :disabled="rf.deptIds.length > 0">
            <el-option v-for="c in CLASSES" :key="c" :value="c" :label="t('ops.c.cls.' + c)" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('ops.p.deptIds')">
          <el-select v-model="rf.deptIds" multiple filterable clearable collapse-tags collapse-tags-tooltip :placeholder="t('ops.p.byClass')" style="width: 100%">
            <el-option-group v-for="g in deptGroups" :key="g.cls" :label="t('ops.c.cls.' + g.cls)">
              <el-option v-for="d in g.items" :key="d.id" :value="d.id" :label="ln({ name: d.name, nameEn: d.nameEn })" />
            </el-option-group>
          </el-select>
        </el-form-item>
        <el-form-item :label="PERCENT.has(rf.indicator) ? t('ops.p.ratePct') : t('ops.p.rateUnit', { u: t('ops.p.unit.' + rf.indicator) })" required>
          <el-input-number v-model="rf.rate" :min="0" :max="PERCENT.has(rf.indicator) ? 100 : 100000" :precision="4" :step="PERCENT.has(rf.indicator) ? 0.5 : 1"
            controls-position="right" style="width: 200px" data-test="perf-r-rate" />
        </el-form-item>
        <el-form-item :label="t('common.sort')"><el-input-number v-model="rf.sortNo" :min="0" :max="9999" controls-position="right" style="width: 120px" /></el-form-item>
        <el-form-item :label="t('common.status')"><el-switch v-model="rf.status" :active-value="1" :inactive-value="0" /></el-form-item>
        <el-form-item :label="t('common.remarks')"><el-input v-model="rf.remark" maxlength="200" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="rf.visible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="busy" data-test="perf-r-save" @click="saveRule">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 12px; flex-wrap: wrap; }
.toolbar.sm { margin-bottom: 8px; }
.flex1 { flex: 1; }
.mb8 { margin-bottom: 8px; }
.mt8 { margin-top: 8px; }
.ml8 { margin-left: 8px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; font-weight: normal; }
.kpis { display: grid; grid-template-columns: repeat(auto-fill, minmax(150px, 1fr)); gap: 8px; margin-bottom: 8px; }
.kpi { border: 1px solid var(--el-border-color-lighter); border-radius: 6px; padding: 8px 10px; min-width: 0; }
.kpi .k { color: var(--el-text-color-secondary); font-size: 12px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.kpi .v { font-size: 18px; font-weight: 600; font-variant-numeric: tabular-nums; margin-top: 2px; }
.kpi.strong { background: var(--el-color-primary-light-9); }
.neg { color: var(--el-color-danger); }
.wrap-head :deep(th.el-table__cell .cell) { white-space: normal; word-break: normal; overflow-wrap: anywhere; line-height: 16px; text-overflow: clip; }
</style>
