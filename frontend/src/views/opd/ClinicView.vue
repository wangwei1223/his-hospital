<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { catalogApi, clinicApi } from '@/api'
import type { CatalogRow, ClinicWorkspace, DoctorBoard, DoctorSession, DoctorVisitRow, QueueRow, RxForm, RxKind } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useDictStore } from '@/stores/dict'
import { useAuthStore } from '@/stores/auth'
import { hm, notSeen } from './useOpd'
import DiagnosisPanel from './clinic/DiagnosisPanel.vue'
import RxPanel from './clinic/RxPanel.vue'
import RequestPanel from './clinic/RequestPanel.vue'
import HistoryPanel from './clinic/HistoryPanel.vue'
import SettleDialog from './clinic/SettleDialog.vue'
import AdmitNoticeDialog from './clinic/AdmitNoticeDialog.vue'

/** 门诊医生站（OPD-05..10）：候诊列表 → 叫号 → 接诊 → 诊断、处方、检查检验、治疗处置 → 病历 → 诊结。 */
const { t } = useI18n()
const { enumLabel, dictLabel, age } = useFormat()
const { ln } = useLocaleName()
const dict = useDictStore()
const auth = useAuthStore()
const route = useRoute()
const router = useRouter()

const board = ref<DoctorBoard>()
const tab = ref<'waiting' | 'seeing' | 'done'>('waiting')
const ws = ref<ClinicWorkspace>()
const wsTab = ref('diag')
const freqs = ref<CatalogRow[]>([])
const busy = ref(false)
const diagPanel = ref<InstanceType<typeof DiagnosisPanel>>()
const rxPanel = ref<InstanceType<typeof RxPanel>>()

const groups = computed(() => {
  const v = board.value?.visits ?? []
  return {
    waiting: v.filter((x) => notSeen(x.status)),
    seeing: v.filter((x) => x.status === 'IN_PROGRESS'),
    done: v.filter((x) => x.status === 'FINISHED'),
  }
})
const selectedId = computed(() => ws.value?.visit.id)
const visit = computed(() => ws.value?.visit)
/** 诊间结算：本次就诊已签发未缴费的处方 / 申请单数。 */
const unpaid = computed(() => (ws.value?.prescriptions.filter((r) => r.status === 'SUBMITTED' && r.payStatus === 'UNPAID').length ?? 0)
  + (ws.value?.requests.filter((r) => r.status !== 'CANCELLED' && r.payStatus === 'UNPAID').length ?? 0))
const canSettle = computed(() => auth.has('opd:clinic:settle') && unpaid.value > 0)
const settleDlg = ref<InstanceType<typeof SettleDialog>>()
const noticeDlg = ref<InstanceType<typeof AdmitNoticeDialog>>()
const canNotice = computed(() => auth.has('ipd:notice') && mine.value && ['IN_PROGRESS', 'FINISHED'].includes(visit.value?.status ?? ''))
const mine = computed(() => !!ws.value && ws.value.visit.seenBy === ws.value.doctor.staffId)
const editable = computed(() => visit.value?.status === 'IN_PROGRESS' && mine.value)
const canReceive = computed(() => !!visit.value && (notSeen(visit.value.status) || (visit.value.status === 'FINISHED' && mine.value)))

async function loadBoard() { board.value = await clinicApi.board() }
async function open(visitId: string) {
  ws.value = await clinicApi.workspace(visitId)
  if (route.query.visitId !== visitId) router.replace({ query: { visitId } })
}
const reload = () => Promise.all([ws.value ? open(ws.value.visit.id) : null, loadBoard()])
/** 检查检验：未读报告数（标签角标）；有待出结果的申请时，停在该页签每 15 秒刷新一次。 */
const unreadReports = computed(() => ws.value?.requests.filter((r) => r.exam?.status === 'REPORTED' && r.exam.unread).length ?? 0)
const PENDING_EXAM = ['WAIT_COLLECT', 'WAIT_EXAM', 'COLLECTED', 'RECEIVED']
const examPending = () => !!ws.value?.requests.some((r) => r.status === 'SUBMITTED' && r.exam && PENDING_EXAM.includes(r.exam.status))

async function act<T>(fn: () => Promise<T>, done: (r: T) => void) {
  busy.value = true
  try { done(await fn()) } finally { busy.value = false; loadBoard() }
}
const called = (r: QueueRow) => {
  ElMessage.success(t('clinic.calledOk', { no: r.queueNo, name: r.patientName }))
  open(r.visitId)
}
const callNext = (s: DoctorSession) => act(() => clinicApi.callNext(s.scheduleId), called)
const call = () => act(() => clinicApi.call(visit.value!.id), called)
const recall = () => act(() => clinicApi.recall(visit.value!.id), called)
const receive = () => act(() => clinicApi.receive(visit.value!.id), async () => {
  ElMessage.success(t('clinic.received', { name: ws.value!.patient.name }))
  await open(visit.value!.id)
  tab.value = 'seeing'
})

/** 诊结：必须有主诊断、没有处方草稿（服务端校验）；病历没提交时提醒，可先诊结后补写（计入病历未完成统计）。 */
async function finish() {
  if (!ws.value!.diagnoses.some((d) => d.main) || diagPanel.value?.dirty) return ElMessage.warning(t('clinic.diagnosisFirst'))
  const msg = ws.value!.emrStatus === 'SUBMITTED' ? t('clinic.finishConfirm') : t('clinic.finishEmrConfirm')
  await ElMessageBox.confirm(msg, t('common.confirmTitle'), { type: ws.value!.emrStatus === 'SUBMITTED' ? 'info' : 'warning' })
  await act(() => clinicApi.finish(visit.value!.id), async () => {
    ElMessage.success(t('clinic.finished'))
    await open(visit.value!.id)
    tab.value = 'done'
  })
}
function writeEmr() {
  router.push({ path: '/emr/editor', query: { patientId: ws.value!.patient.id, visitId: ws.value!.visit.id, from: 'clinic' } })
}
function copyRx(kind: RxKind, preset: Partial<RxForm>) {
  wsTab.value = 'rx'
  rxPanel.value?.create(kind, preset)
}

const STATUS_TAG: Record<string, 'primary' | 'success' | 'warning' | 'info' | 'danger'> = {
  REGISTERED: 'info', WAITING: 'primary', CALLED: 'success', MISSED: 'warning', IN_PROGRESS: 'danger', FINISHED: 'info',
}
const emrTag = computed(() => {
  const s = ws.value?.emrStatus
  return s === 'SUBMITTED' ? { type: 'success' as const, text: t('clinic.emrSubmitted') }
    : s === 'DRAFT' ? { type: 'warning' as const, text: t('clinic.emrDraft') } : { type: 'info' as const, text: t('clinic.emrNone') }
})
const sessionLabel = (s: DoctorSession) => `${enumLabel('period', s.period)} ${hm(s.startTime)}-${hm(s.endTime)}`
const rowClick = (r: DoctorVisitRow) => open(r.visitId)

let timer: number | undefined
onMounted(async () => {
  dict.load(['GENDER', 'ROUTE', 'DECOCT_METHOD', 'SPECIMEN'])
  ;[freqs.value] = await Promise.all([catalogApi('frequencies').options({ limit: 100 }), loadBoard()])
  const q = route.query.visitId
  if (typeof q === 'string') {
    await open(q)
    const st = ws.value?.visit.status
    tab.value = st === 'IN_PROGRESS' ? 'seeing' : st === 'FINISHED' ? 'done' : 'waiting'
  }
  timer = window.setInterval(() => {
    if (busy.value || document.visibilityState !== 'visible') return
    loadBoard()
    if (ws.value && wsTab.value === 'exam' && examPending()) open(ws.value.visit.id)
  }, 15000)
})
onUnmounted(() => clearInterval(timer))
</script>

<template>
  <div class="clinic">
    <aside class="side">
      <div class="sec-title">{{ t('clinic.mySessions') }}
        <el-button link icon="Refresh" @click="loadBoard" />
      </div>
      <div v-if="board && !board.sessions.length" class="muted pad">{{ t('clinic.noSession') }}</div>
      <div v-for="s in board?.sessions ?? []" :key="s.scheduleId" class="session" data-test="session">
        <div>
          <div><b>{{ sessionLabel(s) }}</b> <el-tag size="small" type="info">{{ enumLabel('clinicType', s.clinicType) }}</el-tag></div>
          <div class="muted">
            {{ ln({ name: s.deptName, nameEn: s.deptNameEn ?? undefined }) }}
            <template v-if="s.roomName"> · {{ ln({ name: s.roomName, nameEn: s.roomNameEn ?? undefined }) }}</template>
            · {{ t('clinic.waitingN', { n: s.waiting }) }}
          </div>
        </div>
        <el-button type="primary" size="small" :disabled="!s.waiting || busy || s.status !== 'OPEN'" data-test="call-next" @click="callNext(s)">
          {{ t('clinic.callNext') }}
        </el-button>
      </div>

      <el-tabs v-model="tab" class="ptabs" stretch>
        <el-tab-pane :label="`${t('clinic.waitingTab')} ${groups.waiting.length}`" name="waiting" />
        <el-tab-pane :label="`${t('clinic.seeingTab')} ${groups.seeing.length}`" name="seeing" />
        <el-tab-pane :label="`${t('clinic.doneTab')} ${groups.done.length}`" name="done" />
      </el-tabs>
      <div class="plist" data-test="patient-list">
        <div v-for="r in groups[tab]" :key="r.visitId" class="prow" :class="{ active: r.visitId === selectedId }" data-test="patient-row" @click="rowClick(r)">
          <span class="qno">{{ r.queueNo }}</span>
          <div class="pmain">
            <div>
              <b>{{ r.patientName }}</b> {{ dictLabel('GENDER', r.genderCode) }} {{ age(r.age) }}
              <el-icon v-if="r.allergy" color="var(--el-color-danger)"><WarningFilled /></el-icon>
            </div>
            <div class="muted">{{ r.patientNo }} · {{ hm(r.slotStart) }}</div>
          </div>
          <el-tag size="small" :type="STATUS_TAG[r.status]">{{ enumLabel('visitStatus', r.status) }}</el-tag>
        </div>
        <el-empty v-if="!groups[tab].length" :image-size="50" />
      </div>
    </aside>

    <section class="main">
      <el-empty v-if="!ws" :description="t('clinic.noPatient')" />
      <template v-else>
        <div class="phead" data-test="patient-head">
          <div class="pinfo">
            <span class="pname">{{ ws.patient.name }}</span>
            <span>{{ dictLabel('GENDER', ws.patient.genderCode) }} {{ age(ws.patient.age) }}</span>
            <span class="muted">{{ ws.patient.patientNo }} · {{ ws.visit.visitNo }} · {{ ln({ name: ws.visit.deptName, nameEn: ws.visit.deptNameEn ?? undefined }) }}
              · {{ enumLabel('clinicType', ws.visit.clinicType) }}</span>
            <el-tag :type="STATUS_TAG[ws.visit.status]" data-test="visit-status">{{ enumLabel('visitStatus', ws.visit.status) }}</el-tag>
            <el-tag :type="emrTag.type" effect="plain" data-test="emr-status">{{ emrTag.text }}</el-tag>
          </div>
          <div class="allergy" data-test="allergy">
            <template v-if="ws.patient.allergyStatus === 'HAS'">
              <el-tag v-for="a in ws.allergies" :key="a.id" type="danger" effect="dark" size="small">{{ a.allergenName }}</el-tag>
            </template>
            <el-tag v-else-if="ws.patient.allergyStatus === 'NONE'" type="info" size="small">{{ t('clinic.allergyNone') }}</el-tag>
            <el-tag v-else type="warning" effect="dark" size="small">{{ t('clinic.allergyUnknown') }}</el-tag>
          </div>
          <div class="actions">
            <template v-if="notSeen(ws.visit.status)">
              <el-button v-if="ws.visit.status === 'CALLED'" :disabled="busy" data-test="recall" @click="recall">{{ t('clinic.recall') }}</el-button>
              <el-button v-else :disabled="busy" data-test="call" @click="call">{{ t('clinic.call') }}</el-button>
            </template>
            <el-button v-if="canReceive" type="primary" :disabled="busy" data-test="receive" @click="receive">
              {{ ws.visit.status === 'FINISHED' ? t('clinic.reReceive') : t('clinic.receive') }}
            </el-button>
            <el-button v-if="auth.has('emr:write') && (editable || ws.visit.status === 'FINISHED')" data-test="write-emr" @click="writeEmr">{{ t('clinic.writeEmr') }}</el-button>
            <el-button v-if="canSettle" type="warning" plain data-test="clinic-settle" @click="settleDlg?.open(ws.patient, ws.visit.id)">
              {{ t('charge.pointOfCare') }} ({{ unpaid }})</el-button>
            <el-button v-if="canNotice" data-test="admit-notice" @click="noticeDlg?.open(ws)">{{ t('ipd.issueNotice') }}</el-button>
            <el-button v-if="editable" type="success" :disabled="busy" data-test="finish" @click="finish">{{ t('clinic.finish') }}</el-button>
          </div>
        </div>
        <el-alert v-if="!editable" type="info" :closable="false" :title="t('clinic.readOnly')" class="ro" />
        <el-tabs v-model="wsTab" class="wtabs">
          <el-tab-pane :label="t('clinic.diagnoses')" name="diag">
            <DiagnosisPanel ref="diagPanel" :ws="ws" :editable="editable" @saved="(l) => (ws!.diagnoses = l)" />
          </el-tab-pane>
          <el-tab-pane :label="t('clinic.prescriptions')" name="rx">
            <RxPanel ref="rxPanel" :ws="ws" :freqs="freqs" :editable="editable" @changed="reload" />
          </el-tab-pane>
          <el-tab-pane name="exam">
            <template #label>
              <el-badge :value="unreadReports" :hidden="!unreadReports" class="tab-badge" data-test="unread-reports">{{ t('clinic.exams') }}</el-badge>
            </template>
            <RequestPanel :ws="ws" :types="['LAB', 'EXAM', 'PATH']" :editable="editable" @changed="reload" />
          </el-tab-pane>
          <el-tab-pane :label="t('clinic.treatments')" name="treat">
            <RequestPanel :ws="ws" :types="['TREAT', 'NURSING']" :editable="editable" @changed="reload" />
          </el-tab-pane>
          <el-tab-pane :label="t('clinic.history')" name="history" lazy>
            <HistoryPanel :visit-id="ws.visit.id" :freqs="freqs" :editable="editable" @copy="copyRx" />
          </el-tab-pane>
        </el-tabs>
      </template>
    </section>
    <AdmitNoticeDialog ref="noticeDlg" />
    <SettleDialog ref="settleDlg" @paid="reload" />
  </div>
</template>

<style scoped>
.clinic { display: flex; gap: 12px; height: calc(100vh - 110px); }
.side { width: 300px; flex-shrink: 0; display: flex; flex-direction: column; background: var(--el-bg-color); border-radius: 6px; padding: 10px; }
.main { flex: 1; min-width: 0; background: var(--el-bg-color); border-radius: 6px; padding: 12px 16px; overflow: auto; }
.sec-title { display: flex; justify-content: space-between; align-items: center; font-weight: 600; margin-bottom: 6px; }
.session { display: flex; justify-content: space-between; align-items: center; gap: 6px; padding: 6px 8px; border: 1px solid var(--el-border-color-lighter);
  border-radius: 4px; margin-bottom: 6px; font-size: 13px; }
.ptabs { margin-top: 6px; }
.ptabs :deep(.el-tabs__header) { margin-bottom: 4px; }
.plist { flex: 1; overflow: auto; }
.prow { display: flex; gap: 8px; align-items: center; padding: 6px; border-radius: 4px; cursor: pointer; font-size: 13px; }
.prow:hover { background: var(--el-fill-color-light); }
.prow.active { background: var(--el-color-primary-light-9); }
.qno { width: 28px; text-align: center; font-weight: 700; color: var(--el-color-primary); }
.pmain { flex: 1; min-width: 0; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.pad { padding: 8px 0; }
.phead { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; padding-bottom: 8px; border-bottom: 1px solid var(--el-border-color-lighter); }
.pinfo { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.pname { font-size: 18px; font-weight: 700; }
.allergy { display: flex; gap: 4px; }
.actions { margin-left: auto; display: flex; gap: 6px; }
.ro { margin-top: 8px; }
.wtabs { margin-top: 6px; }
.tab-badge :deep(.el-badge__content) { top: 8px; }
</style>
