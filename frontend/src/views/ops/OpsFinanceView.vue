<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { opsApi as api } from '@/api'
import type { OpsCloseReport, OpsDailyReport, OpsDim, OpsIncomeReport, OpsKind, OpsMatrix, OpsMonthlyReport, OpsReceipts } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'
import { amt, pct, thisMonth, todayStr } from '@/views/asset/useAsset'

/**
 * 财务核算（OPS-01）：日报、月报、收入分析（科室 / 医生 / 收费类别 / 项目 / 来源 / 日期，科室 × 收费类别构成）、日结核对。
 * 收入：门诊按结算时间、住院按记账时间（在院未结也计入）；优惠按明细金额比例分摊；实收 = 应收 − 优惠。
 * 收款：按结算 / 退费完成时间和支付方式，与收费日结口径一致；日结核对逐张比对日结单与所含单据，差异应为 0。
 */
const { t } = useI18n()
const { ln } = useLocaleName()
const METHODS = ['CASH', 'MOBILE', 'INS_FUND', 'INS_ACCT', 'DEPOSIT']
const DIMS: OpsDim[] = ['ORDER_DEPT', 'EXEC_DEPT', 'DOCTOR', 'FEE', 'ITEM', 'SOURCE', 'DAY']
const KINDS: OpsKind[] = ['ALL', 'OP', 'IP']

const tab = ref<'daily' | 'monthly' | 'income' | 'closes'>('daily')
const loading = ref(false)
const exporting = ref(false)
const firstOfMonth = () => `${thisMonth()}-01`
const nm = (x: { name?: string | null; nameEn?: string | null } | null | undefined, fallback = '') =>
  x && x.name ? ln({ name: x.name, nameEn: x.nameEn }) : fallback

// ---------------------------------------------------------------- 日报
const day = ref(todayStr())
const daily = ref<OpsDailyReport>()
async function loadDaily() { daily.value = await api.daily(day.value) }

// ---------------------------------------------------------------- 月报
const month = ref(thisMonth())
const monthly = ref<OpsMonthlyReport>()
async function loadMonthly() { monthly.value = await api.monthly(month.value) }
const activeDays = computed(() => (monthly.value?.days ?? []).filter((d) => Number(d.op) || Number(d.ip) || Number(d.receipts) || Number(d.discount)))
const showAllDays = ref(false)

// ---------------------------------------------------------------- 收入分析
const iq = reactive({ range: [firstOfMonth(), todayStr()] as string[], dim: 'ORDER_DEPT' as OpsDim, kind: 'ALL' as OpsKind, view: 'list' as 'list' | 'matrix' })
const income = ref<OpsIncomeReport>()
const matrix = ref<OpsMatrix>()
const isDeptDim = computed(() => iq.dim === 'ORDER_DEPT' || iq.dim === 'EXEC_DEPT')
const iParams = () => ({ from: iq.range[0], to: iq.range[1], dim: iq.dim, deptDim: iq.dim, kind: iq.kind })
async function loadIncome() {
  if (!iq.range?.[0]) return
  if (iq.view === 'matrix' && isDeptDim.value) { matrix.value = await api.matrix(iParams()); income.value = undefined }
  else { income.value = await api.income(iParams()); matrix.value = undefined }
}
watch(() => iq.dim, () => { if (!isDeptDim.value) iq.view = 'list' })

// ---------------------------------------------------------------- 日结核对
const cq = reactive({ range: [firstOfMonth(), todayStr()] as string[] })
const closes = ref<OpsCloseReport>()
async function loadCloses() { if (cq.range?.[0]) closes.value = await api.closes({ from: cq.range[0], to: cq.range[1] }) }

async function load() {
  loading.value = true
  try {
    if (tab.value === 'daily') await loadDaily()
    else if (tab.value === 'monthly') await loadMonthly()
    else if (tab.value === 'income') await loadIncome()
    else await loadCloses()
  } finally { loading.value = false }
}
async function exportXlsx() {
  exporting.value = true
  try {
    if (tab.value === 'daily') await api.dailyExport(day.value)
    else if (tab.value === 'monthly') await api.monthlyExport(month.value)
    else if (tab.value === 'income') await (iq.view === 'matrix' && isDeptDim.value ? api.matrixExport(iParams()) : api.incomeExport(iParams()))
    else await api.closesExport({ from: cq.range[0], to: cq.range[1] })
  } finally { exporting.value = false }
}
watch(tab, load)

const sumOf = <T,>(rows: T[], f: (r: T) => string | number | null | undefined) => rows.reduce((s, r) => s + Number(f(r) ?? 0), 0)
const diffZero = (d: OpsCloseReport['closes'][number]['diff']) => [d.total, d.discount, d.fund, d.acct, d.cash, d.mobile].every((x) => Number(x) === 0)
const dt = (s?: string | null) => (s ? s.replace('T', ' ').slice(0, 16) : '')
const methodRows = (r?: OpsReceipts) => (r ? METHODS.map((m) => ({ method: m, amount: r.methods[m] ?? '0' })) : [])

onMounted(load)
</script>

<template>
  <div class="page">
    <div class="card">
      <el-tabs v-model="tab" data-test="ops-tabs">
        <el-tab-pane :label="t('ops.tabDaily')" name="daily" />
        <el-tab-pane :label="t('ops.tabMonthly')" name="monthly" />
        <el-tab-pane :label="t('ops.tabIncome')" name="income" />
        <el-tab-pane :label="t('ops.tabCloses')" name="closes" />
      </el-tabs>

      <div class="toolbar">
        <template v-if="tab === 'daily'">
          <el-date-picker v-model="day" type="date" value-format="YYYY-MM-DD" :clearable="false" style="width: 150px" data-test="ops-day" @change="load" />
        </template>
        <template v-else-if="tab === 'monthly'">
          <el-date-picker v-model="month" type="month" value-format="YYYY-MM" :clearable="false" style="width: 130px" data-test="ops-month" @change="load" />
        </template>
        <template v-else-if="tab === 'income'">
          <el-date-picker v-model="iq.range" type="daterange" value-format="YYYY-MM-DD" :clearable="false" style="width: 250px" data-test="ops-range" @change="load" />
          <el-select v-model="iq.dim" style="width: 150px" data-test="ops-dim" @change="load">
            <el-option v-for="d in DIMS" :key="d" :value="d" :label="t('ops.dim.' + d)" />
          </el-select>
          <el-radio-group v-model="iq.kind" data-test="ops-kind" @change="load">
            <el-radio-button v-for="k in KINDS" :key="k" :value="k">{{ t('ops.kind.' + k) }}</el-radio-button>
          </el-radio-group>
          <el-radio-group v-if="isDeptDim" v-model="iq.view" data-test="ops-view" @change="load">
            <el-radio-button value="list">{{ t('ops.viewList') }}</el-radio-button>
            <el-radio-button value="matrix">{{ t('ops.viewMatrix') }}</el-radio-button>
          </el-radio-group>
        </template>
        <template v-else>
          <el-date-picker v-model="cq.range" type="daterange" value-format="YYYY-MM-DD" :clearable="false" style="width: 250px" data-test="ops-close-range" @change="load" />
        </template>
        <el-button :loading="loading" data-test="ops-query" @click="load">{{ t('common.search') }}</el-button>
        <span class="flex1" />
        <el-button :loading="exporting" data-test="ops-export" @click="exportXlsx">{{ t('ops.export') }}</el-button>
      </div>
      <el-alert type="info" :closable="false" class="mb8" :title="t('ops.hint')" />

      <!-- ============================================================ 日报 -->
      <div v-if="tab === 'daily'" v-loading="loading">
        <template v-if="daily">
          <div class="kpis" data-test="ops-daily-kpi">
            <div class="kpi"><div class="k">{{ t('ops.opIncome') }}</div><div class="v" data-test="kpi-op">{{ amt(daily.income.op) }}</div></div>
            <div class="kpi"><div class="k">{{ t('ops.ipIncome') }}</div><div class="v" data-test="kpi-ip">{{ amt(daily.income.ip) }}</div></div>
            <div class="kpi"><div class="k">{{ t('ops.discount') }}</div><div class="v">{{ amt(daily.income.discount) }}</div></div>
            <div class="kpi strong"><div class="k">{{ t('ops.netIncome') }}</div><div class="v" data-test="kpi-net">{{ amt(daily.income.net) }}</div></div>
            <div class="kpi"><div class="k">{{ t('ops.funds') }}</div><div class="v" data-test="kpi-funds">{{ amt(daily.receipts.funds) }}</div></div>
            <div class="kpi"><div class="k">{{ t('ops.insurance') }}</div><div class="v">{{ amt(daily.receipts.insurance) }}</div></div>
            <div class="kpi"><div class="k">{{ t('ops.method.DEPOSIT') }}</div><div class="v">{{ amt(daily.receipts.deposit) }}</div></div>
            <div class="kpi">
              <div class="k">{{ t('ops.closeCheck') }}</div>
              <div class="v">
                <el-tag v-if="!daily.closes.length" type="info" data-test="kpi-close">{{ t('ops.noClose') }}</el-tag>
                <el-tag v-else-if="daily.closesOk" type="success" data-test="kpi-close">{{ t('ops.closeOk', { n: daily.closes.length }) }}</el-tag>
                <el-tag v-else type="danger" data-test="kpi-close">{{ t('ops.closeDiff') }}</el-tag>
              </div>
            </div>
          </div>
          <div class="grid2">
            <div>
              <div class="sub">{{ t('ops.incomeByFee') }}</div>
              <el-table :data="daily.byFee" border size="small" show-summary data-test="ops-daily-fee"
                :summary-method="() => [t('ops.total'), amt(daily!.income.op), amt(daily!.income.ip), amt(daily!.income.amount), amt(daily!.income.discount), amt(daily!.income.net)]">
                <el-table-column :label="t('ops.dim.FEE')" min-width="110"><template #default="{ row }">{{ nm(row) }}</template></el-table-column>
                <el-table-column :label="t('ops.op')" align="right" min-width="88"><template #default="{ row }">{{ amt(row?.op) }}</template></el-table-column>
                <el-table-column :label="t('ops.ip')" align="right" min-width="88"><template #default="{ row }">{{ amt(row?.ip) }}</template></el-table-column>
                <el-table-column :label="t('ops.amount')" align="right" min-width="88"><template #default="{ row }">{{ amt(row?.amount) }}</template></el-table-column>
                <el-table-column :label="t('ops.discount')" align="right" min-width="80"><template #default="{ row }">{{ amt(row?.discount) }}</template></el-table-column>
                <el-table-column :label="t('ops.net')" align="right" min-width="88"><template #default="{ row }">{{ amt(row?.net) }}</template></el-table-column>
              </el-table>
            </div>
            <div>
              <div class="sub">{{ t('ops.receiptsByMethod') }}</div>
              <el-table :data="methodRows(daily.receipts)" border size="small" show-summary data-test="ops-daily-method"
                :summary-method="() => [t('ops.total'), amt(daily!.receipts.total)]">
                <el-table-column :label="t('ops.method.label')" min-width="140"><template #default="{ row }">{{ row?.method ? t('ops.method.' + row.method) : '' }}</template></el-table-column>
                <el-table-column :label="t('ops.money')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.amount) }}</template></el-table-column>
              </el-table>
              <div class="sub mt12">{{ t('ops.receiptsByBiz') }}</div>
              <el-table :data="daily.receipts.byBiz" border size="small" data-test="ops-daily-biz">
                <el-table-column :label="t('ops.biz.label')" min-width="110"><template #default="{ row }">{{ row?.biz ? t('ops.biz.' + row.biz) : '' }}</template></el-table-column>
                <el-table-column :label="t('ops.chargeCount')" prop="chargeCount" align="right" min-width="80" />
                <el-table-column :label="t('ops.chargeAmount')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.chargeAmount) }}</template></el-table-column>
                <el-table-column :label="t('ops.refundCount')" prop="refundCount" align="right" min-width="80" />
                <el-table-column :label="t('ops.refundAmount')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.refundAmount) }}</template></el-table-column>
              </el-table>
            </div>
          </div>
          <div class="sub mt12">{{ t('ops.byCashier') }}</div>
          <el-table :data="daily.receipts.byCashier" border size="small" data-test="ops-daily-cashier">
            <el-table-column :label="t('ops.cashier')" min-width="100"><template #default="{ row }">{{ row?.cashierName }}</template></el-table-column>
            <el-table-column v-for="m in METHODS" :key="m" :label="t('ops.method.' + m)" align="right" min-width="110">
              <template #default="{ row }">{{ amt(row?.methods[m] ?? 0) }}</template>
            </el-table-column>
            <el-table-column :label="t('ops.total')" align="right" min-width="110"><template #default="{ row }">{{ amt(row?.total) }}</template></el-table-column>
          </el-table>
          <div class="sub mt12">{{ t('ops.closesOfDay') }}</div>
          <el-table :data="daily.closes" border size="small" :empty-text="t('ops.noClose')" data-test="ops-daily-closes">
            <el-table-column :label="t('ops.closeNo')" prop="closeNo" width="150" />
            <el-table-column :label="t('ops.cashier')" width="90"><template #default="{ row }">{{ row?.cashierName }}</template></el-table-column>
            <el-table-column :label="t('ops.endAt')" width="140"><template #default="{ row }">{{ dt(row?.endAt) }}</template></el-table-column>
            <el-table-column :label="t('ops.closeTotal')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.stored.total) }}</template></el-table-column>
            <el-table-column :label="t('ops.calcTotal')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.calc.total) }}</template></el-table-column>
            <el-table-column :label="t('ops.check')" width="90">
              <template #default="{ row }"><el-tag :type="row && diffZero(row.diff) ? 'success' : 'danger'" size="small">{{ row && diffZero(row.diff) ? t('ops.ok') : t('ops.diff') }}</el-tag></template>
            </el-table-column>
            <el-table-column :label="t('ops.status')" width="100"><template #default="{ row }">{{ row?.status ? t('ops.closeStatus.' + row.status) : '' }}</template></el-table-column>
          </el-table>
          <div v-if="daily.unclosed.length" class="muted mt8" data-test="ops-daily-unclosed">
            {{ t('ops.unclosedHint') }}
            <span v-for="u in daily.unclosed" :key="u.cashierId" class="ml8">{{ u.cashierName }}：{{ t('ops.nItems', { n: u.count }) }} / {{ amt(u.amount) }}</span>
          </div>
        </template>
      </div>

      <!-- ============================================================ 月报 -->
      <div v-else-if="tab === 'monthly'" v-loading="loading">
        <template v-if="monthly">
          <div class="kpis" data-test="ops-monthly-kpi">
            <div class="kpi"><div class="k">{{ t('ops.opIncome') }}</div><div class="v">{{ amt(monthly.total.op) }}</div></div>
            <div class="kpi"><div class="k">{{ t('ops.ipIncome') }}</div><div class="v">{{ amt(monthly.total.ip) }}</div></div>
            <div class="kpi"><div class="k">{{ t('ops.discount') }}</div><div class="v">{{ amt(monthly.total.discount) }}</div></div>
            <div class="kpi strong"><div class="k">{{ t('ops.netIncome') }}</div><div class="v" data-test="kpi-month-net">{{ amt(monthly.total.net) }}</div></div>
            <div class="kpi"><div class="k">{{ t('ops.funds') }}</div><div class="v">{{ amt(monthly.receipts.funds) }}</div></div>
            <div class="kpi"><div class="k">{{ t('ops.insurance') }}</div><div class="v">{{ amt(monthly.receipts.insurance) }}</div></div>
          </div>
          <div class="sub">
            {{ t('ops.byDay') }}
            <el-checkbox v-model="showAllDays" class="ml8" data-test="ops-all-days">{{ t('ops.showAllDays') }}</el-checkbox>
          </div>
          <el-table :data="showAllDays ? monthly.days : activeDays" border size="small" show-summary data-test="ops-monthly-days" :empty-text="t('common.noData')"
            :summary-method="() => [t('ops.total'), amt(monthly!.total.op), amt(monthly!.total.ip), amt(monthly!.total.discount), amt(monthly!.total.net), amt(monthly!.total.cash), amt(monthly!.total.mobile), amt(monthly!.total.fund), amt(monthly!.total.acct), amt(monthly!.total.deposit), amt(monthly!.total.receipts)]">
            <el-table-column :label="t('ops.date')" prop="date" width="110" />
            <el-table-column :label="t('ops.op')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.op) }}</template></el-table-column>
            <el-table-column :label="t('ops.ip')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.ip) }}</template></el-table-column>
            <el-table-column :label="t('ops.discount')" align="right" min-width="80"><template #default="{ row }">{{ amt(row?.discount) }}</template></el-table-column>
            <el-table-column :label="t('ops.net')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.net) }}</template></el-table-column>
            <el-table-column :label="t('ops.method.CASH')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.cash) }}</template></el-table-column>
            <el-table-column :label="t('ops.method.MOBILE')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.mobile) }}</template></el-table-column>
            <el-table-column :label="t('ops.method.INS_FUND')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.fund) }}</template></el-table-column>
            <el-table-column :label="t('ops.method.INS_ACCT')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.acct) }}</template></el-table-column>
            <el-table-column :label="t('ops.method.DEPOSIT')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.deposit) }}</template></el-table-column>
            <el-table-column :label="t('ops.receipts')" align="right" min-width="110"><template #default="{ row }">{{ amt(row?.receipts) }}</template></el-table-column>
          </el-table>
          <div class="grid2 mt12">
            <div>
              <div class="sub">{{ t('ops.incomeByFee') }}</div>
              <el-table :data="monthly.byFee" border size="small" data-test="ops-monthly-fee" show-summary
                :summary-method="() => [t('ops.total'), amt(sumOf(monthly!.byFee, (r) => r.amount)), amt(sumOf(monthly!.byFee, (r) => r.discount)), amt(sumOf(monthly!.byFee, (r) => r.net))]">
                <el-table-column :label="t('ops.dim.FEE')" min-width="120"><template #default="{ row }">{{ nm(row) }}</template></el-table-column>
                <el-table-column :label="t('ops.amount')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.amount) }}</template></el-table-column>
                <el-table-column :label="t('ops.discount')" align="right" min-width="90"><template #default="{ row }">{{ amt(row?.discount) }}</template></el-table-column>
                <el-table-column :label="t('ops.net')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.net) }}</template></el-table-column>
              </el-table>
            </div>
            <div>
              <div class="sub">{{ t('ops.incomeByDept') }}</div>
              <el-table :data="monthly.byDept" border size="small" data-test="ops-monthly-dept">
                <el-table-column :label="t('ops.dim.ORDER_DEPT')" min-width="120"><template #default="{ row }">{{ nm(row, t('ops.none')) }}</template></el-table-column>
                <el-table-column :label="t('ops.op')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.op) }}</template></el-table-column>
                <el-table-column :label="t('ops.ip')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.ip) }}</template></el-table-column>
                <el-table-column :label="t('ops.net')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.net) }}</template></el-table-column>
                <el-table-column :label="t('ops.share')" align="right" min-width="80"><template #default="{ row }">{{ pct(row.share) }}</template></el-table-column>
              </el-table>
            </div>
          </div>
        </template>
      </div>

      <!-- ============================================================ 收入分析 -->
      <div v-else-if="tab === 'income'" v-loading="loading">
        <el-table v-if="income" :data="income.rows" border size="small" show-summary data-test="ops-income" :empty-text="t('common.noData')"
          :summary-method="() => [t('ops.total'), ...(income!.dim === 'ITEM' ? [''] : []), amt(income!.total.op), amt(income!.total.ip), amt(income!.total.amount), amt(income!.total.discount), amt(income!.total.net), pct(income!.total.share)]">
          <el-table-column :label="t('ops.dim.' + income.dim)" min-width="180">
            <template #default="{ row }">{{ income.dim === 'DAY' ? row?.key : nm(row, t('ops.none')) }}</template>
          </el-table-column>
          <el-table-column v-if="income.dim === 'ITEM'" :label="t('ops.qty')" prop="qty" align="right" min-width="80" />
          <el-table-column :label="t('ops.op')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.op) }}</template></el-table-column>
          <el-table-column :label="t('ops.ip')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.ip) }}</template></el-table-column>
          <el-table-column :label="t('ops.amount')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.amount) }}</template></el-table-column>
          <el-table-column :label="t('ops.discount')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.discount) }}</template></el-table-column>
          <el-table-column :label="t('ops.net')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.net) }}</template></el-table-column>
          <el-table-column :label="t('ops.share')" align="right" min-width="90"><template #default="{ row }">{{ pct(row.share) }}</template></el-table-column>
        </el-table>
        <el-table v-if="matrix" :data="matrix.rows" border size="small" class="wrap-head" show-summary data-test="ops-matrix" :empty-text="t('common.noData')"
          :summary-method="() => [t('ops.total'), ...matrix!.cols.map((c) => amt(matrix!.total.cells[c.code] ?? 0)), amt(matrix!.total.amount), amt(matrix!.total.discount), amt(matrix!.total.net)]">
          <el-table-column :label="t('ops.dim.' + matrix.deptDim)" min-width="130" fixed>
            <template #default="{ row }">{{ nm(row, t('ops.none')) }}</template>
          </el-table-column>
          <el-table-column v-for="c in matrix.cols" :key="c.code" :label="nm(c)" align="right" min-width="88">
            <template #default="{ row }">{{ row?.cells[c.code] ? amt(row.cells[c.code]) : '' }}</template>
          </el-table-column>
          <el-table-column :label="t('ops.amount')" align="right" min-width="110"><template #default="{ row }">{{ amt(row?.amount) }}</template></el-table-column>
          <el-table-column :label="t('ops.discount')" align="right" min-width="90"><template #default="{ row }">{{ amt(row?.discount) }}</template></el-table-column>
          <el-table-column :label="t('ops.net')" align="right" min-width="110"><template #default="{ row }">{{ amt(row?.net) }}</template></el-table-column>
        </el-table>
      </div>

      <!-- ============================================================ 日结核对 -->
      <div v-else v-loading="loading">
        <template v-if="closes">
          <div class="summary" data-test="ops-close-summary">
            <span>{{ t('ops.closeCount') }}：<b>{{ closes.closes.length }}</b></span>
            <span>{{ t('ops.diffCount') }}：<b :class="{ red: closes.diffCount }" data-test="ops-diff-count">{{ closes.diffCount }}</b></span>
            <span>{{ t('ops.closedAmount') }}：<b>{{ amt(closes.closedAmount) }}</b></span>
            <span>{{ t('ops.unclosedAmount') }}：<b>{{ amt(closes.unclosedAmount) }}</b></span>
          </div>
          <el-table :data="closes.closes" border size="small" class="wrap-head" data-test="ops-closes" :empty-text="t('ops.noClose')">
            <el-table-column :label="t('ops.closeNo')" prop="closeNo" width="140" />
            <el-table-column :label="t('ops.cashier')" width="80"><template #default="{ row }">{{ row?.cashierName }}</template></el-table-column>
            <el-table-column :label="t('ops.period')" min-width="170"><template #default="{ row }">{{ row ? `${dt(row.startAt).slice(5)} ～ ${dt(row.endAt).slice(5)}` : '' }}</template></el-table-column>
            <el-table-column :label="t('ops.counts')" width="96" align="right"><template #default="{ row }">{{ row ? `${row.chargeCount} / ${row.refundCount}` : '' }}</template></el-table-column>
            <el-table-column :label="t('ops.closeTotal')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.stored.total) }}</template></el-table-column>
            <el-table-column :label="t('ops.calcTotal')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.calc.total) }}</template></el-table-column>
            <el-table-column :label="t('ops.closeCash')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.stored.cash) }}</template></el-table-column>
            <el-table-column :label="t('ops.calcCash')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.calc.cash) }}</template></el-table-column>
            <el-table-column :label="t('ops.cashDiff')" align="right" min-width="90"><template #default="{ row }">{{ amt(row?.cashDiff) }}</template></el-table-column>
            <el-table-column :label="t('ops.check')" width="80">
              <template #default="{ row }"><el-tag :type="row && diffZero(row.diff) ? 'success' : 'danger'" size="small">{{ row && diffZero(row.diff) ? t('ops.ok') : t('ops.diff') }}</el-tag></template>
            </el-table-column>
            <el-table-column :label="t('ops.status')" width="90"><template #default="{ row }">{{ row?.status ? t('ops.closeStatus.' + row.status) : '' }}</template></el-table-column>
          </el-table>
          <div class="sub mt12">{{ t('ops.unclosedTitle') }}</div>
          <el-table :data="closes.unclosed" border size="small" data-test="ops-unclosed" :empty-text="t('ops.allClosed')">
            <el-table-column :label="t('ops.cashier')" min-width="120"><template #default="{ row }">{{ row?.cashierName }}</template></el-table-column>
            <el-table-column :label="t('ops.counts')" prop="count" align="right" min-width="100" />
            <el-table-column :label="t('ops.net')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.amount) }}</template></el-table-column>
          </el-table>
        </template>
      </div>
    </div>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 12px; flex-wrap: wrap; }
.flex1 { flex: 1; }
.mb8 { margin-bottom: 8px; }
.mt8 { margin-top: 8px; }
.mt12 { margin-top: 12px; }
.ml8 { margin-left: 8px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.sub { font-weight: 600; margin: 4px 0 6px; }
.kpis { display: grid; grid-template-columns: repeat(auto-fill, minmax(150px, 1fr)); gap: 8px; margin-bottom: 12px; }
.kpi { border: 1px solid var(--el-border-color-lighter); border-radius: 6px; padding: 8px 10px; }
.kpi .k { color: var(--el-text-color-secondary); font-size: 12px; }
.kpi .v { font-size: 18px; font-weight: 600; font-variant-numeric: tabular-nums; margin-top: 2px; }
.kpi.strong { background: var(--el-color-primary-light-9); }
.grid2 { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 12px; }
@media (max-width: 1280px) { .grid2 { grid-template-columns: 1fr; } }
.summary { display: flex; gap: 24px; margin-bottom: 8px; flex-wrap: wrap; }
.red { color: var(--el-color-danger); }
.wrap-head :deep(th.el-table__cell .cell) { white-space: normal; word-break: normal; overflow-wrap: anywhere; line-height: 16px; text-overflow: clip; }
</style>
