<script setup lang="ts">
import { onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import dayjs from 'dayjs'
import { emrApi, orgApi } from '@/api'
import type { Dept, EmrQcRow, EmrQcRule, EmrRunningRow, EmrTlItem, EmrUnlockRow } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { IPD_TYPES, OPD_TYPES } from '@/emr/templates'
import { byUrgency, TL_TAG, useTimeLimit } from '@/emr/timeLimit'

/**
 * 病历质控（EMR-05；第 3、5 步的环节 / 终末质控在此基础上扩展）。
 * - 病历查询：全院病历，按住院号 / 姓名、科室、文书类型、状态、记录日期查找，打开只读查阅，可"质控退回"
 * - 环节质控（EMR-08）：运行病历（在院及 7 天内出院）按质控规则自动检查书写时限和内容，列出问题，可打开病历或质控退回
 * - 解锁申请：书写医师对已完成文书的解锁申请，批准后文书回到草稿，驳回须填理由
 * - 质控规则：书写时限的小时数、内容规则的长度上限、启停
 */
const { t } = useI18n()
const { dateTime } = useFormat()
const { ln } = useLocaleName()
const router = useRouter()
const tab = ref<'docs' | 'running' | 'unlocks' | 'rules'>('docs')
const depts = ref<Dept[]>([])
const TYPES = [...IPD_TYPES, ...OPD_TYPES]
const STATUS = ['DRAFT', 'PENDING_SIGN', 'SUBMITTED', 'RETURNED', 'UNLOCK_PENDING']
const statusLabel = (s: string) => (['RETURNED', 'UNLOCK_PENDING'].includes(s) ? t(`emr.qcStatus.${s}`) : t(`emr.status.${s}`))
/** 表格列插槽会先以空行渲染一次（$index = -1），字段可能为空 */
const docTypeLabel = (d?: string) => (d ? t(`emr.docType.${d}`) : '')
const statusType = (s: string) => (s === 'SUBMITTED' ? 'success' : s === 'PENDING_SIGN' ? 'primary' : 'warning')

// ---------------------------------------------------------------- 病历查询
const today = dayjs().format('YYYY-MM-DD')
const q = reactive({ keyword: '', deptId: '', docType: '', status: '', scope: 'IPD', range: [dayjs().subtract(29, 'day').format('YYYY-MM-DD'), today] as [string, string] | null, page: 1, size: 20 })
const rows = ref<EmrQcRow[]>([])
const total = ref(0)
const loading = ref(false)
async function load() {
  loading.value = true
  try {
    const r = await emrApi.qcSearch({ keyword: q.keyword.trim() || undefined, deptId: q.deptId || undefined, docType: q.docType || undefined,
      status: q.status || undefined, scope: q.scope === 'ALL' ? undefined : q.scope, from: q.range?.[0], to: q.range?.[1], page: q.page, size: q.size })
    rows.value = r.records
    total.value = Number(r.total)
  } finally { loading.value = false }
}
function search() { q.page = 1; load() }
function openDoc(r: { patientId: string; admissionId?: string | null; documentId: string }) {
  router.push({ path: '/emr/editor', query: { patientId: r.patientId, ...(r.admissionId ? { admissionId: r.admissionId } : {}), docId: r.documentId, from: 'qc' } })
}
const deptLabel = (name?: string | null, nameEn?: string | null) => (name ? ln({ name, nameEn: nameEn ?? undefined }) : '—')

// ---------------------------------------------------------------- 解锁申请
const uq = reactive({ status: 'PENDING' })
const unlocks = ref<EmrUnlockRow[]>([])
const uLoading = ref(false)
async function loadUnlocks() {
  uLoading.value = true
  try { unlocks.value = await emrApi.unlockRequests({ status: uq.status || undefined }) } finally { uLoading.value = false }
}
async function approve(r: EmrUnlockRow) {
  let comment = ''
  try {
    comment = (await ElMessageBox.prompt(`${r.patientName} · ${r.docTitle}：${r.reason}`, t('emr.approvePrompt'), { inputType: 'textarea' })).value?.trim() ?? ''
  } catch { return }
  await emrApi.approveUnlock(r.id, comment)
  ElMessage.success(t('emr.approved'))
  loadUnlocks()
}
async function reject(r: EmrUnlockRow) {
  let comment = ''
  try {
    comment = (await ElMessageBox.prompt(`${r.patientName} · ${r.docTitle}：${r.reason}`, t('emr.rejectPrompt'), {
      inputType: 'textarea', inputValidator: (v) => (v && v.trim() ? true : t('emr.reasonRequired')) })).value.trim()
  } catch { return }
  await emrApi.rejectUnlock(r.id, comment)
  ElMessage.success(t('emr.rejected'))
  loadUnlocks()
}
const UTAG: Record<string, 'warning' | 'success' | 'danger' | 'info'> = { PENDING: 'warning', APPROVED: 'success', REJECTED: 'danger', CANCELLED: 'info' }

// ---------------------------------------------------------------- 环节质控
const tl = useTimeLimit()
const rq = reactive({ keyword: '', deptId: '', issuesOnly: true })
const running = ref<EmrRunningRow[]>([])
const rLoading = ref(false)
async function loadRunning() {
  rLoading.value = true
  try {
    running.value = (await emrApi.qcRunning({ keyword: rq.keyword.trim() || undefined, deptId: rq.deptId || undefined, issuesOnly: rq.issuesOnly }))
      .map((r) => ({ ...r, items: [...r.items].sort(byUrgency) }))
  } finally { rLoading.value = false }
}
const openAdmission = (r: EmrRunningRow, docId?: string | null) =>
  router.push({ path: '/emr/editor', query: { patientId: r.patientId, admissionId: r.admissionId, from: 'qc', ...(docId ? { docId } : {}) } })
/** 已提交 / 待审签的文书有缺陷或超时完成：可质控退回，意见预填问题说明 */
const returnable = (i: EmrTlItem) => !!i.docId && ['SUBMITTED', 'PENDING_SIGN'].includes(i.docStatus ?? '') && ['DEFECT', 'LATE'].includes(i.state)
async function returnItem(r: EmrRunningRow, i: EmrTlItem) {
  let comment = ''
  try {
    comment = (await ElMessageBox.prompt(`${r.patientName} · ${i.docTitle}`, t('emr.qcReturnPrompt'), {
      inputType: 'textarea', inputValue: `${tl.ruleName(i)}（${tl.detail(i)}）`,
      inputValidator: (v) => (v && v.trim() ? true : t('emr.reasonRequired')) })).value.trim()
  } catch { return }
  await emrApi.qcReturn(i.docId!, comment)
  ElMessage.success(t('emr.qcReturned'))
  loadRunning()
}

// ---------------------------------------------------------------- 质控规则
const rules = ref<(EmrQcRule & { dirty?: boolean })[]>([])
async function loadRules() { rules.value = await emrApi.qcRules() }
async function saveRule(r: EmrQcRule & { dirty?: boolean }) {
  const x = await emrApi.updateQcRule(r.id, { hours: r.hours, maxLen: r.maxLen, enabled: r.enabled })
  Object.assign(r, x, { dirty: false })
  ElMessage.success(t('common.saved'))
}
const anchorLabel = (r: EmrQcRule) => (r.anchor ? t(`emr.tl.anchor.${r.anchor}`) + (r.illState ? ` · ${t(`emr.tl.ill.${r.illState}`)}` : '') : '')

let runningLoaded = false, rulesLoaded = false
watch(tab, (v) => {
  if (v === 'running' && !runningLoaded) { runningLoaded = true; loadRunning() }
  if (v === 'rules' && !rulesLoaded) { rulesLoaded = true; loadRules() }
})

onMounted(async () => {
  depts.value = await orgApi.depts({ unitType: 'DEPT', activeOnly: true })
  load()
  loadUnlocks()
})
</script>

<template>
  <div class="page">
    <div class="card">
      <el-tabs v-model="tab">
        <el-tab-pane :label="t('emr.qcSearch')" name="docs">
          <div class="toolbar">
            <el-input v-model="q.keyword" :placeholder="t('emr.qcKeyword')" clearable style="width: 200px" data-test="qc-keyword" @keyup.enter="search" @clear="search" />
            <el-radio-group v-model="q.scope" size="default" @change="search">
              <el-radio-button v-for="s in ['IPD', 'OPD', 'ALL']" :key="s" :value="s">{{ t(`emr.qcScope.${s}`) }}</el-radio-button>
            </el-radio-group>
            <el-select v-model="q.deptId" :placeholder="t('emr.qcAllDepts')" clearable filterable style="width: 140px" @change="search">
              <el-option v-for="d in depts" :key="d.id" :value="d.id!" :label="ln(d)" />
            </el-select>
            <el-select v-model="q.docType" :placeholder="t('emr.qcAllTypes')" clearable style="width: 160px" @change="search">
              <el-option v-for="d in TYPES" :key="d" :value="d" :label="t(`emr.docType.${d}`)" />
            </el-select>
            <el-select v-model="q.status" :placeholder="t('emr.qcAllStatus')" clearable style="width: 140px" data-test="qc-status" @change="search">
              <el-option v-for="s in STATUS" :key="s" :value="s" :label="statusLabel(s)" />
            </el-select>
            <el-date-picker v-model="q.range" type="daterange" value-format="YYYY-MM-DD" style="width: 250px" @change="search" />
            <el-button type="primary" icon="Search" data-test="qc-search" @click="search">{{ t('common.search') }}</el-button>
          </div>
          <el-table v-loading="loading" :data="rows" size="small" border data-test="qc-table">
            <el-table-column :label="t('emr.patient')" min-width="150">
              <template #default="{ row }"><b>{{ row.patientName }}</b>
                <div class="hint">{{ row.admissionNo ?? row.patientNo }}<template v-if="row.bedNo"> · {{ t('ipd.bedNoFmt', { no: row.bedNo }) }}</template></div></template>
            </el-table-column>
            <el-table-column :label="t('emr.dept')" width="110"><template #default="{ row }">{{ deptLabel(row.deptName, row.deptNameEn) }}</template></el-table-column>
            <el-table-column :label="t('emr.docTypeLabel')" min-width="170">
              <template #default="{ row }">{{ row.doc?.title }}<div class="hint">{{ docTypeLabel(row.doc?.docType) }} · v{{ row.doc?.versionNo }}</div></template>
            </el-table-column>
            <el-table-column :label="t('common.status')" width="150">
              <template #default="{ row }">
                <el-tag v-if="row.doc" size="small" :type="statusType(row.doc?.status)">{{ t(`emr.status.${row.doc?.status}`) }}</el-tag>
                <el-tag v-if="row.doc?.status === 'DRAFT' && row.doc?.returnType" size="small" type="danger" class="ml4">{{ t(`emr.returnTag.${row.doc?.returnType}`) }}</el-tag>
                <el-tag v-if="row.unlockPending" size="small" type="warning" class="ml4">{{ t('emr.unlockPendingTag') }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column :label="t('emr.author')" width="90"><template #default="{ row }">{{ row.doc?.authorName }}</template></el-table-column>
            <el-table-column :label="t('emr.recordAt')" width="135"><template #default="{ row }">{{ dateTime(row.doc?.recordAt ?? row.doc?.createdAt).slice(0, 16) }}</template></el-table-column>
            <el-table-column :label="t('emr.sign')" width="140">
              <template #default="{ row }"><template v-if="row.doc?.signerName">{{ row.doc?.signerName }}<div class="hint">{{ dateTime(row.doc?.signedAt).slice(5, 16) }}</div></template></template>
            </el-table-column>
            <el-table-column :label="t('common.actions')" width="80" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" data-test="qc-open" @click="openDoc({ patientId: row.patientId, admissionId: row.doc.admissionId, documentId: row.doc.id })">{{ t('emr.open') }}</el-button>
              </template>
            </el-table-column>
          </el-table>
          <el-pagination v-model:current-page="q.page" v-model:page-size="q.size" class="pager" layout="total, prev, pager, next, sizes" :total="total"
                         @current-change="load" @size-change="search" />
          <p class="hint">{{ t('emr.qcHint') }}</p>
        </el-tab-pane>

        <el-tab-pane :label="t('emr.tl.running')" name="running">
          <div class="toolbar">
            <el-input v-model="rq.keyword" :placeholder="t('emr.qcKeyword')" clearable style="width: 200px" data-test="run-keyword" @keyup.enter="loadRunning" @clear="loadRunning" />
            <el-select v-model="rq.deptId" :placeholder="t('emr.qcAllDepts')" clearable filterable style="width: 140px" @change="loadRunning">
              <el-option v-for="d in depts" :key="d.id" :value="d.id!" :label="ln(d)" />
            </el-select>
            <el-switch v-model="rq.issuesOnly" :active-text="t('emr.tl.issuesOnly')" data-test="run-issues" @change="loadRunning" />
            <el-button type="primary" icon="Search" data-test="run-search" @click="loadRunning">{{ t('common.search') }}</el-button>
            <span class="hint">{{ t('common.total', { n: running.length }) }}</span>
          </div>
          <el-table v-loading="rLoading" :data="running" size="small" border row-key="admissionId" data-test="run-table">
            <el-table-column type="expand">
              <template #default="{ row }">
                <div class="items" :data-test="`run-items-${row.admissionNo}`">
                  <div v-if="!row.items?.length" class="hint">{{ t('emr.tl.allDone') }}</div>
                  <div v-for="(i, k) in row.items ?? []" :key="k" class="item" :data-test="`run-item-${i.ruleCode}`">
                    <el-tag :type="TL_TAG[i.state as keyof typeof TL_TAG]" size="small" :effect="i.state === 'OVERDUE' ? 'dark' : 'light'">{{ tl.stateLabel(i.state) }}</el-tag>
                    <span class="iname">{{ tl.ruleName(i) }}</span>
                    <span class="hint">{{ i.docTitle ? `${i.docTitle} · ` : '' }}{{ tl.detail(i) }}</span>
                    <span class="grow" />
                    <el-button v-if="i.docId" link type="primary" size="small" @click="openAdmission(row, i.docId)">{{ t('emr.open') }}</el-button>
                    <el-button v-if="returnable(i)" link type="danger" size="small" data-test="run-return" @click="returnItem(row, i)">{{ t('emr.qcReturn') }}</el-button>
                  </div>
                </div>
              </template>
            </el-table-column>
            <el-table-column :label="t('emr.patient')" min-width="160">
              <template #default="{ row }"><b>{{ row.patientName }}</b>
                <el-tag v-if="row.illState" size="small" effect="dark" class="ml4" :type="row.illState === 'CRITICAL' ? 'danger' : 'warning'">{{ t(`emr.tl.ill.${row.illState}`) }}</el-tag>
                <div class="hint">{{ row.admissionNo }}<template v-if="row.bedNo"> · {{ t('ipd.bedNoFmt', { no: row.bedNo }) }}</template></div></template>
            </el-table-column>
            <el-table-column :label="t('emr.dept')" min-width="130">
              <template #default="{ row }">{{ deptLabel(row.deptName, row.deptNameEn) }}<div class="hint">{{ deptLabel(row.wardName, row.wardNameEn) }}</div></template>
            </el-table-column>
            <el-table-column :label="t('emr.tl.doctor')" width="100"><template #default="{ row }">{{ row.doctorName ? ln({ name: row.doctorName, nameEn: row.doctorNameEn ?? undefined }) : '—' }}</template></el-table-column>
            <el-table-column :label="t('common.status')" width="130">
              <template #default="{ row }"><template v-if="row.status">{{ t(`enums.admissionStatus.${row.status}`) }}<div class="hint">{{ t('ipd.dayN', { n: row.days }) }}</div></template></template>
            </el-table-column>
            <el-table-column :label="t('emr.tl.issues')" min-width="260">
              <template #default="{ row }">
                <div v-if="row.summary" class="tags" :data-test="`run-summary-${row.admissionNo}`">
                  <el-tag v-if="row.summary.overdue" size="small" type="danger" effect="dark">{{ t('emr.tl.overdueN', { n: row.summary.overdue }) }}</el-tag>
                  <el-tag v-if="row.summary.soon" size="small" type="warning">{{ t('emr.tl.soonN', { n: row.summary.soon }) }}</el-tag>
                  <el-tag v-if="row.summary.late" size="small" type="warning" effect="plain">{{ t('emr.tl.lateN', { n: row.summary.late }) }}</el-tag>
                  <el-tag v-if="row.summary.defect" size="small" type="danger" effect="plain">{{ t('emr.tl.defectN', { n: row.summary.defect }) }}</el-tag>
                  <span v-if="!row.summary.overdue && !row.summary.soon && !row.summary.late && !row.summary.defect" class="hint">{{ t('emr.tl.allDone') }}</span>
                </div>
              </template>
            </el-table-column>
            <el-table-column :label="t('common.actions')" width="90" fixed="right">
              <template #default="{ row }"><el-button link type="primary" data-test="run-open" @click="openAdmission(row)">{{ t('emr.tl.openRecords') }}</el-button></template>
            </el-table-column>
          </el-table>
          <p class="hint">{{ t('emr.tl.runningHint') }}</p>
        </el-tab-pane>

        <el-tab-pane name="unlocks">
          <template #label>{{ t('emr.qcUnlocks') }}<el-badge v-if="unlocks.filter((u) => u.status === 'PENDING').length && uq.status === 'PENDING'" :value="unlocks.length" class="badge" /></template>
          <div class="toolbar">
            <el-radio-group v-model="uq.status" @change="loadUnlocks">
              <el-radio-button v-for="s in ['PENDING', 'APPROVED', 'REJECTED', 'CANCELLED', '']" :key="s" :value="s">{{ s ? t(`emr.unlockStatus.${s}`) : t('emr.qcScope.ALL') }}</el-radio-button>
            </el-radio-group>
            <el-button icon="Refresh" @click="loadUnlocks" />
          </div>
          <el-table v-loading="uLoading" :data="unlocks" size="small" border data-test="unlock-table">
            <el-table-column :label="t('emr.requestedAt')" width="135"><template #default="{ row }">{{ dateTime(row.createdAt).slice(0, 16) }}</template></el-table-column>
            <el-table-column :label="t('emr.patient')" min-width="140">
              <template #default="{ row }"><b>{{ row.patientName }}</b><div class="hint">{{ row.admissionNo }} {{ deptLabel(row.deptName, row.deptNameEn) }}</div></template>
            </el-table-column>
            <el-table-column :label="t('emr.docTypeLabel')" min-width="150"><template #default="{ row }">{{ row.docTitle }}<div class="hint">{{ docTypeLabel(row.docType) }}</div></template></el-table-column>
            <el-table-column :label="t('emr.reason')" min-width="220"><template #default="{ row }"><div class="wrap">{{ row.reason }}</div></template></el-table-column>
            <el-table-column :label="t('emr.requester')" width="110" prop="requestedName" />
            <el-table-column :label="t('common.status')" width="90"><template #default="{ row }"><el-tag v-if="row.status" size="small" :type="UTAG[row.status]">{{ t(`emr.unlockStatus.${row.status}`) }}</el-tag></template></el-table-column>
            <el-table-column :label="t('emr.handled')" min-width="160">
              <template #default="{ row }"><template v-if="row.handledName">{{ row.handledName }} {{ dateTime(row.handledAt).slice(5, 16) }}<div v-if="row.handleComment" class="hint wrap">{{ row.handleComment }}</div></template></template>
            </el-table-column>
            <el-table-column :label="t('common.actions')" width="200" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" @click="openDoc(row)">{{ t('emr.open') }}</el-button>
                <template v-if="row.status === 'PENDING'">
                  <el-button link type="success" data-test="unlock-approve" @click="approve(row)">{{ t('emr.approve') }}</el-button>
                  <el-button link type="danger" data-test="unlock-reject" @click="reject(row)">{{ t('emr.reject') }}</el-button>
                </template>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane :label="t('emr.tl.rules')" name="rules">
          <el-table :data="rules" size="small" border data-test="rule-table">
            <el-table-column :label="t('emr.tl.ruleKind')" width="90"><template #default="{ row }">{{ row.kind ? t(`emr.tl.kind.${row.kind}`) : '' }}</template></el-table-column>
            <el-table-column :label="t('emr.tl.ruleName')" min-width="260"><template #default="{ row }">{{ row.name ? ln({ name: row.name, nameEn: row.nameEn }) : '' }}<div class="hint">{{ row.basis }}</div></template></el-table-column>
            <el-table-column :label="t('emr.docTypeLabel')" width="130"><template #default="{ row }">{{ docTypeLabel(row.docType) }}</template></el-table-column>
            <el-table-column :label="t('emr.tl.ruleCheck')" min-width="170">
              <template #default="{ row }">{{ row.kind === 'TIME' ? anchorLabel(row) : tl.concept(row.conceptId) }}</template>
            </el-table-column>
            <el-table-column :label="t('emr.tl.limit')" width="170">
              <template #default="{ row }">
                <div v-if="row.kind === 'TIME'" class="num" :data-test="`rule-hours-${row.code}`"><el-input-number v-model="row.hours" :min="0" :max="720" size="small" controls-position="right" style="width: 100px" @change="row.dirty = true" /> {{ t('emr.tl.hourUnit') }}</div>
                <div v-else-if="row.maxLen != null" class="num"><el-input-number v-model="row.maxLen" :min="1" :max="2000" size="small" controls-position="right" style="width: 100px" @change="row.dirty = true" /> {{ t('emr.tl.charUnit') }}</div>
                <span v-else class="hint">{{ t('emr.tl.notEmpty') }}</span>
              </template>
            </el-table-column>
            <el-table-column :label="t('emr.tl.enabled')" width="80"><template #default="{ row }"><el-switch v-model="row.enabled" size="small" @change="row.dirty = true" /></template></el-table-column>
            <el-table-column :label="t('common.actions')" width="80" fixed="right">
              <template #default="{ row }"><el-button link type="primary" :disabled="!row.dirty" :data-test="`rule-save-${row.code}`" @click="saveRule(row)">{{ t('common.save') }}</el-button></template>
            </el-table-column>
          </el-table>
          <p class="hint">{{ t('emr.tl.rulesHint') }}</p>
        </el-tab-pane>
      </el-tabs>
    </div>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 10px; align-items: center; margin-bottom: 12px; flex-wrap: wrap; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; }
.pager { margin-top: 12px; justify-content: flex-end; }
.ml4 { margin-left: 4px; }
.wrap { white-space: normal; word-break: break-all; line-height: 1.5; }
.badge { margin-left: 4px; }
.items { padding: 4px 16px 4px 48px; display: flex; flex-direction: column; gap: 6px; }
.item { display: flex; gap: 8px; align-items: center; }
.iname { font-weight: 500; }
.grow { flex: 1; }
.tags { display: flex; gap: 4px; flex-wrap: wrap; }
.num { display: flex; align-items: center; gap: 4px; }
</style>
