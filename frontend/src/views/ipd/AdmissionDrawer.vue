<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ipdApi } from '@/api'
import type { AdmissionDetail, DepositRow } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useAuthStore } from '@/stores/auth'
import { useDictStore } from '@/stores/dict'
import PaymentDialog from '@/views/opd/PaymentDialog.vue'
import FeePanel from './FeePanel.vue'
import { conditionTag, money, statusTag, useIpd } from './useIpd'

/** 住院详情：基本信息、押金（续交 / 退 / 补打收据）、床位记录；撤销入院。 */
const emit = defineEmits<{ changed: [] }>()
const { t } = useI18n()
const { dictLabel, enumLabel, payLabel, age, dateTime } = useFormat()
const { deptName, wardName, staffName, printWristband, printDeposit } = useIpd()
useDictStore().load(['DISCHARGE_WAY'])
const auth = useAuthStore()

const visible = ref(false)
const d = ref<AdmissionDetail>()
const busy = ref(false)
const pay = ref<InstanceType<typeof PaymentDialog>>()
let payingId: string | undefined

const a = computed(() => d.value?.admission)
const live = computed(() => !!a.value && ['REGISTERED', 'IN_WARD'].includes(a.value.status))
const canDeposit = computed(() => auth.has('ipd:deposit') && live.value)
const canCancel = computed(() => auth.has('ipd:admit:cancel') && live.value)
const canFees = computed(() => auth.has('ipd:fees') && !!a.value?.wardInAt)
const feeDlg = ref(false)

async function open(id: string) {
  d.value = await ipdApi.detail(id)
  visible.value = true
}
async function reload() { if (a.value) d.value = await ipdApi.detail(a.value.id); emit('changed') }

async function collect() {
  const { value } = await ElMessageBox.prompt(t('ipd.depositAmount'), t('ipd.collectDeposit'), {
    inputValue: '1000', inputPattern: /^\d+(\.\d{1,2})?$/, inputErrorMessage: t('ipd.amountInvalid'),
  })
  const s = await ipdApi.deposit(a.value!.id, Number(value))
  payingId = s.id
  pay.value?.open(s.id, `${a.value!.patientName} · ${a.value!.admissionNo} · ${t('ipd.deposit')}`)
}
async function onPaid() {
  await reload()
  const row = d.value?.deposits.find((x) => x.id === payingId)
  payingId = undefined
  if (row) { ElMessage.success(t('ipd.depositOk', { amount: money(row.amount), balance: money(a.value!.balance) })); await printDeposit(a.value!, row) }
}
async function onCancelPay() {
  if (payingId) await ipdApi.cancelDeposit(a.value!.id, payingId).catch(() => undefined)
  payingId = undefined
  reload()
}
async function continuePay(row: DepositRow) {
  payingId = row.id
  pay.value?.open(row.id, `${a.value!.patientName} · ${a.value!.admissionNo} · ${t('ipd.deposit')}`)
}

async function refund(row: DepositRow) {
  const { value } = await ElMessageBox.prompt(t('ipd.refundConfirm', { no: row.settleNo, amount: money(row.amount), method: payLabel(row.payMethod, row.payChannel) }),
    t('ipd.refundDeposit'), {
      inputPlaceholder: t('ipd.reason'), type: 'warning',
      inputValidator: (x: string) => !!x?.trim() || t('common.required', { field: t('ipd.reason') }),
    })
  busy.value = true
  try {
    await ipdApi.refundDeposit(a.value!.id, row.id, value.trim())
    ElMessage.success(t('ipd.refundOk', { amount: money(row.amount) }))
    await reload()
  } finally { busy.value = false }
}

async function cancelAdmission() {
  const { value } = await ElMessageBox.prompt(t('ipd.cancelConfirm', { name: a.value!.patientName, no: a.value!.admissionNo }), t('ipd.cancelAdmission'), {
    inputPlaceholder: t('ipd.reason'), type: 'warning',
    inputValidator: (x: string) => !!x?.trim() || t('common.required', { field: t('ipd.reason') }),
  })
  busy.value = true
  try {
    await ipdApi.cancel(a.value!.id, value.trim())
    ElMessage.success(t('ipd.cancelledOk'))
    await reload()
  } finally { busy.value = false }
}

const depositStatus = (r: DepositRow) => (r.kind === 'REFUND' ? t('ipd.refundRow')
  : r.refunded ? t('ipd.refunded') : enumLabel('settleStatus', r.status))

defineExpose({ open })
</script>

<template>
  <el-drawer v-model="visible" :title="a ? `${a.patientName} · ${a.admissionNo}` : ''" size="860px" data-test="admission-drawer">
    <template v-if="a && d">
      <div class="toolbar">
        <el-tag :type="statusTag(a.status)">{{ enumLabel('admissionStatus', a.status) }}</el-tag>
        <el-tag v-if="a.lowBalance && live" type="danger">{{ t('ipd.lowBalance') }}</el-tag>
        <span style="flex: 1" />
        <el-button v-if="canDeposit" type="primary" size="small" data-test="drawer-collect" @click="collect">{{ t('ipd.collectDeposit') }}</el-button>
        <el-button v-if="canFees" size="small" data-test="drawer-fees" @click="feeDlg = true">{{ t('ipc.feesBtn') }}</el-button>
        <el-button v-if="live" size="small" @click="printWristband(a)">{{ t('ipd.printWristband') }}</el-button>
        <el-button v-if="canCancel" size="small" type="danger" plain :loading="busy" data-test="cancel-admission" @click="cancelAdmission">{{ t('ipd.cancelAdmission') }}</el-button>
      </div>
      <el-descriptions :column="3" border size="small">
        <el-descriptions-item :label="t('patient.name')">{{ a.patientName }} {{ dictLabel('GENDER', a.genderCode) }} {{ age(a.age) }}</el-descriptions-item>
        <el-descriptions-item :label="t('patient.patientNo')">{{ a.patientNo }}</el-descriptions-item>
        <el-descriptions-item :label="t('opd.settleType')">{{ enumLabel('settleType', a.settleType) }}<span v-if="a.insInsutype"> · {{ enumLabel('insutype', a.insInsutype) }}</span></el-descriptions-item>
        <el-descriptions-item :label="t('ipd.dept')">{{ deptName(a) }}</el-descriptions-item>
        <el-descriptions-item :label="t('ipd.ward')">{{ wardName(a) }}</el-descriptions-item>
        <el-descriptions-item :label="t('ipd.bed')">{{ a.bedNo ? t('ipd.bedNoFmt', { no: a.bedNo }) : t('ipd.noBed') }}</el-descriptions-item>
        <el-descriptions-item :label="t('ipd.doctor')">{{ staffName(a.doctorName, a.doctorNameEn) }}</el-descriptions-item>
        <el-descriptions-item :label="t('ipd.nurse')">{{ staffName(a.nurseName, a.nurseNameEn) }}</el-descriptions-item>
        <el-descriptions-item :label="t('ipd.days')">{{ a.days }}</el-descriptions-item>
        <el-descriptions-item :label="t('ipd.diagnosis')" :span="2">{{ a.diagName }}</el-descriptions-item>
        <el-descriptions-item :label="t('ipd.condition')"><el-tag size="small" :type="conditionTag(a.admitCondition)">{{ enumLabel('admitCondition', a.admitCondition) }}</el-tag></el-descriptions-item>
        <el-descriptions-item :label="t('ipd.source')">{{ enumLabel('admitSource', a.admitSource) }}</el-descriptions-item>
        <el-descriptions-item :label="t('ipd.admittedAt')">{{ dateTime(a.admittedAt) }}</el-descriptions-item>
        <el-descriptions-item :label="t('ipd.wardInAt')">{{ dateTime(a.wardInAt) }}</el-descriptions-item>
        <el-descriptions-item v-if="a.status === 'TRANSFERRING'" :label="t('adt.transferTarget')" :span="3">
          {{ wardName({ wardName: a.transferWardName, wardNameEn: a.transferWardNameEn }) }} · {{ dateTime(a.transferOutAt) }}</el-descriptions-item>
        <el-descriptions-item v-if="a.dischargedAt" :label="t('ips.dischargedAt')">{{ dateTime(a.dischargedAt) }}</el-descriptions-item>
        <el-descriptions-item v-if="a.dischargedAt" :label="t('ipo.dischargeWay')">{{ dictLabel('DISCHARGE_WAY', a.dischargeWay) }}</el-descriptions-item>
        <el-descriptions-item v-if="a.dischargedAt" :label="t('ips.checkedBy')">{{ a.dischargeCheckedName }}</el-descriptions-item>
        <el-descriptions-item v-if="a.noNoticeReason" :label="t('ipd.noNoticeReason')" :span="3">{{ a.noNoticeReason }}</el-descriptions-item>
        <el-descriptions-item v-if="a.cancelReason" :label="t('ipd.cancelReason')" :span="3">{{ dateTime(a.cancelledAt) }} {{ a.cancelReason }}</el-descriptions-item>
      </el-descriptions>

      <div class="money">
        <div><span>{{ t('ipd.depositTotal') }}</span><b data-test="drawer-deposit">{{ money(a.deposit) }}</b></div>
        <div><span>{{ t('ipd.chargesTotal') }}</span><b>{{ money(a.charges) }}</b></div>
        <div><span>{{ t('ipd.balance') }}</span><b :class="{ low: a.lowBalance }" data-test="drawer-balance">{{ money(a.balance) }}</b></div>
      </div>

      <div class="sub">{{ t('ipd.deposits') }}</div>
      <el-table :data="d.deposits" size="small" :empty-text="t('ipd.noDeposit')" data-test="deposit-table">
        <el-table-column :label="t('ipd.receiptNo')" prop="settleNo" width="150" />
        <el-table-column :label="t('ipd.amount')" width="90" align="right"><template #default="{ row }">{{ money(row.amount) }}</template></el-table-column>
        <el-table-column :label="t('billing.method')" width="90"><template #default="{ row }">{{ payLabel(row.payMethod, row.payChannel) }}</template></el-table-column>
        <el-table-column :label="t('common.status')" width="80"><template #default="{ row }">{{ depositStatus(row) }}</template></el-table-column>
        <el-table-column :label="t('billing.cashier')" prop="cashierName" width="70" />
        <el-table-column :label="t('billing.settleTime')" width="140"><template #default="{ row }">{{ dateTime(row.settledAt ?? row.createdAt) }}</template></el-table-column>
        <el-table-column :label="t('common.actions')" min-width="170">
          <template #default="{ row }">
            <template v-if="row.kind === 'CHARGE'">
              <el-button v-if="row.status === 'SETTLED' && !row.refunded" link @click="printDeposit(a, row)">{{ t('ipd.reprint') }}</el-button>
              <el-button v-if="canDeposit && row.status === 'PENDING'" link type="primary" @click="continuePay(row)">{{ t('opd.continuePay') }}</el-button>
              <el-button v-if="auth.has('ipd:deposit') && row.status === 'SETTLED' && !row.refunded" link type="danger" :disabled="busy"
                         @click="refund(row)">{{ t('ipd.refundDeposit') }}</el-button>
            </template>
          </template>
        </el-table-column>
      </el-table>

      <div class="sub">{{ t('ipd.stays') }}</div>
      <el-table :data="d.stays" size="small" :empty-text="t('ipd.noStay')">
        <el-table-column :label="t('ipd.ward')" min-width="110"><template #default="{ row }">{{ wardName(row) }}</template></el-table-column>
        <el-table-column :label="t('ipd.bed')" width="80"><template #default="{ row }">{{ t('ipd.bedNoFmt', { no: row.bedNo }) }}</template></el-table-column>
        <el-table-column :label="t('ipd.stayReason')" width="130"><template #default="{ row }">{{ enumLabel('stayReason', row.reason) }}</template></el-table-column>
        <el-table-column :label="t('ipd.startAt')" width="150"><template #default="{ row }">{{ dateTime(row.startAt) }}</template></el-table-column>
        <el-table-column :label="t('ipd.endAt')" width="150"><template #default="{ row }">{{ dateTime(row.endAt) }}</template></el-table-column>
      </el-table>
    </template>
    <PaymentDialog ref="pay" @paid="onPaid" @cancel="onCancelPay" @closed="reload" />
    <el-dialog v-model="feeDlg" :title="a ? `${a.patientName} · ${a.admissionNo} · ${t('ipc.feesBtn')}` : ''" width="1080px" top="4vh" append-to-body data-test="drawer-fee-dlg">
      <FeePanel v-if="feeDlg && a" :admission-id="a.id" />
    </el-dialog>
  </el-drawer>
</template>

<style scoped>
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 12px; }
.sub { margin: 16px 0 6px; font-weight: 600; }
.money { display: flex; gap: 12px; margin-top: 12px; }
.money > div { flex: 1; padding: 10px 12px; border-radius: 6px; background: var(--el-fill-color-light); display: flex; flex-direction: column; gap: 4px; }
.money span { color: var(--el-text-color-secondary); font-size: 12px; }
.money b { font-size: 20px; }
.low { color: var(--el-color-danger); }
</style>
