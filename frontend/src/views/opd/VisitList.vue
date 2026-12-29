<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { opdApi, orgApi } from '@/api'
import type { Dept, OpdVisit, RegResult, VisitStatus } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useDictStore } from '@/stores/dict'
import { useAuthStore } from '@/stores/auth'
import PaymentDialog from './PaymentDialog.vue'
import { money, today, useOpd, notSeen } from './useOpd'

/** 挂号查询：按日期、科室、状态查预约与挂号记录；退号、取消预约、继续缴费、补打。 */
const { t } = useI18n()
const { dictLabel, enumLabel, payLabel, dateTime, age } = useFormat()
const { ln } = useLocaleName()
const { doctorName, deptName, slotTime, printSlip } = useOpd()
const dict = useDictStore()
const auth = useAuthStore()
const canRegister = computed(() => auth.has('opd:register'))
const canAppoint = computed(() => auth.has('opd:appoint') || canRegister.value)

const STATUSES: VisitStatus[] = ['BOOKED', 'PAYING', 'REGISTERED', 'WAITING', 'CALLED', 'MISSED', 'CANCELLED', 'NO_SHOW']
const q = reactive({ range: [today(), today()] as [string, string], deptId: undefined as string | undefined, status: '', keyword: '', page: 1, size: 20 })
const rows = ref<OpdVisit[]>([])
const total = ref(0)
const depts = ref<Dept[]>([])
const loading = ref(false)

async function load() {
  loading.value = true
  try {
    const r = await opdApi.visits({ dateFrom: q.range?.[0], dateTo: q.range?.[1], deptId: q.deptId, status: q.status || undefined,
      keyword: q.keyword || undefined, page: q.page, size: q.size })
    rows.value = r.records
    total.value = r.total
  } finally { loading.value = false }
}
function search() { q.page = 1; load() }

const detail = ref<RegResult>()
const detailVisible = ref(false)
async function openDetail(v: OpdVisit) { detail.value = await opdApi.visit(v.id); detailVisible.value = true }

async function cancelVisit(v: OpdVisit) {
  const { value } = await ElMessageBox.prompt(t('opd.cancelConfirm', { name: v.patientName, amount: money(v.totalAmount) }), t('opd.cancelVisit'), {
    inputPlaceholder: t('opd.cancelReason'), inputValidator: (x: string) => !!x?.trim() || t('common.required', { field: t('opd.cancelReason') }), type: 'warning',
  })
  const r = await opdApi.cancel(v.id, value)
  const methods = [...new Set(r.settlement?.payments.filter((p) => p.status === 'SUCCESS').map((p) => payLabel(p.method, p.channel)))].join('、')
  ElMessage.success(t('opd.cancelledOk', { amount: money(Math.abs(Number(r.settlement?.totalAmount ?? 0))), method: methods }))
  load()
}
async function cancelBooking(v: OpdVisit) {
  const { value } = await ElMessageBox.prompt(t('opd.cancelBookingReason'), t('opd.cancelBooking'), { inputValue: '' })
  await opdApi.cancelBooking(v.id, value)
  ElMessage.success(t('common.operationDone'))
  load()
}

const pay = ref<InstanceType<typeof PaymentDialog>>()
let paying: OpdVisit | undefined
function continuePay(v: OpdVisit) { paying = v; if (v.settlementId) pay.value?.open(v.settlementId, `${v.patientName} · ${deptName(v)}`) }
async function onPaid() { if (paying) { const r = await opdApi.visit(paying.id); await printSlip(r.visit) } load() }
async function onCancelPay() { if (paying) await opdApi.cancelPayment(paying.id); load() }

const statusType = (s: string) => ({ BOOKED: 'primary', PAYING: 'warning', REGISTERED: 'success', CANCELLED: 'info', NO_SHOW: 'danger' } as Record<string, string>)[s] ?? 'info'

onMounted(async () => {
  dict.load(['GENDER'])
  depts.value = (await orgApi.depts({})).filter((d) => d.outpatient === 1)
  load()
})
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-date-picker v-model="q.range" type="daterange" value-format="YYYY-MM-DD" style="width: 240px" />
        <el-select v-model="q.deptId" clearable filterable :placeholder="t('opd.allDepts')" style="width: 150px">
          <el-option v-for="d in depts" :key="d.id" :value="d.id" :label="ln(d)" />
        </el-select>
        <el-select v-model="q.status" clearable :placeholder="t('common.status')" style="width: 120px">
          <el-option v-for="s in STATUSES" :key="s" :value="s" :label="enumLabel('visitStatus', s)" />
        </el-select>
        <el-input v-model="q.keyword" clearable :placeholder="`${t('opd.visitNo')} / ${t('opd.searchPatient')}`" style="width: 300px" @keyup.enter="search" />
        <el-button type="primary" icon="Search" @click="search">{{ t('common.search') }}</el-button>
      </div>
      <el-table v-loading="loading" :data="rows" size="small" border>
        <el-table-column :label="t('opd.visitNo')" prop="visitNo" width="130" />
        <el-table-column :label="t('opd.visitTime')" width="150"><template #default="{ row }">{{ row.visitDate }} {{ slotTime(row) }}</template></el-table-column>
        <el-table-column :label="t('opd.queueNo')" width="60" align="center"><template #default="{ row }">{{ notSeen(row.status) ? row.queueNo : '' }}</template></el-table-column>
        <el-table-column :label="t('opd.patient')" min-width="150">
          <template #default="{ row }">{{ row.patientName }} <span class="hint">{{ dictLabel('GENDER', row.genderCode) }} {{ age(row.age) }} {{ row.patientNo }}</span></template>
        </el-table-column>
        <el-table-column :label="t('opd.dept')" width="100"><template #default="{ row }">{{ deptName(row) }}</template></el-table-column>
        <el-table-column :label="t('opd.doctor')" width="110"><template #default="{ row }">{{ doctorName(row) }}</template></el-table-column>
        <el-table-column :label="t('opd.clinicType')" width="100"><template #default="{ row }">{{ enumLabel('clinicType', row.clinicType) }}</template></el-table-column>
        <el-table-column :label="t('opd.settleType')" width="80"><template #default="{ row }">{{ enumLabel('settleType', row.settleType) }}</template></el-table-column>
        <el-table-column :label="t('billing.amount')" width="80" align="right"><template #default="{ row }">{{ money(row.totalAmount) }}</template></el-table-column>
        <el-table-column :label="t('common.status')" width="100">
          <template #default="{ row }">
            <el-tag :type="statusType(row.status)" size="small">{{ enumLabel('visitStatus', row.status) }}</el-tag>
            <el-tag v-if="row.booked" size="small" effect="plain" style="margin-left: 2px">{{ t('opd.bookedFlag') }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('opd.source')" width="70"><template #default="{ row }">{{ enumLabel('visitSource', row.source) }}</template></el-table-column>
        <el-table-column :label="t('common.actions')" width="200" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row)">{{ t('common.detail') }}</el-button>
            <template v-if="canRegister">
              <el-button v-if="row.status === 'PAYING'" link type="primary" @click="continuePay(row)">{{ t('opd.continuePay') }}</el-button>
              <el-button v-if="notSeen(row.status)" link @click="printSlip(row)">{{ t('opd.reprint') }}</el-button>
              <el-button v-if="notSeen(row.status)" link type="danger" @click="cancelVisit(row)">{{ t('opd.cancelVisit') }}</el-button>
            </template>
            <el-button v-if="canAppoint && row.status === 'BOOKED'" link type="danger" @click="cancelBooking(row)">{{ t('opd.cancelBooking') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination v-model:current-page="q.page" v-model:page-size="q.size" :total="total" layout="total, sizes, prev, pager, next"
                     style="margin-top: 12px" @current-change="load" @size-change="search" />
    </div>

    <el-drawer v-model="detailVisible" :title="detail ? `${detail.visit.visitNo} · ${detail.visit.patientName}` : ''" size="560px">
      <template v-if="detail">
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item :label="t('opd.visitTime')">{{ detail.visit.visitDate }} {{ slotTime(detail.visit) }}</el-descriptions-item>
          <el-descriptions-item :label="t('opd.queueNo')">{{ detail.visit.queueNo }}</el-descriptions-item>
          <el-descriptions-item :label="t('opd.dept')">{{ deptName(detail.visit) }}</el-descriptions-item>
          <el-descriptions-item :label="t('opd.doctor')">{{ doctorName(detail.visit) }}</el-descriptions-item>
          <el-descriptions-item :label="t('opd.clinicType')">{{ enumLabel('clinicType', detail.visit.clinicType) }}</el-descriptions-item>
          <el-descriptions-item :label="t('common.status')">{{ enumLabel('visitStatus', detail.visit.status) }}</el-descriptions-item>
          <el-descriptions-item :label="t('opd.source')">{{ enumLabel('visitSource', detail.visit.source) }}</el-descriptions-item>
          <el-descriptions-item :label="t('opd.settleType')">{{ enumLabel('settleType', detail.visit.settleType) }}</el-descriptions-item>
          <el-descriptions-item :label="t('common.createdAt')">{{ dateTime(detail.visit.createdAt) }}</el-descriptions-item>
          <el-descriptions-item :label="t('billing.settleTime')">{{ dateTime(detail.visit.registeredAt) }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.visit.cancelledAt" :label="t('opd.cancelReason')" :span="2">
            {{ dateTime(detail.visit.cancelledAt) }} {{ detail.visit.cancelReason }}
          </el-descriptions-item>
        </el-descriptions>
        <template v-if="detail.settlement">
          <div class="sub">{{ t('billing.settleNo') }} {{ detail.settlement.settleNo }} · {{ enumLabel('settleStatus', detail.settlement.status) }}</div>
          <el-descriptions :column="2" border size="small">
            <el-descriptions-item :label="t('billing.total')">{{ money(detail.settlement.totalAmount) }}</el-descriptions-item>
            <el-descriptions-item :label="t('billing.fundPay')">{{ money(detail.settlement.fundPay) }}</el-descriptions-item>
            <el-descriptions-item :label="t('billing.acctPay')">{{ money(detail.settlement.acctPay) }}</el-descriptions-item>
            <el-descriptions-item :label="t('billing.selfPay')">{{ money(detail.settlement.selfPay) }}</el-descriptions-item>
            <el-descriptions-item :label="t('billing.cashier')">{{ detail.settlement.cashierName }}</el-descriptions-item>
            <el-descriptions-item :label="t('billing.settleTime')">{{ dateTime(detail.settlement.settledAt) }}</el-descriptions-item>
          </el-descriptions>
          <div class="sub">{{ t('billing.payments') }}</div>
          <el-table :data="detail.settlement.payments" size="small">
            <el-table-column :label="t('billing.method')" width="100"><template #default="{ row }">{{ payLabel(row.method, row.channel) }}</template></el-table-column>
            <el-table-column :label="t('billing.amount')" width="80" align="right"><template #default="{ row }">{{ money(row.amount) }}</template></el-table-column>
            <el-table-column :label="t('common.status')" width="80"><template #default="{ row }">{{ enumLabel('payStatus', row.status) }}</template></el-table-column>
            <el-table-column :label="t('billing.paidAt')"><template #default="{ row }">{{ dateTime(row.paidAt) }}</template></el-table-column>
          </el-table>
        </template>
      </template>
    </el-drawer>

    <PaymentDialog ref="pay" @paid="onPaid" @cancel="onCancelPay" @closed="load" />
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 12px; flex-wrap: wrap; }
.sub { margin: 14px 0 6px; font-weight: 600; }
</style>
