<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { opsApi as api } from '@/api'
import type { OpsKpis, OpsOverview } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'
import { amt, pct } from '@/views/asset/useAsset'
import TrendBars from './TrendBars.vue'

/**
 * 经营报表（OPS-05）：门急诊量、住院量、床位使用率、平均住院日、床位周转、次均费用、收入构成、医保支付占比；
 * 与上一期（等长的前一段时间）对比；趋势按日（62 天以内）或按月；门诊科室、医生、病区明细。
 */
const { t } = useI18n()
const { ln } = useLocaleName()

const pad = (n: number) => String(n).padStart(2, '0')
const fmt = (d: Date) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
type Quick = 'thisMonth' | 'lastMonth' | 'thisQuarter' | 'thisYear' | 'last30'
const QUICKS: Quick[] = ['thisMonth', 'lastMonth', 'thisQuarter', 'thisYear', 'last30']
function quickRange(q: Quick): string[] {
  const now = new Date(), y = now.getFullYear(), m = now.getMonth()
  switch (q) {
    case 'thisMonth': return [fmt(new Date(y, m, 1)), fmt(now)]
    case 'lastMonth': return [fmt(new Date(y, m - 1, 1)), fmt(new Date(y, m, 0))]
    case 'thisQuarter': return [fmt(new Date(y, m - (m % 3), 1)), fmt(now)]
    case 'thisYear': return [fmt(new Date(y, 0, 1)), fmt(now)]
    default: return [fmt(new Date(y, m, now.getDate() - 29)), fmt(now)]
  }
}
const quick = ref<Quick | ''>('thisMonth')
const range = ref<string[]>(quickRange('thisMonth'))
const data = ref<OpsOverview>()
const loading = ref(false)
const exporting = ref(false)

async function load() {
  if (!range.value?.[0]) return
  loading.value = true
  try { data.value = await api.overview({ from: range.value[0], to: range.value[1] }) } finally { loading.value = false }
}
function pickQuick(q: Quick) { range.value = quickRange(q); load() }
function pickRange() { quick.value = ''; load() }
async function exportXlsx() {
  exporting.value = true
  try { await api.overviewExport({ from: range.value[0], to: range.value[1] }) } finally { exporting.value = false }
}
onMounted(load)

// ---------------------------------------------------------------- 指标卡
type Fmt = 'n' | 'm' | 'p' | 'd'
interface Kpi { key: keyof OpsKpis; f: Fmt; strong?: boolean; sub?: (k: OpsKpis) => string }
const num = (v: unknown) => (v == null || v === '' ? null : Number(v))
const show = (v: unknown, f: Fmt) => {
  const n = num(v)
  if (n == null) return '—'
  return f === 'm' ? amt(n) : f === 'p' ? pct(n) : f === 'd' ? String(v) : n.toLocaleString()
}
const GROUPS: { title: string; items: Kpi[] }[] = [
  { title: 'ops.r.gOpd', items: [
    { key: 'opVisits', f: 'n', strong: true }, { key: 'emergencyVisits', f: 'n' },
    { key: 'bookedRate', f: 'p', sub: (k) => t('ops.r.ofVisits', { n: k.bookedVisits }) }, { key: 'seen', f: 'n' },
    { key: 'cancelled', f: 'n', sub: (k) => t('ops.r.noShow', { n: k.noShow }) }, { key: 'opPerVisit', f: 'm' }] },
  { title: 'ops.r.gIpd', items: [
    { key: 'admissions', f: 'n', strong: true }, { key: 'discharges', f: 'n' }, { key: 'inHospital', f: 'n' },
    { key: 'bedUsage', f: 'p', strong: true, sub: (k) => t('ops.r.bedDays', { a: Number(k.occupiedBedDays).toLocaleString(), b: Number(k.openBedDays).toLocaleString() }) },
    { key: 'alos', f: 'd', sub: () => t('ops.r.days') }, { key: 'turnover', f: 'd', sub: (k) => t('ops.r.openBeds', { n: k.openBeds }) },
    { key: 'ipPerDischarge', f: 'm' }, { key: 'ipDrugPerDischarge', f: 'm' }] },
  { title: 'ops.r.gIncome', items: [
    { key: 'netIncome', f: 'm', strong: true }, { key: 'opNet', f: 'm' }, { key: 'ipNet', f: 'm' },
    { key: 'drugRatio', f: 'p' }, { key: 'materialRatio', f: 'p' }, { key: 'examRatio', f: 'p' }, { key: 'insuranceShare', f: 'p' }] },
]
/** 环比：数量、金额按相对变化；比率按百分点差。 */
function change(k: Kpi): { text: string; dir: 'up' | 'down' | 'flat' } | null {
  if (!data.value) return null
  const c = num(data.value.kpis[k.key]), p = num(data.value.prev[k.key])
  if (c == null || p == null) return null
  if (k.f === 'p') {
    const d = (c - p) * 100
    const dir = Math.abs(d) < 0.005 ? 'flat' : d > 0 ? 'up' : 'down'
    return { text: t('ops.r.pp', { v: `${d > 0 ? '+' : ''}${d.toFixed(2)}` }), dir }
  }
  if (p === 0) return c === 0 ? { text: '0%', dir: 'flat' } : null
  const r = ((c - p) / Math.abs(p)) * 100
  const dir = Math.abs(r) < 0.05 ? 'flat' : r > 0 ? 'up' : 'down'
  return { text: `${r > 0 ? '+' : ''}${r.toFixed(1)}%`, dir }
}

// ---------------------------------------------------------------- 趋势
type Metric = 'opVisits' | 'emergencyVisits' | 'admissions' | 'discharges' | 'bedDays' | 'net'
const METRICS: Metric[] = ['opVisits', 'emergencyVisits', 'admissions', 'discharges', 'bedDays', 'net']
const metric = ref<Metric>('opVisits')
const metricLabel = (m: Metric) => t(m === 'bedDays' ? 'ops.k.occupiedBedDays' : m === 'net' ? 'ops.k.netIncome' : 'ops.k.' + m)
const points = computed(() => (data.value?.trend ?? []).map((p) => ({ label: p.label, value: Number(p[metric.value]) })))
const fmtMetric = (v: number) => (metric.value === 'net' ? amt(v) : v.toLocaleString())
const tickLabel = (l: string) => (data.value?.granularity === 'DAY' ? l.slice(5) : l)
const showTable = ref(false)

const tab = ref<'dept' | 'doctor' | 'ward'>('dept')
const nm = (x: { name?: string | null; nameEn?: string | null } | null | undefined) => (x?.name ? ln({ name: x.name, nameEn: x.nameEn }) : t('ops.none'))
const sum = <T,>(rows: T[], f: (r: T) => number | string) => rows.reduce((s, r) => s + Number(f(r) ?? 0), 0)
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-radio-group v-model="quick" data-test="rpt-quick">
          <el-radio-button v-for="q in QUICKS" :key="q" :value="q" @click="pickQuick(q)">{{ t('ops.r.q.' + q) }}</el-radio-button>
        </el-radio-group>
        <el-date-picker v-model="range" type="daterange" value-format="YYYY-MM-DD" :clearable="false" style="width: 250px" data-test="rpt-range" @change="pickRange" />
        <el-button :loading="loading" data-test="rpt-query" @click="load">{{ t('common.search') }}</el-button>
        <span class="flex1" />
        <el-button :loading="exporting" data-test="rpt-export" @click="exportXlsx">{{ t('ops.export') }}</el-button>
      </div>
      <el-alert type="info" :closable="false" class="mb8" :title="t('ops.r.hint')" />

      <div v-loading="loading">
        <template v-if="data">
          <div class="muted mb8" data-test="rpt-period">{{ t('ops.r.period', { a: data.from, b: data.to, c: data.prevFrom, d: data.prevTo }) }}</div>
          <div v-for="g in GROUPS" :key="g.title" class="group">
            <div class="sub">{{ t(g.title) }}</div>
            <div class="kpis">
              <div v-for="k in g.items" :key="k.key" class="kpi" :class="{ strong: k.strong }" :data-test="'rk-' + k.key">
                <div class="k">{{ t('ops.k.' + k.key) }}</div>
                <div class="v">{{ show(data.kpis[k.key], k.f) }}</div>
                <div class="c">
                  <template v-if="change(k)">
                    <span :class="'dir ' + change(k)!.dir">{{ change(k)!.dir === 'up' ? '▲' : change(k)!.dir === 'down' ? '▼' : '–' }} {{ change(k)!.text }}</span>
                  </template>
                  <span class="prev">{{ t('ops.r.prev') }} {{ show(data.prev[k.key], k.f) }}</span>
                </div>
                <div v-if="k.sub" class="s">{{ k.sub(data.kpis) }}</div>
              </div>
            </div>
          </div>

          <div class="grid2 mt12">
            <div>
              <div class="sub">
                {{ t('ops.r.trend') }}<span class="muted ml8">{{ t(data.granularity === 'DAY' ? 'ops.r.byDay' : 'ops.r.byMonth') }}</span>
              </div>
              <div class="toolbar sm">
                <el-select v-model="metric" style="width: 190px" data-test="rpt-metric">
                  <el-option v-for="m in METRICS" :key="m" :value="m" :label="metricLabel(m)" />
                </el-select>
                <el-checkbox v-model="showTable" data-test="rpt-trend-table-toggle">{{ t('ops.r.showTable') }}</el-checkbox>
              </div>
              <TrendBars :points="points" :format="fmtMetric" :tick-label="tickLabel" :name="metricLabel(metric)" />
            </div>
            <div>
              <div class="sub">{{ t('ops.r.composition') }}</div>
              <el-table :data="data.composition" border size="small" show-summary data-test="rpt-comp"
                :summary-method="() => [t('ops.total'), amt(sum(data!.composition, (r) => r.op)), amt(sum(data!.composition, (r) => r.ip)), amt(data!.kpis.netIncome), '']">
                <el-table-column :label="t('ops.r.group')" min-width="110"><template #default="{ row }">{{ row?.key ? t('ops.r.g.' + row.key) : '' }}</template></el-table-column>
                <el-table-column :label="t('ops.op')" align="right" min-width="96"><template #default="{ row }">{{ amt(row?.op) }}</template></el-table-column>
                <el-table-column :label="t('ops.ip')" align="right" min-width="96"><template #default="{ row }">{{ amt(row?.ip) }}</template></el-table-column>
                <el-table-column :label="t('ops.net')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.amount) }}</template></el-table-column>
                <el-table-column :label="t('ops.share')" min-width="130">
                  <template #default="{ row }">
                    <div v-if="row" class="meter">
                      <div class="track"><div class="fill" :style="{ width: Math.max(0, Math.min(100, Number(row.share ?? 0) * 100)) + '%' }" /></div>
                      <span>{{ pct(row.share) }}</span>
                    </div>
                  </template>
                </el-table-column>
              </el-table>
              <div class="muted mt8">{{ t('ops.r.compNote') }}</div>
            </div>
          </div>

          <el-table v-if="showTable" :data="data.trend" border size="small" max-height="300" class="mt12" data-test="rpt-trend-table">
            <el-table-column :label="t(data.granularity === 'DAY' ? 'ops.date' : 'ops.r.month')" prop="label" width="100" />
            <el-table-column v-for="m in METRICS" :key="m" :label="metricLabel(m)" align="right" min-width="90">
              <template #default="{ row }">{{ row ? (m === 'net' ? amt(row.net) : Number(row[m]).toLocaleString()) : '' }}</template>
            </el-table-column>
          </el-table>
          <el-tabs v-model="tab" class="mt12" data-test="rpt-tabs">
            <el-tab-pane :label="t('ops.r.tabDept')" name="dept" />
            <el-tab-pane :label="t('ops.r.tabDoctor')" name="doctor" />
            <el-tab-pane :label="t('ops.r.tabWard')" name="ward" />
          </el-tabs>
          <el-table v-if="tab === 'dept'" :data="data.opDepts" border size="small" class="wrap-head" show-summary data-test="rpt-dept" :empty-text="t('common.noData')"
            :summary-method="() => [t('ops.total'), data!.kpis.opVisits, data!.kpis.emergencyVisits, data!.kpis.bookedVisits, data!.kpis.seen, data!.kpis.cancelled, amt(data!.kpis.opNet), amt(data!.kpis.opPerVisit), '']">
            <el-table-column :label="t('ops.dim.ORDER_DEPT')" min-width="130"><template #default="{ row }">{{ row ? nm(row) : '' }}</template></el-table-column>
            <el-table-column :label="t('ops.k.opVisits')" prop="visits" align="right" min-width="90" />
            <el-table-column :label="t('ops.k.emergencyVisits')" prop="emergency" align="right" min-width="80" />
            <el-table-column :label="t('ops.r.booked')" prop="booked" align="right" min-width="80" />
            <el-table-column :label="t('ops.k.seen')" prop="seen" align="right" min-width="80" />
            <el-table-column :label="t('ops.k.cancelled')" prop="cancelled" align="right" min-width="90" />
            <el-table-column :label="t('ops.k.opNet')" align="right" min-width="110"><template #default="{ row }">{{ amt(row?.net) }}</template></el-table-column>
            <el-table-column :label="t('ops.k.opPerVisit')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.perVisit) }}</template></el-table-column>
            <el-table-column :label="t('ops.r.incomeShare')" align="right" min-width="90"><template #default="{ row }">{{ pct(row?.share) }}</template></el-table-column>
          </el-table>
          <el-table v-else-if="tab === 'doctor'" :data="data.doctors" border size="small" class="wrap-head" data-test="rpt-doctor" :empty-text="t('common.noData')" max-height="480">
            <el-table-column type="index" width="50" />
            <el-table-column :label="t('ops.dim.DOCTOR')" min-width="100"><template #default="{ row }">{{ row ? nm(row) : '' }}</template></el-table-column>
            <el-table-column :label="t('ops.r.dept')" min-width="120"><template #default="{ row }">{{ row ? nm({ name: row.deptName, nameEn: row.deptNameEn }) : '' }}</template></el-table-column>
            <el-table-column :label="t('ops.k.opVisits')" prop="visits" align="right" min-width="90" />
            <el-table-column :label="t('ops.k.seen')" prop="seen" align="right" min-width="80" />
            <el-table-column :label="t('ops.k.opNet')" align="right" min-width="110"><template #default="{ row }">{{ amt(row?.net) }}</template></el-table-column>
            <el-table-column :label="t('ops.k.opPerVisit')" align="right" min-width="100"><template #default="{ row }">{{ amt(row?.perVisit) }}</template></el-table-column>
          </el-table>
          <el-table v-else :data="data.wards" border size="small" class="wrap-head" show-summary data-test="rpt-ward" :empty-text="t('common.noData')"
            :summary-method="() => [t('ops.total'), data!.kpis.openBeds, data!.kpis.admissions, data!.kpis.discharges, data!.kpis.inHospital, Number(data!.kpis.occupiedBedDays).toLocaleString(), Number(data!.kpis.openBedDays).toLocaleString(), pct(data!.kpis.bedUsage), data!.kpis.alos ?? '', data!.kpis.turnover ?? '']">
            <el-table-column :label="t('ops.r.ward')" min-width="120"><template #default="{ row }">{{ row ? nm(row) : '' }}</template></el-table-column>
            <el-table-column :label="t('ops.k.openBeds')" prop="beds" align="right" min-width="80" />
            <el-table-column :label="t('ops.k.admissions')" prop="admissions" align="right" min-width="80" />
            <el-table-column :label="t('ops.k.discharges')" prop="discharges" align="right" min-width="80" />
            <el-table-column :label="t('ops.k.inHospital')" prop="inHospital" align="right" min-width="90" />
            <el-table-column :label="t('ops.k.occupiedBedDays')" align="right" min-width="100"><template #default="{ row }">{{ row ? Number(row.occupiedBedDays).toLocaleString() : '' }}</template></el-table-column>
            <el-table-column :label="t('ops.k.openBedDays')" align="right" min-width="100"><template #default="{ row }">{{ row ? Number(row.openBedDays).toLocaleString() : '' }}</template></el-table-column>
            <el-table-column :label="t('ops.k.bedUsage')" align="right" min-width="90"><template #default="{ row }">{{ pct(row?.usage) }}</template></el-table-column>
            <el-table-column :label="t('ops.k.alos')" align="right" min-width="90"><template #default="{ row }">{{ row?.alos ?? '' }}</template></el-table-column>
            <el-table-column :label="t('ops.k.turnover')" align="right" min-width="90"><template #default="{ row }">{{ row?.turnover ?? '' }}</template></el-table-column>
          </el-table>
        </template>
      </div>
    </div>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 12px; flex-wrap: wrap; }
.toolbar.sm { margin-bottom: 4px; }
.flex1 { flex: 1; }
.mb8 { margin-bottom: 8px; }
.mt8 { margin-top: 8px; }
.mt12 { margin-top: 12px; }
.ml8 { margin-left: 8px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; font-weight: normal; }
.sub { font-weight: 600; margin: 4px 0 6px; }
.group { margin-bottom: 8px; }
.kpis { display: grid; grid-template-columns: repeat(auto-fill, minmax(160px, 1fr)); gap: 8px; }
.kpi { border: 1px solid var(--el-border-color-lighter); border-radius: 6px; padding: 8px 10px; min-width: 0; }
.kpi .k { color: var(--el-text-color-secondary); font-size: 12px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.kpi .v { font-size: 20px; font-weight: 600; font-variant-numeric: tabular-nums; margin-top: 2px; }
.kpi .c { font-size: 12px; display: flex; gap: 8px; flex-wrap: wrap; color: var(--el-text-color-secondary); font-variant-numeric: tabular-nums; }
.kpi .s { font-size: 12px; color: var(--el-text-color-secondary); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.kpi.strong { background: var(--el-color-primary-light-9); }
.dir { color: var(--el-text-color-regular); }
.grid2 { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 16px; }
@media (max-width: 1280px) { .grid2 { grid-template-columns: 1fr; } }
.meter { display: flex; align-items: center; gap: 6px; }
.meter .track { flex: 1; height: 6px; background: var(--el-fill-color); border-radius: 3px; overflow: hidden; min-width: 30px; }
.meter .fill { height: 100%; background: var(--el-color-primary); border-radius: 3px; }
.meter span { width: 52px; text-align: right; font-variant-numeric: tabular-nums; }
.wrap-head :deep(th.el-table__cell .cell) { white-space: normal; word-break: normal; overflow-wrap: anywhere; line-height: 16px; text-overflow: clip; }
</style>
