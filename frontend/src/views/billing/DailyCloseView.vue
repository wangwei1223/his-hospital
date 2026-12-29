<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { dailyCloseApi } from '@/api'
import type { CloseLine, CloseSummary, DailyClose } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useAuthStore } from '@/stores/auth'
import { useDictStore } from '@/stores/dict'
import { CLOSE_TAG, money, useBilling } from './useBilling'

/**
 * 收费日结：汇总本人上次交账后经手的收费、退费，按业务、支付方式、费用类别分列；现金与移动支付分开。
 * 单据金额与支付流水必须一致（差额为 0）才能交账；实交现金与系统现金不一致须写备注。财务确认后归档。
 */
const { t } = useI18n()
const { dateTime } = useFormat()
const { printClose, lineLabel } = useBilling()
const auth = useAuthStore()
const dict = useDictStore()
const canConfirm = computed(() => auth.has('billing:close:confirm'))

const preview = ref<CloseSummary>()
const form = reactive({ cashHanded: 0, remark: '' })
const busy = ref(false)
const q = reactive({ range: [] as string[], status: '', page: 1, size: 10 })
const rows = ref<DailyClose[]>([])
const total = ref(0)
const detail = ref<DailyClose>()
const detailVisible = ref(false)

const empty = computed(() => !preview.value || preview.value.chargeCount + preview.value.refundCount === 0)
const diffOk = computed(() => Number(preview.value?.diff ?? 0) === 0)
const cashDiff = computed(() => Math.round((form.cashHanded - Number(preview.value?.cashAmount ?? 0)) * 100) / 100)
const groupsOf = (lines: CloseLine[]) => (['BIZ', 'METHOD', 'FEE'] as const).map((g) => ({ g, rows: lines.filter((l) => l.group === g) }))

async function loadPreview() {
  preview.value = await dailyCloseApi.preview()
  form.cashHanded = Number(preview.value.cashAmount)
  form.remark = ''
}
async function load() {
  const r = await dailyCloseApi.page({ from: q.range?.[0], to: q.range?.[1], status: q.status || undefined, page: q.page, size: q.size })
  rows.value = r.records
  total.value = r.total
}

async function submit() {
  if (!preview.value) return
  if (cashDiff.value !== 0 && !form.remark.trim()) { ElMessage.warning(t('billing.cashDiffRemark', { diff: money(cashDiff.value) })); return }
  await ElMessageBox.confirm(t('billing.closeConfirm', { cash: money(form.cashHanded), mobile: money(preview.value.mobileAmount) }), t('billing.submitClose'), { type: 'warning' })
  busy.value = true
  try {
    const c = await dailyCloseApi.submit({ cashHanded: form.cashHanded, remark: form.remark.trim() || undefined })
    ElMessage.success(t('billing.closeDone', { no: c.closeNo }))
    printClose(c).catch(() => undefined)
    await Promise.all([loadPreview(), load()])
  } finally { busy.value = false }
}
async function openDetail(c: DailyClose) { detail.value = await dailyCloseApi.get(c.id); detailVisible.value = true }
async function confirm(c: DailyClose) {
  const { value } = await ElMessageBox.prompt(t('billing.confirmClosePrompt', { no: c.closeNo, name: c.cashierName }), t('billing.confirmClose'), {
    inputPlaceholder: t('common.remarks'), inputValue: '',
  })
  await dailyCloseApi.confirm(c.id, value || undefined)
  ElMessage.success(t('common.operationDone'))
  detailVisible.value = false
  load()
}

onMounted(() => { dict.load(['FEE_CATEGORY']); loadPreview(); load() })
</script>

<template>
  <div class="page">
    <div class="card" data-test="close-preview">
      <div class="head">
        <b>{{ t('billing.currentClose') }}</b>
        <span class="hint">{{ preview?.startAt ? dateTime(preview.startAt) : t('billing.sinceFirst') }} ~ {{ t('billing.now') }}</span>
        <span class="grow" />
        <el-button icon="Refresh" size="small" @click="loadPreview">{{ t('common.refresh') }}</el-button>
      </div>
      <template v-if="preview">
        <el-alert v-if="!diffOk" type="error" :closable="false" show-icon :title="t('billing.closeDiffAlert', { diff: money(preview.diff) })" />
        <el-alert v-if="preview.pendingSettlements || preview.pendingRefunds || preview.invoiceFailed" type="warning" :closable="false" show-icon
                  :title="t('billing.closeWarn', { pending: preview.pendingSettlements, refunds: preview.pendingRefunds, invoices: preview.invoiceFailed })" style="margin-top: 6px" />
        <div class="stats">
          <div class="stat"><div class="label">{{ t('billing.chargeCount') }}</div><div class="val">{{ preview.chargeCount }}</div></div>
          <div class="stat"><div class="label">{{ t('billing.refundCount') }}</div><div class="val">{{ preview.refundCount }}</div></div>
          <div class="stat"><div class="label">{{ t('billing.netTotal') }}</div><div class="val">{{ money(preview.totalAmount) }}</div></div>
          <div class="stat"><div class="label">{{ t('billing.discountAmount') }}</div><div class="val">{{ money(preview.discountAmount) }}</div></div>
          <div class="stat"><div class="label">{{ t('billing.fundPay') }}</div><div class="val">{{ money(preview.fundPay) }}</div></div>
          <div class="stat"><div class="label">{{ t('billing.acctPay') }}</div><div class="val">{{ money(preview.acctPay) }}</div></div>
          <div class="stat strong"><div class="label">{{ t('billing.cash') }}</div><div class="val" data-test="close-cash">{{ money(preview.cashAmount) }}</div></div>
          <div class="stat strong"><div class="label">{{ t('billing.mobile') }}</div><div class="val" data-test="close-mobile">{{ money(preview.mobileAmount) }}</div></div>
          <div class="stat"><div class="label">{{ t('billing.invoiceCount') }}</div><div class="val">{{ preview.invoiceCount }} / {{ preview.redCount }}</div></div>
          <div class="stat"><div class="label">{{ t('billing.diff') }}</div><div class="val" :class="{ bad: !diffOk }" data-test="close-diff">{{ money(preview.diff) }}</div></div>
        </div>
        <div class="lines">
          <el-table v-for="x in groupsOf(preview.lines)" :key="x.g" :data="x.rows" size="small" border>
            <el-table-column :label="t(`billing.lineGroup.${x.g}`)" min-width="130"><template #default="{ row }">{{ lineLabel(row.group, row.key) }}</template></el-table-column>
            <el-table-column :label="t('billing.count')" width="60" align="right" prop="count" />
            <el-table-column :label="t('billing.amount')" width="100" align="right"><template #default="{ row }">{{ money(row.amount) }}</template></el-table-column>
          </el-table>
        </div>
        <el-form inline class="submit" @submit.prevent>
          <el-form-item :label="t('billing.cashHanded')">
            <el-input-number v-model="form.cashHanded" :precision="2" :step="10" :controls="false" style="width: 140px" data-test="close-cash-handed" />
            <span v-if="cashDiff !== 0" class="bad diff">{{ t('billing.cashDiffLabel') }} {{ money(cashDiff) }}</span>
          </el-form-item>
          <el-form-item :label="t('common.remarks')" :required="cashDiff !== 0">
            <el-input v-model="form.remark" maxlength="200" style="width: 260px" />
          </el-form-item>
          <el-button type="primary" :loading="busy" :disabled="empty || !diffOk" data-test="close-submit" @click="submit">{{ t('billing.submitClose') }}</el-button>
          <span v-if="empty" class="hint">{{ t('billing.nothingToClose') }}</span>
        </el-form>
      </template>
    </div>

    <div class="card" style="margin-top: 12px">
      <div class="toolbar">
        <b>{{ t('billing.closeHistory') }}</b>
        <el-date-picker v-model="q.range" type="daterange" value-format="YYYY-MM-DD" style="width: 240px" />
        <el-select v-model="q.status" clearable :placeholder="t('common.status')" style="width: 110px">
          <el-option v-for="s in ['SUBMITTED', 'CONFIRMED']" :key="s" :value="s" :label="t(`enums.closeStatus.${s}`)" />
        </el-select>
        <el-button type="primary" icon="Search" @click="q.page = 1; load()">{{ t('common.search') }}</el-button>
      </div>
      <el-table :data="rows" size="small" border data-test="close-table">
        <el-table-column :label="t('billing.closeNo')" width="130" prop="closeNo" />
        <el-table-column :label="t('billing.cashier')" width="90" prop="cashierName" />
        <el-table-column :label="t('billing.closePeriod')" min-width="200">
          <template #default="{ row }">{{ dateTime(row.startAt) }} ~ {{ dateTime(row.endAt) }}</template>
        </el-table-column>
        <el-table-column :label="t('billing.netTotal')" width="90" align="right"><template #default="{ row }">{{ money(row.totalAmount) }}</template></el-table-column>
        <el-table-column :label="t('billing.cash')" width="90" align="right"><template #default="{ row }">{{ money(row.cashAmount) }}</template></el-table-column>
        <el-table-column :label="t('billing.mobile')" width="120" align="right"><template #default="{ row }">{{ money(row.mobileAmount) }}</template></el-table-column>
        <el-table-column :label="t('billing.cashHanded')" width="120" align="right"><template #default="{ row }">{{ money(row.cashHanded) }}</template></el-table-column>
        <el-table-column :label="t('billing.cashDiffLabel')" width="120" align="right">
          <template #default="{ row }"><span :class="{ bad: Number(row.cashDiff) !== 0 }">{{ money(row.cashDiff) }}</span></template>
        </el-table-column>
        <el-table-column :label="t('common.status')" width="100">
          <template #default="{ row }"><el-tag size="small" :type="CLOSE_TAG[row.status]">{{ t(`enums.closeStatus.${row.status}`) }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('billing.confirmedBy')" width="110" prop="confirmedName" />
        <el-table-column :label="t('common.actions')" width="160" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row)">{{ t('common.detail') }}</el-button>
            <el-button link @click="printClose(row)">{{ t('billing.print') }}</el-button>
            <el-button v-if="canConfirm && row.status === 'SUBMITTED' && row.cashierId !== auth.me?.userId" link type="success" data-test="close-confirm"
                       @click="confirm(row)">{{ t('billing.confirmClose') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination v-model:current-page="q.page" v-model:page-size="q.size" :total="total" layout="total, prev, pager, next"
                     style="margin-top: 12px" @current-change="load" />
    </div>

    <el-dialog v-model="detailVisible" :title="detail ? `${detail.closeNo} · ${detail.cashierName}` : ''" width="760px">
      <template v-if="detail">
        <el-descriptions :column="3" border size="small">
          <el-descriptions-item :label="t('billing.closePeriod')" :span="3">{{ dateTime(detail.startAt) }} ~ {{ dateTime(detail.endAt) }}</el-descriptions-item>
          <el-descriptions-item :label="t('billing.chargeCount')">{{ detail.chargeCount }}</el-descriptions-item>
          <el-descriptions-item :label="t('billing.refundCount')">{{ detail.refundCount }}</el-descriptions-item>
          <el-descriptions-item :label="t('billing.netTotal')">{{ money(detail.totalAmount) }}</el-descriptions-item>
          <el-descriptions-item :label="t('billing.fundPay')">{{ money(detail.fundPay) }}</el-descriptions-item>
          <el-descriptions-item :label="t('billing.acctPay')">{{ money(detail.acctPay) }}</el-descriptions-item>
          <el-descriptions-item :label="t('billing.discountAmount')">{{ money(detail.discountAmount) }}</el-descriptions-item>
          <el-descriptions-item :label="t('billing.cash')">{{ money(detail.cashAmount) }}</el-descriptions-item>
          <el-descriptions-item :label="t('billing.mobile')">{{ money(detail.mobileAmount) }}</el-descriptions-item>
          <el-descriptions-item :label="t('billing.invoiceCount')">{{ detail.invoiceCount }} / {{ detail.redCount }}</el-descriptions-item>
          <el-descriptions-item :label="t('billing.cashHanded')">{{ money(detail.cashHanded) }}</el-descriptions-item>
          <el-descriptions-item :label="t('billing.cashDiffLabel')">{{ money(detail.cashDiff) }}</el-descriptions-item>
          <el-descriptions-item :label="t('common.status')">{{ t(`enums.closeStatus.${detail.status}`) }}</el-descriptions-item>
          <el-descriptions-item :label="t('common.remarks')" :span="3">{{ detail.remark }}</el-descriptions-item>
          <el-descriptions-item v-if="detail.confirmedName" :label="t('billing.confirmedBy')" :span="3">
            {{ detail.confirmedName }} {{ dateTime(detail.confirmedAt) }}</el-descriptions-item>
        </el-descriptions>
        <div class="lines" style="margin-top: 12px">
          <el-table v-for="x in groupsOf(detail.lines)" :key="x.g" :data="x.rows" size="small" border>
            <el-table-column :label="t(`billing.lineGroup.${x.g}`)" min-width="130"><template #default="{ row }">{{ lineLabel(row.group, row.key) }}</template></el-table-column>
            <el-table-column :label="t('billing.count')" width="60" align="right" prop="count" />
            <el-table-column :label="t('billing.amount')" width="100" align="right"><template #default="{ row }">{{ money(row.amount) }}</template></el-table-column>
          </el-table>
        </div>
      </template>
      <template #footer>
        <el-button v-if="detail" @click="printClose(detail)">{{ t('billing.print') }}</el-button>
        <el-button v-if="detail && canConfirm && detail.status === 'SUBMITTED' && detail.cashierId !== auth.me?.userId" type="success"
                   @click="confirm(detail)">{{ t('billing.confirmClose') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.head { display: flex; align-items: center; gap: 10px; margin-bottom: 10px; }
.grow { flex: 1; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; }
.stats { display: grid; grid-template-columns: repeat(5, 1fr); gap: 8px; margin: 12px 0; }
.stat { padding: 8px 10px; border: 1px solid var(--el-border-color-lighter); border-radius: 6px; }
.stat .label { font-size: 12px; color: var(--el-text-color-secondary); }
.stat .val { font-size: 18px; font-weight: 600; margin-top: 2px; }
.stat.strong { background: var(--el-color-primary-light-9); }
.lines { display: grid; grid-template-columns: repeat(3, 1fr); gap: 10px; align-items: start; }
.submit { margin-top: 14px; }
.bad { color: var(--el-color-danger); }
.diff { margin-left: 8px; font-size: 12px; }
</style>
