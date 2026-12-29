<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { billingApi } from '@/api'
import type { SettlementRow } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useAuthStore } from '@/stores/auth'
import { today } from '@/views/opd/useOpd'
import SettlementDrawer from './SettlementDrawer.vue'
import { INVOICE_TAG, SETTLE_TAG, money, useBilling } from './useBilling'

/** 结算查询：收费员看自己经手的，财务 / 院领导看全部；详情里可补打、申请退费、重试发票与退款。 */
const { t } = useI18n()
const { enumLabel, dateTime } = useFormat()
const auth = useAuthStore()
const { statusLabel } = useBilling()
const all = auth.has('billing:settlement:all')

const BIZ = ['REGISTER', 'OUTPATIENT', 'DEPOSIT']
const STATUS = ['PENDING', 'SETTLED', 'PARTIAL', 'REFUNDING', 'REFUNDED', 'CANCELLED']
const q = reactive({ range: [today(), today()] as [string, string], keyword: '', bizType: '', kind: '', status: '', page: 1, size: 20 })
const rows = ref<SettlementRow[]>([])
const total = ref(0)
const loading = ref(false)
const drawer = ref<InstanceType<typeof SettlementDrawer>>()

async function load() {
  loading.value = true
  try {
    const r = await billingApi.page({ from: q.range?.[0], to: q.range?.[1], keyword: q.keyword || undefined, bizType: q.bizType || undefined,
      kind: q.kind || undefined, status: q.status || undefined, page: q.page, size: q.size })
    rows.value = r.records
    total.value = r.total
  } finally { loading.value = false }
}
function search() { q.page = 1; load() }

onMounted(load)
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-date-picker v-model="q.range" type="daterange" value-format="YYYY-MM-DD" style="width: 240px" />
        <el-select v-model="q.bizType" clearable :placeholder="t('billing.bizType')" style="width: 120px">
          <el-option v-for="b in BIZ" :key="b" :value="b" :label="enumLabel('bizType', b)" />
        </el-select>
        <el-select v-model="q.kind" clearable :placeholder="t('billing.kind')" style="width: 110px">
          <el-option v-for="k in ['CHARGE', 'REFUND']" :key="k" :value="k" :label="enumLabel('settleKind', k)" />
        </el-select>
        <el-select v-model="q.status" clearable :placeholder="t('common.status')" style="width: 120px">
          <el-option v-for="s in STATUS" :key="s" :value="s" :label="enumLabel('settleStatus', s)" />
        </el-select>
        <el-input v-model="q.keyword" clearable :placeholder="t('billing.searchHint')" style="width: 260px" @keyup.enter="search" />
        <el-button type="primary" icon="Search" @click="search">{{ t('common.search') }}</el-button>
        <span class="hint">{{ all ? t('billing.scopeAll') : t('billing.scopeMine') }}</span>
      </div>
      <el-table v-loading="loading" :data="rows" size="small" border data-test="settle-table" @row-dblclick="(r: SettlementRow) => drawer?.open(r.id, r.patientName ?? '')">
        <el-table-column :label="t('billing.settleNo')" width="130">
          <template #default="{ row }"><el-link type="primary" @click="drawer?.open(row.id, row.patientName ?? '')">{{ row.settleNo }}</el-link></template>
        </el-table-column>
        <el-table-column :label="t('opd.patient')" min-width="140">
          <template #default="{ row }">{{ row.patientName }} <span class="hint">{{ row.patientNo }}</span></template>
        </el-table-column>
        <el-table-column :label="t('billing.bizType')" width="100"><template #default="{ row }">{{ enumLabel('bizType', row.bizType) }}</template></el-table-column>
        <el-table-column :label="t('billing.kind')" width="70"><template #default="{ row }">{{ enumLabel('settleKind', row.kind) }}</template></el-table-column>
        <el-table-column :label="t('opd.settleType')" width="70"><template #default="{ row }">{{ enumLabel('settleType', row.settleType) }}</template></el-table-column>
        <el-table-column :label="t('billing.total')" width="90" align="right"><template #default="{ row }">{{ money(row.totalAmount) }}</template></el-table-column>
        <el-table-column :label="t('billing.discountAmount')" width="80" align="right"><template #default="{ row }">{{ Number(row.discountAmount) ? money(row.discountAmount) : '' }}</template></el-table-column>
        <el-table-column :label="t('billing.insurancePay')" width="90" align="right"><template #default="{ row }">{{ money(row.insurancePay) }}</template></el-table-column>
        <el-table-column :label="t('billing.selfPay')" width="110" align="right" show-overflow-tooltip><template #default="{ row }">{{ money(row.selfPay) }}</template></el-table-column>
        <el-table-column :label="t('common.status')" width="120">
          <template #default="{ row }"><el-tag size="small" :type="SETTLE_TAG[row.status] ?? 'info'">{{ statusLabel(row) }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('billing.invoiceNo')" min-width="170">
          <template #default="{ row }">
            <span>{{ row.invoiceNo }}</span>
            <el-tag v-if="row.invoiceStatus && row.invoiceStatus !== 'ISSUED'" size="small" :type="INVOICE_TAG[row.invoiceStatus]" style="margin-left: 4px">
              {{ enumLabel('invoiceStatus', row.invoiceStatus) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('billing.cashier')" width="80" prop="cashierName" />
        <el-table-column :label="t('billing.settleTime')" width="150"><template #default="{ row }">{{ dateTime(row.settledAt ?? row.createdAt) }}</template></el-table-column>
        <el-table-column :label="t('billing.closed')" width="70" align="center">
          <template #default="{ row }"><el-icon v-if="row.dailyCloseId" color="var(--el-color-success)"><Check /></el-icon></template>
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
