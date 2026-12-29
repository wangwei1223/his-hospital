<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import { ElMessage, ElMessageBox } from 'element-plus'
import { drugReqApi } from '@/api'
import type { DrugReq, DrugReqDetail, DrugReqItem, DrugReturn, LotUse } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { money } from '@/views/ipd/useIpd'
import { ITEM_TAG, REQ_TAG, RET_TAG, nq, useDrugReq } from '@/views/ipd/useDrugReq'
import DrugReqDetailDialog from './DrugReqDetailDialog.vue'
import LotUseText from './LotUseText.vue'
import { usePharmacies } from './usePharmacy'

/**
 * 住院发药（IPD-07 药房）：病区提交的领药单按药品汇总备药（带库存、货位），摆药明细按床号；缺药的勾选"缺药"不发，执行记录释放后病区可重新领。
 * 发药时扣库存、按领药明细记药费（住院未结算）。退药：病区提交、药房收到实物后确认（回库存、冲减药费）或拒收（填原因）。
 */
const { t } = useI18n()
const { enumLabel } = useFormat()
const { ln } = useLocaleName()
const { list: pharmacies, current, load: loadPharmacies } = usePharmacies()
const { printReq, drugText } = useDrugReq()

const tab = ref<'pending' | 'done' | 'returns'>('pending')
const today = dayjs().format('YYYY-MM-DD')
const range = ref<[string, string]>([dayjs().subtract(7, 'day').format('YYYY-MM-DD'), today])
const reqs = ref<DrugReq[]>([])
const cur = ref<DrugReqDetail | null>(null)
/** 汇总视图的批次：同一药品各明细的发药批次按批次合并。 */
const sumLots = computed(() => {
  const m = new Map<string, Map<string, LotUse>>()
  for (const it of cur.value?.items ?? []) {
    const byLot = m.get(it.drugCode) ?? new Map<string, LotUse>()
    for (const l of it.lots ?? []) {
      const o = byLot.get(l.lotId)
      byLot.set(l.lotId, o ? { ...o, dispensed: Number(o.dispensed) + Number(l.dispensed), returned: Number(o.returned) + Number(l.returned) } : { ...l })
    }
    m.set(it.drugCode, byLot)
  }
  return (code: string) => [...(m.get(code)?.values() ?? [])]
})
const view = ref<'summary' | 'items'>('summary')
const shortIds = ref<string[]>([])
const busy = ref(false)
const loading = ref(false)
const lnn = (n?: string | null, e?: string | null) => ln({ name: n ?? '', nameEn: e ?? undefined })

async function load() {
  if (!current.value) return
  loading.value = true
  try {
    if (tab.value === 'returns') return loadReturns()
    reqs.value = tab.value === 'pending'
      ? await drugReqApi.pharmacyReqs(current.value, { from: dayjs().subtract(30, 'day').format('YYYY-MM-DD'), status: 'SUBMITTED' })
      : await drugReqApi.pharmacyReqs(current.value, { from: range.value[0], to: range.value[1], status: 'DISPENSED' })
    const keep = cur.value && reqs.value.find((r) => r.id === cur.value!.req.id)
    if (keep) await open(keep)
    else if (reqs.value[0]) await open(reqs.value[0])
    else cur.value = null
  } finally { loading.value = false }
}
watch([current, tab, range], load)

async function open(r: DrugReq) {
  cur.value = await drugReqApi.detail(r.id)
  shortIds.value = []
}
const toggleShort = (it: DrugReqItem, v: boolean) => {
  shortIds.value = v ? [...shortIds.value, it.id!] : shortIds.value.filter((x) => x !== it.id)
}
/** 汇总行勾选缺药 = 该药品所有明细缺药。 */
const sumShort = (code: string) => !!cur.value && cur.value.items.filter((i) => i.drugCode === code).every((i) => shortIds.value.includes(i.id!))
const toggleSumShort = (code: string, v: boolean) => {
  const ids = cur.value!.items.filter((i) => i.drugCode === code).map((i) => i.id!)
  shortIds.value = v ? [...new Set([...shortIds.value, ...ids])] : shortIds.value.filter((x) => !ids.includes(x))
}
const lacking = computed(() => (cur.value?.summary ?? []).filter((s) => !s.enough && !sumShort(s.drugCode)))
const pending = computed(() => cur.value?.req.status === 'SUBMITTED')

async function dispense() {
  const d = cur.value!
  const msg = shortIds.value.length ? t('ipr.dispenseShortConfirm', { no: d.req.reqNo, n: shortIds.value.length }) : t('ipr.dispenseConfirm', { no: d.req.reqNo })
  await ElMessageBox.confirm(msg, t('ipr.dispense'), { type: 'info' })
  busy.value = true
  try {
    const r = await drugReqApi.dispense(d.req.id, shortIds.value)
    ElMessage.success(t('ipr.dispensedOk', { no: r.req.reqNo, amount: money(r.req.amount) }))
    try { await printReq(r, false) } catch { /* 打印失败不影响发药 */ }
    load()
  } finally { busy.value = false }
}

// ---------------------------------------------------------------- 退药确认
const returns = ref<DrugReturn[]>([])
const retStatus = ref('SUBMITTED')
const retDetailId = ref('')
async function loadReturns() {
  returns.value = await drugReqApi.pharmacyReturns(current.value, { from: range.value[0], to: range.value[1], status: retStatus.value })
}
watch(retStatus, () => tab.value === 'returns' && loadReturns())
async function confirmReturn(r: DrugReturn) {
  await ElMessageBox.confirm(t('ipr.confirmReturnPrompt', { no: r.returnNo, amount: money(r.amount) }), t('ipr.confirmReturn'), { type: 'warning' })
  await drugReqApi.confirmReturn(r.id)
  ElMessage.success(t('ipr.returnConfirmed'))
  loadReturns()
}
async function rejectReturn(r: DrugReturn) {
  const { value } = await ElMessageBox.prompt(t('ipr.rejectPrompt', { no: r.returnNo }), t('ipr.reject'), {
    type: 'warning', inputValidator: (v) => !!v?.trim() || t('ipr.reasonRequired') })
  await drugReqApi.rejectReturn(r.id, value.trim())
  ElMessage.success(t('ipr.rejected'))
  loadReturns()
}

onMounted(async () => {
  await loadPharmacies()
  load()
})
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-select v-model="current" style="width: 160px" data-test="pharmacy-select">
          <el-option v-for="p in pharmacies" :key="p.id" :value="p.id" :label="ln(p)" />
        </el-select>
        <el-tabs v-model="tab" class="tabs" data-test="disp-tabs">
          <el-tab-pane name="pending" :label="t('ipr.tabPending')" />
          <el-tab-pane name="done" :label="t('ipr.tabDone')" />
          <el-tab-pane name="returns" :label="t('ipr.tabReturnConfirm')" />
        </el-tabs>
        <el-date-picker v-if="tab !== 'pending'" v-model="range" type="daterange" value-format="YYYY-MM-DD" :clearable="false" size="small" style="width: 240px" />
        <el-radio-group v-if="tab === 'returns'" v-model="retStatus" size="small">
          <el-radio-button v-for="s in ['SUBMITTED', 'CONFIRMED', 'REJECTED', 'ALL']" :key="s" :value="s">
            {{ s === 'ALL' ? t('ipr.all') : enumLabel('drugReturnStatus', s) }}</el-radio-button>
        </el-radio-group>
        <span class="grow" />
        <el-button icon="Refresh" @click="load" />
      </div>

      <div v-if="tab !== 'returns'" v-loading="loading" class="split">
        <div class="reqs">
          <el-empty v-if="!reqs.length" :image-size="60" :description="tab === 'pending' ? t('ipr.noPending') : t('ipr.noReqs')" />
          <div v-for="r in reqs" :key="r.id" :class="['ritem', { on: cur?.req.id === r.id }]" :data-test="`disp-${r.reqNo}`" @click="open(r)">
            <div class="rline"><b>{{ r.reqNo }}</b><el-tag size="small" :type="r.kind === 'TEMP' ? 'warning' : 'primary'" effect="plain">{{ enumLabel('drugReqKind', r.kind) }}</el-tag></div>
            <div class="hint">{{ lnn(r.wardName, r.wardNameEn) }} · {{ t('ipr.countText', { p: r.patientCount, n: r.itemCount }) }}</div>
            <div class="hint">{{ r.planDate ? t('ipr.forDate', { d: r.planDate.slice(5) }) + ' · ' : '' }}{{ r.submittedName }} {{ dayjs(r.submittedAt).format('MM-DD HH:mm') }}</div>
          </div>
        </div>
        <div class="detail">
          <template v-if="cur">
            <div class="toolbar">
              <b>{{ cur.req.reqNo }}</b>
              <el-tag size="small" :type="REQ_TAG[cur.req.status]">{{ enumLabel('drugReqStatus', cur.req.status) }}</el-tag>
              <span class="hint">{{ lnn(cur.req.wardName, cur.req.wardNameEn) }} · {{ enumLabel('drugReqKind', cur.req.kind) }}
                {{ cur.req.planDate ? '· ' + cur.req.planDate : '' }} · {{ cur.req.submittedName }} {{ dayjs(cur.req.submittedAt).format('MM-DD HH:mm') }}</span>
              <span v-if="cur.req.dispensedAt" class="hint">· {{ t('ipr.dispensed') }} {{ cur.req.dispensedName }} {{ dayjs(cur.req.dispensedAt).format('MM-DD HH:mm') }}
                · {{ money(cur.req.amount) }}</span>
              <span class="grow" />
              <el-radio-group v-model="view" size="small" data-test="disp-view">
                <el-radio-button value="summary">{{ t('ipr.viewSummary') }}</el-radio-button>
                <el-radio-button value="items">{{ t('ipr.viewItems') }}</el-radio-button>
              </el-radio-group>
              <el-button size="small" icon="Printer" data-test="print-summary" @click="printReq(cur, false)">{{ t('ipr.printSummary') }}</el-button>
              <el-button size="small" icon="Printer" data-test="print-detail" @click="printReq(cur, true)">{{ t('ipr.printDetail') }}</el-button>
            </div>
            <el-alert v-if="pending && lacking.length" type="warning" :closable="false" show-icon style="margin-bottom: 8px"
                      :title="t('ipr.lackingHint', { names: lacking.map((s) => drugText(s)).join('、') })" />
            <el-table v-if="view === 'summary'" :data="cur.summary" size="small" border data-test="disp-summary">
              <el-table-column type="index" width="44" />
              <el-table-column :label="t('ipr.drug')" min-width="220"><template #default="{ row }">{{ drugText(row) }}</template></el-table-column>
              <el-table-column :label="t('ipr.reqQty')" width="96" align="right"><template #default="{ row }"><b>{{ nq(row.qty) }}{{ row.unit }}</b></template></el-table-column>
              <el-table-column :label="t('ipr.patientN')" width="70" align="right" prop="patientCount" />
              <el-table-column :label="t('ipr.stockQty')" width="96" align="right">
                <template #default="{ row }"><span :class="{ danger: !row.enough }">{{ nq(row.stockQty) }}{{ row.unit }}</span></template>
              </el-table-column>
              <el-table-column :label="t('ipr.location')" width="90" prop="location" />
              <el-table-column v-if="!pending" :label="t('pharmacy.batchNo')" min-width="130">
                <template #default="{ row }"><LotUseText v-if="row?.drugCode" :lots="sumLots(row.drugCode)" :unit="row.unit" /></template>
              </el-table-column>
              <el-table-column v-if="pending" :label="t('ipr.short')" width="104" align="center">
                <template #default="{ row }"><el-checkbox :model-value="sumShort(row.drugCode)" data-test="sum-short" @change="(v: unknown) => toggleSumShort(row.drugCode, !!v)" /></template>
              </el-table-column>
            </el-table>
            <el-table v-else :data="cur.items" size="small" border data-test="disp-items">
              <el-table-column :label="t('ipr.patient')" width="130"><template #default="{ row }"><b class="bno">{{ row.bedNo }}</b> {{ row.patientName }}</template></el-table-column>
              <el-table-column :label="t('ipr.drug')" min-width="200"><template #default="{ row }">{{ drugText(row) }}</template></el-table-column>
              <el-table-column :label="t('ipr.usage')" min-width="140" prop="usage" />
              <el-table-column :label="t('ipr.planTimes')" min-width="120">
                <template #default="{ row }">{{ row.planTimes.map((x: string) => dayjs(x).format('MM-DD HH:mm')).join(' ') }}</template>
              </el-table-column>
              <el-table-column :label="t('ipr.reqQty')" width="86" align="right"><template #default="{ row }">{{ nq(row.qty) }}{{ row.unit }}</template></el-table-column>
              <el-table-column v-if="!pending" :label="t('pharmacy.batchNo')" min-width="130">
                <template #default="{ row }"><LotUseText :lots="row?.lots" :unit="row?.unit" /></template>
              </el-table-column>
              <el-table-column v-if="pending" :label="t('ipr.short')" width="104" align="center">
                <template #default="{ row }"><el-checkbox :model-value="shortIds.includes(row.id)" data-test="item-short" @change="(v: unknown) => toggleShort(row, !!v)" /></template>
              </el-table-column>
              <el-table-column v-else :label="t('common.status')" width="90">
                <template #default="{ row }"><el-tag v-if="row.status" size="small" :type="ITEM_TAG[row.status]">{{ enumLabel('drugReqItemStatus', row.status) }}</el-tag></template>
              </el-table-column>
            </el-table>
            <div v-if="pending" class="foot">
              <span class="hint">{{ t('ipr.dispenseHint') }}</span>
              <span class="grow" />
              <el-button type="primary" :loading="busy" data-test="dispense" @click="dispense">
                {{ shortIds.length ? t('ipr.dispenseShortN', { n: shortIds.length }) : t('ipr.dispense') }}</el-button>
            </div>
          </template>
          <el-empty v-else :description="t('ipr.pickReq')" />
        </div>
      </div>

      <el-table v-else :data="returns" size="small" border :empty-text="t('ipr.noReturns')" data-test="ret-confirm-list">
        <el-table-column :label="t('ipr.returnNo')" width="128">
          <template #default="{ row }"><el-button link type="primary" @click="retDetailId = row.id">{{ row.returnNo }}</el-button></template>
        </el-table-column>
        <el-table-column :label="t('ipr.ward')" width="120"><template #default="{ row }">{{ lnn(row.wardName, row.wardNameEn) }}</template></el-table-column>
        <el-table-column :label="t('common.status')" width="96">
          <template #default="{ row }"><el-tag size="small" :type="RET_TAG[row.status]">{{ enumLabel('drugReturnStatus', row.status) }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('ipr.itemCount')" width="80" align="right" prop="itemCount" />
        <el-table-column :label="t('ipr.amount')" width="96" align="right"><template #default="{ row }">{{ money(row.amount) }}</template></el-table-column>
        <el-table-column :label="t('ipr.submitted')" min-width="150">
          <template #default="{ row }">{{ row.submittedName }} {{ dayjs(row.submittedAt).format('MM-DD HH:mm') }}</template>
        </el-table-column>
        <el-table-column :label="t('ipr.confirmed')" min-width="170">
          <template #default="{ row }">
            <span v-if="row.confirmedAt">{{ row.confirmedName }} {{ dayjs(row.confirmedAt).format('MM-DD HH:mm') }}</span>
            <span v-if="row.rejectReason" class="danger"> {{ row.rejectReason }}</span>
          </template>
        </el-table-column>
        <el-table-column width="170" align="right">
          <template #default="{ row }">
            <template v-if="row.status === 'SUBMITTED'">
              <el-button link size="small" type="primary" @click="retDetailId = row.id">{{ t('ipr.view') }}</el-button>
              <el-button link size="small" type="success" data-test="ret-confirm" @click="confirmReturn(row)">{{ t('ipr.confirmReturn') }}</el-button>
              <el-button link size="small" type="danger" data-test="ret-reject" @click="rejectReturn(row)">{{ t('ipr.reject') }}</el-button>
            </template>
          </template>
        </el-table-column>
      </el-table>
    </div>
    <DrugReqDetailDialog v-model:return-id="retDetailId" />
  </div>
</template>

<style scoped>
.tabs { margin-left: 12px; }
.grow { flex: 1; }
.tabs :deep(.el-tabs__header) { margin: 0; }
.split { display: flex; gap: 12px; align-items: flex-start; }
.reqs { width: 260px; flex-shrink: 0; max-height: calc(100vh - 220px); overflow: auto; }
.ritem { padding: 8px; border-radius: 6px; cursor: pointer; border-bottom: 1px solid var(--el-border-color-lighter); }
.ritem:hover { background: var(--el-fill-color-light); }
.ritem.on { background: var(--el-color-primary-light-9); }
.rline { display: flex; gap: 6px; align-items: center; }
.detail { flex: 1; min-width: 0; }
.foot { display: flex; align-items: center; gap: 12px; margin-top: 10px; }
.danger { color: var(--el-color-danger); }
.bno { color: var(--el-color-primary); }
</style>
