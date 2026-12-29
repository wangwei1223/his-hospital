<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import dayjs from 'dayjs'
import { pharmacyApi } from '@/api'
import type { PharmTask, PharmTaskDetail } from '@/api/types'
import { useScanner } from '@/agent/useScanner'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useAuthStore } from '@/stores/auth'
import { useDictStore } from '@/stores/dict'
import { money } from '@/views/billing/useBilling'
import { num } from '@/views/opd/clinic/useClinic'
import TaskPanel from './TaskPanel.vue'
import { PAY_TAG, REVIEW_TAG, usePharmacies, usePharmacyPrint } from './usePharmacy'

/**
 * 门诊发药（OPD-16）：扫处方号 / 病历号找处方；配药打印用药标签；核对患者后发药（只发已缴费的药品）；
 * 退药整行退回库存并自动生成退费申请。收费后审方（POST）时在这里先审核。
 */
const { t } = useI18n()
const { enumLabel, dictLabel, age, dateTime } = useFormat()
const { ln } = useLocaleName()
const auth = useAuthStore()
const dict = useDictStore()
const { printLabels } = usePharmacyPrint()
const { list: pharmacies, current, load: loadPharmacies } = usePharmacies()

const q = reactive({ state: 'READY', date: dayjs().format('YYYY-MM-DD'), keyword: '', page: 1, size: 50 })
const rows = ref<PharmTask[]>([])
const total = ref(0)
const loading = ref(false)
const detail = ref<PharmTaskDetail>()
const busy = ref(false)

const d = computed(() => detail.value)
const canReview = computed(() => auth.has('pharmacy:review') && d.value?.task.reviewStatus === 'PENDING' && d.value.task.status !== 'CLOSED')
const approved = computed(() => d.value?.task.reviewStatus === 'APPROVED' && d.value.task.status !== 'CLOSED')
const canDispense = computed(() => approved.value && (d.value?.task.ready ?? 0) > 0)
const itemName = (rxItemId: string, fallback: string) => {
  const i = d.value?.rx.items.find((x) => x.id === rxItemId)
  return i ? ln({ name: i.drugName, nameEn: i.drugNameEn ?? undefined }) : fallback
}
const returnable = computed(() => d.value?.items.filter((i) => i.status === 'DISPENSED') ?? [])

async function load() {
  if (!current.value) return
  loading.value = true
  try {
    const r = await pharmacyApi.dispenseQueue({ pharmacyId: current.value, state: q.state, date: q.state === 'DONE' ? q.date : undefined,
      keyword: q.keyword.trim() || undefined, page: q.page, size: q.size })
    rows.value = r.records
    total.value = r.total
  } finally { loading.value = false }
}
async function search() {
  q.page = 1
  await load()
  if (rows.value.length === 1) await open(rows.value[0]!)
}
async function open(row: PharmTask) { detail.value = await pharmacyApi.task(row.id) }
async function act(fn: () => Promise<PharmTaskDetail>, msg: string) {
  busy.value = true
  try { detail.value = await fn(); ElMessage.success(msg); load() } finally { busy.value = false }
}

async function approve() { await act(() => pharmacyApi.review(d.value!.task.id, true), t('pharmacy.approved')) }
async function reject() {
  const { value } = await ElMessageBox.prompt(t('pharmacy.rejectPrompt', { no: d.value!.task.rxNo }), t('pharmacy.reject'), {
    type: 'warning', inputValidator: (x: string) => !!x?.trim() || t('common.required', { field: t('pharmacy.rejectReason') }),
  })
  await act(() => pharmacyApi.review(d.value!.task.id, false, value.trim()), t('pharmacy.rejected'))
}
async function prepare() {
  await act(() => pharmacyApi.prepare(d.value!.task.id), t('pharmacy.prepared'))
  printLabels(detail.value!)
}
async function dispense() {
  const p = d.value!.patient.patient
  await ElMessageBox.confirm(t('pharmacy.dispenseConfirm', { name: p.name, no: p.patientNo }), t('pharmacy.dispenseBtn'), { type: 'info' })
  await act(() => pharmacyApi.dispense(d.value!.task.id), t('pharmacy.dispensed'))
}

// ---------------------------------------------------------------- 退药
const ret = reactive({ show: false, ids: [] as string[], reason: '' })
function openReturn() { Object.assign(ret, { show: true, ids: [], reason: '' }) }
async function submitReturn() {
  if (!ret.ids.length) return ElMessage.warning(t('pharmacy.linesEmpty'))
  if (!ret.reason.trim()) return ElMessage.warning(t('common.required', { field: t('pharmacy.returnReason') }))
  busy.value = true
  try {
    const r = await pharmacyApi.returnDrugs(d.value!.task.id, ret.ids, ret.reason.trim())
    detail.value = r
    ret.show = false
    ElMessage.success(t('pharmacy.returned', { n: r.returns[r.returns.length - 1]?.refundRequestIds.length ?? 0 }))
    load()
  } finally { busy.value = false }
}

useScanner((code) => { q.keyword = code; search() })
let timer: number | undefined
onMounted(async () => {
  dict.load(['GENDER', 'ROUTE', 'DECOCT_METHOD'])
  await loadPharmacies()
  await load()
  timer = window.setInterval(() => { if (q.state !== 'DONE') load() }, 30_000)
})
onUnmounted(() => clearInterval(timer))
watch(current, () => { detail.value = undefined; q.page = 1; load() })
watch(() => q.state, () => { q.page = 1; load() })
</script>

<template>
  <div class="page split">
    <div class="card left">
      <div class="toolbar">
        <el-select v-model="current" :placeholder="t('pharmacy.selectPharmacy')" style="width: 170px" data-test="pharmacy-select">
          <el-option v-for="p in pharmacies" :key="p.id" :value="p.id" :label="ln(p)" />
        </el-select>
        <el-input v-model="q.keyword" :placeholder="t('pharmacy.searchHint')" clearable style="flex: 1; min-width: 160px" data-test="dispense-search"
                  @keyup.enter="search" @clear="search">
          <template #append><el-button icon="Search" @click="search" /></template>
        </el-input>
      </div>
      <div class="toolbar">
        <el-radio-group v-model="q.state" size="small" data-test="dispense-tabs">
          <el-radio-button value="READY">{{ t('pharmacy.tabReady') }}</el-radio-button>
          <el-radio-button value="WAITING">{{ t('pharmacy.tabWaiting') }}</el-radio-button>
          <el-radio-button value="DONE">{{ t('pharmacy.tabDone') }}</el-radio-button>
        </el-radio-group>
        <el-date-picker v-if="q.state === 'DONE'" v-model="q.date" type="date" value-format="YYYY-MM-DD" style="width: 140px" :clearable="false" @change="load" />
        <el-button icon="Refresh" circle size="small" @click="load" />
      </div>
      <el-table v-loading="loading" :data="rows" size="small" row-key="id" data-test="dispense-list"
                :row-class-name="({ row }: { row: PharmTask }) => (row.id === detail?.task.id ? 'current-row' : '')" @row-click="open">
        <el-table-column :label="t('pharmacy.rxNo')" width="120">
          <template #default="{ row }">{{ row.rxNo }}<div class="hint">{{ enumLabel('rxKind', row.rxKind) }}</div></template>
        </el-table-column>
        <el-table-column :label="t('pharmacy.patient')" min-width="120">
          <template #default="{ row }">{{ row.patientName }} <span class="hint">{{ dictLabel('GENDER', row.genderCode) }} {{ age(row.age) }}</span>
            <div class="hint">{{ row.patientNo }}</div></template>
        </el-table-column>
        <el-table-column :label="t('common.status')" width="120">
          <template #default="{ row }">
            <el-tag v-if="row.reviewStatus !== 'APPROVED'" size="small" :type="REVIEW_TAG[row.reviewStatus]">{{ enumLabel('reviewStatus', row.reviewStatus) }}</el-tag>
            <el-tag size="small" :type="PAY_TAG[row.payState]">{{ enumLabel('payState', row.payState) }}</el-tag>
            <div v-if="q.state === 'DONE'" class="hint">{{ row.dispensedName }} {{ dateTime(row.dispensedAt).slice(11, 16) }}</div>
            <div v-else-if="row.ready" class="hint">{{ t('pharmacy.readyCount', { n: row.ready, total: row.itemCount }) }}</div>
          </template>
        </el-table-column>
        <el-table-column :label="t('pharmacy.amount')" width="80" align="right"><template #default="{ row }">{{ money(row.amount) }}</template></el-table-column>
      </el-table>
      <el-pagination v-if="total > q.size" v-model:current-page="q.page" :page-size="q.size" :total="total" layout="total, prev, next" small
                     style="margin-top: 8px" @current-change="load" />
    </div>
    <div class="card right">
      <el-empty v-if="!d" :description="t('pharmacy.selectTask')" />
      <template v-else>
        <TaskPanel :d="d" />
        <div class="actions">
          <span v-if="approved && !canDispense && d.task.status === 'ACTIVE'" class="hint">{{ t('pharmacy.notReady') }}</span>
          <span class="grow" />
          <template v-if="canReview">
            <el-button type="danger" plain :loading="busy" data-test="dispense-reject" @click="reject">{{ t('pharmacy.reject') }}</el-button>
            <el-button type="primary" plain :loading="busy" data-test="dispense-approve" @click="approve">{{ t('pharmacy.approve') }}</el-button>
          </template>
          <el-button v-if="d.task.status !== 'CLOSED'" :disabled="busy" data-test="print-labels" @click="printLabels(d)">{{ t('pharmacy.printLabels') }}</el-button>
          <el-button v-if="approved && d.task.status === 'ACTIVE'" :loading="busy" data-test="dispense-prepare" @click="prepare">{{ t('pharmacy.prepare') }}</el-button>
          <el-button v-if="returnable.length && auth.has('pharmacy:return')" type="warning" plain :loading="busy" data-test="dispense-return"
                     @click="openReturn">{{ t('pharmacy.returnDrug') }}</el-button>
          <el-button type="primary" :disabled="!canDispense" :loading="busy" data-test="dispense-go" @click="dispense">{{ t('pharmacy.dispenseBtn') }}</el-button>
        </div>
      </template>
    </div>

    <el-dialog v-model="ret.show" :title="t('pharmacy.returnDrug')" width="620px" data-test="return-dialog">
      <p class="hint">{{ t('pharmacy.returnHint') }}</p>
      <el-checkbox-group v-model="ret.ids" class="ret-items">
        <el-checkbox v-for="i in returnable" :key="i.id" :value="i.id" data-test="return-item">
          {{ itemName(i.rxItemId, i.drugName) }} <span class="hint">{{ i.spec }}</span> · {{ num(i.qty) }}{{ i.unit }} · {{ money(i.amount ?? 0) }}
        </el-checkbox>
      </el-checkbox-group>
      <el-input v-model="ret.reason" :placeholder="t('pharmacy.returnReason')" maxlength="150" show-word-limit data-test="return-reason" />
      <template #footer>
        <el-button @click="ret.show = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="busy" data-test="return-submit" @click="submitReturn">{{ t('common.confirm') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.split { display: flex; gap: 12px; align-items: flex-start; }
.left { width: 480px; flex: none; }
.right { flex: 1; min-width: 0; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; }
.grow { flex: 1; }
.actions { display: flex; align-items: center; gap: 8px; margin-top: 12px; flex-wrap: wrap; }
.ret-items { display: flex; flex-direction: column; align-items: flex-start; margin-bottom: 12px; }
:deep(.el-table__row) { cursor: pointer; }
:deep(.el-table .current-row > td) { background: var(--el-color-primary-light-9) !important; }
</style>
