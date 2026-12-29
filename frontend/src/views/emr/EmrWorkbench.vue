<script setup lang="ts">
/**
 * 病历书写工作台（EMR-01/02/03/04/05）。
 * 编辑器：canvas-editor（Canvas 绘制、自带分页/页眉页脚/控件/留痕对比）。
 * - 表单模式：只能在控件内填写（结构化）；自由编辑：整篇可改
 * - 保存即生成新版本；提交后锁定；版本可查看、可与上一版对比
 * - 打印：有本地助手时静默打印（逐页渲染为图片），否则浏览器打印
 * - 住院病历（?admissionId&from=ipd）：按住院记录列出文书；须审签的文书提交后"待审签"，上级医师审阅（可改，留痕）后签名或退回
 * - 引用报告：本次就诊 / 住院已出的检验检查结果插入病历
 * - 已完成的文书：书写医师"申请解锁"（病案质控员审批）；质控员（?from=qc）只读查阅、"质控退回"（EMR-05）
 * - 修改记录：版本（可选任一版本作对比基准，右侧列出字段变化）+ 操作记录
 */
import Editor, { EditorMode, LocationPosition, type IEditorData, type IEditorOption } from '@hufe921/canvas-editor'
import SealBadge from '@/components/SealBadge.vue'
import dayjs from 'dayjs'
import { ElMessage, ElMessageBox } from 'element-plus'
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, shallowRef } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { caseApi, emrApi, ipdApi, orgApi, patientApi } from '@/api'
import type { Admission, Allergy, EmrCase, EmrContext, EmrDocDetail, EmrDocRow, EmrLogRow, EmrTemplateRow, EmrTlItem, EmrValue, EmrVersionRow, ExamDetail, Patient, PatientHealth } from '@/api/types'
import { useAuthStore } from '@/stores/auth'
import { archiveValues, fillArchive, type ArchiveValues } from '@/emr/archive'
import { diffAllergies, hasChanges, type AllergySync } from '@/emr/allergySync'
import CatalogPicker from '@/components/CatalogPicker.vue'
import { useDictStore } from '@/stores/dict'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { agent, AgentError, hasCapability } from '@/agent'
import { printApi } from '@/print'
import { CONCEPTS } from '@/emr/concepts'
import { BUILTIN, IPD_TYPES, OPD_TYPES, SINGLE_TYPES, control } from '@/emr/templates'
import { byUrgency, TL_TAG, useTimeLimit } from '@/emr/timeLimit'
import { clearAuto, conceptLabel, extract, fillCodes, fillValues, missingRequired, prependValues, type PreviewValue } from '@/emr/document'

const { t, locale } = useI18n()
const auth = useAuthStore()
const dict = useDictStore()
const { dateTime, age, dictLabel } = useFormat()
const { ln } = useLocaleName()
const ALL_TYPES = Object.keys(BUILTIN)

const canvasBox = ref<HTMLDivElement>()
const canvasWrap = ref<HTMLDivElement>()
// 缩放：'fit' = 编辑区比病历纸窄时自动缩小到正好放下（不放大）；小屏（如 1366×768）不再左右被裁（TC-102）
const PAGE_WIDTH = 794
const zoom = ref<'fit' | number>('fit')
const zoomOptions = [0.6, 0.8, 1, 1.2]
function targetScale() {
  if (zoom.value !== 'fit') return zoom.value
  const w = (canvasWrap.value?.clientWidth ?? PAGE_WIDTH) - 32
  return Math.max(0.5, Math.min(1, Math.floor((w / PAGE_WIDTH) * 100) / 100))
}
let appliedScale = 1
function applyZoom() {
  const e = editor.value
  const s = targetScale()
  if (!e || s === appliedScale) return
  appliedScale = s
  e.command.executePageScale(s)
}
let resizeObs: ResizeObserver | undefined
const editor = shallowRef<Editor>()
const ctx = ref<EmrContext>()
const hospitalName = ref('')

// ---------------------------------------------------------------- 患者与文书列表
const route = useRoute()
const router = useRouter()
/** 从门诊医生站进入：带患者和就诊号，新建的病历关联到这次就诊。 */
const visitId = typeof route.query.visitId === 'string' ? route.query.visitId : undefined
const fromClinic = route.query.from === 'clinic'
/** 从住院医生站进入：带住院记录，文书列表与新建都按这次住院。docId：直接打开某份文书（如待审签列表）。 */
const admissionId = typeof route.query.admissionId === 'string' ? route.query.admissionId : undefined
const fromIpd = route.query.from === 'ipd'
const fromQc = route.query.from === 'qc'
/** 从终末质控 / 病案归档的病案页进入（只读查阅），返回病案页 */
const fromCase = route.query.from === 'case'
const canWrite = computed(() => auth.has('emr:write'))
const openDocId = typeof route.query.docId === 'string' ? route.query.docId : undefined
const admission = ref<Admission | null>(null)
const DOC_TYPES = admissionId ? IPD_TYPES : OPD_TYPES
const patient = ref<Patient | null>(null)
const patientOptions = ref<Patient[]>([])
const searching = ref(false)
const docs = ref<EmrDocRow[]>([])

async function searchPatients(keyword: string) {
  if (!keyword) return
  searching.value = true
  try { patientOptions.value = (await patientApi.search({ keyword, page: 1, size: 20 })).records } finally { searching.value = false }
}
async function pickPatient(id: string) {
  if (!(await confirmDiscard())) return
  patient.value = patientOptions.value.find((p) => p.id === id) ?? null
  closeDoc()
  await Promise.all([loadDocs(), loadArchive()])
}

// ---------------------------------------------------------------- 患者档案：过敏史、病史（书写时引用）
const allergies = ref<Allergy[]>([])
const health = ref<PatientHealth | null>(null)
/** 每次引用前重新获取，保证用的是档案最新内容。没有病史查看权限时只引用过敏史。 */
async function loadArchive() {
  if (!patient.value) return
  const d = await patientApi.detail(patient.value.id)
  patient.value = d.patient
  allergies.value = d.allergies
  health.value = auth.has('patient:history') ? await patientApi.health(patient.value.id).catch(() => null) : null
}
const archive = (): ArchiveValues => archiveValues(patient.value?.allergyStatus, allergies.value, health.value, patient.value?.genderCode === '2')
/** 只保留文书中有对应控件的项（门诊病历没有个人史等） */
function present(v: ArchiveValues, data?: IEditorData): ArchiveValues {
  const ids = new Set(extract(data ?? value()).map((x) => x.conceptId))
  return Object.fromEntries(Object.entries(v).filter(([k]) => ids.has(k))) as ArchiveValues
}
/** 提示实际引用了哪几项 */
const appliedMsg = (v: ArchiveValues) => t('emr.archiveApplied', {
  items: Object.keys(v).filter((k) => k !== 'ALLERGY_DETAIL').map((k) => conceptLabel(k, locale.value)).join(locale.value === 'en-US' ? ', ' : '、'),
})

/** 草稿中重新引用档案（档案在病历创建后有更新时）。覆盖病历中的过敏史、既往史。 */
async function refreshFromArchive() {
  await loadArchive()
  const v = present(archive())
  if (!Object.keys(v).length) return ElMessage.info(t('emr.archiveEmpty'))
  try {
    await ElMessageBox.confirm(t('emr.archiveOverwrite'), t('common.confirmTitle'), { type: 'warning' })
  } catch { return }
  const e = editor.value!
  // 逐个设置：canvas-editor 1.4.0 一次设置多个控件（含联动隐藏的控件）时渲染会报错
  for (const [conceptId, x] of Object.entries(v)) e.command.executeSetControlValue({ conceptId, value: x.code ?? (x.text || null) })
  e.command.executeUpdateRuleContext({})   // 过敏史"有/无"联动过敏详情的显示与必填
  onChange()
  ElMessage.success(appliedMsg(v))
}
async function loadDocs() {
  if (admissionId) {
    docs.value = await emrApi.admissionDocuments(admissionId)
    loadLimits()
    loadCase()
  } else docs.value = patient.value ? await emrApi.documents(patient.value.id) : []
}

// ---------------------------------------------------------------- 书写时限（EMR-06）
const tl = useTimeLimit()
const limits = ref<EmrTlItem[]>([])
async function loadLimits() {
  const r = await emrApi.timeLimits(admissionId!).catch(() => null)
  limits.value = (r?.items ?? []).filter((i) => i.state !== 'DONE').sort(byUrgency)
}
/** 点时限项：已有文书就打开，没有就新建该类型（转科记录预选转出 / 转入） */
async function openLimit(i: EmrTlItem) {
  const row = i.docId ? docs.value.find((x) => x.id === i.docId) : undefined
  if (row) return openDoc(row)
  if (!canWrite.value || !patient.value || typeTaken(i.docType)) return
  const preset: Record<string, string> = i.ruleCode === 'T_TRANSFER_OUT' ? { TRANSFER_TYPE: 'OUT' } : i.ruleCode === 'T_TRANSFER_IN' ? { TRANSFER_TYPE: 'IN' } : {}
  await openNew(i.docType, preset)
}

// ---------------------------------------------------------------- 终末质控整改、归档（EMR-09/10）
const emrCase = ref<EmrCase | null>(null)
const archived = computed(() => emrCase.value?.status === 'ARCHIVED')
/** 退回整改中的问题（待整改、已整改待复核），医师逐条标记已整改 */
const rectify = computed(() => emrCase.value?.status === 'RETURNED' ? emrCase.value.defects.filter((d) => d.fixStatus === 'PENDING' || d.fixStatus === 'FIXED') : [])
async function loadCase() { emrCase.value = await caseApi.byAdmission(admissionId!).catch(() => null) }
async function markFixed(id: string) {
  let note = ''
  try {
    note = (await ElMessageBox.prompt(t('fqc.fixNotePh'), t('fqc.markFixed'), { inputType: 'textarea', inputValidator: (v) => (v ?? '').length <= 500 })).value ?? ''
  } catch { return }
  emrCase.value = await caseApi.fix(id, note.trim() || undefined)
  ElMessage.success(t('fqc.fixed'))
}
function openDefectDoc(docId: string | null) {
  const row = docId ? docs.value.find((x) => x.id === docId) : undefined
  if (row) openDoc(row)
}

// ---------------------------------------------------------------- 当前文书
type Draft = { docType: string; title: string; templateId?: string }
const current = ref<EmrDocDetail | null>(null)
const draft = ref<Draft | null>(null)            // 新建未保存
const tplEdit = ref<{ base?: EmrTemplateRow; docType: string } | null>(null)   // 模板设计
const viewing = ref<{ versionNo: number; compare: boolean; base?: number } | null>(null)      // 查看历史版本
const mode = ref<EditorMode>(EditorMode.READONLY)
const baseline = ref('')
const dirty = ref(false)
const preview = ref<PreviewValue[]>([])
const problems = ref<{ controlId?: string; label: string; msg: string }[]>([])
const busy = ref(false)

const isOpen = computed(() => !!current.value || !!draft.value || !!tplEdit.value)
const locked = computed(() => current.value?.status === 'SUBMITTED')
/** 审阅：待审签文书由审签医师打开，可修改（版本记为"审签修改"） */
const reviewing = computed(() => current.value?.status === 'PENDING_SIGN' && current.value.canSign)
/** 书写：新建草稿、模板设计，或本人的草稿 */
const writing = computed(() => !!draft.value || !!tplEdit.value || (current.value?.status === 'DRAFT' && current.value.canEdit))
const editable = computed(() => isOpen.value && !viewing.value && (writing.value || reviewing.value))
const docMode = (d: EmrDocDetail) => ((d.status === 'DRAFT' && d.canEdit) || (d.status === 'PENDING_SIGN' && d.canSign) ? EditorMode.FORM : EditorMode.READONLY)
const title = computed(() => tplEdit.value ? t('emr.designing') : (current.value?.title ?? draft.value?.title ?? ''))

const editorOptions = (): IEditorOption => ({
  locale: locale.value === 'en-US' ? 'en' : 'zhCN',
  mode: EditorMode.READONLY,
  margins: [80, 90, 80, 90],
  header: { top: 30 },
  pageNumber: { format: locale.value === 'en-US' ? 'Page {pageNo} of {pageCount}' : '第{pageNo}页 / 共{pageCount}页' },
  placeholder: { data: '' },
  trace: { author: ctx.value?.doctorName },
})

function value(): IEditorData {
  return editor.value!.command.getValue().data as IEditorData
}
function load(data: IEditorData, m: EditorMode) {
  const e = editor.value!
  e.command.executeSetValue(data)
  setMode(m)
  problems.value = []
  // 渲染后再取基线（编辑器会规范化数据）
  nextTick(() => { baseline.value = JSON.stringify(value()); dirty.value = false; refreshPreview() })
}
function onModeChange(m: string | number | boolean | undefined) { setMode(m as EditorMode) }
function setMode(m: EditorMode) {
  mode.value = m
  editor.value!.command.executeMode(m)
}
let timer: number | undefined
function onChange() {
  clearTimeout(timer)
  timer = window.setTimeout(() => {
    if (!editor.value) return
    if (!viewing.value) dirty.value = isOpen.value && JSON.stringify(value()) !== baseline.value
    if (!viewing.value?.compare) refreshPreview()   // 对比视图里是新旧合并的内容，不提取
    if (problems.value.length && editable.value) validate()   // 问题列表随填写实时消减
  }, 300)
}
function refreshPreview() { preview.value = editor.value ? extract(value()) : [] }

function closeDoc() {
  current.value = null; draft.value = null; tplEdit.value = null; viewing.value = null
  load({ header: [], main: [], footer: [] }, EditorMode.READONLY)
}

async function confirmDiscard(): Promise<boolean> {
  if (!dirty.value) return true
  try {
    await ElMessageBox.confirm(t('emr.discardConfirm'), t('common.confirmTitle'), { type: 'warning' })
    dirty.value = false
    return true
  } catch { return false }
}

async function openDoc(row: EmrDocRow) {
  if (!(await confirmDiscard())) return
  const d = await emrApi.document(row.id)
  current.value = d; draft.value = null; tplEdit.value = null; viewing.value = null
  load(JSON.parse(d.content), docMode(d))
  if (!d.intact) ElMessage.error(t('emr.tampered'))
}

// ---------------------------------------------------------------- 新建
const newDlg = reactive({ show: false, docType: 'OUTPATIENT_RECORD', template: '', title: '', templates: [] as EmrTemplateRow[],
  preset: {} as Record<string, string> })
/** 每次住院只能有一份的文书已存在时不能再新建 */
const typeTaken = (d: string) => !!admissionId && SINGLE_TYPES.includes(d) && docs.value.some((x) => x.docType === d)
async function openNew(type?: string, preset: Record<string, string> = {}) {
  if (!(await confirmDiscard())) return
  newDlg.docType = type && DOC_TYPES.includes(type) ? type : DOC_TYPES.find((d) => !typeTaken(d)) ?? DOC_TYPES[0]!
  newDlg.preset = preset
  await changeNewType()
  newDlg.show = true
}
async function changeNewType() {
  newDlg.template = ''
  newDlg.title = t(`emr.docType.${newDlg.docType}`)
  newDlg.templates = await emrApi.templates(newDlg.docType)
}
/** 模板内容：内置或服务端保存的模板。 */
async function templateContent(docType: string, templateId?: string): Promise<IEditorData> {
  return templateId ? JSON.parse((await emrApi.template(templateId)).content) : BUILTIN[docType]!()
}
/** 系统数据：写入页眉患者信息、科室、医师签名等控件。病历正文使用医院语言（中文名称）。 */
const zhName = (type: string, code?: string | null) => (code ? dict.items[type]?.find((i) => i.itemCode === code)?.name ?? code : '')
const minute = (v?: string | null) => (v ? dayjs(v).format('YYYY-MM-DD HH:mm') : undefined)
function systemValues(): Record<string, string | undefined> {
  const p = patient.value!
  const a = admission.value
  const now = dayjs().format('YYYY-MM-DD HH:mm')
  const v: Record<string, string | undefined> = {
    HOSPITAL_NAME: hospitalName.value,
    PATIENT_NAME: p.name,
    PATIENT_GENDER: zhName('GENDER', p.genderCode),
    PATIENT_AGE: p.age ? p.age.replace(/^(\d+)Y$/, '$1岁').replace(/^(\d+)M$/, '$1月').replace(/^(\d+)D$/, '$1天') : '',
    PATIENT_NO: p.patientNo,
    DEPT_NAME: ctx.value?.deptName ?? '',
    VISIT_TIME: now,
    DOCTOR_SIGN: ctx.value?.doctorName,
  }
  if (a) {
    Object.assign(v, {
      DEPT_NAME: a.deptName, WARD_NAME: a.wardName, BED_NO: a.bedNo ?? '', ADMISSION_NO: a.admissionNo,
      ADMIT_TIME: minute(a.wardInAt ?? a.admittedAt), RECORD_TIME: now,
      ETHNICITY: zhName('ETHNICITY', p.ethnicityCode), MARITAL: zhName('MARITAL', p.maritalCode), OCCUPATION: zhName('OCCUPATION', p.occupationCode),
      ADMIT_DIAGNOSIS: a.diagName ?? undefined, STAY_DAYS: String(a.days), DISCHARGE_TIME: minute(a.dischargedAt),
    })
  }
  return v
}
/** 住院文书引用入院记录：主诉、初步诊断（作为入院诊断）。入院记录未写时用入院登记的诊断。
 *  首次病程：初步诊断同上；病例特点开头预填“患者…，因“主诉”于…入院。”（插在模板预置文字前，医生接着写）。 */
interface AdmissionRef { values: Record<string, string | undefined>; prepend: Record<string, string> }
async function fromAdmissionRecord(docType: string): Promise<AdmissionRef> {
  const ref: AdmissionRef = { values: {}, prepend: {} }
  if (docType === 'ADMISSION_RECORD') return ref
  const row = docs.value.find((x) => x.docType === 'ADMISSION_RECORD')
  const s: Record<string, EmrValue | undefined> = row ? (await emrApi.document(row.id)).structured : {}
  const txt = (k: string) => s[k]?.text?.trim() || undefined
  const regDiag = admission.value?.diagName || undefined
  ref.values.ADMIT_DIAGNOSIS = txt('DIAGNOSIS') ?? regDiag
  if (docType === 'FIRST_COURSE') {
    ref.values.DIAGNOSIS = txt('DIAGNOSIS') ?? regDiag
    const cc = txt('CHIEF_COMPLAINT')
    if (cc) ref.prepend.CASE_FEATURES = caseOpening(cc)
  }
  if (docType === 'TRANSFER_NOTE') ref.values.CHIEF_COMPLAINT = txt('CHIEF_COMPLAINT')
  ref.values = Object.fromEntries(Object.entries(ref.values).filter(([, x]) => x))
  return ref
}
/** 病例特点首句：患者张三，男，65岁，因“反复胸闷3年，加重2天”于2026-12-25 10:30入院。 */
function caseOpening(chiefComplaint: string): string {
  const v = systemValues()
  const who = [v.PATIENT_NAME, v.PATIENT_GENDER, v.PATIENT_AGE].filter(Boolean).join('，')
  return `患者${who}，因“${chiefComplaint.replace(/[。.；;，,\s]+$/, '')}”${v.ADMIT_TIME ? '于' + v.ADMIT_TIME : ''}入院。`
}
async function confirmNew() {
  if (!newDlg.title.trim()) return ElMessage.warning(t('common.required', { field: t('emr.title') }))
  if (typeTaken(newDlg.docType)) return ElMessage.warning(t('emr.singleTaken'))
  await loadArchive()
  const tpl = await templateContent(newDlg.docType, newDlg.template || undefined)
  const fromArchive = present(archive(), tpl)
  const ref: AdmissionRef = admissionId ? await fromAdmissionRecord(newDlg.docType) : { values: {}, prepend: {} }
  const data = fillCodes(fillArchive(prependValues(fillValues(tpl, { ...systemValues(), ...ref.values }), ref.prepend), fromArchive),
    newDlg.docType === 'TRANSFER_NOTE' ? newDlg.preset : {})
  current.value = null; tplEdit.value = null; viewing.value = null
  draft.value = { docType: newDlg.docType, title: newDlg.title.trim(), templateId: newDlg.template || undefined }
  newDlg.show = false
  load(data, EditorMode.FORM)
  dirty.value = true
  if (Object.keys(fromArchive).length) ElMessage.success(appliedMsg(fromArchive))
}

// ---------------------------------------------------------------- 保存 / 提交
async function save(): Promise<boolean> {
  if (tplEdit.value) { openSaveTemplate(); return false }
  if (!editable.value || busy.value) return false
  busy.value = true
  try {
    const content = JSON.stringify(value())
    // 内容与上次保存一致：不产生新版本，明确告诉医生（避免误以为已保存了新内容）
    if (!draft.value && current.value && content === baseline.value) {
      dirty.value = false
      ElMessage.info(t('emr.unchanged', { n: current.value.versionNo }))
      return true
    }
    const before = current.value?.versionNo
    if (draft.value) {
      current.value = await emrApi.create({ patientId: patient.value!.id, ...draft.value, content, visitId, admissionId })
      draft.value = null
      await loadDocs()
    } else if (current.value) {
      current.value = await emrApi.save(current.value.id, { baseVersion: current.value.versionNo, content })
      await loadDocs()
    }
    baseline.value = content
    dirty.value = false
    if (before !== undefined && current.value!.versionNo === before) ElMessage.info(t('emr.unchanged', { n: before }))
    else ElMessage.success(t('emr.savedVersion', { n: current.value!.versionNo }))
    return true
  } catch { return false } finally { busy.value = false }
}

/** 提交前先在本地校验（必填、数值范围），问题列在右侧，点击定位。服务端会再查一遍必填。 */
function validate(): boolean {
  const e = editor.value!
  const list: { controlId?: string; label: string; msg: string }[] = []
  for (const r of e.command.executeValidate()) {
    if (r.errors.length) list.push({ controlId: r.controlId, label: conceptLabel(r.conceptId ?? '', locale.value), msg: r.errors.join('；') })
  }
  for (const m of missingRequired(value())) {
    if (!list.some((x) => x.label === conceptLabel(m.conceptId, locale.value)))
      list.push({ label: conceptLabel(m.conceptId, locale.value), msg: t('emr.requiredEmpty') })
  }
  problems.value = list
  return list.length === 0
}
function locate(p: { controlId?: string }) {
  if (p.controlId) editor.value!.command.executeLocationControl(p.controlId, { position: LocationPosition.AFTER })
}

// ---------------- 提交时把病历中的新过敏信息更新到患者档案（医生确认后，提交成功才写入）
type SyncRow = { include: boolean; allergenType: string; allergenCode: string | null | undefined; allergenName: string; reaction: string; severity: string; source: string }
const syncDlg = reactive({ show: false, rows: [] as SyncRow[], markNone: false, applyNone: true, conflict: [] as Allergy[] })
let syncResolve: ((r: 'update' | 'skip' | 'cancel') => void) | null = null
function closeSync(r: 'update' | 'skip' | 'cancel') { syncDlg.show = false; syncResolve?.(r); syncResolve = null }

async function allergySync(): Promise<AllergySync | null> {
  if (!patient.value || !auth.has('patient:edit')) return null
  await loadArchive()
  const vals = extract(value())
  const flag = vals.find((v) => v.conceptId === 'ALLERGY_FLAG')?.code
  const detail = vals.find((v) => v.conceptId === 'ALLERGY_DETAIL')
  // 过敏详情被规则隐藏时（选了"无"）不参与比对
  return diffAllergies(flag, detail && !detail.hidden ? detail.text : '', patient.value.allergyStatus, allergies.value)
}
function askSync(d: AllergySync): Promise<'update' | 'skip' | 'cancel'> {
  Object.assign(syncDlg, {
    show: true, markNone: d.markNone, applyNone: true, conflict: d.conflict,
    rows: d.newAllergies.map((a) => ({ include: true, allergenType: 'DRUG', allergenCode: null, allergenName: a.allergenName, reaction: a.reaction, severity: a.severity, source: 'SELF' })),
  })
  return new Promise((r) => { syncResolve = r })
}
async function applySync() {
  const pid = patient.value!.id
  let added = 0
  try {
    for (const r of syncDlg.rows.filter((x) => x.include && x.allergenName.trim())) {
      await patientApi.addAllergy(pid, { ...r, allergenName: r.allergenName.trim(), allergenCode: r.allergenType === 'DRUG' ? r.allergenCode : null, severity: r.severity || undefined })
      added++
    }
    if (syncDlg.markNone && syncDlg.applyNone) await patientApi.allergyStatus(pid, 'NONE')
    ElMessage.success(added ? t('emr.syncAdded', { n: added }) : t('emr.syncMarkedNone'))
  } catch {
    // 病历已提交；档案更新失败时提示到患者档案中处理（错误内容已由接口层提示）
    ElMessage.warning(t('emr.syncFailed'))
  }
  await loadArchive()
}

async function submit() {
  if (!validate()) return ElMessage.warning(t('emr.fixProblems', { n: problems.value.length }))
  const sync = await allergySync()
  let decision: 'update' | 'skip' | 'cancel' = 'skip'
  if (sync && hasChanges(sync)) {
    decision = await askSync(sync)
    if (decision === 'cancel') return
  } else {
    try {
      await ElMessageBox.confirm(t('emr.submitConfirm'), t('common.confirmTitle'), { type: 'warning' })
    } catch { return }
  }
  if (draft.value || dirty.value) { if (!(await save())) return }
  busy.value = true
  try {
    // 上级医师签名只属于审签那一版：解锁 / 退回后重新提交时清除旧签名（须审签的由审签时重新写入）
    const data = value()
    const hadSign = extract(data).some((v) => v.conceptId === 'REVIEWER_SIGN' && v.text)
    if (hadSign) fillValues(data, { REVIEWER_SIGN: '' })
    current.value = await emrApi.submit(current.value!.id, { baseVersion: current.value!.versionNo, content: JSON.stringify(data) })
    load(JSON.parse(current.value.content), EditorMode.READONLY)
    dirty.value = false
    await loadDocs()
    ElMessage.success(t(current.value.status === 'PENDING_SIGN' ? 'emr.submittedPending' : 'emr.submitted'))
  } finally { busy.value = false }
  if (decision === 'update' && current.value && current.value.status !== 'DRAFT') await applySync()
}

// ---------------------------------------------------------------- 上级医师审签（EMR-04）
/** 审签：本地校验后，把签名写入"上级医师签名"控件一并提交，锁定文书。 */
async function sign() {
  if (!validate()) return ElMessage.warning(t('emr.fixProblems', { n: problems.value.length }))
  try {
    await ElMessageBox.confirm(t('emr.signConfirm'), t('common.confirmTitle'), { type: 'warning' })
  } catch { return }
  busy.value = true
  try {
    const data = fillValues(value(), { REVIEWER_SIGN: `${ctx.value?.doctorName ?? ''} ${dayjs().format('YYYY-MM-DD HH:mm')}` })
    const d = await emrApi.sign(current.value!.id, { baseVersion: current.value!.versionNo, content: JSON.stringify(data) })
    current.value = d
    load(JSON.parse(d.content), EditorMode.READONLY)
    await loadDocs()
    ElMessage.success(t('emr.signed'))
  } finally { busy.value = false }
}
async function returnSign() {
  let comment = ''
  try {
    comment = (await ElMessageBox.prompt(t('emr.returnPrompt'), t('emr.returnSign'), {
      inputType: 'textarea', inputValidator: (v) => (v && v.trim() ? true : t('emr.returnRequired')),
    })).value.trim()
  } catch { return }
  if (dirty.value && !(await save())) return
  busy.value = true
  try {
    const d = await emrApi.returnSign(current.value!.id, comment)
    current.value = d
    load(JSON.parse(d.content), EditorMode.READONLY)
    await loadDocs()
    ElMessage.success(t('emr.returned'))
  } finally { busy.value = false }
}
/** 删除从未提交过的草稿 */
async function removeDraft() {
  try {
    await ElMessageBox.confirm(t('emr.deleteConfirm', { title: current.value!.title }), t('common.confirmTitle'), { type: 'warning' })
  } catch { return }
  await emrApi.remove(current.value!.id)
  dirty.value = false
  closeDoc()
  await loadDocs()
  ElMessage.success(t('common.deleted'))
}

// ---------------------------------------------------------------- 引用检验检查报告（EMR-03）
const rptDlg = reactive({ show: false, loading: false, rows: [] as ExamDetail[], picked: [] as ExamDetail[], target: 'AUX' as 'AUX' | 'CURSOR' })
const hasAux = computed(() => preview.value.some((v) => v.conceptId === 'AUX_EXAM' && !v.hidden))
async function openReports() {
  rptDlg.show = true
  rptDlg.loading = true
  rptDlg.target = hasAux.value ? 'AUX' : 'CURSOR'
  try {
    rptDlg.rows = await emrApi.reports(admissionId ? { admissionId } : { visitId: visitId ?? current.value?.visitId ?? undefined })
  } finally { rptDlg.loading = false }
}
/** 去掉末尾的句读，避免拼接后出现重复的句号 */
const trimEnd = (v: string) => v.trim().replace(/[。；;，,.\s]+$/, '')
/** 一份报告写成一段文字：日期 项目：结果（异常加↑↓标记）/ 印象。病历用中文名称。 */
function reportText(r: ExamDetail): string {
  const o = r.order, rp = r.report!
  const name = o.items.filter((i) => i.status === 'ACTIVE').map((i) => i.itemName).join('、')
  const day = dayjs(rp.reportedAt).format('YYYY-MM-DD')
  let body: string
  if (rp.kind === 'RESULT') {
    body = rp.results.map((x) => `${x.name} ${x.value ?? ''}${x.unit ? ` ${x.unit}` : ''}${x.flag === 'H' || x.flag === 'HH' ? '↑' : x.flag === 'L' || x.flag === 'LL' ? '↓' : ''}${x.critical ? '（危急值）' : ''}`).join('，')
  } else {
    body = [rp.findings ? `所见：${trimEnd(rp.findings)}` : '', rp.impression ? `印象：${trimEnd(rp.impression)}` : ''].filter(Boolean).join('；')
  }
  return `${day} ${name}：${trimEnd(body)}。`
}
function insertReports() {
  if (!rptDlg.picked.length) return ElMessage.warning(t('emr.pickReport'))
  const txt = rptDlg.picked.map(reportText).join('\n')
  const e = editor.value!
  if (rptDlg.target === 'AUX') {
    const cur = extract(value()).find((v) => v.conceptId === 'AUX_EXAM')?.text ?? ''
    e.command.executeSetControlValue({ conceptId: 'AUX_EXAM', value: cur ? `${cur}\n${txt}` : txt })
  } else {
    e.command.executeInsertElementList(txt.split('\n').flatMap((line, i) => (i ? [{ value: '\n' }, { value: line }] : [{ value: line }])))
  }
  onChange()
  rptDlg.show = false
  ElMessage.success(t('emr.reportsInserted', { n: rptDlg.picked.length }))
}

// ---------------------------------------------------------------- 解锁申请、质控退回（EMR-05）
async function reload() {
  const d = await emrApi.document(current.value!.id)
  current.value = d
  load(JSON.parse(d.content), docMode(d))
  await loadDocs()
}
async function prompt(msg: string, title: string, required: boolean): Promise<string | null> {
  try {
    return (await ElMessageBox.prompt(msg, title, {
      inputType: 'textarea', inputValidator: (v) => (!required || (v && v.trim()) ? true : t('emr.reasonRequired')),
    })).value?.trim() ?? ''
  } catch { return null }
}
async function requestUnlock() {
  const reason = await prompt(t('emr.unlockPrompt'), t('emr.requestUnlock'), true)
  if (reason === null) return
  current.value = await emrApi.requestUnlock(current.value!.id, reason)
  ElMessage.success(t('emr.unlockRequested'))
  await loadDocs()
}
async function cancelUnlock() {
  try {
    await ElMessageBox.confirm(t('emr.cancelUnlockConfirm'), t('common.confirmTitle'), { type: 'warning' })
  } catch { return }
  await emrApi.cancelUnlock(current.value!.unlockRequest!.id)
  ElMessage.success(t('emr.unlockCancelled'))
  await reload()
}
async function qcReturn() {
  const comment = await prompt(t('emr.qcReturnPrompt'), t('emr.qcReturn'), true)
  if (comment === null) return
  current.value = await emrApi.qcReturn(current.value!.id, comment)
  load(JSON.parse(current.value.content), EditorMode.READONLY)
  ElMessage.success(t('emr.qcReturned'))
  await loadDocs()
}
/** 草稿顶部的提示：上级医师退回 / 质控退回 / 已解锁 */
const returnAlert = computed(() => {
  const d = current.value
  if (!d || d.status !== 'DRAFT' || !d.returnType || viewing.value) return ''
  const args = { name: d.returnedByName ?? '', comment: d.signComment ?? '' }
  return t(`emr.returnAlert.${d.returnType}`, args)
})

// ---------------------------------------------------------------- 版本与操作记录
const verDrawer = reactive({ show: false, tab: 'versions', rows: [] as EmrVersionRow[], logs: [] as EmrLogRow[], base: {} as Record<number, number> })
async function openVersions() {
  const id = current.value!.id
  ;[verDrawer.rows, verDrawer.logs] = await Promise.all([emrApi.versions(id), emrApi.logs(id)])
  verDrawer.base = Object.fromEntries(verDrawer.rows.map((r) => [r.versionNo, r.versionNo - 1]))
  verDrawer.show = true
}
/** 对比时的字段变化（按数据元）：基准版 → 所看版本 */
const diffRows = ref<{ conceptId: string; old: string; now: string }[]>([])
const valText = (v?: EmrValue) => v?.text ?? ''
async function viewVersion(no: number, compare: boolean, baseNo?: number) {
  if (!(await confirmDiscard())) return
  const id = current.value!.id
  const v = await emrApi.version(id, no)
  const base = compare ? (baseNo ?? no - 1) : 0
  viewing.value = { versionNo: no, compare, base }
  diffRows.value = []
  load(JSON.parse(v.content), EditorMode.READONLY)
  if (compare && base >= 1) {
    const prev = await emrApi.version(id, base)
    await nextTick()
    // 对比：以基准版为准标出增删（编辑器切到留痕模式显示）
    editor.value!.command.executeCompare({ oldData: JSON.parse(prev.content).main })
    mode.value = EditorMode.TRACE
    const keys = [...new Set([...Object.keys(prev.structured ?? {}), ...Object.keys(v.structured ?? {})])]
    diffRows.value = keys.filter((k) => valText(prev.structured[k]) !== valText(v.structured[k]))
      .map((k) => ({ conceptId: k, old: valText(prev.structured[k]), now: valText(v.structured[k]) }))
  }
  verDrawer.show = false
  if (!v.intact) ElMessage.error(t('emr.versionTampered', { n: no }))
}
function backToCurrent() {
  const d = current.value!
  viewing.value = null
  diffRows.value = []
  load(JSON.parse(d.content), docMode(d))
}

// ---------------------------------------------------------------- 模板设计
const designDlg = reactive({ show: false, docType: DOC_TYPES[0]!, base: '', templates: [] as EmrTemplateRow[] })
async function openDesign() {
  if (!(await confirmDiscard())) return
  designDlg.base = ''
  designDlg.templates = await emrApi.templates(designDlg.docType)
  designDlg.show = true
}
async function changeDesignType() {
  designDlg.base = ''
  designDlg.templates = await emrApi.templates(designDlg.docType)
}
async function startDesign() {
  const base = designDlg.templates.find((x) => x.id === designDlg.base)
  const data = await templateContent(designDlg.docType, base?.id)
  current.value = null; draft.value = null; viewing.value = null
  tplEdit.value = { base, docType: designDlg.docType }
  designDlg.show = false
  load(fillValues(data, { HOSPITAL_NAME: hospitalName.value }), EditorMode.DESIGN)
}
function insertConcept(id: string) {
  editor.value!.command.executeInsertControl(control(id))
}
const canOverwrite = (b?: EmrTemplateRow) => !!b && (b.scope === 'PERSONAL' ? b.mine : !!ctx.value?.canEditShared)
const saveTplDlg = reactive({ show: false, name: '', scope: 'PERSONAL', overwrite: false })
function openSaveTemplate() {
  const b = tplEdit.value!.base
  Object.assign(saveTplDlg, { show: true, name: b?.name ?? '', scope: b?.scope ?? 'PERSONAL', overwrite: canOverwrite(b) })
}
async function confirmSaveTemplate() {
  if (!saveTplDlg.name.trim()) return ElMessage.warning(t('common.required', { field: t('emr.tplName') }))
  const te = tplEdit.value!
  const content = JSON.stringify(clearAuto(value()))
  const r = await emrApi.saveTemplate(saveTplDlg.overwrite ? te.base?.id : undefined,
    { docType: te.docType, name: saveTplDlg.name.trim(), scope: saveTplDlg.scope, content })
  te.base = r
  baseline.value = JSON.stringify(value())
  dirty.value = false
  saveTplDlg.show = false
  ElMessage.success(t('common.saved'))
}

// ---------------------------------------------------------------- 打印
/** 静默打印：编辑器逐页渲染为图片，交给本地助手；不可用时用浏览器打印。 */
async function print() {
  const e = editor.value!
  const scaled = appliedScale !== 1
  if (scaled) { e.command.executePageScale(1); await nextTick() }   // 按原尺寸出图，保证打印清晰
  try { await doPrint(e) } finally {
    if (scaled) e.command.executePageScale(appliedScale)
  }
}
async function doPrint(e: Editor) {
  let done = false
  if (await hasCapability('print')) {
    try {
      const pages = await e.command.getImage({ pixelRatio: 2, mode: EditorMode.PRINT })
      const html = '<!DOCTYPE html><html><head><meta charset="utf-8"><style>@page{size:A4;margin:0}body{margin:0}' +
        'img{display:block;width:210mm;height:297mm;page-break-after:always}img:last-child{page-break-after:auto}</style></head><body>' +
        pages.map((p) => `<img src="${p}">`).join('') + '</body></html>'
      if (html.length < 9 * 1024 * 1024) {
        const r = await agent.print({ bizType: 'EMR', title: title.value, html })
        ElMessage.success(t('agent.printed', { printer: r.printer, pages: r.pages }))
        done = true
      }
    } catch (err) {
      if (!(err instanceof AgentError && err.errorCode === 'NO_PRINTER'))
        ElMessage.warning(t('agent.printFallback', { msg: err instanceof Error ? err.message : String(err) }))
    }
  }
  if (!done) await e.command.executePrint()
  printApi.log({ bizType: 'EMR', bizId: current.value?.id }).catch(() => undefined)
}

// ---------------------------------------------------------------- 生命周期
/** 打开指定患者；带就诊号时直接打开这次就诊的病历，没有就新建门诊病历。 */
async function openFor(pid: string) {
  const d = await patientApi.detail(pid)
  patientOptions.value = [d.patient]
  patient.value = d.patient
  if (admissionId) admission.value = (await ipdApi.detail(admissionId)).admission
  await Promise.all([loadDocs(), loadArchive()])
  if (openDocId) {
    const row = docs.value.find((x) => x.id === openDocId)
    if (row) await openDoc(row)
    return
  }
  if (!visitId) return
  const mine = docs.value.find((x) => x.visitId === visitId)
  if (mine) await openDoc(mine)
  else await openNew()
}
const backToClinic = () => router.push({ path: '/opd/clinic', query: { visitId } })
const backToIpd = () => router.push({ path: '/ipd/doctor', query: { admissionId } })
const backToQc = () => router.push({ path: '/emr/qc' })
const backToCase = () => router.push({ path: `/emr/case/${admissionId}` })
function beforeUnload(ev: BeforeUnloadEvent) { if (dirty.value) { ev.preventDefault() } }
onBeforeRouteLeave(() => confirmDiscard())

onMounted(async () => {
  dict.load(['GENDER', 'ETHNICITY', 'MARITAL', 'OCCUPATION', 'TITLE'])
  ;[ctx.value, hospitalName.value] = await Promise.all([emrApi.context(), orgApi.institution().then((i) => i?.name ?? '')])
  const e = new Editor(canvasBox.value!, { header: [], main: [], footer: [] }, editorOptions())
  e.eventBus.on('contentChange', onChange)
  e.eventBus.on('saved', () => { save() })
  editor.value = e
  applyZoom()
  resizeObs = new ResizeObserver(() => applyZoom())
  if (canvasWrap.value) resizeObs.observe(canvasWrap.value)
  if (import.meta.env.DEV) Object.assign(window, { __emrEditor: e })   // 仅开发环境：供自动化走查
  window.addEventListener('beforeunload', beforeUnload)
  const pid = typeof route.query.patientId === 'string' ? route.query.patientId : undefined
  if (pid) await openFor(pid)
})
onBeforeUnmount(() => {
  window.removeEventListener('beforeunload', beforeUnload)
  resizeObs?.disconnect()
  clearTimeout(timer)
  editor.value?.destroy()
})

const statusType = (s: string) => (s === 'SUBMITTED' ? 'success' : s === 'PENDING_SIGN' ? 'primary' : 'warning')
const titleName = (code?: string | null) => (code ? dictLabel('TITLE', code) : '')
const changeLabel = (c?: string) => (c ? t(`emr.change.${c}`) : "")
const actionLabel = (a: string) => t(`emr.action.${a}`)
const modeOptions = computed(() => [
  { value: EditorMode.FORM, label: t('emr.modeForm') },
  { value: EditorMode.EDIT, label: t('emr.modeEdit') },
])
const autoConcepts = new Set(CONCEPTS.filter((c) => c.auto).map((c) => c.id))
</script>

<template>
  <div class="emr">
    <!-- 左：患者与文书 -->
    <aside class="side">
      <el-select :model-value="patient?.id" filterable remote :remote-method="searchPatients" :loading="searching"
                 :placeholder="t('emr.pickPatient')" class="w100" data-test="patient" @change="pickPatient">
        <el-option v-for="p in patientOptions" :key="p.id" :value="p.id" :label="`${p.name}  ${p.patientNo}`">
          <span>{{ p.name }}</span>
          <span class="muted"> {{ dictLabel('GENDER', p.genderCode) }} {{ age(p.age) }} · {{ p.patientNo }}</span>
        </el-option>
      </el-select>
      <div v-if="patient" class="pinfo">
        <b>{{ patient.name }}</b> {{ dictLabel('GENDER', patient.genderCode) }} {{ age(patient.age) }}
        <div class="muted">{{ patient.patientNo }}</div>
        <div v-if="admission" class="muted" data-test="emr-admission">{{ admission.admissionNo }} · {{ ln({ name: admission.wardName, nameEn: admission.wardNameEn ?? undefined }) }} {{ admission.bedNo }}
          · {{ t(`enums.admissionStatus.${admission.status}`) }}</div>
        <div class="allergy" :class="patient.allergyStatus" data-test="emr-allergy">
          <template v-if="patient.allergyStatus === 'HAS'">{{ t('emr.allergy') }}：{{ allergies.map((a) => a.allergenName).join('、') }}</template>
          <template v-else>{{ t(`patient.allergyStatusOpt.${patient.allergyStatus}`) }}</template>
        </div>
      </div>
      <div class="side-actions">
        <el-button v-if="canWrite && !archived" type="primary" :disabled="!patient" data-test="new" @click="openNew()">{{ t('emr.new') }}</el-button>
        <el-button v-if="canWrite && !archived" data-test="design" @click="openDesign">{{ t('emr.design') }}</el-button>
        <el-button v-if="admissionId" data-test="front-page" @click="router.push(`/emr/front-page/${admissionId}`)">{{ t('fp.open') }}</el-button>
      </div>
      <el-alert v-if="archived" type="info" :closable="false" show-icon data-test="archived-banner"
                :title="t('arc.banner', { name: emrCase?.archivedName ?? '', at: dateTime(emrCase?.archivedAt).slice(0, 16) })" />
      <div v-else-if="admissionId" class="muted small">{{ t('emr.ipdListHint') }}</div>
      <div v-if="rectify.length" class="rectify" data-test="rectify">
        <div class="limits-head">{{ t('fqc.rectifyTitle') }}
          <span class="muted small">{{ t('fqc.fix.PENDING') }} {{ rectify.filter((d) => d.fixStatus === 'PENDING').length }}</span></div>
        <div class="muted small">{{ t('fqc.rectifyHint') }}</div>
        <div v-for="d in rectify" :key="d.id" class="limit" :class="{ link: !!d.documentId }" :data-test="`rf-${d.itemCode}`" @click="openDefectDoc(d.documentId)">
          <div><el-tag :type="d.fixStatus === 'PENDING' ? 'danger' : 'success'" size="small">{{ t(`fqc.fix.${d.fixStatus}`) }}</el-tag>
            {{ locale === 'en-US' && d.contentEn ? d.contentEn : d.content }}</div>
          <div v-if="d.docTitle || d.note" class="muted small">{{ [d.docTitle, d.note].filter(Boolean).join(' · ') }}</div>
          <div v-if="d.verifyComment" class="danger small">{{ t('fqc.verifyComment', { c: d.verifyComment }) }}</div>
          <el-button v-if="d.canFix" size="small" type="primary" link :data-test="`rf-fix-${d.itemCode}`" @click.stop="markFixed(d.id)">{{ t('fqc.markFixed') }}</el-button>
        </div>
      </div>
      <div class="doclist">
        <div v-for="d in docs" :key="d.id" class="doc" :class="{ active: current?.id === d.id }" @click="openDoc(d)">
          <div class="doc-title">{{ d.title }}
            <el-tag :type="statusType(d.status)" size="small">{{ t(`emr.status.${d.status}`) }}</el-tag>
          </div>
          <div class="muted">{{ dateTime(d.recordAt ?? d.updatedAt).slice(0, 16) }} · {{ d.authorName }} · v{{ d.versionNo }}</div>
          <div v-if="d.signerName" class="muted">{{ t('emr.signedBy', { name: d.signerName }) }}</div>
          <div v-else-if="d.status === 'DRAFT' && d.returnType" class="muted danger" data-test="return-tag">{{ t(`emr.returnTag.${d.returnType}`) }}</div>
        </div>
        <el-empty v-if="patient && !docs.length" :description="t('emr.noDocs')" :image-size="60" />
      </div>
      <div v-if="admissionId && patient" class="limits" data-test="time-limits">
        <div class="limits-head">{{ t('emr.tl.title') }}
          <span class="muted small">{{ limits.length ? t('emr.tl.pendingN', { n: limits.length }) : t('emr.tl.allDone') }}</span>
        </div>
        <div v-for="(i, k) in limits" :key="k" class="limit" :class="{ link: i.docId || canWrite }" :data-test="`tl-${i.ruleCode}`" @click="openLimit(i)">
          <div><el-tag :type="TL_TAG[i.state]" size="small" :effect="i.state === 'OVERDUE' ? 'dark' : 'light'">{{ tl.stateLabel(i.state) }}</el-tag>
            {{ tl.ruleName(i) }}</div>
          <div class="muted small">{{ i.docTitle ? `${i.docTitle} · ` : '' }}{{ tl.detail(i) }}</div>
        </div>
      </div>
    </aside>

    <!-- 中：编辑器 -->
    <section class="main">
      <div class="toolbar">
        <el-button v-if="fromClinic" size="small" data-test="back-clinic" @click="backToClinic">{{ t('clinic.backToClinic') }}</el-button>
        <el-button v-if="fromIpd" size="small" data-test="back-ipd" @click="backToIpd">{{ t('emr.backToIpd') }}</el-button>
        <el-button v-if="fromQc" size="small" data-test="back-qc" @click="backToQc">{{ t('emr.backToQc') }}</el-button>
        <el-button v-if="fromCase" size="small" data-test="back-case" @click="backToCase">{{ t('fqc.back') }}</el-button>
        <span class="doc-name">{{ title }}</span>
        <el-tag v-if="dirty" type="warning" size="small">{{ t('emr.unsaved') }}</el-tag>
        <el-tag v-if="locked" type="success" size="small">{{ t('emr.lockedTag') }}</el-tag>
        <SealBadge v-if="locked && current" type="EMR_DOC" :id="current.id" :refresh-key="current.versionNo" />
        <el-tag v-if="current?.status === 'PENDING_SIGN'" type="primary" size="small" data-test="pending-tag">{{ t('emr.status.PENDING_SIGN') }}</el-tag>
        <span v-if="current?.signerName" class="muted" data-test="signed-info">{{ t('emr.signedAt', { name: current.signerName, title: titleName(current.signerTitle), time: dateTime(current.signedAt).slice(0, 16) }) }}</span>
        <el-tag v-if="current && !current.intact" type="danger" size="small">{{ t('emr.tamperedTag') }}</el-tag>
        <el-tag v-if="current?.unlockRequest" type="warning" size="small" data-test="unlock-pending">{{ t('emr.unlockPendingTag') }}</el-tag>
        <span class="grow" />
        <el-select v-if="isOpen" v-model="zoom" size="small" class="zoom" data-test="zoom" @change="applyZoom">
          <el-option value="fit" :label="t('emr.zoomFit')" />
          <el-option v-for="z in zoomOptions" :key="z" :value="z" :label="`${Math.round(z * 100)}%`" />
        </el-select>
        <template v-if="viewing">
          <span class="muted">{{ t(viewing.compare ? 'emr.comparing' : 'emr.viewing', { n: viewing.versionNo, base: viewing.base }) }}</span>
          <el-button size="small" @click="backToCurrent">{{ t('emr.backToCurrent') }}</el-button>
        </template>
        <template v-else-if="tplEdit">
          <el-dropdown trigger="click" @command="insertConcept">
            <el-button size="small">{{ t('emr.insertConcept') }}</el-button>
            <template #dropdown>
              <el-dropdown-menu class="concept-menu">
                <el-dropdown-item v-for="c in CONCEPTS" :key="c.id" :command="c.id">
                  {{ locale === 'en-US' ? c.en : c.zh }} <span class="muted">{{ c.id }}</span>
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
          <el-button size="small" type="primary" data-test="save-template" @click="openSaveTemplate">{{ t('emr.saveTemplate') }}</el-button>
          <el-button size="small" @click="confirmDiscard().then((ok) => ok && closeDoc())">{{ t('emr.exitDesign') }}</el-button>
        </template>
        <template v-else-if="isOpen">
          <el-radio-group v-if="editable" :model-value="mode" size="small" @update:model-value="onModeChange">
            <el-radio-button v-for="o in modeOptions" :key="o.value" :value="o.value">{{ o.label }}</el-radio-button>
          </el-radio-group>
          <el-button-group v-if="editable" size="small">
            <el-button @click="editor!.command.executeUndo()">{{ t('emr.undo') }}</el-button>
            <el-button @click="editor!.command.executeRedo()">{{ t('emr.redo') }}</el-button>
          </el-button-group>
          <el-button v-if="editable" size="small" :loading="busy" data-test="save" @click="save">{{ t('common.save') }}</el-button>
          <el-button v-if="editable && writing" size="small" type="primary" :loading="busy" data-test="submit" @click="submit">{{ t('emr.submit') }}</el-button>
          <template v-if="editable && reviewing">
            <el-button size="small" type="success" :loading="busy" data-test="sign" @click="sign">{{ t('emr.sign') }}</el-button>
            <el-button size="small" type="warning" :loading="busy" data-test="return-sign" @click="returnSign">{{ t('emr.returnSign') }}</el-button>
          </template>
          <el-button v-if="editable" size="small" data-test="insert-reports" @click="openReports">{{ t('emr.insertReports') }}</el-button>
          <el-tooltip v-if="editable && writing" :content="t('emr.archiveTip')">
            <el-button size="small" data-test="from-archive" @click="refreshFromArchive">{{ t('emr.fromArchive') }}</el-button>
          </el-tooltip>
          <el-button v-if="current?.canRequestUnlock" size="small" type="warning" plain data-test="request-unlock" @click="requestUnlock">{{ t('emr.requestUnlock') }}</el-button>
          <el-button v-if="current?.unlockRequest && current.mine" size="small" data-test="cancel-unlock" @click="cancelUnlock">{{ t('emr.cancelUnlock') }}</el-button>
          <el-button v-if="current?.canQc" size="small" type="danger" plain data-test="qc-return" @click="qcReturn">{{ t('emr.qcReturn') }}</el-button>
          <el-button v-if="current" size="small" data-test="versions" @click="openVersions">{{ t('emr.versions') }}</el-button>
          <el-button size="small" data-test="print" @click="print">{{ t('emr.print') }}</el-button>
          <el-button v-if="current && current.status === 'DRAFT' && current.canEdit && !current.submittedAt" size="small" type="danger" plain data-test="delete-draft" @click="removeDraft">{{ t('common.delete') }}</el-button>
        </template>
      </div>
      <el-alert v-if="returnAlert" type="warning" :closable="false" show-icon class="sign-alert" data-test="return-comment" :title="returnAlert" />
      <el-alert v-else-if="current?.unlockRequest && !viewing" type="info" :closable="false" show-icon class="sign-alert" data-test="unlock-hint"
                :title="t('emr.unlockHint', { name: current.unlockRequest.requestedName, reason: current.unlockRequest.reason })" />
      <el-alert v-else-if="current?.status === 'PENDING_SIGN' && !current.canSign && !viewing" type="info" :closable="false" show-icon class="sign-alert"
                data-test="pending-hint" :title="t('emr.pendingHint')" />
      <div ref="canvasWrap" class="canvas-wrap">
        <div v-show="!isOpen" class="placeholder"><el-empty :description="t('emr.openHint')" /></div>
        <div v-show="isOpen" ref="canvasBox" class="canvas" data-test="canvas" />
      </div>
    </section>

    <!-- 右：结构化数据与校验 -->
    <aside class="side right">
      <template v-if="problems.length">
        <h4 class="danger">{{ t('emr.problems', { n: problems.length }) }}</h4>
        <div v-for="(p, i) in problems" :key="i" class="problem" @click="locate(p)">
          <b>{{ p.label }}</b>：{{ p.msg }}
        </div>
      </template>
      <template v-if="viewing?.compare">
        <h4 data-test="diff-title">{{ t('emr.diffTitle', { a: viewing.base, b: viewing.versionNo, n: diffRows.length }) }}</h4>
        <div v-for="d in diffRows" :key="d.conceptId" class="diff" data-test="diff-row">
          <b>{{ conceptLabel(d.conceptId, locale) }}</b>
          <div class="old">{{ d.old || '—' }}</div>
          <div class="new">{{ d.now || '—' }}</div>
        </div>
        <p v-if="!diffRows.length" class="muted small">{{ t('emr.diffNone') }}</p>
      </template>
      <h4>{{ t('emr.structured') }}</h4>
      <p class="muted small">{{ t('emr.structuredHint') }}</p>
      <div v-for="v in preview.filter((x) => !autoConcepts.has(x.conceptId) && !x.hidden)" :key="v.conceptId" class="kv">
        <span class="k">{{ conceptLabel(v.conceptId, locale) }}<i v-if="v.required" class="req">*</i></span>
        <span class="v" :class="{ empty: !v.text }">{{ v.text || '—' }}<em v-if="v.code" class="muted"> [{{ v.code }}]</em></span>
      </div>
    </aside>

    <!-- 新建 -->
    <el-dialog v-model="newDlg.show" :title="t('emr.new')" width="440px">
      <el-form label-width="90px">
        <el-form-item :label="t('emr.docTypeLabel')">
          <el-select v-model="newDlg.docType" class="w100" @change="changeNewType">
            <el-option v-for="d in DOC_TYPES" :key="d" :value="d" :disabled="typeTaken(d)"
                       :label="t(`emr.docType.${d}`) + (typeTaken(d) ? t('emr.alreadyWritten') : '') + (ctx?.signDocTypes.includes(d) ? ' ✎' : '')" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('emr.template')">
          <el-select v-model="newDlg.template" class="w100" data-test="new-template">
            <el-option value="" :label="t('emr.builtin')" />
            <el-option v-for="x in newDlg.templates" :key="x.id" :value="x.id" :label="`${x.name}（${t(`emr.scope.${x.scope}`)}）`" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('emr.title')"><el-input v-model="newDlg.title" maxlength="100" /></el-form-item>
      </el-form>
      <p v-if="admissionId" class="muted small">{{ t('emr.signTypeHint') }}</p>
      <template #footer>
        <el-button @click="newDlg.show = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" data-test="new-ok" @click="confirmNew">{{ t('common.confirm') }}</el-button>
      </template>
    </el-dialog>

    <!-- 模板设计：选基础模板 -->
    <el-dialog v-model="designDlg.show" :title="t('emr.design')" width="440px">
      <el-form label-width="90px">
        <el-form-item :label="t('emr.docTypeLabel')">
          <el-select v-model="designDlg.docType" class="w100" @change="changeDesignType">
            <el-option v-for="d in ALL_TYPES" :key="d" :value="d" :label="t(`emr.docType.${d}`)" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('emr.baseTemplate')">
          <el-select v-model="designDlg.base" class="w100">
            <el-option value="" :label="t('emr.builtin')" />
            <el-option v-for="x in designDlg.templates" :key="x.id" :value="x.id" :label="`${x.name}（${t(`emr.scope.${x.scope}`)}）`" />
          </el-select>
        </el-form-item>
      </el-form>
      <p class="muted small">{{ t('emr.designHint') }}</p>
      <template #footer>
        <el-button @click="designDlg.show = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" data-test="design-ok" @click="startDesign">{{ t('common.confirm') }}</el-button>
      </template>
    </el-dialog>

    <!-- 保存模板 -->
    <el-dialog v-model="saveTplDlg.show" :title="t('emr.saveTemplate')" width="440px">
      <el-form label-width="90px">
        <el-form-item :label="t('emr.tplName')"><el-input v-model="saveTplDlg.name" maxlength="100" data-test="tpl-name" /></el-form-item>
        <el-form-item :label="t('emr.scopeLabel')">
          <el-radio-group v-model="saveTplDlg.scope">
            <el-radio value="PERSONAL">{{ t('emr.scope.PERSONAL') }}</el-radio>
            <el-radio value="DEPT" :disabled="!ctx?.canEditShared || !ctx?.deptId">{{ t('emr.scope.DEPT') }}</el-radio>
            <el-radio value="HOSPITAL" :disabled="!ctx?.canEditShared">{{ t('emr.scope.HOSPITAL') }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="canOverwrite(tplEdit?.base)">
          <el-checkbox v-model="saveTplDlg.overwrite">{{ t('emr.overwrite', { name: tplEdit?.base?.name }) }}</el-checkbox>
        </el-form-item>
      </el-form>
      <p class="muted small">{{ t('emr.tplClearHint') }}</p>
      <template #footer>
        <el-button @click="saveTplDlg.show = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" data-test="tpl-ok" @click="confirmSaveTemplate">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>

    <!-- 提交：把病历中的过敏信息更新到患者档案 -->
    <el-dialog v-model="syncDlg.show" :title="t('emr.syncTitle')" width="820px" :close-on-click-modal="false" :show-close="false" data-test="sync-dialog">
      <el-alert v-if="syncDlg.conflict.length" type="error" :closable="false" show-icon class="mb12" data-test="sync-conflict"
                :title="t('emr.syncConflict', { list: syncDlg.conflict.map((a) => a.allergenName).join('、') })" />
      <template v-if="syncDlg.rows.length">
        <p class="small">{{ t('emr.syncNewHint') }}</p>
        <div v-for="(r, i) in syncDlg.rows" :key="i" class="sync-row" :data-test="`sync-row-${i}`">
          <el-checkbox v-model="r.include" />
          <el-select v-model="r.allergenType" :disabled="!r.include" style="width: 84px" @change="r.allergenCode = null">
            <el-option v-for="k in ['DRUG', 'FOOD', 'OTHER']" :key="k" :value="k" :label="t(`enums.allergenType.${k}`)" />
          </el-select>
          <div class="allergen">
            <CatalogPicker v-if="r.allergenType === 'DRUG'" v-model="r.allergenName" v-model:code="r.allergenCode" kind="drugs" :placeholder="t('patient.drugAllergenHint')" />
            <el-input v-else v-model="r.allergenName" maxlength="100" :disabled="!r.include" />
          </div>
          <el-input v-model="r.reaction" :placeholder="t('patient.reaction')" maxlength="200" :disabled="!r.include" style="width: 130px" />
          <el-select v-model="r.severity" clearable :placeholder="t('patient.severity')" :disabled="!r.include" style="width: 104px">
            <el-option v-for="k in ['MILD', 'MODERATE', 'SEVERE']" :key="k" :value="k" :label="t(`enums.severity.${k}`)" />
          </el-select>
          <el-select v-model="r.source" :disabled="!r.include" style="width: 104px">
            <el-option v-for="k in ['SELF', 'RECORD', 'TEST']" :key="k" :value="k" :label="t(`enums.allergySource.${k}`)" />
          </el-select>
        </div>
      </template>
      <el-checkbox v-if="syncDlg.markNone" v-model="syncDlg.applyNone" data-test="sync-none">{{ t('emr.syncMarkNone') }}</el-checkbox>
      <p class="muted small mt12">{{ t('emr.syncLockHint') }}</p>
      <template #footer>
        <el-button data-test="sync-cancel" @click="closeSync('cancel')">{{ t('emr.syncBack') }}</el-button>
        <el-button data-test="sync-skip" @click="closeSync('skip')">{{ t('emr.syncSkip') }}</el-button>
        <el-button v-if="syncDlg.rows.length || syncDlg.markNone" type="primary" data-test="sync-update" @click="closeSync('update')">{{ t('emr.syncUpdate') }}</el-button>
      </template>
    </el-dialog>

    <!-- 引用检验检查报告 -->
    <el-dialog v-model="rptDlg.show" :title="t('emr.insertReports')" width="760px" data-test="reports-dialog">
      <el-table v-loading="rptDlg.loading" :data="rptDlg.rows" size="small" max-height="380" @selection-change="(r: ExamDetail[]) => (rptDlg.picked = r)">
        <el-table-column type="selection" width="40" />
        <el-table-column :label="t('emr.rptTime')" width="130"><template #default="{ row }">{{ dateTime(row.report?.reportedAt).slice(0, 16) }}</template></el-table-column>
        <el-table-column :label="t('emr.rptItem')" min-width="150" :show-overflow-tooltip="false">
          <template #default="{ row }">{{ row.order.items.filter((i: { status: string }) => i.status === 'ACTIVE').map((i: { itemName: string }) => i.itemName).join('、') }}
            <el-tag v-if="row.report?.critical" type="danger" size="small">{{ t('exam.critical') }}</el-tag>
            <el-tag v-else-if="row.report?.abnormal" type="warning" size="small">{{ t('exam.abnormal') }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('emr.rptText')" min-width="300" :show-overflow-tooltip="false"><template #default="{ row }"><div class="small wrap">{{ reportText(row) }}</div></template></el-table-column>
      </el-table>
      <el-empty v-if="!rptDlg.loading && !rptDlg.rows.length" :description="t('emr.noReports')" :image-size="50" />
      <div class="mt12">
        <el-radio-group v-model="rptDlg.target" size="small">
          <el-radio value="AUX" :disabled="!hasAux">{{ t('emr.toAux') }}</el-radio>
          <el-radio value="CURSOR">{{ t('emr.toCursor') }}</el-radio>
        </el-radio-group>
      </div>
      <template #footer>
        <el-button @click="rptDlg.show = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" data-test="reports-ok" @click="insertReports">{{ t('emr.insert') }}</el-button>
      </template>
    </el-dialog>

    <!-- 版本记录 -->
    <el-drawer v-model="verDrawer.show" :title="t('emr.versions')" size="560px">
      <el-tabs v-model="verDrawer.tab">
      <el-tab-pane :label="t('emr.versionTab')" name="versions">
      <el-table :data="verDrawer.rows" size="small">
        <el-table-column :label="t('emr.versionNo')" width="60"><template #default="{ row }">v{{ row.versionNo }}</template></el-table-column>
        <el-table-column :label="t('emr.changeType')" width="70"><template #default="{ row }">{{ changeLabel(row.changeType) }}</template></el-table-column>
        <el-table-column prop="editorName" :label="t('emr.editor')" width="80" />
        <el-table-column :label="t('emr.time')" min-width="140">
          <template #default="{ row }">
            {{ dateTime(row.createdAt) }}
            <el-tag v-if="!row.intact" type="danger" size="small">{{ t('emr.tamperedTag') }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('common.actions')" width="190">
          <template #default="{ row }">
            <el-link type="primary" @click="viewVersion(row.versionNo, false)">{{ t('emr.view') }}</el-link>
            <template v-if="row.versionNo > 1">
              <el-link type="primary" class="ml8" data-test="compare" @click="viewVersion(row.versionNo, true, verDrawer.base[row.versionNo])">{{ t('emr.compare') }}</el-link>
              <el-select v-model="verDrawer.base[row.versionNo]" size="small" class="base-sel" data-test="compare-base">
                <el-option v-for="n in row.versionNo - 1" :key="n" :value="n" :label="t('emr.compareWith', { n })" />
              </el-select>
            </template>
          </template>
        </el-table-column>
      </el-table>
      <p class="muted small">{{ t('emr.versionHint') }}</p>
      </el-tab-pane>
      <el-tab-pane :label="t('emr.logTab')" name="logs">
        <el-timeline class="logs" data-test="doc-logs">
          <el-timeline-item v-for="(l, i) in verDrawer.logs" :key="i" :timestamp="dateTime(l.createdAt)" placement="top">
            <b>{{ actionLabel(l.action) }}</b> · {{ l.operatorName }} · v{{ l.versionNo }} · {{ t(`emr.status.${l.statusAfter}`) }}
            <div v-if="l.comment" class="muted">{{ l.comment }}</div>
          </el-timeline-item>
        </el-timeline>
        <el-empty v-if="!verDrawer.logs.length" :image-size="50" />
      </el-tab-pane>
      </el-tabs>
    </el-drawer>
  </div>
</template>

<style scoped>
.emr { display: flex; gap: 12px; height: calc(100vh - 110px); min-height: 520px; }
.side { width: 250px; flex-shrink: 0; display: flex; flex-direction: column; gap: 10px; background: var(--el-bg-color); padding: 12px; border-radius: 4px; overflow: auto; }
.side.right { width: 270px; }
.main { flex: 1; min-width: 0; display: flex; flex-direction: column; background: var(--el-bg-color); border-radius: 4px; }
.toolbar { display: flex; align-items: center; gap: 8px; padding: 8px 12px; border-bottom: 1px solid var(--el-border-color-lighter); flex-wrap: wrap; }
.doc-name { font-weight: 600; }
.grow { flex: 1; }
.canvas-wrap { flex: 1; overflow: auto; background: #eef0f3; position: relative; }
.canvas { padding: 16px; box-sizing: border-box; width: fit-content; min-width: 100%; }
.zoom { width: 108px; }
.canvas :deep(.ce-page-container) { margin: 0 auto; }
.placeholder { padding-top: 120px; }
.w100 { width: 100%; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.small { font-size: 12px; }
.pinfo { line-height: 1.6; }
.allergy { font-size: 12px; padding: 2px 6px; border-radius: 3px; margin-top: 4px; }
.allergy.HAS { color: var(--el-color-danger); background: var(--el-color-danger-light-9); font-weight: 600; }
.allergy.NONE { color: var(--el-color-success); background: var(--el-color-success-light-9); }
.allergy.UNKNOWN { color: var(--el-text-color-secondary); background: var(--el-fill-color-light); }
.side-actions { display: flex; flex-wrap: wrap; gap: 8px; }
.rectify { margin-top: 10px; padding: 8px; border: 1px solid var(--el-color-danger-light-7); border-radius: 4px; display: flex; flex-direction: column; gap: 6px; }
.side-actions .el-button { flex: 1; margin: 0; }
.doclist { display: flex; flex-direction: column; gap: 6px; }
.doc { padding: 8px; border: 1px solid var(--el-border-color-lighter); border-radius: 4px; cursor: pointer; }
.limits { margin-top: 12px; border-top: 1px solid var(--el-border-color-lighter); padding-top: 8px; display: flex; flex-direction: column; gap: 6px; }
.limits-head { font-weight: 600; display: flex; justify-content: space-between; align-items: baseline; }
.limit { padding: 6px 8px; border-radius: 4px; background: var(--el-fill-color-lighter); line-height: 1.6; }
.limit.link { cursor: pointer; }
.limit.link:hover { background: var(--el-fill-color); }
.doc:hover { border-color: var(--el-color-primary-light-5); }
.doc.active { border-color: var(--el-color-primary); background: var(--el-color-primary-light-9); }
.doc-title { display: flex; justify-content: space-between; align-items: center; gap: 6px; margin-bottom: 2px; }
h4 { margin: 4px 0; }
.danger { color: var(--el-color-danger); }
.problem { font-size: 13px; padding: 4px 6px; border-left: 3px solid var(--el-color-danger); background: var(--el-color-danger-light-9); cursor: pointer; }
.kv { display: flex; gap: 6px; font-size: 13px; border-bottom: 1px dashed var(--el-border-color-lighter); padding: 3px 0; }
.kv .k { width: 84px; flex-shrink: 0; color: var(--el-text-color-secondary); }
.kv .v { word-break: break-all; }
.kv .v.empty { color: var(--el-text-color-placeholder); }
.req { color: var(--el-color-danger); font-style: normal; margin-left: 2px; }
.ml8 { margin-left: 8px; }
.mb12 { margin-bottom: 12px; }
.mt12 { margin-top: 12px; }
.sync-row { display: flex; gap: 8px; align-items: center; margin-bottom: 8px; }
.sync-row .allergen { flex: 1; min-width: 200px; }
.concept-menu { max-height: 360px; overflow: auto; }
.sign-alert { margin: 6px 12px 0; width: auto; }
.wrap { white-space: normal; word-break: break-all; line-height: 1.5; }
.base-sel { width: 84px; margin-left: 6px; }
.diff { font-size: 13px; padding: 4px 0; border-bottom: 1px dashed var(--el-border-color-lighter); }
.diff .old { color: var(--el-color-danger); text-decoration: line-through; word-break: break-all; }
.diff .new { color: var(--el-color-success); word-break: break-all; }
.logs { padding: 4px 8px; }
</style>
