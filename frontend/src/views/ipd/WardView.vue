<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { assessApi, ipdApi } from '@/api'
import type { AdtCheck, Admission, Bed, Dept, StaffOption, WardBoard } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useDictStore } from '@/stores/dict'
import { useAuthStore } from '@/stores/auth'
import AdmissionDrawer from './AdmissionDrawer.vue'
import { conditionTag, money, useIpd } from './useIpd'

/**
 * 护士站床位一览（IPD-03）：床位卡片、待入科患者、入科分床、转床、更换主管医生 / 责任护士、打印腕带；
 * 转科（办理转出、接收转入、撤销转科）与出院核对（IPD-13，阻断项 / 提醒项、撤销出院）。
 */
const { t } = useI18n()
const { dictLabel, enumLabel, age, dateTime } = useFormat()
const { ln } = useLocaleName()
const { deptName, staffName, printWristband } = useIpd()
const dict = useDictStore()
const auth = useAuthStore()

const KEY = 'his.ipd.ward'
const wards = ref<Dept[]>([])
const wardId = ref('')
const board = ref<WardBoard>()
const loading = ref(false)
const filter = ref<'ALL' | 'OCCUPIED' | 'FREE' | 'LOW'>('ALL')
const drawer = ref<InstanceType<typeof AdmissionDrawer>>()

async function load() {
  if (!wardId.value) return
  loading.value = true
  try { board.value = await ipdApi.board(wardId.value) } finally { loading.value = false }
  loadRisks()
}

/** 床位卡风险标识（护理评估最近一次结果）：压力性损伤高危、跌倒高危、中重度疼痛、重度依赖。 */
const risks = ref<Record<string, { code: string; text: string }[]>>({})
async function loadRisks() {
  if (!auth.has('ipd:assess') && !auth.has('ipd:nursing')) return
  try {
    const rows = await assessApi.ward(wardId.value)
    risks.value = Object.fromEntries(rows.map((r) => [r.admission.id, r.scales.filter((s) => s.scaleCode !== 'ADMISSION'
      && (s.risk ?? 0) >= (s.scaleCode === 'PAIN' ? 2 : 3)).map((s) => ({ code: s.scaleCode,
      text: t(`nas.flag.${s.scaleCode}`, { n: s.score == null ? '' : Number(s.score) }) }))]))
  } catch { risks.value = {} }
}
watch(wardId, (v) => { localStorage.setItem(KEY, v); load() })

const beds = computed(() => (board.value?.beds ?? []).filter((b) =>
  filter.value === 'ALL' || (filter.value === 'OCCUPIED' ? !!b.patient : filter.value === 'FREE' ? b.bed.status === 'FREE' : !!b.patient?.lowBalance)))
const stats = computed(() => {
  const l = board.value?.beds ?? []
  return { total: l.length, occupied: l.filter((b) => b.patient).length, free: l.filter((b) => b.bed.status === 'FREE').length,
    disabled: l.filter((b) => b.bed.status === 'DISABLED').length, low: l.filter((b) => b.patient?.lowBalance).length }
})
const freeBeds = (gender?: string) => (board.value?.beds ?? []).map((b) => b.bed)
  .filter((b) => b.status === 'FREE' && (!b.genderLimit || !gender || b.genderLimit === gender))
const bedText = (b: Bed) => `${t('ipd.bedNoFmt', { no: b.bedNo })}${b.roomNo ? ` · ${t('ipd.roomFmt', { no: b.roomNo })}` : ''} · ${
  b.chargeItemName ? ln({ name: b.chargeItemName, nameEn: b.chargeItemNameEn ?? undefined }) : ''} ${b.price != null ? money(b.price) : ''}`

// ---------------- 入科 / 转床 / 医护
const care = ref<{ doctors: StaffOption[]; nurses: StaffOption[] }>({ doctors: [], nurses: [] })
const dlg = reactive({ visible: false, mode: 'in' as 'in' | 'bed' | 'care' | 'receive', target: undefined as Admission | undefined, bedId: '', doctorId: '', nurseId: '', busy: false })

async function openDlg(mode: 'in' | 'bed' | 'care' | 'receive', a: Admission, bed?: Bed) {
  const receive = mode === 'receive'
  Object.assign(dlg, { visible: true, mode, target: a, bedId: bed?.id ?? '', doctorId: receive ? '' : (a.doctorId ?? ''), nurseId: receive ? '' : (a.nurseId ?? ''), busy: false })
  if (mode !== 'bed') {
    // 接收转入：转入科室的医生、本病区护士
    care.value = await ipdApi.careOptions(receive ? a.transferDeptId! : a.deptId, receive ? a.transferWardId! : a.wardId)
    if (!dlg.nurseId && auth.me?.staffId && care.value.nurses.some((n) => n.id === auth.me!.staffId)) dlg.nurseId = auth.me.staffId
  }
}
const dlgTitle = computed(() => (dlg.mode === 'in' ? t('ipd.wardIn') : dlg.mode === 'bed' ? t('ipd.changeBed') : dlg.mode === 'receive' ? t('adt.receive') : t('ipd.changeCare')))

async function submitDlg() {
  const a = dlg.target!
  dlg.busy = true
  try {
    let r: Admission
    if (dlg.mode === 'in') r = await ipdApi.wardIn(a.id, { bedId: dlg.bedId, doctorId: dlg.doctorId || null, nurseId: dlg.nurseId || null })
    else if (dlg.mode === 'receive') r = await ipdApi.transferIn(a.id, { bedId: dlg.bedId, doctorId: dlg.doctorId || null, nurseId: dlg.nurseId || null })
    else if (dlg.mode === 'bed') r = await ipdApi.changeBed(a.id, dlg.bedId)
    else r = await ipdApi.care(a.id, { doctorId: dlg.doctorId || null, nurseId: dlg.nurseId || null })
    dlg.visible = false
    ElMessage.success(dlg.mode === 'in' || dlg.mode === 'receive' ? t('ipd.wardInOk', { name: r.patientName, bed: r.bedNo }) : dlg.mode === 'bed'
      ? t('ipd.changeBedOk', { name: r.patientName, bed: r.bedNo }) : t('common.saved'))
    load()
    if (dlg.mode !== 'care') printWristbandAsk(r)
  } finally { dlg.busy = false }
}
async function printWristbandAsk(a: Admission) {
  try {
    await ElMessageBox.confirm(t('ipd.printWristbandAsk'), t('ipd.wristband'), { confirmButtonText: t('ipd.printWristband'), type: 'info' })
    await printWristband(a)
  } catch { /* 不打印 */ }
}

// 点空床：有选中的待入科患者时直接分到这张床
/** 护理等级颜色：特级 / 重症红、Ⅰ级橙，其余默认。 */
const nursingTag = (c?: string | null) => (c === '90000017' || c === '90000022' ? 'danger' : c === '90000018' ? 'warning' : 'info')

const picked = ref<Admission>()
function clickBed(b: { bed: Bed; patient?: Admission | null }) {
  if (b.patient) { drawer.value?.open(b.patient.id); return }
  if (b.bed.status === 'FREE' && picked.value) openDlg('in', picked.value, b.bed)
}

// ---------------- 转出 / 出院核对
const chk = reactive({ visible: false, kind: 'transfer' as 'transfer' | 'discharge', data: undefined as AdtCheck | undefined, busy: false })
async function openCheck(kind: 'transfer' | 'discharge', a: Admission) {
  Object.assign(chk, { kind, data: undefined, busy: false })
  chk.data = kind === 'transfer' ? await ipdApi.transferCheck(a.id) : await ipdApi.dischargeCheck(a.id)
  chk.visible = true
}
async function recheck() { if (chk.data) await openCheck(chk.kind, chk.data.admission) }
const blocks = computed(() => (chk.data?.issues ?? []).filter((i) => i.level === 'BLOCK'))
const warns = computed(() => (chk.data?.issues ?? []).filter((i) => i.level === 'WARN'))
async function confirmCheck() {
  const a = chk.data!.admission
  chk.busy = true
  try {
    if (chk.kind === 'transfer') {
      await ipdApi.transferOut(a.id)
      ElMessage.success(t('adt.transferOutOk', { name: a.patientName, ward: ln({ name: a.transferWardName ?? '', nameEn: a.transferWardNameEn ?? undefined }) }))
    } else {
      await ipdApi.discharge(a.id)
      ElMessage.success(t('adt.dischargeOk', { name: a.patientName }))
    }
    chk.visible = false
    load()
  } finally { chk.busy = false }
}
const planWard = (a: Admission) => ln({ name: a.transferWardName ?? '', nameEn: a.transferWardNameEn ?? undefined })

// ---------------- 撤销转科 / 撤销出院（默认回原床位，原床位已被占用时选床）
const back = reactive({ visible: false, kind: 'transfer' as 'transfer' | 'discharge', target: undefined as Admission | undefined, bedId: '', reason: '', busy: false })
function openBack(kind: 'transfer' | 'discharge', a: Admission) {
  Object.assign(back, { visible: true, kind, target: a, bedId: '', reason: '', busy: false })
}
async function submitBack() {
  const a = back.target!
  back.busy = true
  try {
    if (back.kind === 'transfer') await ipdApi.transferCancel(a.id, back.bedId || null)
    else await ipdApi.dischargeCancel(a.id, back.reason, back.bedId || null)
    back.visible = false
    ElMessage.success(back.kind === 'transfer' ? t('adt.transferCancelOk', { name: a.patientName }) : t('adt.dischargeCancelOk', { name: a.patientName }))
    load()
  } finally { back.busy = false }
}

onMounted(async () => {
  dict.load(['GENDER', 'DIET', 'ILL_STATE', 'DISCHARGE_WAY'])
  const all = await ipdApi.wards()
  const scope = auth.me?.scopeDeptIds ?? []
  wards.value = scope.length ? all.filter((w) => scope.includes(w.id!)) : all
  const saved = localStorage.getItem(KEY)
  wardId.value = wards.value.find((w) => w.id === saved)?.id ?? wards.value[0]?.id ?? ''
})
</script>

<template>
  <div class="page ward">
    <div class="card main">
      <div class="toolbar">
        <el-select v-model="wardId" style="width: 160px" data-test="ward-select">
          <el-option v-for="w in wards" :key="w.id" :value="w.id!" :label="ln(w)" />
        </el-select>
        <el-radio-group v-model="filter" size="small">
          <el-radio-button value="ALL">{{ t('ipd.bedsAll', { n: stats.total }) }}</el-radio-button>
          <el-radio-button value="OCCUPIED">{{ t('ipd.bedsOccupied', { n: stats.occupied }) }}</el-radio-button>
          <el-radio-button value="FREE">{{ t('ipd.bedsFree', { n: stats.free }) }}</el-radio-button>
          <el-radio-button value="LOW">{{ t('ipd.bedsLow', { n: stats.low }) }}</el-radio-button>
        </el-radio-group>
        <span v-if="stats.disabled" class="hint">{{ t('ipd.bedsDisabled', { n: stats.disabled }) }}</span>
        <span style="flex: 1" />
        <el-button icon="Refresh" @click="load" />
      </div>
      <el-alert v-if="picked" type="success" :closable="true" show-icon :title="t('ipd.pickBedHint', { name: picked.patientName })"
                style="margin-bottom: 10px" @close="picked = undefined" />
      <div v-loading="loading" class="grid" data-test="bed-grid">
        <div v-for="b in beds" :key="b.bed.id" class="bed" :class="[b.bed.status.toLowerCase(), { low: b.patient?.lowBalance, pickable: picked && b.bed.status === 'FREE' }]"
             :data-test="`bed-${b.bed.bedNo}`" @click="clickBed(b)">
          <div class="bhead">
            <b class="bno">{{ b.bed.bedNo }}</b>
            <span class="hint">{{ b.bed.roomNo ? t('ipd.roomFmt', { no: b.bed.roomNo }) : '' }}</span>
            <el-tag v-if="b.bed.genderLimit" size="small" effect="plain">{{ t('ipd.genderOnly', { g: dictLabel('GENDER', b.bed.genderLimit) }) }}</el-tag>
            <span style="flex: 1" />
            <el-tag v-if="b.patient" size="small" :type="conditionTag(b.patient.admitCondition)">{{ enumLabel('admitCondition', b.patient.admitCondition) }}</el-tag>
          </div>
          <template v-if="b.patient">
            <div class="pname">{{ b.patient.patientName }}
              <span class="hint">{{ dictLabel('GENDER', b.patient.genderCode) }} {{ age(b.patient.age) }}</span>
              <el-tag v-if="b.patient.allergyStatus === 'HAS'" type="danger" effect="dark" size="small">{{ t('patient.allergy') }}</el-tag>
            </div>
            <div class="line hint">{{ b.patient.admissionNo }} · {{ t('ipd.dayN', { n: b.patient.days }) }} · {{ staffName(b.patient.doctorName, b.patient.doctorNameEn) }}</div>
            <div class="line diag" :title="b.patient.diagName ?? ''">{{ b.patient.diagName }}</div>
            <div class="line"><span class="hint">{{ t('ipd.balance') }}</span> <b :class="{ red: b.patient.lowBalance }">{{ money(b.patient.balance) }}</b></div>
            <div v-if="b.patient.transferWardId || b.patient.dischargePlanAt" class="line care" data-test="adt-flags">
              <el-tag v-if="b.patient.transferWardId" size="small" type="warning" effect="dark">{{ t('adt.toTransfer', { ward: planWard(b.patient) }) }}</el-tag>
              <el-tag v-if="b.patient.dischargePlanAt" size="small" type="danger" effect="dark">{{ t('adt.toDischarge', { at: dateTime(b.patient.dischargePlanAt).slice(5, 16) }) }}</el-tag>
            </div>
            <div v-if="b.patient.nursingLevelName || b.patient.diet || b.patient.illState" class="line care" data-test="care-flags">
              <el-tag v-if="b.patient.illState" size="small" effect="dark" :type="b.patient.illState === 'CRITICAL' ? 'danger' : 'warning'" data-test="ill-state">{{ dictLabel('ILL_STATE', b.patient.illState) }}</el-tag>
              <el-tag v-if="b.patient.nursingLevelName" size="small" effect="plain" :type="nursingTag(b.patient.nursingLevel)">{{ ln({ name: b.patient.nursingLevelName, nameEn: b.patient.nursingLevelNameEn ?? undefined }) }}</el-tag>
              <el-tag v-if="b.patient.diet" size="small" effect="plain" type="success">{{ dictLabel('DIET', b.patient.diet) }}</el-tag>
            </div>
            <div v-if="risks[b.patient.id]?.length" class="line care" data-test="risk-flags">
              <el-tag v-for="f in risks[b.patient.id]" :key="f.code" size="small" type="danger" effect="plain" :data-test="`risk-${f.code}`">{{ f.text }}</el-tag>
            </div>
            <div class="ops" @click.stop>
              <el-button link size="small" @click="openDlg('bed', b.patient)">{{ t('ipd.changeBed') }}</el-button>
              <el-button link size="small" @click="openDlg('care', b.patient)">{{ t('ipd.changeCare') }}</el-button>
              <el-button link size="small" @click="printWristband(b.patient)">{{ t('ipd.wristband') }}</el-button>
              <el-button v-if="b.patient.transferWardId && auth.has('ipd:transfer')" link size="small" type="warning" data-test="transfer-out"
                         @click="openCheck('transfer', b.patient)">{{ t('adt.transferOut') }}</el-button>
              <el-button v-if="b.patient.dischargePlanAt && auth.has('ipd:discharge')" link size="small" type="danger" data-test="discharge-check"
                         @click="openCheck('discharge', b.patient)">{{ t('adt.dischargeCheck') }}</el-button>
            </div>
          </template>
          <div v-else class="empty">
            {{ b.bed.status === 'DISABLED' ? t('ipd.bedDisabled') : t('ipd.bedFree') }}
            <div class="hint">{{ b.bed.chargeItemName ? ln({ name: b.bed.chargeItemName, nameEn: b.bed.chargeItemNameEn ?? undefined }) : '' }}
              {{ b.bed.price != null ? money(b.bed.price) : '' }}</div>
          </div>
        </div>
        <el-empty v-if="!beds.length && !loading" :description="t('ipd.noBeds')" />
      </div>
    </div>

    <div class="card side">
      <template v-if="board?.incoming.length">
        <div class="sub">{{ t('adt.incoming') }} <el-badge :value="board.incoming.length" type="warning" /></div>
        <div v-for="w in board.incoming" :key="w.id" class="wait in" :data-test="`incoming-${w.admissionNo}`">
          <div class="pname">{{ w.patientName }} <span class="hint">{{ dictLabel('GENDER', w.genderCode) }} {{ age(w.age) }}</span></div>
          <div class="hint">{{ w.admissionNo }} · {{ t('adt.fromWard', { ward: ln({ name: w.wardName, nameEn: w.wardNameEn ?? undefined }) }) }} · {{ dateTime(w.transferOutAt).slice(5, 16) }}</div>
          <div class="line diag">{{ w.diagName }}</div>
          <div style="margin-top: 6px">
            <el-button v-if="auth.has('ipd:transfer')" size="small" type="primary" data-test="receive" @click="openDlg('receive', w)">{{ t('adt.receive') }}</el-button>
          </div>
        </div>
      </template>
      <template v-if="board?.outgoing.length">
        <div class="sub">{{ t('adt.outgoing') }}</div>
        <div v-for="w in board.outgoing" :key="w.id" class="wait" :data-test="`outgoing-${w.admissionNo}`">
          <div class="pname">{{ w.patientName }} <el-tag size="small" type="warning">{{ enumLabel('admissionStatus', w.status) }}</el-tag></div>
          <div class="hint">{{ w.admissionNo }} · {{ t('adt.toWard', { ward: planWard(w) }) }} · {{ dateTime(w.transferOutAt).slice(5, 16) }}</div>
          <div style="margin-top: 6px">
            <el-button v-if="auth.has('ipd:transfer')" size="small" data-test="transfer-cancel" @click="openBack('transfer', w)">{{ t('adt.transferCancel') }}</el-button>
          </div>
        </div>
      </template>
      <div class="sub">{{ t('ipd.waiting') }} <el-badge :value="board?.waiting.length ?? 0" type="warning" /></div>
      <el-empty v-if="!board?.waiting.length" :description="t('ipd.noWaiting')" :image-size="60" />
      <div v-for="w in board?.waiting ?? []" :key="w.id" class="wait" :class="{ on: picked?.id === w.id }" :data-test="`waiting-${w.admissionNo}`">
        <div class="pname">{{ w.patientName }} <span class="hint">{{ dictLabel('GENDER', w.genderCode) }} {{ age(w.age) }}</span>
          <el-tag size="small" :type="conditionTag(w.admitCondition)">{{ enumLabel('admitCondition', w.admitCondition) }}</el-tag></div>
        <div class="hint">{{ w.admissionNo }} · {{ deptName(w) }} · {{ dateTime(w.admittedAt).slice(5, 16) }}</div>
        <div class="line diag">{{ w.diagName }}</div>
        <div class="line"><span class="hint">{{ t('ipd.depositTotal') }}</span> <b :class="{ red: w.lowBalance }">{{ money(w.deposit) }}</b></div>
        <div style="margin-top: 6px">
          <el-button size="small" type="primary" data-test="ward-in" @click="openDlg('in', w)">{{ t('ipd.wardIn') }}</el-button>
          <el-button size="small" @click="picked = picked?.id === w.id ? undefined : w">{{ picked?.id === w.id ? t('common.cancel') : t('ipd.pickBed') }}</el-button>
        </div>
      </div>
      <template v-if="board?.discharged.length">
        <div class="sub" style="margin-top: 12px">{{ t('adt.discharged') }}</div>
        <div v-for="w in board.discharged" :key="w.id" class="wait out" :data-test="`discharged-${w.admissionNo}`">
          <div class="pname">{{ w.patientName }} <span class="hint">{{ w.bedNo ?? '' }}</span>
            <el-tag size="small" type="info">{{ dictLabel('DISCHARGE_WAY', w.dischargeWay) }}</el-tag></div>
          <div class="hint">{{ w.admissionNo }} · {{ dateTime(w.dischargedAt).slice(5, 16) }} · {{ w.dischargeCheckedName }}</div>
          <div style="margin-top: 6px">
            <el-button v-if="auth.has('ipd:discharge') && !w.settlementId" size="small" data-test="discharge-cancel" @click="openBack('discharge', w)">{{ t('adt.dischargeCancel') }}</el-button>
            <span v-else-if="w.settlementId" class="hint">{{ t('adt.settling') }}</span>
          </div>
        </div>
      </template>
    </div>

    <!-- 转出 / 出院核对 -->
    <el-dialog v-model="chk.visible" :title="chk.kind === 'transfer' ? t('adt.transferCheckTitle') : t('adt.dischargeCheckTitle')" width="640px" data-test="adt-check">
      <template v-if="chk.data">
        <div class="pname" style="margin-bottom: 8px">{{ chk.data.admission.patientName }}
          <span class="hint">{{ chk.data.admission.bedNo }} · {{ chk.data.admission.admissionNo }} · {{ deptName(chk.data.admission) }}</span></div>
        <el-descriptions :column="2" size="small" border style="margin-bottom: 12px">
          <template v-if="chk.kind === 'transfer'">
            <el-descriptions-item :label="t('ipo.targetDept')">{{ ln({ name: chk.data.admission.transferDeptName ?? '', nameEn: chk.data.admission.transferDeptNameEn ?? undefined }) }}</el-descriptions-item>
            <el-descriptions-item :label="t('ipo.targetWard')">{{ planWard(chk.data.admission) }}</el-descriptions-item>
          </template>
          <template v-else>
            <el-descriptions-item :label="t('ipo.dischargeAt')">{{ dateTime(chk.data.admission.dischargePlanAt).slice(0, 16) }}</el-descriptions-item>
            <el-descriptions-item :label="t('ipo.dischargeWay')">{{ dictLabel('DISCHARGE_WAY', chk.data.admission.dischargeWay) }}</el-descriptions-item>
          </template>
          <el-descriptions-item :label="t('ipd.balance')"><b :class="{ red: chk.data.admission.balance < 0 }">{{ money(chk.data.admission.balance) }}</b></el-descriptions-item>
          <el-descriptions-item :label="t('ipd.depositTotal')">{{ money(chk.data.admission.deposit) }}</el-descriptions-item>
        </el-descriptions>
        <el-result v-if="!chk.data.issues.length" icon="success" :title="t('adt.allClear')" style="padding: 10px 0" />
        <div v-for="i in [...blocks, ...warns]" :key="i.code" class="issue" :class="i.level.toLowerCase()" :data-test="`issue-${i.code}`">
          <div class="ihead">
            <el-tag size="small" :type="i.level === 'BLOCK' ? 'danger' : 'warning'" effect="dark">{{ i.level === 'BLOCK' ? t('adt.block') : t('adt.warn') }}</el-tag>
            <b>{{ enumLabel('adtIssue', i.code) }}</b>
            <span v-if="i.count" class="hint">{{ t('adt.countN', { n: i.count }) }}</span>
          </div>
          <div v-if="i.code === 'ARREARS'" class="idetail">{{ t('adt.arrearsAmount', { amount: money(Number(i.details[0])) }) }}</div>
          <ul v-else-if="i.details.length" class="idetail">
            <li v-for="(d, k) in i.details" :key="k">{{ d }}</li>
            <li v-if="i.count > i.details.length" class="hint">{{ t('adt.moreN', { n: i.count - i.details.length }) }}</li>
          </ul>
        </div>
      </template>
      <template #footer>
        <el-button icon="Refresh" @click="recheck">{{ t('adt.recheck') }}</el-button>
        <el-button @click="chk.visible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="chk.busy" :disabled="!chk.data?.ok" data-test="adt-confirm" @click="confirmCheck">
          {{ chk.kind === 'transfer' ? t('adt.confirmTransferOut') : t('adt.confirmDischarge') }}</el-button>
      </template>
    </el-dialog>

    <!-- 撤销转科 / 撤销出院 -->
    <el-dialog v-model="back.visible" :title="back.kind === 'transfer' ? t('adt.transferCancel') : t('adt.dischargeCancel')" width="480px" data-test="adt-back">
      <template v-if="back.target">
        <div class="pname" style="margin-bottom: 12px">{{ back.target.patientName }} <span class="hint">{{ back.target.admissionNo }}</span></div>
        <el-form label-width="96px">
          <el-form-item :label="t('ipd.bed')">
            <el-select v-model="back.bedId" clearable :placeholder="t('adt.originalBed')" style="width: 100%" data-test="back-bed">
              <el-option v-for="b in freeBeds(back.target.genderCode)" :key="b.id" :value="b.id" :label="bedText(b)" />
            </el-select>
          </el-form-item>
          <el-form-item v-if="back.kind === 'discharge'" :label="t('adt.reason')" required>
            <el-input v-model="back.reason" maxlength="200" data-test="back-reason" />
          </el-form-item>
        </el-form>
        <div class="hint">{{ back.kind === 'transfer' ? t('adt.transferCancelHint') : t('adt.dischargeCancelHint') }}</div>
      </template>
      <template #footer>
        <el-button @click="back.visible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="back.busy" :disabled="back.kind === 'discharge' && !back.reason.trim()" data-test="back-ok" @click="submitBack">{{ t('common.confirm') }}</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="dlg.visible" :title="dlgTitle" width="520px" data-test="ward-dialog">
      <template v-if="dlg.target">
        <div class="pname" style="margin-bottom: 12px">{{ dlg.target.patientName }}
          <span class="hint">{{ dictLabel('GENDER', dlg.target.genderCode) }} {{ age(dlg.target.age) }} · {{ dlg.target.admissionNo }} · {{ deptName(dlg.target) }}</span></div>
        <el-form label-width="96px">
          <el-form-item v-if="dlg.mode === 'receive'" :label="t('ipo.targetDept')">
            {{ ln({ name: dlg.target.transferDeptName ?? '', nameEn: dlg.target.transferDeptNameEn ?? undefined }) }} / {{ planWard(dlg.target) }}
          </el-form-item>
          <el-form-item v-if="dlg.mode !== 'care'" :label="t('ipd.bed')" required>
            <el-select v-model="dlg.bedId" filterable style="width: 100%" data-test="dlg-bed">
              <el-option v-for="b in freeBeds(dlg.target.genderCode)" :key="b.id" :value="b.id" :label="bedText(b)" />
            </el-select>
          </el-form-item>
          <template v-if="dlg.mode !== 'bed'">
            <el-form-item :label="t('ipd.doctor')">
              <el-select v-model="dlg.doctorId" filterable clearable style="width: 100%" data-test="dlg-doctor">
                <el-option v-for="s in care.doctors" :key="s.id" :value="s.id" :label="staffName(s.name, s.nameEn)" />
              </el-select>
            </el-form-item>
            <el-form-item :label="t('ipd.nurse')">
              <el-select v-model="dlg.nurseId" filterable clearable style="width: 100%" data-test="dlg-nurse">
                <el-option v-for="s in care.nurses" :key="s.id" :value="s.id" :label="staffName(s.name, s.nameEn)" />
              </el-select>
            </el-form-item>
          </template>
        </el-form>
      </template>
      <template #footer>
        <el-button @click="dlg.visible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="dlg.busy" :disabled="dlg.mode !== 'care' && !dlg.bedId" data-test="dlg-ok" @click="submitDlg">{{ t('common.confirm') }}</el-button>
      </template>
    </el-dialog>
    <AdmissionDrawer ref="drawer" @changed="load" />
  </div>
</template>

<style scoped>
.ward { display: flex; gap: 12px; align-items: flex-start; }
.main { flex: 1; min-width: 0; }
.side { width: 300px; flex-shrink: 0; max-height: calc(100vh - 120px); overflow: auto; }
.toolbar { display: flex; gap: 10px; align-items: center; margin-bottom: 12px; flex-wrap: wrap; }
.grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(200px, 1fr)); gap: 10px; min-height: 120px; }
.bed { border: 1px solid var(--el-border-color); border-radius: 8px; padding: 8px 10px; min-height: 128px; cursor: default; background: var(--el-bg-color);
  display: flex; flex-direction: column; gap: 3px; }
.bed.occupied { border-left: 4px solid var(--el-color-primary); cursor: pointer; }
.bed.occupied.low { border-left-color: var(--el-color-danger); }
.bed.free { background: var(--el-fill-color-lighter); }
.bed.disabled { background: var(--el-fill-color); opacity: 0.6; }
.bed.pickable { cursor: pointer; border: 1px dashed var(--el-color-success); }
.bed.pickable:hover { background: var(--el-color-success-light-9); }
.bhead { display: flex; gap: 6px; align-items: center; }
.bno { font-size: 18px; }
.pname { font-weight: 600; display: flex; gap: 6px; align-items: center; flex-wrap: wrap; }
.line { font-size: 12px; }
.diag { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.red { color: var(--el-color-danger); }
.care { display: flex; gap: 4px; flex-wrap: wrap; }
.ops { margin-top: auto; display: flex; flex-wrap: wrap; gap: 2px; }
.ops .el-button { margin-left: 0; }
.ops .el-button + .el-button { margin-left: 6px; }
.empty { margin: auto; text-align: center; color: var(--el-text-color-secondary); }
.sub { font-weight: 600; margin-bottom: 10px; display: flex; gap: 8px; align-items: center; }
.wait { border: 1px solid var(--el-border-color-lighter); border-radius: 6px; padding: 8px; margin-bottom: 8px; }
.wait.on { border-color: var(--el-color-success); background: var(--el-color-success-light-9); }
.wait.in { border-left: 3px solid var(--el-color-warning); }
.wait.out { background: var(--el-fill-color-lighter); }
.issue { border: 1px solid var(--el-border-color-lighter); border-radius: 6px; padding: 8px 10px; margin-bottom: 8px; }
.issue.block { border-color: var(--el-color-danger-light-5); background: var(--el-color-danger-light-9); }
.issue.warn { border-color: var(--el-color-warning-light-5); background: var(--el-color-warning-light-9); }
.ihead { display: flex; gap: 8px; align-items: center; }
.idetail { margin: 6px 0 0; padding-left: 20px; font-size: 12px; max-height: 140px; overflow: auto; }
</style>
