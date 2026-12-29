<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import { ElMessage, ElMessageBox } from 'element-plus'
import { caseApi } from '@/api'
import type { ArchiveAccessRow, CaseWorkRow } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import DeptSelect from '@/components/DeptSelect.vue'
import DictSelect from '@/components/DictSelect.vue'
import { useDictStore } from '@/stores/dict'
import { CASE_TAG, FP_TAG, GRADE_TAG } from '@/emr/caseStatus'

/** 病案归档（EMR-10）：待归档（含归档条件、批量归档）、已归档检索与调阅登记、调阅记录。 */
const { t } = useI18n()
const router = useRouter()
const { dateTime, dictLabel, age } = useFormat()
const { ln } = useLocaleName()
const tab = ref<'pending' | 'archived' | 'access'>('pending')
const last30 = () => [dayjs().subtract(29, 'day').format('YYYY-MM-DD'), dayjs().format('YYYY-MM-DD')] as [string, string]
const deptName = (r: CaseWorkRow) => ln({ name: r.deptName, nameEn: r.deptNameEn ?? undefined })

// ---------------------------------------------------------------- 待归档
const pq = reactive({ range: last30() as [string, string] | null, deptId: '', keyword: '', onlyReady: false })
const pending = ref<CaseWorkRow[]>([])
const pLoading = ref(false)
const selected = ref<CaseWorkRow[]>([])
const ready = (r: CaseWorkRow) => r.status === 'PASSED' && !r.blockers.length
const pendingRows = computed(() => pending.value.filter((r) => r.status !== 'ARCHIVED' && (!pq.onlyReady || ready(r))))
async function loadPending() {
  pLoading.value = true
  try {
    pending.value = (await caseApi.worklist({ from: pq.range?.[0], to: pq.range?.[1], deptId: pq.deptId || undefined, keyword: pq.keyword.trim() || undefined })).rows
  } finally { pLoading.value = false }
}
async function archiveRows(list: CaseWorkRow[]) {
  if (!list.length) return
  try { await ElMessageBox.confirm(t('arc.archiveConfirm', { n: list.length }), t('common.confirmTitle'), { type: 'warning' }) } catch { return }
  let ok = 0
  const errors: string[] = []
  for (const r of list) {
    try { await caseApi.archive(r.admissionId); ok++ } catch (e) { errors.push(`${r.patientName}：${(e as Error).message}`) }
  }
  if (ok) ElMessage.success(t('arc.archivedOk', { n: ok }))
  if (errors.length) ElMessage.error(t('arc.archiveFailed', { n: errors.length, msg: errors[0] }))
  loadPending()
}
const openCase = (r: { admissionId: string }) => router.push(`/emr/case/${r.admissionId}`)

// ---------------------------------------------------------------- 已归档
const aq = reactive({ range: null as [string, string] | null, deptId: '', keyword: '', diagnosis: '', grade: '' })
const archived = ref<CaseWorkRow[]>([])
const aLoading = ref(false)
const searched = ref(false)
async function loadArchived() {
  aLoading.value = true
  try {
    archived.value = await caseApi.archived({ from: aq.range?.[0], to: aq.range?.[1], deptId: aq.deptId || undefined,
      keyword: aq.keyword.trim() || undefined, diagnosis: aq.diagnosis.trim() || undefined, grade: aq.grade || undefined })
    searched.value = true
  } finally { aLoading.value = false }
}
const acc = reactive({ visible: false, row: null as CaseWorkRow | null, purpose: '', remark: '', saving: false })
function askAccess(r: CaseWorkRow) { Object.assign(acc, { visible: true, row: r, purpose: '', remark: '' }) }
async function doAccess() {
  if (!acc.purpose || !acc.row) return
  acc.saving = true
  try {
    await caseApi.access(acc.row.admissionId, acc.purpose, acc.remark.trim() || undefined)
    acc.visible = false
    openCase(acc.row)
  } finally { acc.saving = false }
}

// ---------------------------------------------------------------- 调阅记录
const lq = reactive({ range: last30() as [string, string] | null })
const logs = ref<ArchiveAccessRow[]>([])
async function loadLogs() { logs.value = await caseApi.accessLog({ from: lq.range?.[0], to: lq.range?.[1] }) }

function switchTab(v: string | number) {
  if (v === 'archived' && !searched.value) loadArchived()
  if (v === 'access') loadLogs()
}
onMounted(() => { useDictStore().load(['GENDER', 'ARCHIVE_PURPOSE']); loadPending() })
</script>

<template>
  <div class="page-wrap">
    <el-card shadow="never">
      <template #header>
        <b>{{ t('arc.title') }}</b>
        <span class="muted small hint">{{ t('arc.hint') }}</span>
      </template>
      <el-tabs v-model="tab" @tab-change="switchTab">
        <!-- ============================== 待归档 -->
        <el-tab-pane :label="t('arc.tab.pending')" name="pending">
          <div class="filters">
            <el-date-picker v-model="pq.range" type="daterange" value-format="YYYY-MM-DD" :start-placeholder="t('fqc.range')"
                            :end-placeholder="t('fqc.range')" style="width: 260px" @change="loadPending" />
            <DeptSelect v-model="pq.deptId" unit-type="CLINICAL" :placeholder="t('fqc.dept')" style="width: 180px" @change="loadPending" />
            <el-input v-model="pq.keyword" :placeholder="t('fqc.keyword')" clearable style="width: 240px" data-test="arc-keyword" @keyup.enter="loadPending" @clear="loadPending" />
            <el-button type="primary" icon="Search" data-test="arc-search" @click="loadPending">{{ t('common.search') }}</el-button>
            <el-checkbox v-model="pq.onlyReady" data-test="arc-only-ready">{{ t('arc.onlyReady') }}</el-checkbox>
            <span class="grow" />
            <el-button type="primary" :disabled="!selected.length" data-test="arc-batch" @click="archiveRows(selected)">{{ t('arc.archiveSelected', { n: selected.length }) }}</el-button>
          </div>
          <el-table v-loading="pLoading" :data="pendingRows" border stripe size="small" data-test="arc-pending" @selection-change="(v: CaseWorkRow[]) => (selected = v)">
            <el-table-column type="selection" width="40" :selectable="(r: CaseWorkRow) => ready(r)" />
            <el-table-column :label="t('fqc.patient')" min-width="170">
              <template #default="{ row }">
                <template v-if="row">
                  <b>{{ row.patientName }}</b> <span class="muted">{{ dictLabel('GENDER', row.genderCode) }} {{ age(row.age) }}</span>
                  <div class="muted">{{ row.admissionNo }} · {{ row.patientNo }}</div>
                </template>
              </template>
            </el-table-column>
            <el-table-column :label="t('fqc.dept')" min-width="100">
              <template #default="{ row }">{{ row ? deptName(row) : '' }}</template>
            </el-table-column>
            <el-table-column :label="t('fqc.dischargedAt')" width="140">
              <template #default="{ row }">{{ row ? dateTime(row.dischargedAt).slice(0, 16) : '' }}</template>
            </el-table-column>
            <el-table-column :label="t('fqc.title')" width="150">
              <template #default="{ row }">
                <template v-if="row?.status">
                  <el-tag :type="CASE_TAG[row.status]" size="small">{{ t(`fqc.status.${row.status}`) }}</el-tag>
                  <el-tag v-if="row.grade" :type="GRADE_TAG[row.grade]" size="small" class="ml">{{ t(`fqc.grade.${row.grade}`) }}</el-tag>
                </template>
              </template>
            </el-table-column>
            <el-table-column :label="t('fqc.fpStatus')" width="110">
              <template #default="{ row }"><el-tag v-if="row?.fpStatus" :type="FP_TAG[row.fpStatus]" size="small">{{ t(`fp.status.${row.fpStatus}`) }}</el-tag></template>
            </el-table-column>
            <el-table-column :label="t('fqc.blockers')" min-width="200">
              <template #default="{ row }">
                <template v-if="row">
                  <span v-if="ready(row)" class="ok" :data-test="`arc-ready-${row.admissionNo}`">{{ t('arc.ready') }}</span>
                  <div v-for="b in row.blockers" :key="b" class="small warn">{{ t(`fqc.blocker.${b}`) }}</div>
                </template>
              </template>
            </el-table-column>
            <el-table-column :label="t('fqc.archiveDue')" width="110">
              <template #default="{ row }">
                <template v-if="row?.archiveDue"><span :class="{ danger: row.archiveOverdue }">{{ row.archiveDue }}</span>
                  <div v-if="row.archiveOverdue" class="danger small">{{ t('fqc.overdue') }}</div></template>
              </template>
            </el-table-column>
            <el-table-column :label="t('common.actions')" width="110" fixed="right">
              <template #default="{ row }">
                <template v-if="row?.admissionId">
                  <el-button v-if="ready(row)" link type="primary" :data-test="`arc-do-${row.admissionNo}`" @click="archiveRows([row])">{{ t('arc.archive') }}</el-button>
                  <el-button link :data-test="`arc-view-${row.admissionNo}`" @click="openCase(row)">{{ t('fqc.view') }}</el-button>
                </template>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <!-- ============================== 已归档 -->
        <el-tab-pane :label="t('arc.tab.archived')" name="archived">
          <div class="filters">
            <el-date-picker v-model="aq.range" type="daterange" value-format="YYYY-MM-DD" :start-placeholder="t('fqc.range')"
                            :end-placeholder="t('fqc.range')" style="width: 260px" />
            <DeptSelect v-model="aq.deptId" unit-type="CLINICAL" :placeholder="t('fqc.dept')" style="width: 160px" />
            <el-input v-model="aq.keyword" :placeholder="t('fqc.keyword')" clearable style="width: 220px" data-test="arc-a-keyword" @keyup.enter="loadArchived" />
            <el-input v-model="aq.diagnosis" :placeholder="t('arc.diagnosisPh')" clearable style="width: 180px" data-test="arc-a-diag" @keyup.enter="loadArchived" />
            <el-select v-model="aq.grade" clearable :placeholder="t('arc.grade')" style="width: 110px" data-test="arc-a-grade">
              <el-option v-for="g in ['A', 'B', 'C']" :key="g" :value="g" :label="t(`fqc.grade.${g}`)" />
            </el-select>
            <el-button type="primary" icon="Search" data-test="arc-a-search" @click="loadArchived">{{ t('common.search') }}</el-button>
            <span class="muted small">{{ t('arc.searchHint') }}</span>
          </div>
          <el-table v-loading="aLoading" :data="archived" border stripe size="small" data-test="arc-archived">
            <el-table-column :label="t('fqc.patient')" min-width="170">
              <template #default="{ row }">
                <template v-if="row">
                  <b>{{ row.patientName }}</b> <span class="muted">{{ dictLabel('GENDER', row.genderCode) }} {{ age(row.age) }}</span>
                  <div class="muted">{{ row.admissionNo }} · {{ row.patientNo }}</div>
                </template>
              </template>
            </el-table-column>
            <el-table-column :label="t('fqc.dept')" min-width="100">
              <template #default="{ row }">{{ row ? deptName(row) : '' }}</template>
            </el-table-column>
            <el-table-column :label="t('fqc.dischargedAt')" width="140">
              <template #default="{ row }">{{ row ? dateTime(row.dischargedAt).slice(0, 16) : '' }}</template>
            </el-table-column>
            <el-table-column :label="t('arc.diagnosis')" min-width="180">
              <template #default="{ row }"><template v-if="row?.mainDiagName">{{ row.mainDiagName }} <b>{{ row.mainDiagCode }}</b></template></template>
            </el-table-column>
            <el-table-column :label="t('fqc.score')" width="120">
              <template #default="{ row }"><template v-if="row?.grade">{{ Number(row.score) }}
                <el-tag :type="GRADE_TAG[row.grade]" size="small">{{ t(`fqc.grade.${row.grade}`) }}</el-tag></template></template>
            </el-table-column>
            <el-table-column :label="t('arc.archivedAt')" width="150">
              <template #default="{ row }"><template v-if="row?.archivedAt">{{ dateTime(row.archivedAt).slice(0, 16) }}<div class="muted small">{{ row.archivedName }}</div></template></template>
            </el-table-column>
            <el-table-column :label="t('common.actions')" width="80" fixed="right">
              <template #default="{ row }">
                <el-button v-if="row?.admissionId" link type="primary" :data-test="`arc-access-${row.admissionNo}`" @click="askAccess(row)">{{ t('arc.access') }}</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <!-- ============================== 调阅记录 -->
        <el-tab-pane :label="t('arc.tab.access')" name="access">
          <div class="filters">
            <el-date-picker v-model="lq.range" type="daterange" value-format="YYYY-MM-DD" :start-placeholder="t('arc.time')"
                            :end-placeholder="t('arc.time')" style="width: 260px" @change="loadLogs" />
            <el-button type="primary" icon="Search" @click="loadLogs">{{ t('common.search') }}</el-button>
          </div>
          <el-table :data="logs" border stripe size="small" data-test="arc-logs">
            <el-table-column :label="t('arc.time')" width="150">
              <template #default="{ row }">{{ row ? dateTime(row.createdAt).slice(0, 16) : '' }}</template>
            </el-table-column>
            <el-table-column prop="userName" :label="t('arc.user')" width="100" />
            <el-table-column :label="t('fqc.patient')" min-width="160">
              <template #default="{ row }"><template v-if="row">{{ row.patientName }} <span class="muted">{{ row.admissionNo }}</span></template></template>
            </el-table-column>
            <el-table-column :label="t('arc.purpose')" width="150">
              <template #default="{ row }">{{ row ? dictLabel('ARCHIVE_PURPOSE', row.purpose) : '' }}</template>
            </el-table-column>
            <el-table-column prop="remark" :label="t('arc.remark')" min-width="200" />
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </el-card>

    <el-dialog v-model="acc.visible" :title="t('arc.accessTitle')" width="460px" data-test="arc-access-dlg">
      <p class="muted small">{{ t('arc.accessHint') }}</p>
      <p v-if="acc.row"><b>{{ acc.row.patientName }}</b> <span class="muted">{{ acc.row.admissionNo }}</span></p>
      <el-form label-width="90px">
        <el-form-item :label="t('arc.purpose')" required>
          <DictSelect v-model="acc.purpose" type="ARCHIVE_PURPOSE" style="width: 100%" data-test="arc-purpose" />
        </el-form-item>
        <el-form-item :label="t('arc.remark')"><el-input v-model="acc.remark" maxlength="200" data-test="arc-remark" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="acc.visible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :disabled="!acc.purpose" :loading="acc.saving" data-test="arc-access-ok" @click="doAccess">{{ t('arc.access') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page-wrap { padding: 12px 16px; }
.filters { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; margin-bottom: 10px; }
.grow { flex: 1; }
.muted { color: var(--el-text-color-secondary); }
.small { font-size: 12px; }
.hint { margin-left: 10px; }
.ml { margin-left: 4px; }
.danger { color: var(--el-color-danger); }
.ok { color: var(--el-color-success); }
.warn { color: var(--el-color-warning-dark-2); }
</style>
