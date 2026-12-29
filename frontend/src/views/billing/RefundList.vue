<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { refundApi } from '@/api'
import type { RefundRequest } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useAuthStore } from '@/stores/auth'
import SettlementDrawer from './SettlementDrawer.vue'
import { REFUND_TAG, money } from './useBilling'

/** 退费申请：财务审批（同意 / 驳回），收费员撤销自己的申请、对已批准的办理退款（原路退回）。 */
const { t } = useI18n()
const { enumLabel, dateTime } = useFormat()
const auth = useAuthStore()
const canApprove = computed(() => auth.has('billing:refund:approve'))
const canApply = computed(() => auth.has('billing:refund:apply'))

const STATUS = ['PENDING', 'APPROVED', 'REJECTED', 'DONE', 'CANCELLED']
const q = reactive({ status: canApprove.value ? 'PENDING' : '', range: [] as string[], page: 1, size: 20 })
const rows = ref<RefundRequest[]>([])
const total = ref(0)
const loading = ref(false)
const busy = ref('')
const drawer = ref<InstanceType<typeof SettlementDrawer>>()

async function load() {
  loading.value = true
  try {
    const r = await refundApi.page({ status: q.status || undefined, from: q.range?.[0], to: q.range?.[1], page: q.page, size: q.size })
    rows.value = r.records
    total.value = r.total
  } finally { loading.value = false }
}
function search() { q.page = 1; load() }

async function run(r: RefundRequest, fn: () => Promise<RefundRequest>, msg = t('common.operationDone')) {
  busy.value = r.id
  try { await fn(); ElMessage.success(msg); load() } finally { busy.value = '' }
}
/** 退费申请按原价登记；打过折或医保结算的，确认时同时提示预计实退金额（DEF-026）。 */
const estDiffers = (r: RefundRequest) => r.estRefund != null && Number(r.estRefund) !== Number(r.amount)
function confirmText(kind: 'approve' | 'execute', r: RefundRequest) {
  const args = { no: r.requestNo, name: r.patientName ?? '', amount: money(r.amount), actual: money(r.estRefund) }
  if (r.estUnknown) return t(`billing.${kind}ConfirmIns`, args)
  return t(estDiffers(r) ? `billing.${kind}ConfirmEst` : `billing.${kind}Confirm`, args)
}
async function approve(r: RefundRequest) {
  const { value } = await ElMessageBox.prompt(confirmText('approve', r), t('billing.approve'), {
    inputPlaceholder: t('billing.approveComment'), inputValue: '',
  })
  run(r, () => refundApi.review(r.id, true, value || undefined))
}
async function reject(r: RefundRequest) {
  const { value } = await ElMessageBox.prompt(t('billing.rejectPrompt', { no: r.requestNo }), t('billing.reject'), {
    inputPlaceholder: t('billing.approveComment'), type: 'warning',
    inputValidator: (x: string) => !!x?.trim() || t('common.required', { field: t('billing.approveComment') }),
  })
  run(r, () => refundApi.review(r.id, false, value))
}
async function withdraw(r: RefundRequest) {
  await ElMessageBox.confirm(t('billing.withdrawConfirm', { no: r.requestNo }), t('common.confirmTitle'), { type: 'warning' })
  run(r, () => refundApi.cancel(r.id))
}
async function execute(r: RefundRequest) {
  await ElMessageBox.confirm(confirmText('execute', r), t('billing.execute'), { type: 'warning' })
  run(r, () => refundApi.execute(r.id), t('billing.refundDone'))
}

onMounted(load)
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-select v-model="q.status" clearable :placeholder="t('common.status')" style="width: 120px" @change="search">
          <el-option v-for="s in STATUS" :key="s" :value="s" :label="enumLabel('refundStatus', s)" />
        </el-select>
        <el-date-picker v-model="q.range" type="daterange" value-format="YYYY-MM-DD" style="width: 240px" />
        <el-button type="primary" icon="Search" @click="search">{{ t('common.search') }}</el-button>
        <span class="hint">{{ canApprove ? t('billing.refundScopeAll') : t('billing.refundScopeMine') }}</span>
      </div>
      <el-table v-loading="loading" :data="rows" size="small" border row-key="id" data-test="refund-table">
        <el-table-column type="expand">
          <template #default="{ row }">
            <el-table :data="row.items" size="small" style="margin: 0 40px; width: auto">
              <el-table-column :label="t('billing.item')" min-width="200"><template #default="{ row: i }">{{ i.itemName }} <span class="hint">{{ i.spec }}</span></template></el-table-column>
              <el-table-column :label="t('billing.qty')" width="90" align="right"><template #default="{ row: i }">{{ i.qty }} {{ i.unit }}</template></el-table-column>
              <el-table-column :label="t('billing.amount')" width="90" align="right"><template #default="{ row: i }">{{ money(i.amount) }}</template></el-table-column>
              <el-table-column :label="t('common.status')" width="90"><template #default="{ row: i }">{{ enumLabel('chargeStatus', i.chargeStatus) }}</template></el-table-column>
            </el-table>
          </template>
        </el-table-column>
        <el-table-column :label="t('billing.requestNo')" width="130" prop="requestNo" />
        <el-table-column :label="t('opd.patient')" min-width="130">
          <template #default="{ row }">{{ row.patientName }} <span class="hint">{{ row.patientNo }}</span></template>
        </el-table-column>
        <el-table-column :label="t('billing.settleNo')" width="130">
          <template #default="{ row }"><el-link type="primary" @click="drawer?.open(row.settlementId, row.patientName ?? '')">{{ row.settleNo }}</el-link></template>
        </el-table-column>
        <el-table-column :label="t('billing.refundAmount')" width="130" align="right">
          <template #default="{ row }">
            {{ money(row.amount) }}
            <div v-if="row.status === 'DONE' && row.refundSelfPay != null && Number(row.refundSelfPay) !== Number(row.amount)" class="hint"
                 data-test="refund-actual">{{ t('billing.actualRefund', { amount: money(row.refundSelfPay) }) }}</div>
            <div v-else-if="row.estUnknown" class="hint" data-test="refund-est">{{ t('billing.estUnknown') }}</div>
            <div v-else-if="row.id && estDiffers(row)" class="hint" data-test="refund-est">{{ t('billing.estRefund', { amount: money(row.estRefund) }) }}</div>
          </template>
        </el-table-column>
        <el-table-column :label="t('billing.refundReason')" min-width="140" prop="reason" show-overflow-tooltip />
        <el-table-column :label="t('billing.applicant')" width="140">
          <template #default="{ row }">{{ row.applicantName }}<div class="hint">{{ dateTime(row.createdAt) }}</div></template>
        </el-table-column>
        <el-table-column :label="t('common.status')" width="90">
          <template #default="{ row }"><el-tag size="small" :type="REFUND_TAG[row.status]">{{ enumLabel('refundStatus', row.status) }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('billing.approver')" width="160">
          <template #default="{ row }">
            <template v-if="row.approverName">{{ row.approverName }}<div class="hint">{{ row.approveComment }}</div></template>
          </template>
        </el-table-column>
        <el-table-column :label="t('billing.refundSettle')" width="130">
          <template #default="{ row }">
            <el-link v-if="row.refundSettlementId" type="primary" @click="drawer?.open(row.refundSettlementId, row.patientName ?? '')">{{ row.refundSettleNo }}</el-link>
          </template>
        </el-table-column>
        <el-table-column :label="t('common.actions')" width="150" fixed="right">
          <template #default="{ row }">
            <template v-if="row.status === 'PENDING'">
              <el-button v-if="canApprove && !row.mine" link type="primary" :loading="busy === row.id" data-test="refund-approve" @click="approve(row)">{{ t('billing.approve') }}</el-button>
              <el-button v-if="canApprove && !row.mine" link type="danger" :loading="busy === row.id" @click="reject(row)">{{ t('billing.reject') }}</el-button>
              <el-button v-if="canApply && row.mine" link :loading="busy === row.id" @click="withdraw(row)">{{ t('billing.withdraw') }}</el-button>
            </template>
            <el-button v-if="row.status === 'APPROVED' && canApply" link type="danger" :loading="busy === row.id" data-test="refund-execute"
                       @click="execute(row)">{{ t('billing.execute') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination v-model:current-page="q.page" v-model:page-size="q.size" :total="total" layout="total, sizes, prev, pager, next"
                     style="margin-top: 12px" @current-change="load" @size-change="search" />
    </div>
    <SettlementDrawer ref="drawer" @changed="load" />
  </div>
</template>

<style scoped>
.hint { color: var(--el-text-color-secondary); font-size: 12px; }
</style>
