<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import QRCode from 'qrcode'
import { billingApi } from '@/api'
import type { SettlementVO } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useScanner } from '@/agent/useScanner'
import { money } from './useOpd'

/**
 * 收费对话框：现金（实收、找零）、移动支付（患者扫码 / 扫付款码），医保单据显示统筹、个人账户、现金三部分。
 * 收费成功触发 paid；取消缴费由父组件处理（要同时处理挂号状态）。
 */
const emit = defineEmits<{ paid: [s: SettlementVO]; cancel: [s: SettlementVO]; closed: [] }>()
const { t } = useI18n()
const { enumLabel, payLabel, dateTime } = useFormat()

const visible = ref(false)
const s = ref<SettlementVO>()
const title = ref('')
const method = ref<'CASH' | 'MOBILE'>('CASH')
const mobileMode = ref<'NATIVE' | 'MICROPAY'>('NATIVE')
const received = ref<number>()
const authCode = ref('')
const acctUsed = ref(true)
const busy = ref(false)
const qr = ref('')
const receivedInput = ref<{ focus: () => void }>()
let timer: number | undefined

const due = computed(() => (s.value ? Math.max(0, Number(s.value.selfPay) - Number(s.value.paidSelf)) : 0))
const change = computed(() => (received.value == null ? 0 : Math.max(0, received.value - due.value)))
const isIns = computed(() => s.value?.settleType === 'INSURANCE')
const pending = computed(() => s.value?.payments.find((p) => p.method === 'MOBILE' && p.status === 'PENDING'))
const settled = computed(() => s.value?.status === 'SETTLED')
const lastFailed = computed(() => {
  const last = s.value?.payments.at(-1)
  return last?.status === 'FAILED' ? last : undefined
})

async function open(settlementId: string, dialogTitle = '') {
  title.value = dialogTitle
  method.value = 'CASH'
  mobileMode.value = 'NATIVE'
  authCode.value = ''
  qr.value = ''
  acctUsed.value = true
  s.value = await billingApi.get(settlementId)
  visible.value = true
  // 医保单据默认使用个人账户，重新预结算得到准确的现金部分
  if (isIns.value && !s.value.insSettled && s.value.status === 'PENDING') s.value = await billingApi.preSettle(settlementId, true)
  received.value = due.value
  apply(s.value)
  setTimeout(() => receivedInput.value?.focus(), 200)
}

function apply(v: SettlementVO) {
  s.value = v
  if (v.status === 'SETTLED') {
    stopPoll()
    ElMessage.success(t('billing.paidOk'))
    emit('paid', v)
    return
  }
  if (pending.value) {
    method.value = 'MOBILE'
    mobileMode.value = pending.value.payMode ?? 'NATIVE'
    startPoll()
  } else stopPoll()
}

watch(() => pending.value?.codeUrl, async (url) => { qr.value = url ? await QRCode.toDataURL(url, { width: 200, margin: 1 }) : '' })

function startPoll() {
  if (timer) return
  timer = window.setInterval(async () => {
    if (!s.value) return
    try { apply(await billingApi.refresh(s.value.id)) } catch { /* 下次再查 */ }
  }, 2000)
}
function stopPoll() { if (timer) { clearInterval(timer); timer = undefined } }
onUnmounted(stopPoll)

/** 收费请求失败时（如医保已结算但实收不足）刷新单据，显示最新金额。 */
async function run(fn: () => Promise<SettlementVO>) {
  busy.value = true
  try { apply(await fn()) } catch { if (s.value) s.value = await billingApi.get(s.value.id) } finally { busy.value = false }
}

const payCash = () => run(() => billingApi.pay(s.value!.id, { method: 'CASH', received: received.value ?? 0, acctUsed: acctUsed.value }))
const payNative = () => run(() => billingApi.pay(s.value!.id, { method: 'MOBILE', payMode: 'NATIVE', acctUsed: acctUsed.value }))
function payMicro() {
  const code = authCode.value.trim()
  if (!code) return
  run(() => billingApi.pay(s.value!.id, { method: 'MOBILE', payMode: 'MICROPAY', authCode: code, acctUsed: acctUsed.value }))
    .finally(() => { authCode.value = '' })
}
async function toggleAcct(v: boolean | string | number) {
  if (!s.value || s.value.insSettled) return
  s.value = await billingApi.preSettle(s.value.id, Boolean(v))
  received.value = due.value
}

// 扫码枪：光标不在输入框时扫到的付款码直接收款
useScanner((code) => {
  if (!visible.value || settled.value || busy.value || !/^\d{16,24}$/.test(code)) return
  method.value = 'MOBILE'; mobileMode.value = 'MICROPAY'; authCode.value = code; payMicro()
})

function close() { stopPoll(); visible.value = false; emit('closed') }
function cancelPay() { stopPoll(); visible.value = false; emit('cancel', s.value!) }

defineExpose({ open })
</script>

<template>
  <el-dialog v-model="visible" :title="title || t('billing.title')" width="640px" :close-on-click-modal="false" @close="stopPoll">
    <template v-if="s">
      <div class="hint" style="margin-bottom: 6px">{{ t('billing.settleNo') }}：{{ s.settleNo }} · {{ enumLabel('settleType', s.settleType) }}
        · {{ enumLabel('settleStatus', s.status) }}</div>
      <el-table :data="s.charges" size="small" border>
        <el-table-column :label="t('billing.item')" prop="itemName" min-width="160" />
        <el-table-column :label="t('billing.qty')" width="70" align="right"><template #default="{ row }">{{ Number(row.qty) }}</template></el-table-column>
        <el-table-column :label="t('billing.price')" width="90" align="right"><template #default="{ row }">{{ money(row.unitPrice) }}</template></el-table-column>
        <el-table-column :label="t('billing.amount')" width="90" align="right"><template #default="{ row }">{{ money(row.amount) }}</template></el-table-column>
      </el-table>

      <el-descriptions :column="isIns ? 4 : 2" border size="small" style="margin-top: 10px">
        <el-descriptions-item :label="t('billing.total')"><b>{{ money(s.totalAmount) }}</b></el-descriptions-item>
        <template v-if="isIns">
          <el-descriptions-item :label="t('billing.fundPay')">{{ money(s.fundPay) }}</el-descriptions-item>
          <el-descriptions-item :label="t('billing.acctPay')">{{ money(s.acctPay) }}</el-descriptions-item>
        </template>
        <el-descriptions-item v-if="Number(s.discountAmount) > 0" :label="t('billing.discountAmount')">{{ money(s.discountAmount) }}</el-descriptions-item>
        <el-descriptions-item :label="t('billing.selfPay')"><b class="due">{{ money(s.selfPay) }}</b></el-descriptions-item>
      </el-descriptions>
      <div v-if="isIns" class="hint" style="margin-top: 4px">
        <el-checkbox v-model="acctUsed" :disabled="s.insSettled || settled" @change="toggleAcct">{{ t('billing.useAcct') }}</el-checkbox>
        <span style="margin-left: 8px">{{ s.insSettled ? t('billing.insSettled') : t('billing.presettle') }}</span>
      </div>

      <template v-if="!settled">
        <el-tabs v-model="method" style="margin-top: 8px">
          <el-tab-pane :label="t('billing.cash')" name="CASH" :disabled="!!pending">
            <el-form label-width="90px" @submit.prevent="payCash">
              <el-form-item :label="t('billing.due')"><span class="due big">{{ money(due) }}</span></el-form-item>
              <el-form-item :label="t('billing.received')">
                <el-input-number ref="receivedInput" v-model="received" :min="0" :precision="2" :step="1" :controls="false" style="width: 160px"
                                 @keyup.enter="payCash" />
              </el-form-item>
              <el-form-item :label="t('billing.change')"><span class="big">{{ money(change) }}</span></el-form-item>
            </el-form>
          </el-tab-pane>
          <el-tab-pane :label="t('billing.mobile')" name="MOBILE">
            <el-radio-group v-model="mobileMode" :disabled="!!pending" style="margin-bottom: 10px">
              <el-radio-button value="NATIVE">{{ t('billing.native') }}</el-radio-button>
              <el-radio-button value="MICROPAY">{{ t('billing.micropay') }}</el-radio-button>
            </el-radio-group>
            <div class="due big" style="margin-bottom: 8px">{{ t('billing.due') }} {{ money(due) }}</div>
            <div v-if="mobileMode === 'NATIVE'">
              <div v-if="pending && qr" style="text-align: center">
                <img :src="qr" alt="QR" width="200" height="200" />
                <div class="hint">{{ t('billing.waiting') }}</div>
              </div>
              <el-button v-else type="primary" :loading="busy" @click="payNative">{{ t('billing.createQr') }}</el-button>
            </div>
            <div v-else>
              <el-input v-model="authCode" :placeholder="t('billing.authCodeHint')" :disabled="!!pending || busy" clearable style="width: 320px"
                        @keyup.enter="payMicro" />
              <div v-if="pending" class="hint" style="margin-top: 6px">{{ t('billing.waiting') }}</div>
            </div>
            <div class="hint" style="margin-top: 10px">{{ t('billing.simHint') }}</div>
          </el-tab-pane>
        </el-tabs>
        <el-alert v-if="lastFailed" type="error" :closable="false" show-icon :title="`${enumLabel('payStatus', 'FAILED')}：${lastFailed.errorMsg ?? ''}`" />
      </template>

      <el-table v-if="s.payments.length" :data="s.payments" size="small" style="margin-top: 10px">
        <el-table-column :label="t('billing.method')" width="110"><template #default="{ row }">{{ payLabel(row.method, row.channel) }}</template></el-table-column>
        <el-table-column :label="t('billing.amount')" width="90" align="right"><template #default="{ row }">{{ money(row.amount) }}</template></el-table-column>
        <el-table-column :label="t('billing.received')" width="90" align="right"><template #default="{ row }">{{ money(row.received) }}</template></el-table-column>
        <el-table-column :label="t('billing.change')" width="80" align="right"><template #default="{ row }">{{ money(row.changeAmount) }}</template></el-table-column>
        <el-table-column :label="t('common.status')" width="80"><template #default="{ row }">{{ enumLabel('payStatus', row.status) }}</template></el-table-column>
        <el-table-column :label="t('billing.paidAt')"><template #default="{ row }">{{ dateTime(row.paidAt) }}</template></el-table-column>
      </el-table>
    </template>
    <template #footer>
      <template v-if="settled"><el-button type="primary" @click="close">{{ t('common.confirm') }}</el-button></template>
      <template v-else>
        <el-button @click="cancelPay">{{ t('opd.cancelPayment') }}</el-button>
        <el-button @click="close">{{ t('billing.later') }}</el-button>
        <el-button v-if="method === 'CASH'" type="primary" :loading="busy" :disabled="received == null || received < due" @click="payCash">
          {{ t('billing.payCash') }}</el-button>
      </template>
    </template>
  </el-dialog>
</template>

<style scoped>
.due { color: var(--el-color-danger); }
.big { font-size: 20px; font-weight: 600; }
</style>
