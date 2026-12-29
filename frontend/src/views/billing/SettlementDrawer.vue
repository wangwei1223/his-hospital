<script setup lang="ts">
import { computed, ref } from 'vue'
import SealBadge from '@/components/SealBadge.vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { billingApi } from '@/api'
import type { InvoiceVO, RefundRequest, SettlementVO } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useAuthStore } from '@/stores/auth'
import RefundApplyDialog from './RefundApplyDialog.vue'
import { INVOICE_TAG, REFUND_TAG, SETTLE_TAG, liveInvoice, money, useBilling } from './useBilling'

/** 结算单详情：费用明细、支付、发票（重试 / 补开）、退费申请；打印费用清单、申请退费、重试退款。 */
const emit = defineEmits<{ changed: [] }>()
const { t } = useI18n()
const { enumLabel, payLabel, dateTime } = useFormat()
const { printCharge, statusLabel } = useBilling()
const auth = useAuthStore()

const visible = ref(false)
const s = ref<SettlementVO>()
const patientLabel = ref('')
const requests = ref<RefundRequest[]>([])
const busy = ref(false)
const applyDlg = ref<InstanceType<typeof RefundApplyDialog>>()

const done = computed(() => s.value?.status === 'SETTLED' || s.value?.status === 'PARTIAL')
const isCharge = computed(() => s.value?.kind === 'CHARGE')
const canApply = computed(() => auth.has('billing:refund:apply') && isCharge.value && done.value && !['REGISTER', 'DEPOSIT'].includes(s.value?.bizType ?? '')
  && !!s.value?.charges.some((c) => c.status === 'PAID'))
const canInvoice = computed(() => ['opd:register', 'opd:charge', 'billing:refund:apply'].some((p) => auth.has(p)))
const needInvoice = computed(() => canInvoice.value && isCharge.value && s.value?.bizType !== 'DEPOSIT' && done.value && !liveInvoice(s.value?.invoices)
  && !s.value?.invoices.some((i) => i.invoiceType === 'RED' && i.status !== 'ISSUED' && i.status !== 'VOID'))
const refundStuck = computed(() => s.value?.kind === 'REFUND' && s.value.payments.some((p) => p.status === 'PENDING' || p.status === 'FAILED')
  && (auth.has('billing:refund:apply') || auth.has('opd:register')))
const canSeeRequests = computed(() => auth.has('billing:settlement') || auth.has('billing:refund'))

async function open(id: string, patient = '') {
  patientLabel.value = patient
  await load(id)
  visible.value = true
}
async function load(id = s.value!.id) {
  s.value = await billingApi.get(id)
  requests.value = isCharge.value && canSeeRequests.value ? await billingApi.refundRequests(s.value.id) : []
}

async function act(fn: () => Promise<unknown>) {
  busy.value = true
  try { await fn(); ElMessage.success(t('common.operationDone')); await load(); emit('changed') } finally { busy.value = false }
}
const retryInvoice = (i: InvoiceVO) => act(() => billingApi.retryInvoice(i.id))
const issueInvoice = () => act(() => billingApi.issueInvoice(s.value!.id))
const retryRefund = () => act(() => billingApi.retryRefund(s.value!.id))
const openOrig = () => s.value?.origSettlementId && load(s.value.origSettlementId)
function apply() { if (s.value) applyDlg.value?.open(s.value, requests.value) }
async function onApplied() { await load(); emit('changed') }

defineExpose({ open })
</script>

<template>
  <el-drawer v-model="visible" :title="s ? `${s.settleNo}${patientLabel ? ' · ' + patientLabel : ''}` : ''" size="720px" data-test="settle-drawer">
    <template v-if="s">
      <div class="actions">
        <el-tag :type="SETTLE_TAG[s.status] ?? 'info'">{{ statusLabel(s) }}</el-tag>
        <el-tag effect="plain">{{ enumLabel('settleKind', s.kind) }}</el-tag>
        <el-tag v-if="s.dailyCloseId" type="info" effect="plain">{{ t('billing.closed') }}</el-tag>
        <SealBadge v-if="s.settledAt" type="SETTLEMENT" :id="s.id" :refresh-key="s.status" />
        <span class="grow" />
        <el-button v-if="s.kind === 'REFUND' && s.origSettlementId" size="small" @click="openOrig">{{ t('billing.viewOrig') }}</el-button>
        <el-button v-if="isCharge && done && s.bizType !== 'DEPOSIT'" size="small" icon="Printer" @click="printCharge(s)">{{ t('billing.printList') }}</el-button>
        <el-button v-if="needInvoice" size="small" :loading="busy" @click="issueInvoice">{{ t('billing.issueInvoice') }}</el-button>
        <el-button v-if="refundStuck" size="small" type="warning" :loading="busy" @click="retryRefund">{{ t('billing.retryRefund') }}</el-button>
        <el-button v-if="canApply" size="small" type="danger" data-test="refund-apply" @click="apply">{{ t('billing.refundApply') }}</el-button>
      </div>
      <el-descriptions :column="3" border size="small">
        <el-descriptions-item :label="t('billing.bizType')">{{ enumLabel('bizType', s.bizType) }}</el-descriptions-item>
        <el-descriptions-item :label="t('opd.settleType')">{{ enumLabel('settleType', s.settleType) }}</el-descriptions-item>
        <el-descriptions-item :label="t('billing.cashier')">{{ s.cashierName }}</el-descriptions-item>
        <el-descriptions-item :label="t('billing.total')">{{ money(s.totalAmount) }}</el-descriptions-item>
        <el-descriptions-item :label="t('billing.fundPay')">{{ money(s.fundPay) }}</el-descriptions-item>
        <el-descriptions-item :label="t('billing.acctPay')">{{ money(s.acctPay) }}</el-descriptions-item>
        <el-descriptions-item :label="t('billing.discountAmount')">{{ money(s.discountAmount) }}</el-descriptions-item>
        <el-descriptions-item :label="t('billing.selfPay')">{{ money(s.selfPay) }}</el-descriptions-item>
        <el-descriptions-item :label="t('billing.settleTime')">{{ dateTime(s.settledAt) }}</el-descriptions-item>
        <el-descriptions-item v-if="s.discountRate && Number(s.discountRate) < 1" :label="t('billing.discountRate')" :span="3">
          {{ Number(s.discountRate).toFixed(2) }} · {{ s.discountReason }}
          <span v-if="s.discountAuthName" class="hint">{{ t('billing.authorizedBy', { name: s.discountAuthName }) }}</span>
        </el-descriptions-item>
      </el-descriptions>

      <div class="sub">{{ t('billing.items') }}</div>
      <el-table :data="s.charges" size="small" border max-height="260">
        <el-table-column :label="t('billing.item')" min-width="170"><template #default="{ row }">{{ row.itemName }} <span class="hint">{{ row.spec }}</span></template></el-table-column>
        <el-table-column :label="t('billing.qty')" width="80" align="right"><template #default="{ row }">{{ row.qty }} {{ row.unit }}</template></el-table-column>
        <el-table-column :label="t('billing.price')" width="80" align="right"><template #default="{ row }">{{ Number(row.unitPrice).toFixed(2) }}</template></el-table-column>
        <el-table-column :label="t('billing.amount')" width="80" align="right"><template #default="{ row }">{{ money(row.amount) }}</template></el-table-column>
        <el-table-column :label="t('common.status')" width="90"><template #default="{ row }">{{ enumLabel('chargeStatus', row.status) }}</template></el-table-column>
      </el-table>

      <div class="sub">{{ t('billing.payments') }}</div>
      <el-table :data="s.payments" size="small" border>
        <el-table-column :label="t('billing.method')" width="110"><template #default="{ row }">{{ payLabel(row.method, row.channel) }}</template></el-table-column>
        <el-table-column :label="t('billing.amount')" width="90" align="right"><template #default="{ row }">{{ money(row.amount) }}</template></el-table-column>
        <el-table-column :label="t('common.status')" width="80"><template #default="{ row }">{{ enumLabel('payStatus', row.status) }}</template></el-table-column>
        <el-table-column :label="t('billing.paidAt')" width="150"><template #default="{ row }">{{ dateTime(row.paidAt) }}</template></el-table-column>
        <el-table-column :label="t('common.remarks')" min-width="120"><template #default="{ row }">{{ row.outTradeNo }} {{ row.errorMsg }}</template></el-table-column>
      </el-table>

      <template v-if="s.invoices.length || needInvoice">
        <div class="sub">{{ t('billing.invoices') }}</div>
        <el-table :data="s.invoices" size="small" border data-test="invoice-table">
          <el-table-column :label="t('billing.invoiceType')" width="80"><template #default="{ row }">{{ enumLabel('invoiceType', row.invoiceType) }}</template></el-table-column>
          <el-table-column :label="t('billing.invoiceNo')" min-width="170" prop="invoiceNo" />
          <el-table-column :label="t('billing.amount')" width="90" align="right"><template #default="{ row }">{{ money(row.totalAmount) }}</template></el-table-column>
          <el-table-column :label="t('common.status')" width="90">
            <template #default="{ row }"><el-tag size="small" :type="INVOICE_TAG[row.status] ?? 'info'">{{ enumLabel('invoiceStatus', row.status) }}</el-tag></template>
          </el-table-column>
          <el-table-column :label="t('billing.issuedAt')" width="150"><template #default="{ row }">{{ dateTime(row.issuedAt) }}</template></el-table-column>
          <el-table-column :label="t('common.actions')" width="140">
            <template #default="{ row }">
              <el-link v-if="row.fileUrl && row.status !== 'VOID'" :href="row.fileUrl" target="_blank" type="primary">{{ t('billing.viewInvoice') }}</el-link>
              <el-button v-if="canInvoice && (row.status === 'FAILED' || row.status === 'PENDING')" link type="warning" :loading="busy"
                         @click="retryInvoice(row)">{{ t('billing.retryInvoice') }}</el-button>
              <el-tooltip v-if="row.errorMsg" :content="row.errorMsg"><el-icon style="margin-left: 4px"><Warning /></el-icon></el-tooltip>
            </template>
          </el-table-column>
        </el-table>
      </template>

      <template v-if="requests.length">
        <div class="sub">{{ t('billing.refundRequests') }}</div>
        <el-table :data="requests" size="small" border>
          <el-table-column :label="t('billing.requestNo')" width="130" prop="requestNo" />
          <el-table-column :label="t('billing.refundAmount')" width="90" align="right"><template #default="{ row }">{{ money(row.amount) }}</template></el-table-column>
          <el-table-column :label="t('common.status')" width="90">
            <template #default="{ row }"><el-tag size="small" :type="REFUND_TAG[row.status]">{{ enumLabel('refundStatus', row.status) }}</el-tag></template>
          </el-table-column>
          <el-table-column :label="t('billing.refundReason')" min-width="120" prop="reason" show-overflow-tooltip />
          <el-table-column :label="t('billing.applicant')" width="90" prop="applicantName" />
          <el-table-column :label="t('billing.approver')" width="90" prop="approverName" />
        </el-table>
      </template>
    </template>
    <RefundApplyDialog ref="applyDlg" @done="onApplied" />
  </el-drawer>
</template>

<style scoped>
.actions { display: flex; align-items: center; gap: 6px; margin-bottom: 10px; }
.grow { flex: 1; }
.sub { margin: 14px 0 6px; font-weight: 600; }
.hint { margin-left: 6px; color: var(--el-text-color-secondary); font-size: 12px; }
</style>
