<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import QRCode from 'qrcode'
import { ipSettleApi } from '@/api'
import type { Admission, IpSettleView, IpUndo, SettlementVO } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useAuthStore } from '@/stores/auth'
import { useDictStore } from '@/stores/dict'
import { money, useIpd } from './useIpd'

/**
 * 出院结算（IPD-14、INT-01）：已出院待结算患者按收费类别结算，医保患者上传明细并预结算 / 正式结算；
 * 押金冲抵、多退少补（现金，或按押金收据原路退回移动支付）；结算后自动开电子发票、打印结算单。
 * 撤销结算：住院处申请（写原因）→ 财务审批 → 住院处执行（医保撤销、发票红冲、钱回到押金账户）。
 */
const { t } = useI18n()
const { dictLabel, enumLabel, dateTime } = useFormat()
const { ln } = useLocaleName()
const { deptName, staffName, printSettle } = useIpd()
const auth = useAuthStore()
const dict = useDictStore()

const canSettle = computed(() => auth.has('ipd:settle'))
const canApprove = computed(() => auth.has('ipd:settle:approve'))
const tab = ref<'DISCHARGED' | 'SETTLED' | 'APPROVE'>(canSettle.value ? 'DISCHARGED' : 'APPROVE')
const keyword = ref('')
const list = ref<Admission[]>([])
const total = ref(0)
const page = reactive({ page: 1, size: 20 })
const listLoading = ref(false)
const cur = ref<IpSettleView>()
const curId = ref('')
const loading = ref(false)

async function loadList() {
  if (tab.value === 'APPROVE') return loadUndos()
  listLoading.value = true
  try {
    const r = await ipSettleApi.list({ status: tab.value, keyword: keyword.value || undefined, page: page.page, size: page.size })
    list.value = r.records
    total.value = r.total
  } finally { listLoading.value = false }
}
watch(tab, () => { page.page = 1; loadList() })

async function select(id: string) {
  curId.value = id
  loading.value = true
  try { cur.value = await ipSettleApi.view(id) } finally { loading.value = false }
  pay.method = 'CASH'
  pay.received = due.value > 0 ? due.value : null
}
async function reload() { if (curId.value) await select(curId.value); loadList() }

// ---------------- 金额
const a = computed(() => cur.value?.admission)
const pending = computed(() => cur.value?.pending ?? undefined)
const deposit = computed(() => Number(cur.value?.bill.deposit ?? 0))
/** 待缴费单的自付 − 可用押金：> 0 补收，< 0 应退。已冲抵过押金的按已付计算。 */
const due = computed(() => {
  const p = pending.value
  if (!p) return 0
  const offset = p.payments.some((x) => x.method === 'DEPOSIT') ? 0 : deposit.value
  return round(Number(p.selfPay) - Number(p.paidSelf) - offset)
})
const round = (v: number) => Math.round(v * 100) / 100
/** 显示的押金冲抵：已冲抵的按实际，未冲抵的按可用押金（全部冲抵，多出的退回）。 */
const offsetShown = computed(() => (pending.value?.payments.some((x) => x.method === 'DEPOSIT') ? depositOf(pending.value) : deposit.value))
const depositOf = (s: SettlementVO) => s.payments.filter((p) => p.method === 'DEPOSIT' && p.status === 'SUCCESS').reduce((x, p) => x + Number(p.amount), 0)
const cashOf = (s: SettlementVO) => s.payments.filter((p) => ['CASH', 'MOBILE'].includes(p.method) && p.status === 'SUCCESS').reduce((x, p) => x + Number(p.amount), 0)
const invoiceOf = (s: SettlementVO) => s.invoices.find((i) => i.invoiceType === 'BLUE' && i.status !== 'VOID')

// ---------------- 生成 / 收费 / 作废
const busy = ref(false)
async function prepare() {
  busy.value = true
  try {
    cur.value = await ipSettleApi.prepare(curId.value)
    pay.received = due.value > 0 ? due.value : null
  } finally { busy.value = false }
}
const pay = reactive({ method: 'CASH' as 'CASH' | 'MOBILE', received: null as number | null })
const qr = ref('')
let timer: number | undefined
const mobilePending = computed(() => pending.value?.payments.find((p) => p.method === 'MOBILE' && p.status === 'PENDING' && p.codeUrl))
watch(() => mobilePending.value?.codeUrl, async (u) => { qr.value = u ? await QRCode.toDataURL(u, { width: 180, margin: 1 }) : '' })

async function doPay() {
  busy.value = true
  try {
    const s = await ipSettleApi.pay(curId.value, { method: pay.method, received: pay.method === 'CASH' ? (pay.received ?? 0) : null,
      payMode: pay.method === 'MOBILE' ? 'NATIVE' : undefined, acctUsed: false })
    afterPay(s)
  } catch { await select(curId.value) } finally { busy.value = false }
}
function afterPay(s: SettlementVO) {
  if (s.status === 'SETTLED') {
    stopPoll()
    const c = cashOf(s)
    ElMessage.success(c < 0 ? t('ips.paidRefund', { amount: money(-c) }) : t('ips.paidOk'))
    reload()
    return
  }
  if (cur.value) cur.value = { ...cur.value, pending: s }
  if (s.payments.some((p) => p.method === 'MOBILE' && p.status === 'PENDING')) startPoll()
}
function startPoll() {
  if (timer) return
  timer = window.setInterval(async () => {
    if (!pending.value) return stopPoll()
    try { afterPay(await ipSettleApi.refresh(curId.value, pending.value.id)) } catch { /* 下次再查 */ }
  }, 2000)
}
function stopPoll() { if (timer) { window.clearInterval(timer); timer = undefined } }
onUnmounted(stopPoll)

async function cancelPending() {
  await ElMessageBox.confirm(t('ips.cancelConfirm'), t('ips.cancelBill'), { type: 'warning' })
  busy.value = true
  try { cur.value = await ipSettleApi.cancel(curId.value); ElMessage.success(t('ips.cancelled')) } finally { busy.value = false }
}

async function print(s: SettlementVO) { if (a.value && cur.value) await printSettle(a.value, s, cur.value.settledCategories, cur.value.days) }

// ---------------- 撤销结算
async function applyUndo(s: SettlementVO) {
  const { value } = await ElMessageBox.prompt(t('ips.undoPrompt', { no: s.settleNo }), t('ips.undoApply'), {
    inputValidator: (v) => !!v?.trim() || t('ips.undoReasonRequired'), inputPlaceholder: t('ips.undoReasonPh') })
  await ipSettleApi.applyUndo(curId.value, s.id, value.trim())
  ElMessage.success(t('ips.undoApplied'))
  reload()
}
async function executeUndo(u: IpUndo) {
  await ElMessageBox.confirm(t('ips.undoExecConfirm', { no: u.settleNo }), t('ips.undoExec'), { type: 'warning' })
  await ipSettleApi.executeUndo(u.id)
  ElMessage.success(t('ips.undoDone'))
  reload()
}
async function cancelUndo(u: IpUndo) {
  await ipSettleApi.cancelUndo(u.id)
  reload()
}
const UNDO_TAG: Record<string, 'warning' | 'success' | 'info' | 'danger' | 'primary'> = { PENDING: 'warning', APPROVED: 'primary', REJECTED: 'danger', DONE: 'success', CANCELLED: 'info' }

// ---------------- 财务审批
const undos = ref<IpUndo[]>([])
const undoStatus = ref('PENDING')
async function loadUndos() {
  listLoading.value = true
  try { undos.value = await ipSettleApi.undos({ status: undoStatus.value || undefined }) } finally { listLoading.value = false }
}
watch(undoStatus, loadUndos)
async function approve(u: IpUndo, ok: boolean) {
  let comment = ''
  if (ok) await ElMessageBox.confirm(t('ips.approveConfirm', { no: u.settleNo, name: u.patientName }), t('ips.approve'), { type: 'warning' })
  else comment = (await ElMessageBox.prompt(t('ips.rejectPrompt'), t('ips.reject'), { inputValidator: (v) => !!v?.trim() || t('ips.rejectRequired') })).value
  await ipSettleApi.approveUndo(u.id, ok, comment || (ok ? t('ips.approveDefault') : ''))
  ElMessage.success(ok ? t('ips.approved') : t('ips.rejected'))
  loadUndos()
}

onMounted(() => {
  dict.load(['GENDER', 'DISCHARGE_WAY'])
  loadList()
})
</script>

<template>
  <div class="page">
    <el-radio-group v-model="tab" class="tabs" data-test="settle-tabs">
      <el-radio-button v-if="canSettle" value="DISCHARGED">{{ t('ips.tabPending') }}</el-radio-button>
      <el-radio-button v-if="canSettle" value="SETTLED">{{ t('ips.tabSettled') }}</el-radio-button>
      <el-radio-button v-if="canApprove" value="APPROVE">{{ t('ips.tabApprove') }}</el-radio-button>
    </el-radio-group>
    <span v-if="tab === 'APPROVE'" class="hint">{{ t('ips.approveHint') }}</span>
    <div class="settle">
    <div v-if="tab !== 'APPROVE'" class="card left">
      <el-input v-model="keyword" :placeholder="t('ips.searchPh')" clearable prefix-icon="Search" @keyup.enter="loadList" @clear="loadList" />
      <div v-loading="listLoading" class="plist">
        <div v-for="x in list" :key="x.id" class="pitem" :class="{ on: x.id === curId }" :data-test="`settle-${x.admissionNo}`" @click="select(x.id)">
          <div class="pname">{{ x.patientName }} <span class="hint">{{ dictLabel('GENDER', x.genderCode) }}</span>
            <el-tag v-if="x.settleType === 'INSURANCE'" size="small" type="success">{{ enumLabel('settleType', 'INSURANCE') }}</el-tag>
            <el-tag v-if="x.settlementId && x.status === 'DISCHARGED'" size="small" type="warning">{{ t('ips.billPending') }}</el-tag></div>
          <div class="hint">{{ x.admissionNo }} · {{ deptName(x) }}</div>
          <div class="hint">{{ t('ips.dischargedAt') }} {{ dateTime(x.dischargedAt).slice(5, 16) }}</div>
        </div>
        <el-empty v-if="!list.length && !listLoading" :description="t('common.noData')" :image-size="60" />
      </div>
      <el-pagination v-if="total > page.size" v-model:current-page="page.page" small layout="prev, pager, next" :total="total" :page-size="page.size"
                     @current-change="loadList" />
    </div>

    <!-- 财务审批 -->
    <div v-if="tab === 'APPROVE'" class="card right">
      <div class="toolbar">
        <el-radio-group v-model="undoStatus" size="small">
          <el-radio-button value="PENDING">{{ enumLabel('ipUndoStatus', 'PENDING') }}</el-radio-button>
          <el-radio-button value="APPROVED">{{ enumLabel('ipUndoStatus', 'APPROVED') }}</el-radio-button>
          <el-radio-button value="">{{ t('common.all') }}</el-radio-button>
        </el-radio-group>
        <span class="grow" />
        <el-button icon="Refresh" @click="loadUndos" />
      </div>
      <el-table v-loading="listLoading" :data="undos" size="small" border data-test="undo-table">
        <el-table-column prop="requestNo" :label="t('ips.requestNo')" width="125" />
        <el-table-column :label="t('ips.patient')" min-width="150">
          <template #default="{ row }">{{ row.patientName }} <span class="hint">{{ row.admissionNo }}</span></template>
        </el-table-column>
        <el-table-column prop="settleNo" :label="t('ips.settleNo')" width="150" />
        <el-table-column :label="t('ips.total')" width="100" align="right"><template #default="{ row }">{{ money(row.amount) }}</template></el-table-column>
        <el-table-column :label="t('ips.selfPay')" width="100" align="right"><template #default="{ row }">{{ money(row.selfPay) }}</template></el-table-column>
        <el-table-column prop="reason" :label="t('ips.undoReason')" min-width="160" show-overflow-tooltip />
        <el-table-column :label="t('ips.applicant')" width="120">
          <template #default="{ row }">{{ row.applicantName }} <div class="hint">{{ dateTime(row.createdAt).slice(5, 16) }}</div></template>
        </el-table-column>
        <el-table-column :label="t('common.status')" width="135">
          <template #default="{ row }"><el-tag size="small" :type="UNDO_TAG[row.status]">{{ enumLabel('ipUndoStatus', row.status) }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('common.actions')" width="140" fixed="right">
          <template #default="{ row }">
            <template v-if="row.status === 'PENDING' && !row.mine">
              <el-button link type="primary" data-test="undo-approve" @click="approve(row, true)">{{ t('ips.approve') }}</el-button>
              <el-button link type="danger" @click="approve(row, false)">{{ t('ips.reject') }}</el-button>
            </template>
            <span v-else-if="row.approverName" class="hint">{{ row.approverName }}</span>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- 结算 -->
    <div v-else v-loading="loading" class="card right">
      <el-empty v-if="!cur" :description="t('ips.pickPatient')" />
      <template v-else-if="a">
        <div class="phead">
          <span class="big">{{ a.patientName }}</span>
          <span class="hint">{{ dictLabel('GENDER', a.genderCode) }} · {{ a.admissionNo }} · {{ deptName(a) }} · {{ staffName(a.doctorName, a.doctorNameEn) }}</span>
          <el-tag :type="a.settleType === 'INSURANCE' ? 'success' : 'info'">{{ enumLabel('settleType', a.settleType) }}</el-tag>
          <el-tag :type="a.status === 'SETTLED' ? 'success' : 'warning'" effect="dark">{{ enumLabel('admissionStatus', a.status) }}</el-tag>
        </div>
        <el-descriptions :column="4" size="small" border class="info">
          <el-descriptions-item :label="t('ips.admittedAt')">{{ dateTime(a.admittedAt).slice(0, 16) }}</el-descriptions-item>
          <el-descriptions-item :label="t('ips.dischargedAt')">{{ dateTime(a.dischargedAt).slice(0, 16) }}</el-descriptions-item>
          <el-descriptions-item :label="t('ips.days')">{{ t('ips.daysN', { n: cur.days }) }}</el-descriptions-item>
          <el-descriptions-item :label="t('ipo.dischargeWay')">{{ dictLabel('DISCHARGE_WAY', a.dischargeWay) }}</el-descriptions-item>
          <el-descriptions-item :label="t('ips.diag')" :span="2">{{ a.diagName }}</el-descriptions-item>
          <el-descriptions-item :label="t('ips.checkedBy')">{{ a.dischargeCheckedName }}</el-descriptions-item>
          <el-descriptions-item :label="t('ips.depositAvail')"><b>{{ money(deposit) }}</b></el-descriptions-item>
        </el-descriptions>

        <!-- 未结算费用 -->
        <div v-if="a.status === 'DISCHARGED'" class="block" data-test="bill">
          <div class="sub">{{ t('ips.bill') }} <span class="hint">{{ t('ips.billHint', { n: cur.bill.count }) }}</span></div>
          <el-table :data="cur.bill.categories" size="small" border show-summary :summary-method="() => ['', t('ips.total'), '', money(cur!.bill.total)]">
            <el-table-column type="index" width="44" />
            <el-table-column :label="t('ips.feeCategory')"><template #default="{ row }">{{ ln({ name: row.name, nameEn: row.nameEn ?? undefined }) }}</template></el-table-column>
            <el-table-column prop="count" :label="t('ips.itemCount')" width="90" align="right" />
            <el-table-column :label="t('ips.amount')" width="130" align="right"><template #default="{ row }">{{ money(row.amount) }}</template></el-table-column>
          </el-table>

          <div v-if="!pending" class="actions">
            <el-button type="primary" :loading="busy" :disabled="!canSettle" data-test="prepare" @click="prepare">
              {{ a.settleType === 'INSURANCE' ? t('ips.prepareIns') : t('ips.prepare') }}</el-button>
            <span class="hint">{{ a.settleType === 'INSURANCE' ? t('ips.prepareInsHint') : t('ips.prepareHint') }}</span>
          </div>

          <!-- 待缴费单：多退少补 -->
          <div v-else class="paybox" data-test="paybox">
            <div class="sums">
              <div><span>{{ t('ips.settleNo') }}</span><b>{{ pending.settleNo }}</b></div>
              <div><span>{{ t('ips.total') }}</span><b>{{ money(pending.totalAmount) }}</b></div>
              <template v-if="pending.settleType === 'INSURANCE'">
                <div><span>{{ t('ips.fundPay') }}</span><b>{{ money(pending.fundPay) }}</b></div>
                <div><span>{{ t('ips.acctPay') }}</span><b>{{ money(pending.acctPay) }}</b></div>
              </template>
              <div><span>{{ t('ips.selfPay') }}</span><b>{{ money(pending.selfPay) }}</b></div>
              <div><span>{{ t('ips.depositOffset') }}</span><b>− {{ money(offsetShown) }}</b></div>
              <div class="due" :class="due < 0 ? 'refund' : 'collect'" data-test="due">
                <span>{{ due < 0 ? t('ips.refundLabel') : t('ips.collectLabel') }}</span><b>{{ money(Math.abs(due)) }}</b>
              </div>
            </div>
            <div class="paymethod">
              <el-radio-group v-model="pay.method" data-test="pay-method">
                <el-radio-button value="CASH">{{ enumLabel('payMethod', 'CASH') }}</el-radio-button>
                <el-radio-button value="MOBILE">{{ due < 0 ? t('ips.mobileBack') : enumLabel('payMethod', 'MOBILE') }}</el-radio-button>
              </el-radio-group>
              <template v-if="pay.method === 'CASH' && due > 0">
                <span class="lbl">{{ t('billing.received') }}</span>
                <el-input-number v-model="pay.received" :min="0" :precision="2" :controls="false" style="width: 120px" data-test="received" />
                <span v-if="pay.received != null && pay.received > due" class="hint">{{ t('billing.change') }} {{ money(pay.received - due) }}</span>
              </template>
              <span v-if="due < 0" class="hint">{{ pay.method === 'CASH' ? t('ips.refundCashHint') : t('ips.refundMobileHint') }}</span>
              <span class="grow" />
              <el-button :disabled="busy" @click="cancelPending">{{ t('ips.cancelBill') }}</el-button>
              <el-button type="primary" :loading="busy" :disabled="!canSettle || (pay.method === 'CASH' && due > 0 && (pay.received ?? 0) < due)" data-test="pay"
                         @click="doPay">{{ due < 0 ? t('ips.payRefund') : due > 0 ? t('ips.payCollect') : t('ips.payConfirm') }}</el-button>
            </div>
            <div v-if="qr" class="qr"><img :src="qr" alt="QR"><div class="hint">{{ t('ips.scanToPay') }}</div></div>
          </div>
        </div>

        <!-- 结算记录 -->
        <div v-if="cur.history.length" class="block" data-test="history">
          <div class="sub">{{ t('ips.history') }}</div>
          <el-table :data="cur.history" size="small" border>
            <el-table-column :label="t('ips.settleNo')" width="150">
              <template #default="{ row }">{{ row.settleNo }}<div class="hint">{{ row.cashierName }} {{ dateTime(row.settledAt).slice(5, 16) }}</div></template>
            </el-table-column>
            <el-table-column :label="t('ips.kind')" width="95">
              <template #default="{ row }"><el-tag size="small" :type="row.kind === 'REFUND' ? 'danger' : 'success'">{{ row.kind === 'REFUND' ? t('ips.kindUndo') : t('ips.kindSettle') }}</el-tag></template>
            </el-table-column>
            <el-table-column :label="t('ips.total')" width="90" align="right"><template #default="{ row }">{{ money(row.totalAmount) }}</template></el-table-column>
            <el-table-column :label="t('ips.fundAcct')" width="90" align="right"><template #default="{ row }">{{ money(Number(row.fundPay) + Number(row.acctPay)) }}</template></el-table-column>
            <el-table-column :label="t('ips.depositOffset')" width="95" align="right"><template #default="{ row }">{{ money(depositOf(row)) }}</template></el-table-column>
            <el-table-column :label="t('ips.cashFlow')" width="110" align="right">
              <template #default="{ row }"><span :class="{ red: cashOf(row) < 0 }">{{ money(cashOf(row)) }}</span></template>
            </el-table-column>
            <el-table-column :label="t('ips.invoice')" min-width="170">
              <template #default="{ row }">
                <template v-if="row.kind === 'CHARGE' && invoiceOf(row)">{{ invoiceOf(row)!.invoiceNo ?? '' }}
                  <el-tag size="small" :type="invoiceOf(row)!.status === 'ISSUED' ? 'success' : 'info'">{{ enumLabel('invoiceStatus', invoiceOf(row)!.status) }}</el-tag></template>
              </template>
            </el-table-column>
            <el-table-column :label="t('common.actions')" width="140" fixed="right">
              <template #default="{ row }">
                <template v-if="row.kind === 'CHARGE' && row.status === 'SETTLED'">
                  <el-button link type="primary" data-test="print-settle" @click="print(row)">{{ t('common.print') }}</el-button>
                  <el-button v-if="canSettle && !cur.undos.some((u) => u.settlementId === row.id && ['PENDING', 'APPROVED'].includes(u.status))" link type="danger"
                             data-test="undo-apply" @click="applyUndo(row)">{{ t('ips.undoApply') }}</el-button>
                </template>
                <el-tag v-else-if="row.status === 'REFUNDED'" size="small" type="info">{{ t('ips.undone') }}</el-tag>
              </template>
            </el-table-column>
          </el-table>
        </div>

        <!-- 撤销申请 -->
        <div v-if="cur.undos.length" class="block" data-test="undos">
          <div class="sub">{{ t('ips.undos') }}</div>
          <div v-for="u in cur.undos" :key="u.id" class="undo">
            <el-tag size="small" :type="UNDO_TAG[u.status]">{{ enumLabel('ipUndoStatus', u.status) }}</el-tag>
            <b>{{ u.requestNo }}</b><span class="hint">{{ u.settleNo }}</span>
            <span>{{ u.reason }}</span>
            <span class="hint">{{ u.applicantName }} {{ dateTime(u.createdAt).slice(5, 16) }}</span>
            <span v-if="u.approverName" class="hint">· {{ t('ips.approver') }} {{ u.approverName }}{{ u.approveComment ? `（${u.approveComment}）` : '' }}</span>
            <span v-if="u.refundSettleNo" class="hint">· {{ t('ips.refundSettle') }} {{ u.refundSettleNo }}</span>
            <span class="grow" />
            <el-button v-if="u.status === 'APPROVED' && canSettle" size="small" type="danger" data-test="undo-exec" @click="executeUndo(u)">{{ t('ips.undoExec') }}</el-button>
            <el-button v-if="['PENDING', 'APPROVED'].includes(u.status) && u.mine" size="small" @click="cancelUndo(u)">{{ t('ips.undoCancel') }}</el-button>
          </div>
        </div>
      </template>
    </div>
  </div>
  </div>
</template>

<style scoped>
.settle { display: flex; gap: 12px; align-items: flex-start; }
.tabs { margin: 0 12px 12px 0; }
.left { width: 280px; flex-shrink: 0; }
.right { flex: 1; min-width: 0; }
.grow { flex: 1; }
.plist { margin-top: 8px; max-height: calc(100vh - 260px); overflow: auto; min-height: 80px; }
.pitem { border: 1px solid var(--el-border-color-lighter); border-radius: 6px; padding: 8px; margin-bottom: 6px; cursor: pointer; }
.pitem.on { border-color: var(--el-color-primary); background: var(--el-color-primary-light-9); }
.pname { font-weight: 600; display: flex; gap: 6px; align-items: center; flex-wrap: wrap; }
.phead { display: flex; gap: 10px; align-items: center; margin-bottom: 10px; flex-wrap: wrap; }
.big { font-size: 18px; font-weight: 600; }
.info { margin-bottom: 12px; }
.block { margin-top: 14px; }
.sub { font-weight: 600; margin-bottom: 8px; display: flex; gap: 8px; align-items: baseline; }
.actions { margin-top: 12px; display: flex; gap: 10px; align-items: center; }
.paybox { margin-top: 12px; border: 1px solid var(--el-border-color); border-radius: 8px; padding: 12px; }
.sums { display: flex; gap: 22px; flex-wrap: wrap; align-items: flex-end; }
.sums > div { display: flex; flex-direction: column; gap: 2px; }
.sums span { font-size: 12px; color: var(--el-text-color-secondary); }
.sums b { font-size: 16px; }
.due b { font-size: 22px; }
.due.refund b { color: var(--el-color-success); }
.due.collect b { color: var(--el-color-danger); }
.paymethod { display: flex; gap: 10px; align-items: center; margin-top: 12px; flex-wrap: wrap; }
.lbl { font-size: 13px; color: var(--el-text-color-regular); }
.qr { margin-top: 10px; text-align: center; }
.toolbar { display: flex; gap: 10px; align-items: center; margin-bottom: 10px; }
.undo { display: flex; gap: 8px; align-items: center; padding: 6px 0; border-bottom: 1px dashed var(--el-border-color-lighter); flex-wrap: wrap; }
.red { color: var(--el-color-danger); }
</style>
