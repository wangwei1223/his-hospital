<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { caseApi } from '@/api'
import type { CaseDefect, EmrCase, ScoreItem } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useAuthStore } from '@/stores/auth'
import { useDictStore } from '@/stores/dict'
import { CASE_TAG, DOC_TAG, FIX_TAG, FP_TAG, GRADE_TAG } from '@/emr/caseStatus'

/**
 * 病案评审（EMR-09）与归档（EMR-10）：质控员开始评审、自动检查、增删改扣分、退回整改、复核、通过、重新评审；
 * 病案室归档、撤销归档。病历文书与首页只读查阅。
 */
const { t, locale } = useI18n()
const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const { dateTime, dictLabel, age } = useFormat()
const { ln } = useLocaleName()
const admissionId = route.params.admissionId as string

const c = ref<EmrCase | null>(null)
const items = ref<ScoreItem[]>([])
const loading = ref(false)
const logsOpen = ref(false)
const st = computed(() => c.value?.status ?? 'NONE')
/** 评审中、整改后复审时可以改扣分 */
const editable = computed(() => !!c.value?.canReview && (st.value === 'SCORING' || st.value === 'RECTIFIED'))
const pendingCount = computed(() => c.value?.defects.filter((d) => d.fixStatus === 'PENDING').length ?? 0)
const text = (x: { content: string; contentEn: string | null }) => (locale.value === 'en-US' && x.contentEn ? x.contentEn : x.content)
const num = (v: number | null | undefined) => (v == null ? '' : String(Number(v)))
/** 单条问题超过该评分项封顶时按封顶显示（总分同样按评分项封顶计算，DEF-028） */
const isCapped = (r: { deduct: number; maxPoints: number | null }) => r.maxPoints != null && Number(r.deduct) > Number(r.maxPoints)
const capped = (r: { deduct: number; maxPoints: number | null }) => (isCapped(r) ? Number(r.maxPoints) : Number(r.deduct))

async function load() {
  loading.value = true
  try { c.value = await caseApi.byAdmission(admissionId) } finally { loading.value = false }
}
async function run(p: Promise<EmrCase>, msg?: string) {
  c.value = await p
  if (msg) ElMessage.success(msg)
}
async function ask(title: string, required: boolean, placeholder = t('fqc.reasonPh')) {
  const r = await ElMessageBox.prompt(placeholder, title, {
    inputType: 'textarea', inputValidator: (v) => (required && !(v ?? '').trim() ? t('fqc.reasonPh') : (v ?? '').length > 500 ? '≤ 500' : true),
  })
  return (r.value ?? '').trim()
}

const start = () => run(caseApi.start(admissionId))
async function recheck() {
  try { await ElMessageBox.confirm(t('fqc.recheckConfirm'), t('common.confirmTitle'), { type: 'warning' }) } catch { return }
  await run(caseApi.recheck(c.value!.id!))
}
async function doReturn() {
  let remark: string
  try { remark = await ask(t('fqc.return'), false, `${t('fqc.returnConfirm', { n: pendingCount.value })}\n${t('fqc.remarkPh')}`) } catch { return }
  await run(caseApi.returnForFix(c.value!.id!, remark || undefined), t('fqc.status.RETURNED'))
}
async function pass() {
  let remark: string
  try { remark = await ask(t('fqc.pass'), false, `${t('fqc.passConfirm')}\n${t('fqc.remarkPh')}`) } catch { return }
  await run(caseApi.pass(c.value!.id!, remark || undefined), t('fqc.status.PASSED'))
}
async function reopen() {
  let reason: string
  try { reason = await ask(t('fqc.reopenReason'), true) } catch { return }
  await run(caseApi.reopen(c.value!.id!, reason))
}
const verify = (d: CaseDefect) => run(caseApi.verify(d.id))
async function reject(d: CaseDefect) {
  let reason: string
  try { reason = await ask(t('fqc.rejectReason'), true) } catch { return }
  await run(caseApi.reject(d.id, reason))
}
async function remove(d: CaseDefect) {
  try { await ElMessageBox.confirm(t('fqc.deleteConfirm'), t('common.confirmTitle'), { type: 'warning' }) } catch { return }
  await run(caseApi.deleteDefect(d.id))
}
async function archive() {
  try { await ElMessageBox.confirm(t('arc.archiveConfirm', { n: 1 }), t('common.confirmTitle'), { type: 'warning' }) } catch { return }
  await run(caseApi.archive(admissionId), t('arc.archivedOk', { n: 1 }))
}
async function revoke() {
  let reason: string
  try { reason = await ask(t('arc.revoke'), true, `${t('arc.revokeHint')}\n${t('arc.revokeReason')}`) } catch { return }
  await run(caseApi.unarchive(admissionId, reason))
}

// ---------------------------------------------------------------- 添加 / 修改问题
const dlg = reactive({ visible: false, id: '', saving: false, itemId: '', qty: 1, documentId: '' as string, note: '', fixRequired: true })
const pickedItem = computed(() => items.value.find((i) => i.id === dlg.itemId))
const CATS = ['FRONT_PAGE', 'ADMISSION', 'COURSE', 'DISCHARGE', 'CONSENT', 'GENERAL']
async function openDefect(d?: CaseDefect) {
  if (!items.value.length) items.value = await caseApi.items(true)
  Object.assign(dlg, d
    ? { id: d.id, itemId: d.itemId, qty: d.qty, documentId: d.documentId ?? '', note: d.note ?? '', fixRequired: d.fixStatus !== 'NONE' }
    : { id: '', itemId: '', qty: 1, documentId: '', note: '', fixRequired: true })
  dlg.visible = true
}
function pickItem() {
  // 选了评分项：有关联文书类型时预选该类型的第一份文书
  const dt = pickedItem.value?.docType
  if (!dlg.id && dt && !dlg.documentId) dlg.documentId = c.value?.documents.find((x) => x.docType === dt)?.id ?? ''
}
async function saveDefect() {
  if (!dlg.itemId) return
  const f = { itemId: dlg.itemId, qty: dlg.qty, documentId: dlg.documentId || null, note: dlg.note.trim() || null, fixRequired: dlg.fixRequired }
  dlg.saving = true
  try {
    await run(dlg.id ? caseApi.updateDefect(dlg.id, f) : caseApi.addDefect(c.value!.id!, f))
    dlg.visible = false
  } finally { dlg.saving = false }
}

const openDoc = (docId?: string) => router.push({ path: '/emr/editor', query: { patientId: c.value!.patientId, admissionId, from: 'case', ...(docId ? { docId } : {}) } })
const openFrontPage = () => router.push({ path: `/emr/front-page/${admissionId}`, query: { from: 'case' } })
const back = () => (window.history.length > 1 ? router.back() : router.push(auth.has('emr:finalqc') ? '/emr/final-qc' : '/emr/archive'))
onMounted(() => { useDictStore().load(['GENDER']); load() })
</script>

<template>
  <div v-loading="loading" class="page-wrap">
    <template v-if="c">
      <!-- 患者与状态 -->
      <el-card shadow="never" class="mb">
        <div class="head">
          <el-button size="small" icon="Back" data-test="cr-back" @click="back">{{ t('fqc.back') }}</el-button>
          <b class="name">{{ c.patientName }}</b>
          <span class="muted">{{ dictLabel('GENDER', c.genderCode) }} {{ age(c.age) }} · {{ c.admissionNo }} · {{ c.patientNo }}</span>
          <span class="muted">{{ ln({ name: c.deptName, nameEn: c.deptNameEn ?? undefined }) }} · {{ ln({ name: c.doctorName ?? '', nameEn: c.doctorNameEn ?? undefined }) }}</span>
          <span class="muted">{{ dateTime(c.wardInAt).slice(0, 10) }} ~ {{ dateTime(c.dischargedAt).slice(0, 10) }} ({{ c.days }})</span>
          <el-tag :type="CASE_TAG[c.status]" data-test="cr-status">{{ t(`fqc.status.${c.status}`) }}</el-tag>
          <span v-if="c.round" class="muted">{{ t('fqc.round', { n: c.round }) }}</span>
          <span class="grow" />
          <el-button size="small" data-test="cr-docs" @click="openDoc()">{{ t('fqc.viewDocs') }}</el-button>
          <el-button size="small" data-test="cr-fp" @click="openFrontPage">{{ t('fqc.frontPage') }}
            <el-tag :type="FP_TAG[c.fpStatus]" size="small" class="ml">{{ t(`fp.status.${c.fpStatus}`) }}</el-tag></el-button>
          <el-button v-if="c.logs.length" size="small" data-test="cr-logs" @click="logsOpen = true">{{ t('fqc.logs') }}</el-button>
        </div>
        <el-alert v-if="c.status === 'ARCHIVED'" type="info" :closable="false" show-icon class="mt" data-test="cr-archived"
                  :title="t('arc.banner', { name: c.archivedName ?? '', at: dateTime(c.archivedAt).slice(0, 16) })" />
      </el-card>

      <el-row :gutter="12">
        <!-- 左：得分、操作、归档条件、文书 -->
        <el-col :span="7">
          <el-card shadow="never" class="mb">
            <template v-if="c.status === 'NONE'">
              <p class="muted">{{ c.canReview ? t('fqc.notStarted') : t('fqc.notDischarged') }}</p>
              <el-button v-if="c.canReview" type="primary" data-test="cr-start" @click="start">{{ t('fqc.start') }}</el-button>
            </template>
            <template v-else>
              <div class="score-box">
                <div>
                  <div class="muted small">{{ t('fqc.currentScore') }}</div>
                  <span class="score" data-test="cr-score">{{ num(c.score) }}</span>
                  <el-tag v-if="c.grade" :type="GRADE_TAG[c.grade]" effect="dark" data-test="cr-grade">{{ t(`fqc.grade.${c.grade}`) }}</el-tag>
                  <el-tag v-if="c.veto" type="danger" class="ml">{{ t('fqc.vetoTag') }}</el-tag>
                </div>
                <div v-if="c.firstScore != null" class="muted" data-test="cr-first">{{ t('fqc.firstScoreLabel') }} {{ num(c.firstScore) }}
                  {{ c.firstGrade ? t(`fqc.grade.${c.firstGrade}`) : '' }}</div>
              </div>
              <div class="muted small">{{ t('fqc.scoreHint', { a: c.gradeA, b: c.gradeB }) }}</div>
              <div v-if="c.reviewerName" class="muted small mt">{{ t('fqc.reviewer') }}：{{ c.reviewerName }} {{ dateTime(c.reviewedAt).slice(0, 16) }}
                <span v-if="c.returnCount"> · {{ t('fqc.returned') }} {{ c.returnCount }}</span></div>
              <div v-if="c.remark" class="remark">{{ t('fqc.remark') }}：{{ c.remark }}</div>
              <div class="actions">
                <el-button v-if="editable" data-test="cr-recheck" @click="recheck">{{ t('fqc.recheck') }}</el-button>
                <el-button v-if="editable" data-test="cr-add" @click="openDefect()">{{ t('fqc.addDefect') }}</el-button>
                <el-button v-if="editable && pendingCount" type="warning" data-test="cr-return" @click="doReturn">{{ t('fqc.return') }} ({{ pendingCount }})</el-button>
                <el-button v-if="c.canReview && ['SCORING', 'RETURNED', 'RECTIFIED'].includes(c.status)" type="success" data-test="cr-pass" @click="pass">{{ t('fqc.pass') }}</el-button>
                <el-button v-if="c.canReview && c.status === 'PASSED'" data-test="cr-reopen" @click="reopen">{{ t('fqc.reopen') }}</el-button>
                <el-button v-if="c.canArchive" type="primary" data-test="cr-archive" @click="archive">{{ t('arc.archive') }}</el-button>
                <el-button v-if="c.canUnarchive" type="danger" plain data-test="cr-revoke" @click="revoke">{{ t('arc.revoke') }}</el-button>
              </div>
            </template>
          </el-card>

          <el-card shadow="never" class="mb">
            <template #header><b>{{ t('fqc.blockers') }}</b></template>
            <div v-if="c.status === 'ARCHIVED'" class="muted">{{ t('fqc.status.ARCHIVED') }} · {{ c.archivedName }} {{ dateTime(c.archivedAt).slice(0, 16) }}</div>
            <div v-else-if="!c.blockers.length" class="ok" data-test="cr-ready">{{ t('fqc.ready') }}</div>
            <div v-for="b in c.blockers" :key="b" class="blocker" :data-test="`cr-blocker-${b}`"><el-icon><WarningFilled /></el-icon> {{ t(`fqc.blocker.${b}`) }}</div>
            <div v-if="c.archiveDue && c.status !== 'ARCHIVED'" class="small mt" :class="c.archiveOverdue ? 'danger' : 'muted'">
              {{ t('fqc.archiveDue') }}：{{ c.archiveDue }} <span v-if="c.archiveOverdue">（{{ t('fqc.overdue') }}）</span></div>
          </el-card>

          <el-card shadow="never">
            <template #header><b>{{ t('fqc.docs') }}</b></template>
            <div v-if="!c.documents.length" class="muted">{{ t('fqc.noDocs') }}</div>
            <div v-for="d in c.documents" :key="d.id" class="doc" :data-test="`cr-doc-${d.docType}`" @click="openDoc(d.id)">
              <span>{{ d.title }}</span>
              <el-tag :type="DOC_TAG[d.status]" size="small">{{ t(`emr.status.${d.status}`) }}</el-tag>
              <div class="muted small">{{ d.authorName }} · {{ dateTime(d.recordAt).slice(0, 16) }}</div>
            </div>
          </el-card>
        </el-col>

        <!-- 右：扣分与整改 -->
        <el-col :span="17">
          <el-card shadow="never">
            <template #header><b>{{ t('fqc.defects') }}</b>
              <span v-if="c.mainDiagName" class="muted small hint">{{ t('fqc.mainDiag') }}：{{ c.mainDiagName }} {{ c.mainDiagCode }}</span></template>
            <el-table :data="c.defects" border size="small" :empty-text="t('fqc.noDefects')" data-test="cr-defects">
              <el-table-column :label="t('fqc.roundCol')" width="50" align="center">
                <template #default="{ row }">{{ row?.round ?? '' }}</template>
              </el-table-column>
              <el-table-column :label="t('fqc.category')" width="96">
                <template #default="{ row }"><div class="wrap">{{ row?.category ? t(`fqc.cat.${row.category}`) : '' }}</div></template>
              </el-table-column>
              <el-table-column :label="t('fqc.content')" min-width="210">
                <template #default="{ row }">
                  <div v-if="row?.id" class="wrap">
                    <span :data-test="`cr-def-${row.itemCode}`">{{ text(row) }}</span>
                    <el-tag v-if="row.veto" type="danger" size="small" effect="dark" class="ml">{{ t('fqc.vetoTag') }}</el-tag>
                    <el-tag size="small" type="info" class="ml">{{ t(`fqc.source.${row.source}`) }}</el-tag>
                    <div v-if="row.note" class="muted small">{{ row.note }}</div>
                    <el-link v-if="row.documentId" type="primary" class="small" @click="openDoc(row.documentId)">{{ row.docTitle }}</el-link>
                  </div>
                </template>
              </el-table-column>
              <el-table-column :label="t('fqc.deduct')" width="100" align="right">
                <template #default="{ row }">
                  <template v-if="row?.id">
                    <template v-if="!row.veto">
                      <b data-test="cr-deduct">{{ num(capped(row)) }}</b>
                      <el-tag v-if="isCapped(row)" size="small" type="info" class="cap-tag">{{ t('fqc.capped') }}</el-tag>
                    </template>
                    <div class="muted small">{{ row.qty }} × {{ num(row.points) }}<span v-if="row.maxPoints != null"> ≤ {{ num(row.maxPoints) }}</span></div>
                  </template>
                </template>
              </el-table-column>
              <el-table-column :label="t('fqc.fixStatus')" min-width="140">
                <template #default="{ row }">
                  <template v-if="row?.fixStatus">
                    <el-tag :type="FIX_TAG[row.fixStatus]" size="small" :data-test="`cr-fix-${row.itemCode}`">{{ t(`fqc.fix.${row.fixStatus}`) }}</el-tag>
                    <div v-if="row.fixedName" class="muted small">{{ t('fqc.fixedBy', { name: row.fixedName, at: dateTime(row.fixedAt).slice(5, 16) }) }}</div>
                    <div v-if="row.fixedNote" class="small">{{ row.fixedNote }}</div>
                    <div v-if="row.verifyComment && row.fixStatus === 'PENDING'" class="danger small">{{ t('fqc.verifyComment', { c: row.verifyComment }) }}</div>
                    <div v-if="row.fixStatus === 'VERIFIED' && row.verifiedName" class="muted small">{{ t('fqc.verifiedBy', { name: row.verifiedName, at: dateTime(row.verifiedAt).slice(5, 16) }) }}</div>
                  </template>
                </template>
              </el-table-column>
              <el-table-column :label="t('fqc.responsible')" width="86">
                <template #default="{ row }">{{ row?.responsibleName ?? '' }}</template>
              </el-table-column>
              <el-table-column :label="t('common.actions')" width="116" fixed="right">
                <template #default="{ row }">
                  <template v-if="row?.id">
                    <template v-if="editable && (row.fixStatus === 'NONE' || row.fixStatus === 'PENDING')">
                      <el-button link type="primary" :data-test="`cr-edit-${row.itemCode}`" @click="openDefect(row)">{{ t('fqc.edit') }}</el-button>
                      <el-button link type="danger" :data-test="`cr-del-${row.itemCode}`" @click="remove(row)">{{ t('fqc.delete') }}</el-button>
                    </template>
                    <template v-if="c.canReview && ['RETURNED', 'RECTIFIED'].includes(c.status) && (row.fixStatus === 'FIXED' || (row.fixStatus === 'PENDING' && c.status === 'RETURNED'))">
                      <el-button link type="success" :data-test="`cr-verify-${row.itemCode}`" @click="verify(row)">{{ t('fqc.verify') }}</el-button>
                    </template>
                    <el-button v-if="c.canReview && c.status === 'RECTIFIED' && row.fixStatus === 'FIXED'" link type="danger"
                               :data-test="`cr-reject-${row.itemCode}`" @click="reject(row)">{{ t('fqc.reject') }}</el-button>
                  </template>
                </template>
              </el-table-column>
            </el-table>
          </el-card>
        </el-col>
      </el-row>

      <!-- 添加 / 修改问题 -->
      <el-dialog v-model="dlg.visible" :title="dlg.id ? t('fqc.edit') : t('fqc.addDefect')" width="600px" data-test="cr-dlg">
        <el-form label-width="100px">
          <el-form-item :label="t('fqc.item')">
            <el-select v-model="dlg.itemId" filterable :disabled="!!dlg.id" :placeholder="t('fqc.itemPh')" style="width: 100%" data-test="crd-item" @change="pickItem">
              <el-option-group v-for="cat in CATS" :key="cat" :label="t(`fqc.cat.${cat}`)">
                <el-option v-for="i in items.filter((x) => x.category === cat)" :key="i.id" :value="i.id" :label="`${i.code} ${text(i)}`" />
              </el-option-group>
            </el-select>
            <div v-if="pickedItem" class="muted small">
              <template v-if="pickedItem.veto">{{ t('fqc.vetoTag') }} · {{ t('fqc.vetoHint') }}</template>
              <template v-else>{{ t('fqc.perPoint', { p: num(pickedItem.points) }) }}<span v-if="pickedItem.maxPoints != null">，{{ t('fqc.cap', { m: num(pickedItem.maxPoints) }) }}</span></template>
            </div>
          </el-form-item>
          <el-form-item :label="t('fqc.qty')"><el-input-number v-model="dlg.qty" :min="1" :max="99" data-test="crd-qty" /></el-form-item>
          <el-form-item :label="t('fqc.document')">
            <el-select v-model="dlg.documentId" clearable :placeholder="t('fqc.noDoc')" style="width: 100%" data-test="crd-doc">
              <el-option v-for="d in c.documents" :key="d.id" :value="d.id" :label="`${d.title}（${d.authorName}）`" />
            </el-select>
          </el-form-item>
          <el-form-item :label="t('fqc.note')"><el-input v-model="dlg.note" type="textarea" :rows="2" maxlength="500" :placeholder="t('fqc.notePh')" data-test="crd-note" /></el-form-item>
          <el-form-item :label="t('fqc.fixRequired')"><el-switch v-model="dlg.fixRequired" data-test="crd-fix" /></el-form-item>
        </el-form>
        <template #footer>
          <el-button @click="dlg.visible = false">{{ t('common.cancel') }}</el-button>
          <el-button type="primary" :disabled="!dlg.itemId" :loading="dlg.saving" data-test="crd-save" @click="saveDefect">{{ t('common.save') }}</el-button>
        </template>
      </el-dialog>

      <el-drawer v-model="logsOpen" :title="t('fqc.logs')" size="420px">
        <el-timeline>
          <el-timeline-item v-for="(l, k) in c.logs" :key="k" :timestamp="dateTime(l.createdAt).slice(0, 16)">
            <b>{{ t(`fqc.action.${l.action}`) }}</b> · {{ l.operatorName }} <span class="muted small">{{ t('fqc.round', { n: l.round }) }}</span>
            <div v-if="l.comment" class="muted">{{ l.comment }}</div>
          </el-timeline-item>
        </el-timeline>
      </el-drawer>
    </template>
  </div>
</template>

<style scoped>
.page-wrap { padding: 12px 16px; }
.mb { margin-bottom: 12px; }
.mt { margin-top: 8px; }
.ml { margin-left: 4px; }
.head { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.name { font-size: 16px; }
.grow { flex: 1; }
.muted { color: var(--el-text-color-secondary); }
.small { font-size: 12px; }
.hint { margin-left: 10px; font-weight: normal; }
.danger { color: var(--el-color-danger); }
.ok { color: var(--el-color-success); }
.score-box { display: flex; justify-content: space-between; align-items: flex-end; margin-bottom: 6px; }
.score { font-size: 34px; font-weight: 700; margin-right: 8px; }
.remark { margin-top: 6px; padding: 6px 8px; background: var(--el-fill-color-lighter); border-radius: 4px; }
.actions { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 12px; }
.actions .el-button { margin: 0; }
.blocker { color: var(--el-color-warning-dark-2); display: flex; align-items: center; gap: 4px; line-height: 1.8; }
.wrap { white-space: normal; word-break: break-word; }
.doc { padding: 6px 4px; border-bottom: 1px dashed var(--el-border-color-lighter); cursor: pointer; }
.doc:hover { background: var(--el-fill-color-lighter); }
.doc .el-tag { margin-left: 6px; }
.cap-tag { margin-left: 4px; }
</style>
