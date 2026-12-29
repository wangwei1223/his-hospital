<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { simApi } from '@/api'
import type { DrillStep, SimInvoice } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import DrillSteps from './DrillSteps.vue'

/** 数电发票模拟：开具示例发票、全额红冲；查看模拟端发票及明细。 */
const { t } = useI18n()
const { dateTime } = useFormat()
const buyer = ref({ buyerType: 'PERSON', buyerName: '', buyerTaxNo: '' })
const red = ref({ invoiceNo: '', reason: '' })
const steps = ref<DrillStep[]>([])
const busy = ref(false)
const invoices = ref<SimInvoice[]>([])
const detail = ref<SimInvoice>()
const show = ref(false)

async function run(path: string, body: object) {
  busy.value = true
  try { steps.value = await simApi.drill(path, body) } finally { busy.value = false }
  load()
  return steps.value
}
async function issue() {
  const r = await run('einv/issue', buyer.value)
  const inv = r[0]?.result as { invoiceNo?: string } | undefined
  if (inv?.invoiceNo) red.value.invoiceNo = inv.invoiceNo
}
async function redIssue() { await run('einv/red', red.value) }
async function load() { invoices.value = await simApi.invoices() }
async function open(row: SimInvoice) { detail.value = await simApi.invoice(row.id); show.value = true }
interface Item { name: string; unit?: string; qty: number; price: number; amount: number; tax_rate?: number }
const items = computed<Item[]>(() => { try { return JSON.parse(detail.value?.itemsJson ?? '[]') } catch { return [] } })
onMounted(load)
</script>

<template>
  <div>
    <el-alert type="info" :closable="false" show-icon :title="t('ext.drillHint')" class="hint" />
    <el-form label-width="110px" size="small">
      <el-form-item :label="t('ext.einv.buyer')">
        <el-radio-group v-model="buyer.buyerType">
          <el-radio value="PERSON">{{ t('ext.einv.person') }}</el-radio>
          <el-radio value="ORG">{{ t('ext.einv.org') }}</el-radio>
        </el-radio-group>
        <el-input v-model="buyer.buyerName" :placeholder="t('ext.einv.buyerName')" style="width: 200px; margin-left: 12px" />
        <el-input v-if="buyer.buyerType === 'ORG'" v-model="buyer.buyerTaxNo" :placeholder="t('ext.einv.taxNo')" style="width: 200px; margin-left: 8px" />
        <el-button type="primary" :loading="busy" style="margin-left: 8px" @click="issue">{{ t('ext.einv.issue') }}</el-button>
      </el-form-item>
      <el-form-item><span class="tip">{{ t('ext.einv.sampleHint') }}</span></el-form-item>
      <el-form-item :label="t('ext.einv.red')">
        <el-input v-model="red.invoiceNo" :placeholder="t('ext.einv.invoiceNo')" style="width: 220px" />
        <el-input v-model="red.reason" :placeholder="t('ext.einv.reason')" style="width: 200px; margin-left: 8px" />
        <el-button type="danger" plain :loading="busy" style="margin-left: 8px" @click="redIssue">{{ t('ext.einv.redIssue') }}</el-button>
      </el-form-item>
    </el-form>
    <DrillSteps :steps="steps" />
    <el-divider content-position="left">{{ t('ext.einv.invoices') }}</el-divider>
    <el-table :data="invoices" size="small" border max-height="460" @row-dblclick="open">
      <el-table-column :label="t('ext.time')" width="160"><template #default="{ row }">{{ dateTime(row.issuedAt) }}</template></el-table-column>
      <el-table-column prop="invoiceNo" :label="t('ext.einv.invoiceNo')" width="200" />
      <el-table-column :label="t('ext.einv.type')" width="80">
        <template #default="{ row }"><el-tag size="small" :type="row.invoiceType === 'RED' ? 'danger' : ''">{{ t(`ext.einv.typeName.${row.invoiceType}`) }}</el-tag></template>
      </el-table-column>
      <el-table-column :label="t('common.status')" width="90"><template #default="{ row }">{{ t(`ext.einv.status.${row.status}`) }}</template></el-table-column>
      <el-table-column prop="buyerName" :label="t('ext.einv.buyerName')" min-width="140" />
      <el-table-column prop="totalAmount" :label="t('ext.einv.total')" width="100" align="right" />
      <el-table-column prop="origInvoiceNo" :label="t('ext.einv.orig')" width="200" />
      <el-table-column :label="t('common.actions')" width="80">
        <template #default="{ row }"><el-button link type="primary" @click="open(row)">{{ t('ext.view') }}</el-button></template>
      </el-table-column>
    </el-table>
    <el-dialog v-model="show" :title="detail?.invoiceNo" width="640px">
      <template v-if="detail">
        <el-descriptions :column="2" size="small" border>
          <el-descriptions-item :label="t('ext.einv.buyerName')">{{ detail.buyerName }}</el-descriptions-item>
          <el-descriptions-item :label="t('ext.einv.taxNo')">{{ detail.buyerTaxNo }}</el-descriptions-item>
          <el-descriptions-item :label="t('ext.einv.total')">{{ detail.totalAmount }}</el-descriptions-item>
          <el-descriptions-item :label="t('ext.einv.tax')">{{ detail.taxAmount }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.redReason" :label="t('ext.einv.reason')" :span="2">{{ detail.redReason }}</el-descriptions-item>
        </el-descriptions>
        <el-table :data="items" size="small" border style="margin-top: 12px">
          <el-table-column prop="name" :label="t('ext.einv.itemName')" min-width="180" />
          <el-table-column prop="unit" :label="t('ext.einv.unit')" width="60" />
          <el-table-column prop="qty" :label="t('ext.einv.qty')" width="70" align="right" />
          <el-table-column prop="price" :label="t('ext.einv.price')" width="80" align="right" />
          <el-table-column prop="amount" :label="t('ext.einv.amount')" width="90" align="right" />
          <el-table-column :label="t('ext.einv.taxRate')" width="80"><template #default="{ row }">{{ Number(row.tax_rate) === 0 ? t('ext.einv.exempt') : row.tax_rate }}</template></el-table-column>
        </el-table>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.hint { margin-bottom: 12px; }
.tip { color: var(--el-text-color-secondary); font-size: 12px; }
</style>
