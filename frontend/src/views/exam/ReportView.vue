<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import dayjs from 'dayjs'
import { examApi } from '@/api'
import type { ExamOrderRow, ExamRecon } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useAuthStore } from '@/stores/auth'
import { useDictStore } from '@/stores/dict'
import ReportDialog from './ReportDialog.vue'
import { ageCode, EXAM_TAG, useExam } from './useExam'

/** 报告查询（EXM-03）与接口对账（EXM-05：每日发送量与回传量、超时未回传、发送失败，可补取 / 重发）。 */
const { t } = useI18n()
const { dictLabel, enumLabel, dateTime, age } = useFormat()
const { ln } = useLocaleName()
const auth = useAuthStore()
const dict = useDictStore()
const { statusText, itemsText } = useExam()
const tab = ref('reports')
const today = dayjs().format('YYYY-MM-DD')
const q = reactive({ keyword: '', status: 'ALL', requestType: '', flag: '', range: [dayjs().subtract(6, 'day').format('YYYY-MM-DD'), today] as [string, string] | null,
  page: 1, size: 20 })
const rows = ref<ExamOrderRow[]>([])
const total = ref(0)
const loading = ref(false)
const dialog = ref<InstanceType<typeof ReportDialog>>()

async function load() {
  loading.value = true
  try {
    const r = await examApi.reports({ keyword: q.keyword.trim() || undefined, status: q.status === 'ALL' ? undefined : q.status,
      requestType: q.requestType || undefined, flag: q.flag || undefined, from: q.range?.[0], to: q.range?.[1], page: q.page, size: q.size })
    rows.value = r.records
    total.value = Number(r.total)
  } finally { loading.value = false }
}
function search() { q.page = 1; load() }

// ---------------- 对账
const reconDate = ref(today)
const recon = ref<ExamRecon>()
const busy = ref('')
async function loadRecon() { recon.value = await examApi.recon(reconDate.value) }
async function refetch(r: ExamOrderRow) {
  busy.value = r.id
  try {
    const d = await examApi.refetch(r.id)
    ElMessage.success(t('exam.refetched', { status: statusText(d.order.status, d.order.requestType) }))
    await loadRecon()
  } finally { busy.value = '' }
}
async function resend(r: ExamOrderRow) {
  busy.value = r.id
  try {
    const d = await examApi.resend(r.id)
    if (d.order.sentAt) ElMessage.success(t('exam.resent'))
    else ElMessage.warning(t('exam.resendFailed', { error: d.order.sendError ?? '' }))
    await loadRecon()
  } finally { busy.value = '' }
}
function onTab(name: string | number) { if (name === 'recon') loadRecon() }

onMounted(() => { dict.load(['GENDER', 'SPECIMEN']); load() })
</script>

<template>
  <el-card shadow="never">
    <el-tabs v-model="tab" @tab-change="onTab">
      <el-tab-pane name="reports" :label="t('exam.tabReports')">
        <div class="bar">
          <el-input v-model="q.keyword" clearable :placeholder="t('exam.reportKeyword')" style="width: 240px" data-test="report-keyword" @keyup.enter="search" @clear="search" />
          <el-select v-model="q.status" style="width: 130px" @change="search">
            <el-option value="ALL" :label="t('exam.allStatus')" />
            <el-option value="REPORTED" :label="enumLabel('examStatus', 'REPORTED')" />
            <el-option value="PENDING" :label="t('exam.notReported')" />
          </el-select>
          <el-select v-model="q.requestType" clearable :placeholder="t('exam.type')" style="width: 120px" @change="search">
            <el-option v-for="x in ['LAB', 'EXAM', 'PATH']" :key="x" :value="x" :label="enumLabel('requestType', x)" />
          </el-select>
          <el-select v-model="q.flag" clearable :placeholder="t('exam.flagFilter')" style="width: 130px" data-test="flag-filter" @change="search">
            <el-option value="ABNORMAL" :label="t('exam.abnormal')" />
            <el-option value="CRITICAL" :label="t('exam.critical')" />
          </el-select>
          <el-date-picker v-model="q.range" type="daterange" value-format="YYYY-MM-DD" style="width: 240px" @change="search" />
          <el-button type="primary" icon="Search" @click="search">{{ t('common.search') }}</el-button>
        </div>
        <el-table v-loading="loading" :data="rows" border size="small" data-test="report-table" @row-dblclick="(r: ExamOrderRow) => dialog?.open(r.id)">
          <el-table-column :label="t('exam.patient')" min-width="140">
            <template #default="{ row }">
              <b>{{ row.patientName }}</b> {{ dictLabel('GENDER', row.genderCode) }} {{ age(ageCode(row.birthDate)) }}
              <div class="muted">{{ row.patientNo }}</div>
            </template>
          </el-table-column>
          <el-table-column :label="t('exam.reqNo')" prop="reqNo" width="125" />
          <el-table-column :label="t('exam.type')" width="90"><template #default="{ row }">{{ enumLabel('requestType', row.requestType) }}</template></el-table-column>
          <el-table-column :label="t('exam.items')" min-width="200"><template #default="{ row }">{{ itemsText(row.items) }}</template></el-table-column>
          <el-table-column :label="t('common.status')" width="170">
            <template #default="{ row }">
              <el-tag size="small" :type="EXAM_TAG[row.status]">{{ statusText(row.status, row.requestType) }}</el-tag>
              <el-tag v-if="row.critical" size="small" type="danger" effect="dark" class="ml">{{ t('exam.critical') }}</el-tag>
              <el-tag v-else-if="row.abnormal" size="small" type="danger" class="ml">{{ t('exam.abnormal') }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('exam.dept')" width="140">
            <template #default="{ row }">{{ ln({ name: row.deptName ?? '', nameEn: row.deptNameEn ?? undefined }) }}<div class="muted">{{ row.doctorName }}</div></template>
          </el-table-column>
          <el-table-column :label="t('exam.requestedAt')" width="150"><template #default="{ row }">{{ dateTime(row.createdAt) }}</template></el-table-column>
          <el-table-column :label="t('exam.reportedAt')" width="150"><template #default="{ row }">{{ dateTime(row.reportedAt) }}</template></el-table-column>
          <el-table-column :label="t('common.actions')" width="80">
            <template #default="{ row }"><el-button link type="primary" data-test="view-report" @click="dialog?.open(row.id)">{{ t('exam.view') }}</el-button></template>
          </el-table-column>
        </el-table>
        <el-pagination v-model:current-page="q.page" v-model:page-size="q.size" class="pager" layout="total, prev, pager, next, sizes" :total="total"
                       @current-change="load" @size-change="search" />
      </el-tab-pane>

      <el-tab-pane v-if="auth.has('exam:recon')" name="recon" :label="t('exam.tabRecon')" lazy>
        <div class="bar">
          <el-date-picker v-model="reconDate" type="date" value-format="YYYY-MM-DD" :clearable="false" style="width: 150px" @change="loadRecon" />
          <el-button icon="Refresh" @click="loadRecon">{{ t('ext.refresh') }}</el-button>
          <span v-if="recon" class="muted">{{ t('exam.timeoutHint', { lab: recon.labTimeoutHours, exam: recon.examTimeoutHours }) }}</span>
        </div>
        <el-row v-if="recon" :gutter="16" data-test="recon-stats">
          <el-col v-for="s in recon.stats" :key="s.target" :span="12">
            <el-card shadow="never">
              <template #header><b>{{ t(`ext.sys.${s.target}`) }}</b></template>
              <div class="stats">
                <div><div class="n">{{ s.sent }}</div><div class="l">{{ t('exam.statSent') }}</div></div>
                <div><div class="n">{{ s.received }}</div><div class="l">{{ t(s.target === 'LIS' ? 'exam.statReceived' : 'exam.statExamined') }}</div></div>
                <div><div class="n">{{ s.reported }}</div><div class="l">{{ t('exam.statReported') }}</div></div>
                <div><div class="n">{{ s.pending }}</div><div class="l">{{ t('exam.statPending') }}</div></div>
                <div><div class="n" :class="{ bad: Number(s.overdue) > 0 }">{{ s.overdue }}</div><div class="l">{{ t('exam.statOverdue') }}</div></div>
                <div><div class="n" :class="{ bad: Number(s.failed) > 0 }">{{ s.failed }}</div><div class="l">{{ t('exam.statFailed') }}</div></div>
              </div>
            </el-card>
          </el-col>
        </el-row>
        <template v-if="recon">
          <el-divider content-position="left">{{ t('exam.failedList') }}</el-divider>
          <el-table :data="recon.failed" border size="small" :empty-text="t('exam.none')" data-test="failed-table">
            <el-table-column :label="t('exam.reqNo')" prop="reqNo" width="125" />
            <el-table-column :label="t('exam.patient')" prop="patientName" width="110" />
            <el-table-column :label="t('exam.items')" min-width="180"><template #default="{ row }">{{ itemsText(row.items) }}</template></el-table-column>
            <el-table-column :label="t('exam.target')" width="80"><template #default="{ row }">{{ row.target ? t(`ext.sys.${row.target}`) : '' }}</template></el-table-column>
            <el-table-column :label="t('exam.sendError')" prop="sendError" min-width="180" />
            <el-table-column :label="t('common.actions')" width="90">
              <template #default="{ row }"><el-button link type="primary" :loading="busy === row.id" data-test="resend" @click="resend(row)">{{ t('exam.resend') }}</el-button></template>
            </el-table-column>
          </el-table>
          <el-divider content-position="left">{{ t('exam.overdueList') }}</el-divider>
          <el-table :data="recon.overdue" border size="small" :empty-text="t('exam.none')" data-test="overdue-table">
            <el-table-column :label="t('exam.reqNo')" prop="reqNo" width="125" />
            <el-table-column :label="t('exam.patient')" prop="patientName" width="110" />
            <el-table-column :label="t('exam.items')" min-width="180"><template #default="{ row }">{{ itemsText(row.items) }}</template></el-table-column>
            <el-table-column :label="t('common.status')" width="100">
              <template #default="{ row }"><el-tag size="small" :type="EXAM_TAG[row.status]">{{ statusText(row.status, row.requestType) }}</el-tag></template>
            </el-table-column>
            <el-table-column :label="t('exam.sentAt')" width="150"><template #default="{ row }">{{ dateTime(row.sentAt) }}</template></el-table-column>
            <el-table-column :label="t('common.actions')" width="100">
              <template #default="{ row }"><el-button link type="primary" :loading="busy === row.id" @click="refetch(row)">{{ t('exam.refetch') }}</el-button></template>
            </el-table-column>
          </el-table>
        </template>
      </el-tab-pane>
    </el-tabs>
    <ReportDialog ref="dialog" />
  </el-card>
</template>

<style scoped>
.bar { display: flex; gap: 8px; align-items: center; margin-bottom: 10px; flex-wrap: wrap; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.ml { margin-left: 4px; }
.pager { margin-top: 10px; justify-content: flex-end; }
.stats { display: flex; justify-content: space-around; text-align: center; }
.n { font-size: 22px; font-weight: 600; }
.n.bad { color: var(--el-color-danger); }
.l { color: var(--el-text-color-secondary); font-size: 12px; }
</style>
