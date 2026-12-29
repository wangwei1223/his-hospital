<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import dayjs from 'dayjs'
import { emgApi } from '@/api'
import type { EmgSentBatch, EmgSummary, EmgSyncLog, EmgSyncStatus, EmgUploadOutcome, EmgUploadRow } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useAuthStore } from '@/stores/auth'

/**
 * 同步与上传（EMG-01 / EMG-03 / EMG-04）：
 * - 定时从主系统拉取字典、价格、患者主索引、号源、药房库存与账号；可手工"立即同步"。
 * - 网络恢复后由操作员勾选收费单上传；主系统按单据摘要去重，已上传的单不能再改。
 * - 应急汇总按收费员 × 支付方式统计，随每次上传一并申报，主系统据此对账。
 */
const { t } = useI18n()
/** 拼接枚举键；值为空（表格列初始化时 row 为空对象）返回空串，避免缺键告警。 */
const tv = (prefix: string, v?: string | null) => (v ? t(prefix + v) : '')
const { dateTime } = useFormat()
const auth = useAuthStore()
const tab = ref<'upload' | 'history' | 'summary' | 'logs'>('upload')

const status = ref<EmgSyncStatus>()
const syncing = ref(false)
async function loadStatus() { status.value = await emgApi.status() }
async function syncNow() {
  syncing.value = true
  try {
    await emgApi.sync()
    ElMessage.success(t('emg.synced'))
  } finally {
    syncing.value = false
    await loadStatus()
    if (tab.value === 'logs') loadLogs()
  }
}
// 形如 depts=33,staff=60,items=812,...
const counts = computed(() => {
  const s = status.value?.lastCounts
  if (!s) return null
  return Object.fromEntries(s.split(',').map((kv) => kv.split('=')).filter((p) => p.length === 2).map(([k, v]) => [k!.trim(), v!.trim()]))
})

// ---------------------------------------------------------------- 上传
const pending = ref<EmgUploadRow[]>([])
const selected = ref<EmgUploadRow[]>([])
const uploading = ref(false)
const outcome = ref<EmgUploadOutcome | null>(null)
const selTotal = computed(() => selected.value.reduce((s, r) => s + (r.status === 'PAID' ? Number(r.total) : 0), 0))
async function loadPending() { pending.value = await emgApi.pending(); selected.value = [] }
async function upload() {
  if (!selected.value.length) { ElMessage.warning(t('emg.selectBills')); return }
  await ElMessageBox.confirm(t('emg.uploadConfirm', { n: selected.value.length }), t('common.confirmTitle'), { type: 'warning' })
  uploading.value = true
  try {
    outcome.value = await emgApi.upload(selected.value.map((r) => r.id))
    ElMessage.success(t('emg.uploaded', { batchNo: outcome.value.batchNo, n: outcome.value.uploaded }))
    await loadPending()
  } finally { uploading.value = false; loadStatus() }
}

// ---------------------------------------------------------------- 历史 / 汇总 / 日志
const sent = ref<EmgSentBatch[]>([])
async function loadSent() { sent.value = await emgApi.sent() }
const range = ref<[string, string]>([dayjs().subtract(6, 'day').format('YYYY-MM-DD'), dayjs().format('YYYY-MM-DD')])
const summary = ref<EmgSummary>()
async function loadSummary() { summary.value = await emgApi.summary(range.value?.[0], range.value?.[1]) }
const logs = ref<EmgSyncLog[]>([])
async function loadLogs() { logs.value = await emgApi.localLogs() }

function onTab(name: string | number) {
  if (name === 'upload') loadPending()
  else if (name === 'history') loadSent()
  else if (name === 'summary') loadSummary()
  else loadLogs()
}

onMounted(async () => { await Promise.all([loadStatus(), loadPending()]) })
const money = (v: number | null | undefined) => Number(v ?? 0).toFixed(2)
const okText = (v: number | boolean) => (v === true || v === 1 ? t('emg.ok') : t('emg.fail'))
</script>

<template>
  <div class="page">
    <div class="card" data-test="emg-status">
      <div class="status-head">
        <span class="sec-title">{{ t('emg.syncStatus') }}</span>
        <el-button type="primary" :loading="syncing || status?.syncing" :disabled="!auth.has('emg:local:upload')" data-test="emg-sync" @click="syncNow">{{ t('emg.syncNow') }}</el-button>
        <el-button @click="loadStatus">{{ t('common.refresh') }}</el-button>
      </div>
      <el-descriptions v-if="status" :column="3" border size="small">
        <el-descriptions-item :label="t('emg.f.serverCode')">{{ status.serverCode }}</el-descriptions-item>
        <el-descriptions-item :label="t('emg.f.mainUrl')">{{ status.mainUrl || t('emg.notSet') }}</el-descriptions-item>
        <el-descriptions-item :label="t('emg.f.key')">
          <el-tag size="small" :type="status.keyReady ? 'success' : 'danger'">{{ status.keyReady ? t('emg.keyReady') : t('emg.notSet') }}</el-tag>
        </el-descriptions-item>
        <el-descriptions-item :label="t('emg.f.snapshotAt')">{{ dateTime(status.snapshotAt) || '—' }}</el-descriptions-item>
        <el-descriptions-item :label="t('emg.f.lastOkAt')">{{ dateTime(status.lastOkAt) || '—' }}</el-descriptions-item>
        <el-descriptions-item :label="t('emg.f.syncEvery')">{{ t('emg.minutes', { n: status.syncMinutes }) }}</el-descriptions-item>
        <el-descriptions-item v-if="counts" :label="t('emg.f.counts')" :span="3">
          <span v-for="(v, k) in counts" :key="k" class="cnt">{{ tv('emg.count.', k) }} {{ v }}</span>
        </el-descriptions-item>
        <el-descriptions-item v-if="status.lastError" :label="t('emg.f.lastError')" :span="3">
          <span class="err">{{ dateTime(status.lastFailAt) }} {{ status.lastError }}</span>
        </el-descriptions-item>
      </el-descriptions>
    </div>
    <div class="card">
      <el-tabs v-model="tab" @tab-change="onTab">
        <el-tab-pane :label="t('emg.tabUpload')" name="upload">
          <div class="bar2">
            <el-button type="primary" :loading="uploading" :disabled="!selected.length" data-test="emg-upload" @click="upload">{{ t('emg.doUpload', { n: selected.length }) }}</el-button>
            <span class="muted">{{ t('emg.selTotal', { amount: money(selTotal) }) }}</span>
            <span class="muted">{{ t('emg.uploadNote') }}</span>
          </div>
          <el-alert v-if="outcome" :type="outcome.conflicts.length ? 'warning' : 'success'" :closable="false" class="outcome" data-test="emg-outcome"
                    :title="t('emg.outcome', { batchNo: outcome.batchNo, accepted: outcome.accepted, duplicates: outcome.duplicates, conflicts: outcome.conflicts.length })">
            <div v-if="outcome.conflicts.length">{{ t('emg.conflictList', { list: outcome.conflicts.join(t('common.listSep')) }) }}</div>
          </el-alert>
          <el-table :data="pending" size="small" max-height="440" data-test="emg-pending" @selection-change="(v: EmgUploadRow[]) => (selected = v)">
            <el-table-column type="selection" width="40" :selectable="(r: EmgUploadRow) => r.uploadable" />
            <el-table-column prop="billNo" :label="t('emg.f.billNo')" width="130" />
            <el-table-column prop="patientName" :label="t('emg.f.name')" width="100" />
            <el-table-column :label="t('emg.f.amount')" width="90" align="right"><template #default="{ row }">{{ money(row.total) }}</template></el-table-column>
            <el-table-column :label="t('emg.f.payMethod')" width="120"><template #default="{ row }">{{ tv('emg.pay.', row.payMethod) }}</template></el-table-column>
            <el-table-column :label="t('common.status')" width="80"><template #default="{ row }">{{ tv('emg.billStatus.', row.status) }}</template></el-table-column>
            <el-table-column :label="t('emg.f.dispense')" width="80"><template #default="{ row }">{{ tv('emg.dispStatus.', row.dispenseStatus) }}</template></el-table-column>
            <el-table-column prop="cashierName" :label="t('emg.f.cashier')" width="90" />
            <el-table-column :label="t('emg.f.paidAt')" width="160"><template #default="{ row }">{{ dateTime(row.paidAt) }}</template></el-table-column>
            <el-table-column :label="t('emg.f.note')" min-width="140">
              <template #default="{ row }"><span v-if="!row.uploadable" class="warn">{{ t('emg.waitDispense') }}</span></template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
        <el-tab-pane :label="t('emg.tabHistory')" name="history">
          <el-table :data="sent" size="small" max-height="480" data-test="emg-sent">
            <el-table-column prop="batchNo" :label="t('emg.f.batchNo')" width="140" />
            <el-table-column prop="billCount" :label="t('emg.f.billCount')" width="80" />
            <el-table-column :label="t('emg.f.paidAmount')" width="110" align="right"><template #default="{ row }">{{ money(row.paidAmount) }}</template></el-table-column>
            <el-table-column :label="t('emg.f.refundAmount')" width="110" align="right"><template #default="{ row }">{{ money(row.refundAmount) }}</template></el-table-column>
            <el-table-column :label="t('emg.f.billRange')" width="220"><template #default="{ row }">{{ row.billMin }} ~ {{ row.billMax }}（{{ row.issuedCount }}）</template></el-table-column>
            <el-table-column prop="uploaderName" :label="t('emg.f.uploader')" width="90" />
            <el-table-column :label="t('emg.f.sentAt')" width="160"><template #default="{ row }">{{ dateTime(row.sentAt) }}</template></el-table-column>
            <el-table-column prop="message" :label="t('emg.f.note')" min-width="160" />
          </el-table>
        </el-tab-pane>
        <el-tab-pane :label="t('emg.tabSummary')" name="summary">
          <el-form inline @submit.prevent="loadSummary">
            <el-form-item><el-date-picker v-model="range" type="daterange" value-format="YYYY-MM-DD" :clearable="false" style="width: 260px" /></el-form-item>
            <el-form-item><el-button type="primary" native-type="submit">{{ t('common.search') }}</el-button></el-form-item>
          </el-form>
          <template v-if="summary">
            <div class="sumline" data-test="emg-summary">
              {{ t('emg.summaryLine', { paid: summary.paidCount, paidAmount: money(summary.paidAmount), refund: summary.refundCount, refundAmount: money(summary.refundAmount),
                                         local: summary.localCount, uploaded: summary.uploadedCount, pending: summary.pendingDispense }) }}
            </div>
            <el-table :data="summary.rows" size="small">
              <el-table-column prop="cashierName" :label="t('emg.f.cashier')" width="120" />
              <el-table-column :label="t('emg.f.payMethod')" width="130"><template #default="{ row }">{{ tv('emg.pay.', row.payMethod) }}</template></el-table-column>
              <el-table-column prop="paidCount" :label="t('emg.f.paidCount')" width="90" />
              <el-table-column :label="t('emg.f.paidAmount')" width="120" align="right"><template #default="{ row }">{{ money(row.paidAmount) }}</template></el-table-column>
              <el-table-column prop="refundCount" :label="t('emg.f.refundCount')" width="90" />
              <el-table-column :label="t('emg.f.refundAmount')" width="120" align="right"><template #default="{ row }">{{ money(row.refundAmount) }}</template></el-table-column>
              <el-table-column :label="t('emg.f.net')" width="120" align="right"><template #default="{ row }">{{ money(Number(row.paidAmount) - Number(row.refundAmount)) }}</template></el-table-column>
            </el-table>
          </template>
        </el-tab-pane>
        <el-tab-pane :label="t('emg.tabLogs')" name="logs">
          <el-table :data="logs" size="small" max-height="480" data-test="emg-logs">
            <el-table-column :label="t('emg.f.logKind')" width="140"><template #default="{ row }">{{ tv('emg.logKind.', row.kind) }}</template></el-table-column>
            <el-table-column :label="t('emg.f.result')" width="70">
              <template #default="{ row }"><el-tag size="small" :type="row.ok === true || row.ok === 1 ? 'success' : 'danger'">{{ okText(row.ok) }}</el-tag></template>
            </el-table-column>
            <el-table-column :label="t('emg.f.time')" width="160"><template #default="{ row }">{{ dateTime(row.createdAt) }}</template></el-table-column>
            <el-table-column :label="t('emg.f.snapshotAt')" width="160"><template #default="{ row }">{{ dateTime(row.generatedAt) }}</template></el-table-column>
            <el-table-column prop="message" :label="t('emg.f.note')" min-width="200" />
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </div>
  </div>
</template>

<style scoped>
.card + .card { margin-top: 12px; }
.status-head { display: flex; align-items: center; gap: 8px; margin-bottom: 10px; }
.sec-title { font-weight: 600; margin-right: auto; }
.bar2 { display: flex; align-items: center; gap: 12px; margin-bottom: 10px; }
.outcome { margin-bottom: 10px; }
.muted { color: #909399; font-size: 12px; }
.warn { color: #e6a23c; }
.err { color: #f56c6c; }
.cnt { margin-right: 14px; }
.sumline { margin-bottom: 10px; font-weight: 600; }
</style>
