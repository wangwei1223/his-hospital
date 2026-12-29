<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { frontPageApi, orgApi } from '@/api'
import type { FpDiag, FpIssue, FpKind, FpOp, FpSaveForm, FrontPage, Icd } from '@/api/types'
import { useAuthStore } from '@/stores/auth'
import { useDictStore } from '@/stores/dict'
import { useFormat } from '@/composables/useFormat'
import DictSelect from '@/components/DictSelect.vue'
import IcdSelect from '@/components/IcdSelect.vue'
import { buildDocument, printHtml } from '@/print/engine'
import { FEE_GROUPS, frontSheetHtml } from './frontPagePrint'

/**
 * 住院病案首页（EMR-07）。
 * - 医生：首次打开时建立并自动带入；灰色为系统字段；保存、校验、重新带入、提交（有错误不能提交）
 * - 病案室编码员：待编码审核时可修改诊断与手术的编码和名称、病案质量，审核通过（锁定）或退回；已审核可撤销审核或退回
 * - 医生提交时的诊断与手术留存快照，编码员改动处标出
 */
const route = useRoute()
const router = useRouter()
const { t } = useI18n()
const auth = useAuthStore()
const dict = useDictStore()
const { dateTime, dictLabel } = useFormat()
const admissionId = String(route.params.admissionId)

const SYSTEM = new Set(['orgName', 'orgCode', 'admitTimes', 'recordNo', 'admissionNo', 'name', 'gender', 'birthDate', 'age', 'ageMonths',
  'admitTime', 'admitDept', 'admitWard', 'transferDepts', 'dischargeTime', 'dischargeDept', 'dischargeWard', 'losDays', 'coder'])
const CODER = new Set(['qualityGrade', 'qcDoctor', 'qcNurse', 'qcDate'])
const DICTS = ['GENDER', 'NATIONALITY', 'ETHNICITY', 'ID_TYPE', 'OCCUPATION', 'MARITAL', 'CONTACT_RELATION', 'DISCHARGE_WAY', 'FP_PAY_METHOD',
  'FP_ADMIT_ROUTE', 'FP_ADMIT_COND', 'FP_ALLERGY', 'FP_AUTOPSY', 'FP_READMIT', 'FP_ABO', 'FP_RH', 'FP_OP_LEVEL', 'FP_INCISION', 'FP_HEALING',
  'FP_ANESTHESIA', 'FP_QUALITY']

type FieldType = 'text' | 'dict' | 'secret' | 'staff' | 'nurse' | 'date' | 'num'
interface Field { key: string; type?: FieldType; dict?: string; span?: number; show?: () => boolean }
const BASIC: Field[] = [
  { key: 'orgName', span: 12 }, { key: 'orgCode' }, { key: 'payMethod', type: 'dict', dict: 'FP_PAY_METHOD' },
  { key: 'healthCardNo' }, { key: 'admitTimes' }, { key: 'recordNo' }, { key: 'admissionNo' },
  { key: 'name' }, { key: 'gender', type: 'dict', dict: 'GENDER' }, { key: 'birthDate' }, { key: 'age' },
  { key: 'ageMonths' }, { key: 'nationality', type: 'dict', dict: 'NATIONALITY' }, { key: 'newbornBirthWeight', type: 'num' }, { key: 'newbornAdmitWeight', type: 'num' },
  { key: 'birthplace' }, { key: 'nativePlace' }, { key: 'ethnicity', type: 'dict', dict: 'ETHNICITY' }, { key: 'idType', type: 'dict', dict: 'ID_TYPE' },
  { key: 'idNo', type: 'secret' }, { key: 'occupation', type: 'dict', dict: 'OCCUPATION' }, { key: 'marital', type: 'dict', dict: 'MARITAL' }, { key: 'phone', type: 'secret' },
  { key: 'currentAddress', type: 'secret', span: 12 }, { key: 'currentPostcode' }, { key: 'householdPostcode' },
  { key: 'householdAddress', type: 'secret', span: 12 }, { key: 'workUnit', span: 12 },
  { key: 'workAddress', type: 'secret', span: 12 }, { key: 'workPhone', type: 'secret' }, { key: 'workPostcode' },
  { key: 'contactName' }, { key: 'contactRelation', type: 'dict', dict: 'CONTACT_RELATION' }, { key: 'contactPhone', type: 'secret' }, { key: 'contactAddress', type: 'secret', span: 18 },
]
const STAY: Field[] = [
  { key: 'admitRoute', type: 'dict', dict: 'FP_ADMIT_ROUTE' }, { key: 'admitTime' }, { key: 'admitDept' }, { key: 'admitWard' },
  { key: 'transferDepts', span: 12 }, { key: 'dischargeTime' }, { key: 'dischargeDept' }, { key: 'dischargeWard' }, { key: 'losDays' },
]
const DIAG_EXTRA: Field[] = [
  { key: 'allergyFlag', type: 'dict', dict: 'FP_ALLERGY' }, { key: 'allergyDrugs', span: 12, show: () => data.allergyFlag === '2' },
  { key: 'autopsy', type: 'dict', dict: 'FP_AUTOPSY' }, { key: 'abo', type: 'dict', dict: 'FP_ABO' }, { key: 'rh', type: 'dict', dict: 'FP_RH' },
]
const SIGN: Field[] = [
  { key: 'director', type: 'staff' }, { key: 'chief', type: 'staff' }, { key: 'attending', type: 'staff' }, { key: 'resident', type: 'staff' },
  { key: 'primaryNurse', type: 'nurse' }, { key: 'refresher' }, { key: 'intern' }, { key: 'coder' },
  { key: 'qualityGrade', type: 'dict', dict: 'FP_QUALITY' }, { key: 'qcDoctor', type: 'staff' }, { key: 'qcNurse', type: 'nurse' }, { key: 'qcDate', type: 'date' },
]
const LEAVE: Field[] = [
  { key: 'dischargeWay', type: 'dict', dict: 'DISCHARGE_WAY', span: 12 },
  { key: 'receivingOrg', span: 12, show: () => data.dischargeWay === '2' || data.dischargeWay === '3' },
  { key: 'readmit31', type: 'dict', dict: 'FP_READMIT' }, { key: 'readmitPurpose', span: 12, show: () => data.readmit31 === '2' },
]
/** 校验问题的字段 → 所在区块（点击问题时滚动定位） */
const SECTION_OF: Record<string, string> = {}
for (const [sec, list] of [['basic', BASIC], ['stay', STAY], ['diag', DIAG_EXTRA], ['sign', SIGN], ['leave', LEAVE]] as const)
  for (const f of list) SECTION_OF[f.key] = sec
Object.assign(SECTION_OF, { outpatientDiag: 'diag', diagnoses: 'diag', externalCause: 'diag', pathology: 'diag', pathologyNo: 'diag',
  operations: 'ops', coma: 'leave', fees: 'fees' })

const page = ref<FrontPage | null>(null)
const notCreated = ref(false)
const loading = ref(true)
const busy = ref('')
const data = reactive<Record<string, string>>({})
const secretEdit = reactive<Record<string, string>>({})
const outDiag = ref<FpDiag>({ kind: 'OUTPATIENT' })
const extDiag = ref<FpDiag>({ kind: 'EXTERNAL' })
const pathDiag = ref<FpDiag>({ kind: 'PATHOLOGY' })
const disDiags = ref<FpDiag[]>([])
const ops = ref<FpOp[]>([])
const issues = ref<FpIssue[] | null>(null)
const logsVisible = ref(false)
const doctors = ref<string[]>([])
const nurses = ref<string[]>([])

const canEdit = computed(() => !!page.value?.canEdit)
const canCode = computed(() => !!page.value?.canCode)
const isCoder = computed(() => auth.has('emr:coding'))
const diagEditable = computed(() => canEdit.value || canCode.value)
const disabled = (key: string) => SYSTEM.has(key) || (CODER.has(key) ? !canCode.value : !canEdit.value)
const errorFields = computed(() => new Set((issues.value ?? []).filter((i) => i.level === 'ERROR').map((i) => i.field)))
const statusType = (s?: string) => (s === 'CODED' ? 'success' : s === 'SUBMITTED' ? 'primary' : s === 'RETURNED' ? 'danger' : 'warning')

function apply(p: FrontPage) {
  page.value = p
  notCreated.value = false
  for (const k of Object.keys(data)) delete data[k]
  Object.assign(data, p.data)
  for (const k of Object.keys(secretEdit)) delete secretEdit[k]
  const clone = <T>(x: T): T => JSON.parse(JSON.stringify(x))
  const one = (k: FpKind): FpDiag => clone(p.diagnoses.find((x) => x.kind === k) ?? { kind: k })
  outDiag.value = one('OUTPATIENT')
  extDiag.value = one('EXTERNAL')
  pathDiag.value = one('PATHOLOGY')
  disDiags.value = clone([...p.diagnoses.filter((x) => x.kind === 'MAIN'), ...p.diagnoses.filter((x) => x.kind === 'OTHER')])
  ops.value = clone(p.operations)
}

function form(): FpSaveForm {
  const has = (x: FpDiag) => !!(x.code || x.name)
  const dis = disDiags.value.filter(has).map((x, i) => ({ ...x, kind: (i === 0 ? 'MAIN' : 'OTHER') as FpKind }))
  const secret: Record<string, string> = {}
  for (const [k, v] of Object.entries(secretEdit)) if (v && v.trim()) secret[k] = v.trim()
  return {
    baseVersion: page.value!.version, data: { ...data }, secret,
    diagnoses: [outDiag.value, ...dis, extDiag.value, pathDiag.value].filter(has),
    operations: ops.value.filter((o) => o.code || o.name),
  }
}

async function load() {
  loading.value = true
  try {
    const p = await frontPageApi.byAdmission(admissionId)
    if (p) apply(p)
    else notCreated.value = true
  } finally { loading.value = false }
}

async function create() {
  busy.value = 'create'
  try { apply(await frontPageApi.create(admissionId)) } finally { busy.value = '' }
}

async function run<T>(name: string, fn: () => Promise<T>): Promise<T | undefined> {
  busy.value = name
  try { return await fn() } finally { busy.value = '' }
}

async function save(silent = false) {
  const p = await run('save', () => frontPageApi.save(page.value!.id, form()))
  if (p) { apply(p); if (!silent) ElMessage.success(t('common.saved')) }
}

async function check() {
  if (canEdit.value || canCode.value) await save(true)
  const r = await run('check', () => frontPageApi.check(page.value!.id))
  if (r) showIssues(r)
}

function showIssues(r: FpIssue[]) {
  issues.value = r
  if (!r.length) ElMessage.success(t('fp.checkPassed'))
}

async function refresh() {
  await ElMessageBox.confirm(t('fp.refreshConfirm'), t('fp.refresh'), { type: 'warning' })
  const p = await run('refresh', () => frontPageApi.refresh(page.value!.id))
  if (p) { apply(p); issues.value = null; ElMessage.success(t('common.operationDone')) }
}

async function submit() {
  await ElMessageBox.confirm(t('fp.submitConfirm'), t('fp.submit'), { type: 'info' })
  const r = await run('submit', () => frontPageApi.submit(page.value!.id, form()))
  if (!r) return
  apply(r.page)
  issues.value = r.issues.length ? r.issues : null
  if (r.ok) ElMessage.success(t('fp.submitted'))
  else ElMessage.warning(t('fp.hasErrors'))
}

async function code() {
  await ElMessageBox.confirm(t('fp.codeConfirm'), t('fp.code'), { type: 'info' })
  const r = await run('code', () => frontPageApi.code(page.value!.id, form()))
  if (!r) return
  apply(r.page)
  issues.value = r.issues.length ? r.issues : null
  if (r.ok) ElMessage.success(t('fp.coded'))
  else ElMessage.warning(t('fp.hasErrors'))
}

async function askReason(title: string): Promise<string> {
  const { value } = await ElMessageBox.prompt(t('fp.reasonPh'), title, {
    inputValidator: (v) => !!v?.trim() || t('fp.reasonPh'), inputPlaceholder: t('fp.reasonPh'),
  })
  return value.trim()
}

async function returnDoc() {
  const reason = await askReason(t('fp.returnReason'))
  const p = await run('return', () => frontPageApi.returnToDoctor(page.value!.id, reason))
  if (p) { apply(p); ElMessage.success(t('common.operationDone')) }
}

async function reopen() {
  const reason = await askReason(t('fp.reopenReason'))
  const p = await run('reopen', () => frontPageApi.reopen(page.value!.id, reason))
  if (p) { apply(p); ElMessage.success(t('common.operationDone')) }
}

async function print() {
  const p = await run('print', () => frontPageApi.forPrint(page.value!.id))
  if (!p) return
  await dict.load(DICTS)
  await printHtml(buildDocument(frontSheetHtml(p, { t, dictLabel }), { w: 210, h: 297 }, t('fp.title')))
}

// ---------------------------------------------------------------- 诊断与手术
function pickDiag(row: FpDiag, icd: Icd | null) { if (icd) row.name = icd.name }
function pickOp(row: FpOp, icd: Icd | null) {
  if (!icd) return
  row.name = icd.name
  if (icd.opLevel && !row.opLevel) row.opLevel = icd.opLevel
}
function addDiag() { disDiags.value.push({ kind: disDiags.value.length ? 'OTHER' : 'MAIN' }) }
function setMain(i: number) { const [x] = disDiags.value.splice(i, 1); disDiags.value.unshift(x!) }
function addOp() { ops.value.push({}) }

/** 与医生提交时的快照对照：当前行不在快照中 = 编码员修改；快照行不在当前中 = 已删除 */
const sig = (x: { kind?: string; code?: string | null; name?: string | null }) => `${x.kind ?? ''}|${x.code ?? ''}|${x.name ?? ''}`
const snapshot = computed(() => page.value?.doctorSnapshot ?? null)
const snapDiagSigs = computed(() => new Set((snapshot.value?.diagnoses ?? []).map(sig)))
const snapOpSigs = computed(() => new Set((snapshot.value?.operations ?? []).map((o) => sig({ code: o.code, name: o.name }))))
const curSigs = computed(() => new Set((page.value?.diagnoses ?? []).map(sig)))
const curOpSigs = computed(() => new Set((page.value?.operations ?? []).map((o) => sig({ code: o.code, name: o.name }))))
const diagChanged = (x: FpDiag, i?: number) => !!snapshot.value && !snapDiagSigs.value.has(sig({ ...x, kind: i === undefined ? x.kind : i === 0 ? 'MAIN' : 'OTHER' }))
const opChanged = (o: FpOp) => !!snapshot.value && !snapOpSigs.value.has(sig({ code: o.code, name: o.name }))
const snapshotDiff = computed(() => !!snapshot.value && (
  (snapshot.value.diagnoses.some((x) => !curSigs.value.has(sig(x))) || (page.value?.diagnoses ?? []).some((x) => !snapDiagSigs.value.has(sig(x))))
  || snapshot.value.operations.some((o) => !curOpSigs.value.has(sig({ code: o.code, name: o.name })))
  || (page.value?.operations ?? []).some((o) => !snapOpSigs.value.has(sig({ code: o.code, name: o.name })))))

// ---------------------------------------------------------------- 校验结果
const KINDS = ['OUTPATIENT', 'MAIN', 'OTHER', 'EXTERNAL', 'PATHOLOGY']
const issueText = (i: FpIssue) => t(`fp.chk.${i.key}`, {
  field: t(`fp.f.${i.field}`),
  a0: KINDS.includes(i.args[0] ?? '') ? t(`fp.kind.${i.args[0]}`) : (i.args[0] ?? ''),
  a1: i.args[1] ?? '',
})
const errCount = computed(() => (issues.value ?? []).filter((i) => i.level === 'ERROR').length)
const warnCount = computed(() => (issues.value ?? []).filter((i) => i.level === 'WARN').length)
function locate(i: FpIssue) {
  document.getElementById(`fp-sec-${SECTION_OF[i.field] ?? 'basic'}`)?.scrollIntoView({ behavior: 'smooth', block: 'start' })
}

function back() {
  if (route.query.from === 'coding') router.push('/emr/coding')
  else if (window.history.length > 1) router.back()
  else router.push('/emr/coding')
}

onMounted(async () => {
  dict.load(DICTS)
  orgApi.staffOptions({ staffType: 'DOCTOR' }).then((r) => { doctors.value = [...new Set(r.map((s) => s.name))] }).catch(() => undefined)
  orgApi.staffOptions({ staffType: 'NURSE' }).then((r) => { nurses.value = [...new Set(r.map((s) => s.name))] }).catch(() => undefined)
  await load()
})
</script>

<template>
  <div v-loading="loading" class="fp">
    <div class="fp-head">
      <el-button icon="ArrowLeft" data-test="fp-back" @click="back">{{ t('fp.back') }}</el-button>
      <h3>{{ t('fp.title') }}</h3>
      <template v-if="page">
        <span class="who">{{ data.name }} · {{ page.admissionNo }}</span>
        <el-tag :type="statusType(page.status)" data-test="fp-status">{{ t(`fp.status.${page.status}`) }}</el-tag>
        <span v-if="page.submittedName && page.status !== 'DRAFT'" class="muted small">{{ t('fp.submittedBy', { name: page.submittedName, at: dateTime(page.submittedAt).slice(0, 16) }) }}</span>
        <span v-if="page.codedName" class="muted small">{{ t('fp.codedBy', { name: page.codedName, at: dateTime(page.codedAt).slice(0, 16) }) }}</span>
        <span class="grow" />
        <el-button v-if="canEdit || canCode" :loading="busy === 'save'" data-test="fp-save" @click="save()">{{ t('fp.save') }}</el-button>
        <el-button v-if="canEdit || canCode" :loading="busy === 'check'" data-test="fp-check" @click="check">{{ t('fp.check') }}</el-button>
        <el-button v-if="canEdit" :loading="busy === 'refresh'" data-test="fp-refresh" @click="refresh">{{ t('fp.refresh') }}</el-button>
        <el-tooltip v-if="canEdit" :disabled="page.canSubmit" :content="t('fp.notDischarged')">
          <span><el-button type="primary" :disabled="!page.canSubmit" :loading="busy === 'submit'" data-test="fp-submit" @click="submit">{{ t('fp.submit') }}</el-button></span>
        </el-tooltip>
        <el-button v-if="canCode" type="primary" :loading="busy === 'code'" data-test="fp-code" @click="code">{{ t('fp.code') }}</el-button>
        <el-button v-if="isCoder && (page.status === 'SUBMITTED' || page.status === 'CODED')" type="danger" plain :loading="busy === 'return'"
                   data-test="fp-return" @click="returnDoc">{{ t('fp.return') }}</el-button>
        <el-button v-if="isCoder && page.status === 'CODED'" :loading="busy === 'reopen'" data-test="fp-reopen" @click="reopen">{{ t('fp.reopen') }}</el-button>
        <el-button icon="Printer" :loading="busy === 'print'" data-test="fp-print" @click="print">{{ t('fp.print') }}</el-button>
        <el-button data-test="fp-logs" @click="logsVisible = true">{{ t('fp.logs') }}</el-button>
      </template>
    </div>

    <el-empty v-if="notCreated" :description="t('fp.notCreated')">
      <el-button v-if="auth.has('emr:write')" type="primary" :loading="busy === 'create'" data-test="fp-create" @click="create">{{ t('fp.create') }}</el-button>
    </el-empty>

    <template v-if="page">
      <el-alert v-if="page.status === 'RETURNED' && page.returnReason" type="error" :closable="false" show-icon class="mb"
                :title="`${t('fp.returnReason')}：${page.returnReason}`" data-test="fp-return-reason" />
      <el-alert v-if="page.archived" type="info" :closable="false" show-icon class="mb" :title="t('arc.bannerShort')" data-test="fp-archived" />
      <el-alert v-if="canCode" type="info" :closable="false" show-icon class="mb" :title="t('fp.coderHint')" />
      <el-alert v-else-if="canEdit" type="info" :closable="false" class="mb" :title="t('fp.systemHint')" />

      <el-card v-if="issues" shadow="never" class="mb issues" data-test="fp-issues">
        <template #header>
          <b>{{ t('fp.issues') }}</b>
          <span class="muted small hint">{{ t('fp.issueCount', { e: errCount, w: warnCount }) }}</span>
          <el-button link class="fr" @click="issues = null">{{ t('common.close') }}</el-button>
        </template>
        <div v-for="(i, n) in issues" :key="n" class="issue" data-test="fp-issue" @click="locate(i)">
          <el-tag :type="i.level === 'ERROR' ? 'danger' : 'warning'" size="small">{{ i.level === 'ERROR' ? '✕' : '!' }}</el-tag>
          <span>{{ issueText(i) }}</span>
        </div>
      </el-card>

      <el-form label-position="top" class="fp-form" @submit.prevent>
        <template v-for="sec in ([['basic', BASIC], ['stay', STAY]] as const)" :key="sec[0]">
          <el-card :id="`fp-sec-${sec[0]}`" shadow="never" class="mb">
            <template #header><b>{{ t(`fp.sec.${sec[0]}`) }}</b></template>
            <el-row :gutter="12">
              <template v-for="f in sec[1]" :key="f.key">
                <el-col v-if="!f.show || f.show()" :xs="24" :sm="12" :md="f.span ?? 6">
                  <el-form-item :label="t(`fp.f.${f.key}`)" :class="{ 'fp-err': errorFields.has(f.key) }">
                    <DictSelect v-if="f.type === 'dict'" v-model="data[f.key]" :type="f.dict!" :disabled="disabled(f.key)" :data-test="`fp-${f.key}`" />
                    <el-input v-else-if="f.type === 'secret'" v-model="secretEdit[f.key]" :disabled="disabled(f.key)" :data-test="`fp-${f.key}`"
                              :placeholder="page.secret[f.key] ? `${page.secret[f.key]}${canEdit ? '（' + t('fp.secretPh') + '）' : ''}` : (canEdit ? t('fp.secretPh') : '')" />
                    <el-input v-else v-model="data[f.key]" :disabled="disabled(f.key)" :data-test="`fp-${f.key}`" />
                  </el-form-item>
                </el-col>
              </template>
            </el-row>
          </el-card>
        </template>

        <!-- 诊断 -->
        <el-card id="fp-sec-diag" shadow="never" class="mb">
          <template #header><b>{{ t('fp.sec.diag') }}</b></template>
          <el-row :gutter="12">
            <el-col :xs="24" :md="8">
              <el-form-item :label="t('fp.f.outpatientDiag')" :class="{ 'fp-err': errorFields.has('outpatientDiag') }">
                <el-input v-model="outDiag.name" :disabled="!diagEditable" data-test="fp-out-name" />
              </el-form-item>
            </el-col>
            <el-col :xs="24" :md="6">
              <el-form-item :label="t('fp.codeCol')">
                <IcdSelect v-model="outDiag.code" system="ICD10-CN" scope="DIAG" :name="outDiag.name" :disabled="!diagEditable"
                           data-test="fp-out-code" @pick="pickDiag(outDiag, $event)" />
              </el-form-item>
            </el-col>
          </el-row>
          <div class="sub" :class="{ 'fp-err': errorFields.has('diagnoses') }">{{ t('fp.f.diagnoses') }}</div>
          <el-table :data="disDiags" border size="small" class="mb" data-test="fp-dis">
            <el-table-column :label="t('fp.kindCol')" width="130">
              <template #default="{ $index }">
                <el-tag v-if="$index === 0" type="danger" size="small">{{ t('fp.kind.MAIN') }}</el-tag>
                <span v-else>{{ t('fp.kind.OTHER') }}</span>
              </template>
            </el-table-column>
            <el-table-column :label="t('fp.nameCol')" min-width="220">
              <template #default="{ row, $index }">
                <el-input v-if="row" v-model="row.name" :disabled="!diagEditable" size="small" :data-test="`fp-dis-name-${$index}`" />
              </template>
            </el-table-column>
            <el-table-column :label="t('fp.codeCol')" min-width="230">
              <template #default="{ row, $index }">
                <div v-if="row" class="code-cell">
                  <IcdSelect v-model="row.code" system="ICD10-CN" scope="DIAG" :name="row.name" :disabled="!diagEditable" :data-test="`fp-dis-code-${$index}`"
                             @pick="pickDiag(row, $event)" />
                  <el-tag v-if="diagChanged(row, $index)" type="warning" size="small" effect="plain" data-test="fp-changed">{{ t('fp.changed') }}</el-tag>
                </div>
              </template>
            </el-table-column>
            <el-table-column :label="t('fp.condCol')" width="170">
              <template #default="{ row, $index }">
                <DictSelect v-if="row" v-model="row.admitCondition" type="FP_ADMIT_COND" :disabled="!diagEditable" :data-test="`fp-dis-cond-${$index}`" />
              </template>
            </el-table-column>
            <el-table-column v-if="diagEditable" :label="t('common.actions')" width="190">
              <template #default="{ $index }">
                <el-button v-if="$index > 0" link type="primary" @click="setMain($index)">{{ t('fp.setMain') }}</el-button>
                <el-button link type="danger" @click="disDiags.splice($index, 1)">{{ t('common.delete') }}</el-button>
              </template>
            </el-table-column>
          </el-table>
          <el-button v-if="diagEditable" size="small" icon="Plus" class="mb" data-test="fp-add-diag" @click="addDiag">{{ t('fp.addDiag') }}</el-button>
          <el-row :gutter="12">
            <el-col :xs="24" :md="8">
              <el-form-item :label="t('fp.f.externalCause')" :class="{ 'fp-err': errorFields.has('externalCause') }">
                <el-input v-model="extDiag.name" :disabled="!diagEditable" data-test="fp-ext-name" />
              </el-form-item>
            </el-col>
            <el-col :xs="24" :md="6">
              <el-form-item :label="t('fp.codeCol')">
                <IcdSelect v-model="extDiag.code" system="ICD10-CN" scope="EXTERNAL" :name="extDiag.name" :disabled="!diagEditable"
                           data-test="fp-ext-code" @pick="pickDiag(extDiag, $event)" />
              </el-form-item>
            </el-col>
          </el-row>
          <el-row :gutter="12">
            <el-col :xs="24" :md="8">
              <el-form-item :label="t('fp.f.pathology')">
                <el-input v-model="pathDiag.name" :disabled="!diagEditable" data-test="fp-path-name" />
              </el-form-item>
            </el-col>
            <el-col :xs="24" :md="6">
              <el-form-item :label="t('fp.codeCol')">
                <IcdSelect v-model="pathDiag.code" system="ICD10-CN" scope="MORPH" :name="pathDiag.name" :disabled="!diagEditable"
                           data-test="fp-path-code" @pick="pickDiag(pathDiag, $event)" />
              </el-form-item>
            </el-col>
            <el-col :xs="24" :md="4">
              <el-form-item :label="t('fp.f.pathologyNo')">
                <el-input v-model="data.pathologyNo" :disabled="disabled('pathologyNo')" data-test="fp-pathologyNo" />
              </el-form-item>
            </el-col>
          </el-row>
          <el-row :gutter="12">
            <template v-for="f in DIAG_EXTRA" :key="f.key">
              <el-col v-if="!f.show || f.show()" :xs="24" :sm="12" :md="f.span ?? 6">
                <el-form-item :label="t(`fp.f.${f.key}`)" :class="{ 'fp-err': errorFields.has(f.key) }">
                  <DictSelect v-if="f.type === 'dict'" v-model="data[f.key]" :type="f.dict!" :disabled="disabled(f.key)" :data-test="`fp-${f.key}`" />
                  <el-input v-else v-model="data[f.key]" :disabled="disabled(f.key)" :data-test="`fp-${f.key}`" />
                </el-form-item>
              </el-col>
            </template>
          </el-row>
        </el-card>

        <!-- 医师签名与质控 -->
        <el-card id="fp-sec-sign" shadow="never" class="mb">
          <template #header><b>{{ t('fp.sec.sign') }}</b></template>
          <el-row :gutter="12">
            <el-col v-for="f in SIGN" :key="f.key" :xs="24" :sm="12" :md="f.span ?? 6">
              <el-form-item :label="t(`fp.f.${f.key}`)" :class="{ 'fp-err': errorFields.has(f.key) }">
                <DictSelect v-if="f.type === 'dict'" v-model="data[f.key]" :type="f.dict!" :disabled="disabled(f.key)" :data-test="`fp-${f.key}`" />
                <el-select v-else-if="f.type === 'staff' || f.type === 'nurse'" v-model="data[f.key]" filterable allow-create default-first-option clearable
                           :placeholder="t('fp.pickStaff')" :disabled="disabled(f.key)" style="width: 100%" :data-test="`fp-${f.key}`">
                  <el-option v-for="n in (f.type === 'nurse' ? nurses : doctors)" :key="n" :value="n" :label="n" />
                </el-select>
                <el-date-picker v-else-if="f.type === 'date'" v-model="data[f.key]" type="date" value-format="YYYY-MM-DD" :disabled="disabled(f.key)"
                                style="width: 100%" :data-test="`fp-${f.key}`" />
                <el-input v-else v-model="data[f.key]" :disabled="disabled(f.key)" :data-test="`fp-${f.key}`" />
              </el-form-item>
            </el-col>
          </el-row>
        </el-card>

        <!-- 手术及操作 -->
        <el-card id="fp-sec-ops" shadow="never" class="mb">
          <template #header><b :class="{ 'fp-err': errorFields.has('operations') }">{{ t('fp.sec.ops') }}</b></template>
          <el-table :data="ops" border size="small" class="mb" data-test="fp-ops">
            <el-table-column :label="t('fp.codeCol')" min-width="200">
              <template #default="{ row, $index }">
                <div v-if="row" class="code-cell">
                  <IcdSelect v-model="row.code" system="ICD9CM3-CN" :name="row.name" :disabled="!diagEditable" :data-test="`fp-op-code-${$index}`" @pick="pickOp(row, $event)" />
                  <el-tag v-if="opChanged(row)" type="warning" size="small" effect="plain">{{ t('fp.changed') }}</el-tag>
                </div>
              </template>
            </el-table-column>
            <el-table-column :label="t('fp.nameCol')" min-width="180">
              <template #default="{ row, $index }"><el-input v-if="row" v-model="row.name" size="small" :disabled="!diagEditable" :data-test="`fp-op-name-${$index}`" /></template>
            </el-table-column>
            <el-table-column :label="t('fp.opDate')" width="190">
              <template #default="{ row, $index }">
                <el-date-picker v-if="row" v-model="row.opDate" type="datetime" size="small" format="YYYY-MM-DD HH:mm" value-format="YYYY-MM-DDTHH:mm:ss"
                                :disabled="!canEdit" style="width: 100%" :data-test="`fp-op-date-${$index}`" />
              </template>
            </el-table-column>
            <el-table-column :label="t('fp.opLevel')" width="120">
              <template #default="{ row }">
                <el-select v-if="row" v-model="row.opLevel" size="small" clearable :disabled="!diagEditable" style="width: 100%">
                  <el-option v-for="o in dict.items.FP_OP_LEVEL ?? []" :key="o.itemCode" :value="Number(o.itemCode)" :label="dictLabel('FP_OP_LEVEL', o.itemCode)" />
                </el-select>
              </template>
            </el-table-column>
            <el-table-column v-for="k in (['surgeon', 'assistant1', 'assistant2'] as const)" :key="k" :label="t(`fp.${k}`)" width="120">
              <template #default="{ row }">
                <el-select v-if="row" v-model="row[k]" size="small" filterable allow-create default-first-option clearable :disabled="!canEdit" style="width: 100%">
                  <el-option v-for="n in doctors" :key="n" :value="n" :label="n" />
                </el-select>
              </template>
            </el-table-column>
            <el-table-column :label="t('fp.incision')" width="110">
              <template #default="{ row }"><DictSelect v-if="row" v-model="row.incision" type="FP_INCISION" :disabled="!canEdit" /></template>
            </el-table-column>
            <el-table-column :label="t('fp.healing')" width="96">
              <template #default="{ row }"><DictSelect v-if="row" v-model="row.healing" type="FP_HEALING" :disabled="!canEdit" /></template>
            </el-table-column>
            <el-table-column :label="t('fp.anesthesia')" width="130">
              <template #default="{ row }"><DictSelect v-if="row" v-model="row.anesthesia" type="FP_ANESTHESIA" :disabled="!canEdit" /></template>
            </el-table-column>
            <el-table-column :label="t('fp.anesthetist')" width="110">
              <template #default="{ row }"><el-input v-if="row" v-model="row.anesthetist" size="small" :disabled="!canEdit" /></template>
            </el-table-column>
            <el-table-column v-if="diagEditable" :label="t('common.actions')" width="70">
              <template #default="{ $index }"><el-button link type="danger" @click="ops.splice($index, 1)">{{ t('common.delete') }}</el-button></template>
            </el-table-column>
          </el-table>
          <el-button v-if="diagEditable" size="small" icon="Plus" data-test="fp-add-op" @click="addOp">{{ t('fp.addOp') }}</el-button>
        </el-card>

        <!-- 医生提交时的快照（编码员修改对照） -->
        <el-card v-if="snapshot && snapshotDiff" shadow="never" class="mb snap" data-test="fp-snapshot">
          <template #header><b>{{ t('fp.snapshot') }}</b></template>
          <div v-for="(x, n) in snapshot.diagnoses" :key="'d' + n" class="snap-row" :class="{ removed: !curSigs.has(sig(x)) }">
            <span class="muted">{{ t(`fp.kind.${x.kind}`) }}</span> {{ x.name }} <b>{{ x.code }}</b>
            <el-tag v-if="!curSigs.has(sig(x))" type="info" size="small">{{ t('fp.removed') }}</el-tag>
          </div>
          <div v-for="(o, n) in snapshot.operations" :key="'o' + n" class="snap-row" :class="{ removed: !curOpSigs.has(sig({ code: o.code, name: o.name })) }">
            <span class="muted">{{ t('fp.f.operations') }}</span> {{ o.name }} <b>{{ o.code }}</b>
          </div>
        </el-card>

        <!-- 离院情况 -->
        <el-card id="fp-sec-leave" shadow="never" class="mb">
          <template #header><b>{{ t('fp.sec.leave') }}</b></template>
          <el-row :gutter="12">
            <template v-for="f in LEAVE" :key="f.key">
              <el-col v-if="!f.show || f.show()" :xs="24" :sm="12" :md="f.span ?? 6">
                <el-form-item :label="t(`fp.f.${f.key}`)" :class="{ 'fp-err': errorFields.has(f.key) }">
                  <DictSelect v-if="f.type === 'dict'" v-model="data[f.key]" :type="f.dict!" :disabled="disabled(f.key)" :data-test="`fp-${f.key}`" />
                  <el-input v-else v-model="data[f.key]" :disabled="disabled(f.key)" :data-test="`fp-${f.key}`" />
                </el-form-item>
              </el-col>
            </template>
          </el-row>
          <div class="sub">{{ t('fp.f.coma') }}</div>
          <div v-for="pre in ['comaBefore', 'comaAfter']" :key="pre" class="coma">
            <span class="coma-l">{{ t(`fp.f.${pre}`) }}</span>
            <template v-for="u in (['D', 'H', 'M'] as const)" :key="u">
              <el-input v-model="data[pre + u]" :disabled="!canEdit" class="coma-i" :data-test="`fp-${pre}${u}`" />
              <span>{{ t(u === 'D' ? 'fp.days' : u === 'H' ? 'fp.hours' : 'fp.minutes') }}</span>
            </template>
          </div>
        </el-card>

        <!-- 住院费用 -->
        <el-card id="fp-sec-fees" shadow="never" class="mb">
          <template #header>
            <b>{{ t('fp.sec.fees') }}</b>
            <span class="muted small hint">{{ t('fp.feeHint') }}</span>
          </template>
          <div class="fee-total" data-test="fp-fee-total">
            {{ t('fp.fee.feeTotal') }}：<b>{{ data.feeTotal ?? '0.00' }}</b>
            <span class="ml">{{ t('fp.fee.feeSelf') }}：{{ data.feeSelf || '—' }}</span>
          </div>
          <table class="fees">
            <tr v-for="g in FEE_GROUPS" :key="g.group">
              <td class="g">{{ t(`fp.feeGroup.${g.group}`) }}</td>
              <td>
                <span v-for="k in g.items" :key="k" class="fee" :class="{ sub: k.length > 3 }" :data-test="`fp-fee-${k}`">
                  {{ t(`fp.fee.${k}`) }}：<b>{{ data[k] ?? '0.00' }}</b>
                </span>
              </td>
            </tr>
          </table>
        </el-card>
      </el-form>

      <el-drawer v-model="logsVisible" :title="t('fp.logs')" size="420px">
        <el-timeline data-test="fp-log-list">
          <el-timeline-item v-for="(l, n) in page.logs" :key="n" :timestamp="dateTime(l.createdAt).slice(0, 16)">
            <b>{{ t(`fp.action.${l.action}`) }}</b> · {{ l.operatorName }}
            <div v-if="l.comment" class="muted">{{ l.comment }}</div>
          </el-timeline-item>
        </el-timeline>
      </el-drawer>
    </template>
  </div>
</template>

<style scoped>
.fp { padding: 12px 16px; }
.fp-head { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin-bottom: 12px; position: sticky; top: 0; z-index: 5;
  background: var(--el-bg-color-page, #f5f7fa); padding: 6px 0; }
.fp-head h3 { margin: 0 8px 0 4px; }
.who { font-weight: 600; }
.grow { flex: 1; }
.mb { margin-bottom: 12px; }
.ml { margin-left: 24px; }
.fr { float: right; }
.muted { color: var(--el-text-color-secondary); }
.small { font-size: 12px; }
.hint { margin-left: 10px; }
.sub { font-weight: 600; margin: 4px 0 8px; }
.fp-form :deep(.el-form-item) { margin-bottom: 10px; }
.fp-err :deep(.el-form-item__label), .fp-err.sub, b.fp-err { color: var(--el-color-danger); }
.issues .issue { display: flex; gap: 8px; align-items: center; padding: 3px 0; cursor: pointer; }
.issues .issue:hover span { text-decoration: underline; }
.code-cell { display: flex; gap: 6px; align-items: center; }
.snap-row { padding: 2px 0; }
.snap-row.removed { text-decoration: line-through; color: var(--el-text-color-secondary); }
.coma { display: flex; align-items: center; gap: 6px; margin-bottom: 6px; }
.coma-l { width: 90px; }
.coma-i { width: 72px; }
.fee-total { margin-bottom: 8px; }
table.fees { width: 100%; border-collapse: collapse; }
table.fees td { border: 1px solid var(--el-border-color-lighter); padding: 6px 8px; vertical-align: top; }
table.fees td.g { width: 160px; font-weight: 600; white-space: nowrap; }
.fee { display: inline-block; margin-right: 18px; }
.fee.sub { color: var(--el-text-color-secondary); }
</style>
