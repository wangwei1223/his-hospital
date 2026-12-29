<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { billingApi, patientApi } from '@/api'
import type { Patient, PendingCharge, PendingSource, PendingVisit, SettlementRow, SettlementVO } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useAuthStore } from '@/stores/auth'
import { useDictStore } from '@/stores/dict'
import { useScanner } from '@/agent/useScanner'
import PaymentDialog from './PaymentDialog.vue'
import DiscountDialog from '@/views/billing/DiscountDialog.vue'
import SettlementDrawer from '@/views/billing/SettlementDrawer.vue'
import { SETTLE_TAG, money, useBilling } from '@/views/billing/useBilling'
import { today } from './useOpd'

/**
 * 门诊收费（窗口）：查找患者 → 按就诊列出医生开立未缴费的处方、申请单 → 勾选项目生成收费单 → 可打折（超限需主管授权）→ 收款；
 * 收费成功自动开数电发票并打印费用清单。未付完的收费单可继续收或取消（明细回到未缴费）。
 */
interface Row extends PendingCharge { source: PendingSource }

const { t } = useI18n()
const { dictLabel, enumLabel, dateTime, age } = useFormat()
const { ln } = useLocaleName()
const { printCharge, statusLabel } = useBilling()
const auth = useAuthStore()
const dict = useDictStore()
const canDiscount = computed(() => auth.has('billing:discount'))

const keyword = ref('')
const results = ref<Patient[]>([])
const patient = ref<Patient>()
const groups = ref<PendingVisit[]>([])
const visitId = ref('')
const settleType = ref<'SELF' | 'INSURANCE'>('SELF')
const picked = ref<Row[]>([])
const today_ = ref<SettlementRow[]>([])
const busy = ref(false)
const table = ref<{ toggleRowSelection: (r: Row, v: boolean) => void; clearSelection: () => void }>()
const pay = ref<InstanceType<typeof PaymentDialog>>()
const discountDlg = ref<InstanceType<typeof DiscountDialog>>()
const drawer = ref<InstanceType<typeof SettlementDrawer>>()

const group = computed(() => groups.value.find((g) => g.visitId === visitId.value))
const rows = computed<Row[]>(() => group.value?.sources.flatMap((s) => s.charges.map((c) => ({ ...c, source: s }))) ?? [])
const pickedTotal = computed(() => picked.value.reduce((a, c) => a + Number(c.amount), 0))
const pendingBills = computed(() => groups.value.flatMap((g) => g.pendingSettlementIds.map((id) => ({ id, g }))))

async function search() {
  const k = keyword.value.trim()
  if (!k) return
  const r = await patientApi.search({ keyword: k, size: 20 })
  results.value = r.records
  if (r.records.length === 1) choose(r.records[0]!)
  else if (!r.records.length) ElMessage.warning(t('charge.notFound'))
}

async function choose(p: Patient) {
  patient.value = p
  results.value = []
  await load()
}

async function load() {
  if (!patient.value) return
  const pid = patient.value.id
  const [g, bills] = await Promise.all([billingApi.pending(pid), billingApi.page({ patientId: pid, from: today(), to: today(), size: 50 })])
  groups.value = g
  today_.value = bills.records
  if (!g.some((x) => x.visitId === visitId.value)) visitId.value = g[0]?.visitId ?? ''
  else selectAll()
}

/** 切换就诊时默认全选、结算方式跟随挂号。 */
watch(visitId, () => { settleType.value = group.value?.settleType ?? 'SELF'; selectAll() })
function selectAll() { nextTick(() => { table.value?.clearSelection(); rows.value.filter((r) => !r.source.blocked).forEach((r) => table.value?.toggleRowSelection(r, true)) }) }
/** 处方待药师审核、已退回或已过期的不能收费。 */
const selectable = (r: Row) => !r.source.blocked
function sourceLabel(s: PendingSource) {
  const kind = s.sourceType === 'RX' ? enumLabel('rxKind', s.kind) : enumLabel('requestType', s.kind)
  return `${kind} ${s.no ?? ''}`
}
/** 同一张处方 / 申请单的行合并"开单"列。 */
function spanSource({ row, rowIndex, columnIndex }: { row: Row; rowIndex: number; columnIndex: number }) {
  if (columnIndex !== 1) return [1, 1]
  const prev = rows.value[rowIndex - 1]
  if (prev && prev.source.sourceId === row.source.sourceId) return [0, 0]
  return [row.source.charges.length, 1]
}

async function create(): Promise<SettlementVO | undefined> {
  if (!patient.value || !group.value) return
  if (!picked.value.length) { ElMessage.warning(t('charge.selectItems')); return }
  busy.value = true
  try {
    return await billingApi.create({ patientId: patient.value.id, visitId: group.value.visitId, chargeIds: picked.value.map((r) => r.id), settleType: settleType.value })
  } finally { busy.value = false }
}
async function collect() {
  const s = await create()
  if (s) { await load(); openPay(s.id) }
}
async function collectWithDiscount() {
  const s = await create()
  if (s) { await load(); discountDlg.value?.open(s) }
}
const openPay = (id: string) => pay.value?.open(id, `${patient.value?.name ?? ''} · ${t('charge.title')}`)

async function resume(id: string) {
  const s = await billingApi.get(id)
  if (canDiscount.value && s.settleType === 'SELF' && !s.payments.some((p) => p.status === 'SUCCESS' || p.status === 'PENDING')) {
    await ElMessageBox.confirm(t('charge.resumeDiscount'), t('common.confirmTitle'), {
      confirmButtonText: t('billing.discount'), cancelButtonText: t('charge.payNow'), distinguishCancelAndClose: true,
    }).then(() => discountDlg.value?.open(s)).catch((a) => { if (a === 'cancel') openPay(id) })
    return
  }
  openPay(id)
}
async function cancelBill(id: string) {
  await ElMessageBox.confirm(t('charge.cancelConfirm'), t('common.confirmTitle'), { type: 'warning' })
  await billingApi.cancel(id)
  ElMessage.success(t('common.operationDone'))
  load()
}

async function onPaid(s: SettlementVO) {
  // 发票在收费提交后开具，重新读取以带上发票号
  const full = await billingApi.get(s.id)
  if (patient.value) printCharge(full, patient.value).catch(() => undefined)
  load()
}
async function onPayCancel(s: SettlementVO) { await billingApi.cancel(s.id); ElMessage.success(t('common.operationDone')); load() }

useScanner((code) => { keyword.value = code; search() })

onMounted(() => dict.load(['GENDER', 'FEE_CATEGORY']))
</script>

<template>
  <div class="page charge">
    <div class="card col-left">
      <el-input v-model="keyword" :placeholder="t('charge.searchHint')" clearable data-test="charge-search" @keyup.enter="search">
        <template #append><el-button icon="Search" @click="search" /></template>
      </el-input>
      <div v-if="results.length" class="results">
        <div v-for="p in results" :key="p.id" class="result" @click="choose(p)">
          <b>{{ p.name }}</b> <span class="hint">{{ dictLabel('GENDER', p.genderCode) }} {{ age(p.age) }} {{ p.patientNo }}</span>
        </div>
      </div>
      <div v-if="patient" class="pcard" data-test="charge-patient">
        <div><b>{{ patient.name }}</b> <span class="hint">{{ dictLabel('GENDER', patient.genderCode) }} {{ age(patient.age) }}</span></div>
        <div class="hint">{{ t('patient.patientNo') }} {{ patient.patientNo }}<template v-if="patient.phoneMasked"> · {{ patient.phoneMasked }}</template></div>
      </div>
      <template v-if="patient">
        <div class="sub">{{ t('charge.todayBills') }}</div>
        <el-empty v-if="!today_.length" :image-size="50" :description="t('common.noData')" />
        <div v-for="b in today_" :key="b.id" class="bill" @click="drawer?.open(b.id, patient.name)">
          <div>
            <span>{{ b.settleNo }}</span>
            <el-tag size="small" :type="SETTLE_TAG[b.status] ?? 'info'" style="margin-left: 4px">{{ statusLabel(b) }}</el-tag>
          </div>
          <div class="hint">{{ enumLabel('bizType', b.bizType) }} · {{ money(b.totalAmount) }} · {{ dateTime(b.settledAt ?? b.createdAt) }}</div>
        </div>
      </template>
    </div>

    <div class="card col-right">
      <el-empty v-if="!patient" :description="t('charge.pickPatient')" />
      <template v-else>
        <el-alert v-for="b in pendingBills" :key="b.id" type="warning" :closable="false" show-icon class="pending-bill">
          <template #title>
            {{ t('charge.pendingBill', { visit: b.g.visitNo }) }}
            <el-button size="small" type="primary" link data-test="charge-resume" @click="resume(b.id)">{{ t('charge.resume') }}</el-button>
            <el-button size="small" type="danger" link @click="cancelBill(b.id)">{{ t('charge.cancelBill') }}</el-button>
          </template>
        </el-alert>
        <el-empty v-if="!groups.length" :description="t('charge.nothingPending')" />
        <template v-else>
          <el-radio-group v-if="groups.length > 1 || group" v-model="visitId" class="visits">
            <el-radio-button v-for="g in groups" :key="g.visitId" :value="g.visitId">
              {{ g.visitDate }} {{ ln({ name: g.deptName ?? '', nameEn: g.deptNameEn ?? undefined }) }}
              {{ ln({ name: g.doctorName ?? '', nameEn: g.doctorNameEn ?? undefined }) }} · {{ money(g.amount) }}
            </el-radio-button>
          </el-radio-group>
          <el-table ref="table" :data="rows" size="small" border row-key="id" :span-method="spanSource" data-test="charge-items"
                    @selection-change="(v: Row[]) => (picked = v)">
            <el-table-column type="selection" width="40" :selectable="selectable" />
            <el-table-column :label="t('charge.source')" width="190">
              <template #default="{ row }">
                <div>{{ sourceLabel(row.source) }}</div>
                <el-tag v-if="row.source.blocked" size="small" type="warning" data-test="charge-blocked">{{ enumLabel('payBlock', row.source.blocked) }}</el-tag>
                <div class="hint">{{ row.source.doctorName }} · {{ money(row.source.amount) }}</div>
              </template>
            </el-table-column>
            <el-table-column :label="t('billing.item')" min-width="190">
              <template #default="{ row }">{{ row.itemName }} <span class="hint">{{ row.spec }}</span></template>
            </el-table-column>
            <el-table-column :label="t('billing.qty')" width="90" align="right"><template #default="{ row }">{{ row.qty }} {{ row.unit }}</template></el-table-column>
            <el-table-column :label="t('billing.price')" width="90" align="right"><template #default="{ row }">{{ Number(row.unitPrice).toFixed(2) }}</template></el-table-column>
            <el-table-column :label="t('billing.amount')" width="90" align="right"><template #default="{ row }">{{ money(row.amount) }}</template></el-table-column>
          </el-table>
          <div class="footer">
            <span>{{ t('charge.selected', { n: picked.length }) }}</span>
            <span class="total" data-test="charge-total">{{ money(pickedTotal) }}</span>
            <span class="grow" />
            <span class="hint">{{ t('opd.settleType') }}</span>
            <el-select v-model="settleType" style="width: 110px" data-test="charge-settle-type">
              <el-option value="SELF" :label="enumLabel('settleType', 'SELF')" />
              <el-option value="INSURANCE" :label="enumLabel('settleType', 'INSURANCE')" :disabled="group?.settleType !== 'INSURANCE'" />
            </el-select>
            <el-button v-if="canDiscount && settleType === 'SELF'" :loading="busy" :disabled="!picked.length" data-test="charge-discount"
                       @click="collectWithDiscount">{{ t('charge.discountCollect') }}</el-button>
            <el-button type="primary" :loading="busy" :disabled="!picked.length" data-test="charge-collect" @click="collect">{{ t('charge.collect') }}</el-button>
          </div>
        </template>
      </template>
    </div>

    <PaymentDialog ref="pay" @paid="onPaid" @cancel="onPayCancel" @closed="load" />
    <DiscountDialog ref="discountDlg" @done="(s) => openPay(s.id)" />
    <SettlementDrawer ref="drawer" @changed="load" />
  </div>
</template>

<style scoped>
.charge { display: flex; gap: 12px; align-items: flex-start; }
.col-left { width: 300px; flex-shrink: 0; }
.col-right { flex: 1; min-width: 0; }
.results { margin-top: 8px; border: 1px solid var(--el-border-color-lighter); border-radius: 4px; max-height: 240px; overflow: auto; }
.result { padding: 6px 10px; cursor: pointer; }
.result:hover, .bill:hover { background: var(--el-fill-color-light); }
.pcard { margin-top: 10px; padding: 10px; border: 1px solid var(--el-border-color-lighter); border-radius: 6px; background: var(--el-fill-color-light); }
.sub { margin: 14px 0 6px; font-weight: 600; }
.bill { padding: 6px 4px; border-bottom: 1px dashed var(--el-border-color-lighter); cursor: pointer; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; }
.visits { margin-bottom: 10px; flex-wrap: wrap; }
.pending-bill { margin-bottom: 8px; }
.footer { display: flex; align-items: center; gap: 8px; margin-top: 12px; }
.total { font-size: 20px; font-weight: 600; color: var(--el-color-danger); }
.grow { flex: 1; }
</style>
