<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import dayjs from 'dayjs'
import { simApi } from '@/api'
import type { DrillStep, SimPayOrder, SimPayRefund } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import DrillSteps from './DrillSteps.vue'

/** 支付模拟：下单/查询/关单/退款/对账单演练；模拟端订单列表上可模拟患者完成支付或支付失败。金额单位：模拟端为分。 */
const { t } = useI18n()
const { dateTime } = useFormat()
const mode = ref<'NATIVE' | 'MICROPAY'>('NATIVE')
const amount = ref(0.01)
const authCode = ref('134567890123456789')
const outTradeNo = ref('')
const refundAmount = ref(0.01)
const billDate = ref(dayjs().format('YYYY-MM-DD'))
const steps = ref<DrillStep[]>([])
const busy = ref(false)
const orders = ref<SimPayOrder[]>([])
const refunds = ref<SimPayRefund[]>([])

async function run(path: string, body?: object, params?: Record<string, string>) {
  busy.value = true
  try { steps.value = await simApi.drill(path, body, params) } finally { busy.value = false }
  load()
  return steps.value
}
async function create() {
  const r = await run('pay/create', { mode: mode.value, amount: amount.value.toFixed(2), authCode: authCode.value })
  const o = r[0]?.result as { outTradeNo?: string } | undefined
  if (o?.outTradeNo) outTradeNo.value = o.outTradeNo
}
const need = () => { if (!outTradeNo.value) { ElMessage.warning(t('ext.pay.needOrder')); return false } return true }
async function query() { if (need()) await run('pay/query', undefined, { outTradeNo: outTradeNo.value }) }
async function close() { if (need()) await run('pay/close', undefined, { outTradeNo: outTradeNo.value }) }
async function refund() { if (need()) await run('pay/refund', { outTradeNo: outTradeNo.value, amount: refundAmount.value.toFixed(2) }) }
async function bill() { await run('pay/bill', undefined, { date: billDate.value }) }

async function load() {
  ;[orders.value, refunds.value] = await Promise.all([simApi.payOrders(), simApi.payRefunds()])
}
async function simPay(o: SimPayOrder, channel: string) {
  await simApi.simulatePay(o.tradeNo, channel)
  ElMessage.success(t('common.operationDone'))
  setTimeout(load, 1500)
}
async function simFail(o: SimPayOrder) {
  await simApi.simulateFail(o.tradeNo)
  load()
}
const yuan = (fen: string | number) => (Number(fen) / 100).toFixed(2)
const stateType = (s: string) => ({ SUCCESS: 'success', REFUND: 'info', PAYERROR: 'danger', CLOSED: 'info', USERPAYING: 'warning' } as Record<string, string>)[s] ?? ''
const timer = window.setInterval(() => { if (orders.value.some((o) => ['NOTPAY', 'USERPAYING'].includes(o.state) || o.notifyStatus === 'PENDING')) load() }, 3000)
onUnmounted(() => window.clearInterval(timer))
onMounted(load)
</script>

<template>
  <div>
    <el-alert type="info" :closable="false" show-icon :title="t('ext.drillHint')" class="hint" />
    <el-form label-width="110px" size="small">
      <el-form-item :label="t('ext.pay.mode')">
        <el-radio-group v-model="mode">
          <el-radio-button value="NATIVE">{{ t('ext.pay.native') }}</el-radio-button>
          <el-radio-button value="MICROPAY">{{ t('ext.pay.micropay') }}</el-radio-button>
        </el-radio-group>
      </el-form-item>
      <el-form-item :label="t('ext.pay.amount')">
        <el-input-number v-model="amount" :min="0.01" :precision="2" :step="1" controls-position="right" />
        <template v-if="mode === 'MICROPAY'">
          <el-input v-model="authCode" :placeholder="t('ext.pay.authCode')" style="width: 220px; margin-left: 8px" />
        </template>
        <el-button type="primary" :loading="busy" style="margin-left: 8px" @click="create">{{ t('ext.pay.create') }}</el-button>
      </el-form-item>
      <el-form-item v-if="mode === 'MICROPAY'"><span class="tip">{{ t('ext.pay.authCodeRules') }}</span></el-form-item>
      <el-form-item :label="t('ext.pay.outTradeNo')">
        <el-input v-model="outTradeNo" style="width: 220px" />
        <el-button :loading="busy" style="margin-left: 8px" @click="query">{{ t('ext.pay.query') }}</el-button>
        <el-button :loading="busy" @click="close">{{ t('ext.pay.close') }}</el-button>
        <el-input-number v-model="refundAmount" :min="0.01" :precision="2" :controls="false" style="width: 90px; margin-left: 16px" />
        <el-button :loading="busy" @click="refund">{{ t('ext.pay.refund') }}</el-button>
      </el-form-item>
      <el-form-item :label="t('ext.pay.bill')">
        <el-date-picker v-model="billDate" value-format="YYYY-MM-DD" style="width: 140px" />
        <el-button :loading="busy" style="margin-left: 8px" @click="bill">{{ t('ext.pay.downloadBill') }}</el-button>
      </el-form-item>
    </el-form>
    <DrillSteps :steps="steps" />

    <el-divider content-position="left">{{ t('ext.pay.orders') }}</el-divider>
    <div class="bar"><span class="tip">{{ t('ext.pay.ordersHint') }}</span><el-button size="small" @click="load">{{ t('ext.refresh') }}</el-button></div>
    <el-table :data="orders" size="small" border max-height="420">
      <el-table-column :label="t('ext.time')" width="160"><template #default="{ row }">{{ dateTime(row.createdAt) }}</template></el-table-column>
      <el-table-column prop="outTradeNo" :label="t('ext.pay.outTradeNo')" width="180" />
      <el-table-column :label="t('ext.pay.mode')" width="90"><template #default="{ row }">{{ row.tradeType === 'NATIVE' ? t('ext.pay.native') : t('ext.pay.micropay') }}</template></el-table-column>
      <el-table-column :label="t('ext.pay.channel')" width="90"><template #default="{ row }">{{ row.channel ? t(`ext.pay.ch.${row.channel}`) : '' }}</template></el-table-column>
      <el-table-column :label="t('ext.pay.amount')" width="90" align="right"><template #default="{ row }">{{ yuan(row.totalFee) }}</template></el-table-column>
      <el-table-column :label="t('ext.pay.refunded')" width="90" align="right"><template #default="{ row }">{{ yuan(row.refundFeeTotal) }}</template></el-table-column>
      <el-table-column :label="t('common.status')" width="110">
        <template #default="{ row }"><el-tag size="small" :type="stateType(row.state)">{{ t(`ext.pay.state.${row.state}`) }}</el-tag></template>
      </el-table-column>
      <el-table-column :label="t('ext.pay.notify')" width="110"><template #default="{ row }">{{ t(`ext.pay.notifyStatus.${row.notifyStatus}`) }} ({{ row.notifyCount }})</template></el-table-column>
      <el-table-column :label="t('common.actions')" min-width="200">
        <template #default="{ row }">
          <template v-if="row.state === 'NOTPAY' || row.state === 'USERPAYING'">
            <el-button link type="success" @click="simPay(row, 'WECHAT')">{{ t('ext.pay.simWechat') }}</el-button>
            <el-button link type="success" @click="simPay(row, 'ALIPAY')">{{ t('ext.pay.simAlipay') }}</el-button>
            <el-button link type="danger" @click="simFail(row)">{{ t('ext.pay.simFail') }}</el-button>
          </template>
          <el-button v-else link type="primary" @click="outTradeNo = row.outTradeNo">{{ t('ext.pay.select') }}</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-divider content-position="left">{{ t('ext.pay.refunds') }}</el-divider>
    <el-table :data="refunds" size="small" border max-height="300">
      <el-table-column :label="t('ext.time')" width="160"><template #default="{ row }">{{ dateTime(row.refundedAt) }}</template></el-table-column>
      <el-table-column prop="outRefundNo" :label="t('ext.pay.outRefundNo')" width="200" />
      <el-table-column prop="outTradeNo" :label="t('ext.pay.outTradeNo')" width="180" />
      <el-table-column :label="t('ext.pay.amount')" width="90" align="right"><template #default="{ row }">{{ yuan(row.refundFee) }}</template></el-table-column>
      <el-table-column prop="status" :label="t('common.status')" />
    </el-table>
  </div>
</template>

<style scoped>
.hint { margin-bottom: 12px; }
.tip { color: var(--el-text-color-secondary); font-size: 12px; }
.bar { display: flex; justify-content: space-between; align-items: center; margin-bottom: 8px; }
</style>
