<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import dayjs from 'dayjs'
import { opdApi, orgApi, patientApi } from '@/api'
import type { Dept, InsPerson, OpdSchedule, OpdSlot, OpdVisit, Patient, SettlementVO } from '@/api/types'
import { agent, hasCapability } from '@/agent'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useDictStore } from '@/stores/dict'
import { useAuthStore } from '@/stores/auth'
import PatientFormDialog from '@/views/patient/PatientFormDialog.vue'
import PaymentDialog from './PaymentDialog.vue'
import { hm, money, today, useOpd, notSeen } from './useOpd'

/** 挂号（OPD-03）与预约登记（OPD-02）共用：route.meta.mode = 'register' | 'appoint'。 */
const route = useRoute()
const { t } = useI18n()
const { dictLabel, enumLabel, payLabel, age, date } = useFormat()
const { ln } = useLocaleName()
const { doctorName, deptName, slotTime, printSlip } = useOpd()
const dict = useDictStore()
const auth = useAuthStore()

const mode = computed(() => (route.meta.mode === 'appoint' ? 'appoint' : 'register'))
const canRegister = computed(() => auth.has('opd:register'))

// ---------------- 患者
const keyword = ref('')
const results = ref<Patient[]>([])
const patient = ref<Patient>()
const visits = ref<OpdVisit[]>([])
const canIdCard = ref(false)
const canSsCard = ref(false)
const formDialog = ref<InstanceType<typeof PatientFormDialog>>()

async function search() {
  const k = keyword.value.trim()
  if (!k) return
  const r = await patientApi.search({ keyword: k, size: 20 })
  results.value = r.records
  if (r.records.length === 1) select(r.records[0]!)
}

async function select(p: Patient) {
  patient.value = p
  results.value = []
  resetIns()
  await loadVisits()
}

async function selectById(id: string) {
  const d = await patientApi.detail(id)
  await select(d.patient)
}

async function loadVisits() {
  if (!patient.value) { visits.value = []; return }
  const r = await opdApi.visits({ patientId: patient.value.id, dateFrom: dayjs().subtract(1, 'day').format('YYYY-MM-DD'), size: 20 })
  visits.value = r.records
}

async function readCard(kind: 'id' | 'ss') {
  try {
    const c = kind === 'id' ? await agent.readIdCard() : await agent.readSsCard()
    const idNo = kind === 'id' ? (c as { idNo: string }).idNo : (c as { certNo: string }).certNo
    const r = await patientApi.search({ keyword: idNo, size: 5 })
    if (r.records.length) {
      await select(r.records[0]!)
      if (kind === 'ss') { settleType.value = 'INSURANCE'; ins.certType = '02'; ins.certNo = idNo; await queryIns() }
    } else {
      ElMessage.warning(t('opd.cardNotFound'))
      formDialog.value?.open()
    }
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : String(e))
  }
}

// ---------------- 排班与号源
const depts = ref<Dept[]>([])
const deptId = ref<string>()
const day = ref(today())
const bookDays = ref(7)
const schedules = ref<OpdSchedule[]>([])
const chosen = ref<{ schedule: OpdSchedule; slot: OpdSlot }>()
const loading = ref(false)

const shown = computed(() => schedules.value.filter((s) => !deptId.value || s.deptId === deptId.value))
const deptOf = (id: string) => depts.value.find((d) => d.id === id)

async function loadSchedules() {
  loading.value = true
  try {
    schedules.value = await opdApi.available(day.value)
    if (chosen.value && !schedules.value.some((s) => s.slots.some((x) => x.id === chosen.value!.slot.id))) chosen.value = undefined
  } finally { loading.value = false }
}
watch(day, () => { chosen.value = undefined; loadSchedules() })

const disabledDate = (d: Date) => {
  const x = dayjs(d)
  return x.isBefore(dayjs(), 'day') || !x.isBefore(dayjs().add(bookDays.value, 'day'), 'day')
}

// ---------------- 费别与医保
const settleType = ref<'SELF' | 'INSURANCE'>('SELF')
const ins = reactive({ certType: '02', certNo: '', insutype: '' })
const insPerson = ref<InsPerson>()
const querying = ref(false)
function resetIns() { settleType.value = 'SELF'; Object.assign(ins, { certType: '02', certNo: '', insutype: '' }); insPerson.value = undefined }

async function queryIns() {
  if (!patient.value) return
  querying.value = true
  try {
    insPerson.value = await opdApi.insPerson({ patientId: patient.value.id, certType: ins.certType, certNo: ins.certNo || undefined })
    ins.insutype = insPerson.value.insuinfo[0]?.insutype ?? ''
  } finally { querying.value = false }
}
const insForm = () => (settleType.value === 'INSURANCE' && insPerson.value
  ? { certType: ins.certType, certNo: ins.certNo || undefined, psnNo: insPerson.value.psnNo, insutype: ins.insutype }
  : undefined)
const insReady = computed(() => settleType.value === 'SELF' || (!!insPerson.value && !!ins.insutype))

// ---------------- 挂号 / 预约
const source = ref<'WINDOW' | 'PHONE'>('WINDOW')
const submitting = ref(false)
const pay = ref<InstanceType<typeof PaymentDialog>>()
let payingVisit: OpdVisit | undefined

async function submit() {
  if (!patient.value) { ElMessage.warning(t('opd.choosePatient')); return }
  if (!chosen.value) { ElMessage.warning(t('opd.chooseSlot')); return }
  submitting.value = true
  try {
    if (mode.value === 'appoint' || day.value !== today()) {
      const v = await opdApi.book({ patientId: patient.value.id, slotId: chosen.value.slot.id, source: source.value })
      ElMessage.success(t('opd.bookedOk', { date: v.visitDate, time: slotTime(v) }))
    } else {
      const r = await opdApi.register({ patientId: patient.value.id, slotId: chosen.value.slot.id, settleType: settleType.value, ins: insForm() })
      openPay(r.visit, r.settlement!)
    }
    chosen.value = undefined
  } finally {
    submitting.value = false
    loadSchedules(); loadVisits()
  }
}

function openPay(v: OpdVisit, s: SettlementVO | { id: string }) {
  payingVisit = v
  pay.value?.open(s.id, `${v.patientName} · ${deptName(v)} · ${doctorName(v)}`)
}

async function onPaid() {
  if (!payingVisit) return
  const r = await opdApi.visit(payingVisit.id)
  ElMessage.success(t('opd.registeredOk', { dept: deptName(r.visit), no: r.visit.queueNo }))
  await printSlip(r.visit)
  loadVisits(); loadSchedules()
}

async function onCancelPay() {
  if (payingVisit) await opdApi.cancelPayment(payingVisit.id)
  loadVisits(); loadSchedules()
}

async function checkIn(v: OpdVisit) {
  const r = await opdApi.checkIn(v.id, { settleType: settleType.value, ins: insForm() })
  openPay(r.visit, r.settlement!)
  loadVisits()
}

async function continuePay(v: OpdVisit) { if (v.settlementId) openPay(v, { id: v.settlementId }) }

async function cancelBooking(v: OpdVisit) {
  const { value } = await ElMessageBox.prompt(t('opd.cancelBookingReason'), t('opd.cancelBooking'), { inputValue: '' })
  await opdApi.cancelBooking(v.id, value)
  ElMessage.success(t('common.operationDone'))
  loadVisits(); loadSchedules()
}

async function cancelVisit(v: OpdVisit) {
  const { value } = await ElMessageBox.prompt(t('opd.cancelConfirm', { name: v.patientName, amount: money(v.totalAmount) }), t('opd.cancelVisit'), {
    inputPlaceholder: t('opd.cancelReason'), inputValidator: (x: string) => !!x?.trim() || t('common.required', { field: t('opd.cancelReason') }), type: 'warning',
  })
  const r = await opdApi.cancel(v.id, value)
  const methods = [...new Set(r.settlement?.payments.filter((p) => p.status === 'SUCCESS').map((p) => payLabel(p.method, p.channel)))].join('、')
  ElMessage.success(t('opd.cancelledOk', { amount: money(Math.abs(Number(r.settlement?.totalAmount ?? 0))), method: methods }))
  loadVisits(); loadSchedules()
}

onMounted(async () => {
  dict.load(['GENDER', 'TITLE'])
  const [all, cfg] = await Promise.all([orgApi.depts({}), opdApi.settings()])
  depts.value = all.filter((d) => d.outpatient === 1 && d.status === 1)
  bookDays.value = cfg.bookDays
  if (mode.value === 'appoint') day.value = dayjs().add(1, 'day').format('YYYY-MM-DD')
  canIdCard.value = await hasCapability('idcard')
  canSsCard.value = await hasCapability('sscard')
  loadSchedules()
})
</script>

<template>
  <div class="page reg">
    <!-- 左：患者 -->
    <div class="card col-left">
      <div class="toolbar">
        <el-input v-model="keyword" :placeholder="t('opd.searchPatient')" clearable style="flex: 1" @keyup.enter="search">
          <template #append><el-button icon="Search" @click="search" /></template>
        </el-input>
      </div>
      <div class="toolbar">
        <el-tooltip :content="t('opd.noCardReader')" :disabled="canIdCard">
          <el-button icon="Postcard" :disabled="!canIdCard" @click="readCard('id')">{{ t('opd.readIdCard') }}</el-button>
        </el-tooltip>
        <el-tooltip :content="t('opd.noCardReader')" :disabled="canSsCard">
          <el-button icon="CreditCard" :disabled="!canSsCard" @click="readCard('ss')">{{ t('opd.readSsCard') }}</el-button>
        </el-tooltip>
        <el-button icon="Plus" @click="formDialog?.open()">{{ t('opd.newPatient') }}</el-button>
      </div>
      <el-table v-if="results.length" :data="results" size="small" highlight-current-row style="margin-bottom: 10px" @row-click="select">
        <el-table-column :label="t('patient.name')" prop="name" />
        <el-table-column :label="t('patient.sex')" width="60"><template #default="{ row }">{{ dictLabel('GENDER', row.genderCode) }}</template></el-table-column>
        <el-table-column :label="t('patient.age')" width="70"><template #default="{ row }">{{ age(row.age) }}</template></el-table-column>
        <el-table-column :label="t('patient.patientNo')" prop="patientNo" width="110" />
        <el-table-column :label="t('patient.idNo')" prop="idNoMasked" width="170" />
      </el-table>

      <div v-if="patient" class="pcard">
        <div class="pname">{{ patient.name }} <span class="hint">{{ dictLabel('GENDER', patient.genderCode) }} · {{ age(patient.age) }} · {{ patient.patientNo }}</span></div>
        <div class="hint">{{ patient.idNoMasked }} {{ patient.phoneMasked }}</div>
        <el-tag v-if="patient.allergy" type="danger" size="small" style="margin-top: 4px">{{ t('patient.allergy') }}</el-tag>
      </div>
      <el-empty v-else :description="t('opd.choosePatient')" :image-size="60" />

      <template v-if="patient">
        <div class="sub">{{ t('opd.patientVisits') }}</div>
        <el-table :data="visits" size="small" :empty-text="t('common.noData')">
          <el-table-column :label="t('opd.visitTime')" width="130">
            <template #default="{ row }">{{ date(row.visitDate) }} {{ hm(row.slotStart) }}</template>
          </el-table-column>
          <el-table-column :label="t('opd.deptRow')" min-width="120">
            <template #default="{ row }">{{ deptName(row) }} · {{ doctorName(row) }}</template>
          </el-table-column>
          <el-table-column :label="t('common.status')" width="110">
            <template #default="{ row }">{{ enumLabel('visitStatus', row.status) }}<span v-if="row.queueNo && notSeen(row.status)"> · {{ t('opd.queueNo') }} {{ row.queueNo }}</span></template>
          </el-table-column>
          <el-table-column :label="t('common.actions')" width="150">
            <template #default="{ row }">
              <template v-if="canRegister">
                <el-button v-if="row.status === 'BOOKED' && row.visitDate === today()" link type="primary" @click="checkIn(row)">{{ t('opd.checkIn') }}</el-button>
                <el-button v-if="row.status === 'PAYING'" link type="primary" @click="continuePay(row)">{{ t('opd.continuePay') }}</el-button>
                <el-button v-if="notSeen(row.status)" link type="danger" @click="cancelVisit(row)">{{ t('opd.cancelVisit') }}</el-button>
                <el-button v-if="notSeen(row.status)" link @click="printSlip(row)">{{ t('opd.reprint') }}</el-button>
              </template>
              <el-button v-if="row.status === 'BOOKED'" link type="danger" @click="cancelBooking(row)">{{ t('opd.cancelBooking') }}</el-button>
            </template>
          </el-table-column>
        </el-table>
      </template>
    </div>

    <!-- 右：号源 -->
    <div class="card col-right">
      <div class="toolbar">
        <span>{{ t('opd.visitDate') }}</span>
        <el-date-picker v-if="mode === 'appoint'" v-model="day" type="date" value-format="YYYY-MM-DD" :disabled-date="disabledDate" :clearable="false" style="width: 150px" />
        <b v-else>{{ day }}</b>
        <el-select v-model="deptId" clearable filterable :placeholder="t('opd.allDepts')" style="width: 180px">
          <el-option v-for="d in depts" :key="d.id" :value="d.id" :label="ln(d)" />
        </el-select>
        <el-button icon="Refresh" @click="loadSchedules" />
      </div>
      <div v-loading="loading" class="sched-list">
        <el-empty v-if="!shown.length" :description="t('opd.noSchedule')" :image-size="60" />
        <div v-for="s in shown" :key="s.id" class="sched">
          <div class="sched-head">
            <b>{{ deptOf(s.deptId) ? ln(deptOf(s.deptId)!) : '' }}</b>
            <span>{{ doctorName(s) }}</span>
            <span v-if="s.titleCode" class="hint">{{ dictLabel('TITLE', s.titleCode) }}</span>
            <el-tag size="small" :type="s.clinicType === 'EMERGENCY' ? 'danger' : s.clinicType === 'GENERAL' ? 'info' : 'warning'">{{ enumLabel('clinicType', s.clinicType) }}</el-tag>
            <span class="hint">{{ enumLabel('period', s.period) }} {{ hm(s.startTime) }}-{{ hm(s.endTime) }}</span>
            <span class="fee">¥{{ money(s.fee) }}</span>
            <span class="hint">{{ t('opd.remaining', { n: s.capacity - s.used }) }}</span>
          </div>
          <div class="slots">
            <el-button v-for="x in s.slots" :key="x.id" size="small" :disabled="x.used >= x.capacity"
                       :type="chosen?.slot.id === x.id ? 'primary' : 'default'" @click="chosen = { schedule: s, slot: x }">
              {{ hm(x.startTime) }}-{{ hm(x.endTime) }}
              <span class="left">{{ x.used >= x.capacity ? t('opd.full') : t('opd.remaining', { n: x.capacity - x.used }) }}</span>
            </el-button>
          </div>
        </div>
      </div>

      <div class="action">
        <div v-if="chosen" class="hint" style="margin-bottom: 8px">
          {{ t('opd.slotTime') }}：{{ day }} {{ hm(chosen.slot.startTime) }}-{{ hm(chosen.slot.endTime) }} · {{ doctorName(chosen.schedule) }}
          · {{ enumLabel('clinicType', chosen.schedule.clinicType) }} · ¥{{ money(chosen.schedule.fee) }}
        </div>
        <el-form v-if="mode === 'register' && day === today()" label-width="90px" size="default">
          <el-form-item :label="t('opd.settleType')">
            <el-radio-group v-model="settleType">
              <el-radio-button value="SELF">{{ enumLabel('settleType', 'SELF') }}</el-radio-button>
              <el-radio-button value="INSURANCE">{{ enumLabel('settleType', 'INSURANCE') }}</el-radio-button>
            </el-radio-group>
          </el-form-item>
          <template v-if="settleType === 'INSURANCE'">
            <el-form-item :label="t('opd.certType')">
              <el-select v-model="ins.certType" style="width: 160px">
                <el-option v-for="c in ['01', '02', '03']" :key="c" :value="c" :label="enumLabel('certType', c)" />
              </el-select>
              <el-input v-model="ins.certNo" :placeholder="t('opd.certNoHint')" clearable style="width: 220px; margin-left: 8px" />
              <el-button :loading="querying" :disabled="!patient" style="margin-left: 8px" @click="queryIns">{{ t('opd.queryIns') }}</el-button>
            </el-form-item>
            <template v-if="insPerson">
              <el-alert v-if="!insPerson.nameMatches" type="warning" :closable="false" show-icon :title="t('opd.nameMismatch', { name: insPerson.psnName })"
                        style="margin-bottom: 8px" />
              <el-form-item :label="t('opd.insutype')">
                <el-radio-group v-model="ins.insutype">
                  <el-radio v-for="i in insPerson.insuinfo" :key="i.insutype" :value="i.insutype">
                    {{ enumLabel('insutype', i.insutype) }}（{{ t('opd.balance') }} {{ money(i.balc) }}）
                  </el-radio>
                </el-radio-group>
              </el-form-item>
            </template>
          </template>
        </el-form>
        <el-form v-else label-width="90px">
          <el-form-item :label="t('opd.bookSource')">
            <el-radio-group v-model="source">
              <el-radio-button value="WINDOW">{{ enumLabel('visitSource', 'WINDOW') }}</el-radio-button>
              <el-radio-button value="PHONE">{{ enumLabel('visitSource', 'PHONE') }}</el-radio-button>
            </el-radio-group>
          </el-form-item>
        </el-form>
        <el-button type="primary" size="large" :loading="submitting" :disabled="!patient || !chosen || !insReady" @click="submit">
          {{ mode === 'register' && day === today() ? t('opd.doRegister') : t('opd.doBook') }}
        </el-button>
      </div>
    </div>

    <PatientFormDialog ref="formDialog" @saved="selectById" @use-existing="selectById" />
    <PaymentDialog ref="pay" @paid="onPaid" @cancel="onCancelPay" @closed="loadVisits" />
  </div>
</template>

<style scoped>
.reg { display: flex; gap: 12px; align-items: flex-start; }
.col-left { width: 520px; flex-shrink: 0; }
.col-right { flex: 1; min-width: 0; }
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 10px; flex-wrap: wrap; }
.pcard { padding: 10px; border: 1px solid var(--el-border-color-lighter); border-radius: 6px; background: var(--el-fill-color-light); }
.pname { font-size: 18px; font-weight: 600; }
.sub { margin: 14px 0 6px; font-weight: 600; }
.sched-list { max-height: calc(100vh - 420px); overflow: auto; min-height: 120px; }
.sched { padding: 8px 0; border-bottom: 1px dashed var(--el-border-color-lighter); }
.sched-head { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; margin-bottom: 6px; }
.fee { color: var(--el-color-danger); font-weight: 600; }
.slots { display: flex; flex-wrap: wrap; gap: 6px; }
.slots .el-button { margin-left: 0; }
.left { margin-left: 6px; opacity: 0.75; font-size: 12px; }
.action { margin-top: 12px; padding-top: 12px; border-top: 1px solid var(--el-border-color-lighter); }
</style>
