<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ipdApi, orgApi, patientApi } from '@/api'
import type { Admission, AdmitNotice, Dept, InsPerson, Patient } from '@/api/types'
import { agent, hasCapability } from '@/agent'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useDictStore } from '@/stores/dict'
import { useAuthStore } from '@/stores/auth'
import PatientFormDialog from '@/views/patient/PatientFormDialog.vue'
import PaymentDialog from '@/views/opd/PaymentDialog.vue'
import { CONDITIONS, SOURCES, conditionTag, money, statusTag, useIpd } from './useIpd'

/** 住院处：入院登记（IPD-01）——按入院证 / 无证登记、医保入院办理（2401）、收预交金、打印收据与腕带。 */
const { t } = useI18n()
const { dictLabel, enumLabel, age, dateTime } = useFormat()
const { ln } = useLocaleName()
const { deptName, wardName, printWristband, printDeposit, printNotice } = useIpd()
const dict = useDictStore()
const auth = useAuthStore()

const settings = ref({ depositWarnAmount: 1000, defaultDeposit: 3000 })
const depts = ref<Dept[]>([])
const wards = ref<Dept[]>([])

// ---------------- 待入院（入院证）
const noticeKw = ref('')
const notices = ref<AdmitNotice[]>([])
const loadingNotices = ref(false)
async function loadNotices() {
  loadingNotices.value = true
  try { notices.value = await ipdApi.pendingNotices(noticeKw.value.trim() || undefined) } finally { loadingNotices.value = false }
}

// ---------------- 患者
const keyword = ref('')
const results = ref<Patient[]>([])
const patient = ref<Patient>()
const notice = ref<AdmitNotice>()
const active = ref<Admission | null>(null)
const canIdCard = ref(false)
const canSsCard = ref(false)
const formDialog = ref<InstanceType<typeof PatientFormDialog>>()

async function search() {
  const k = keyword.value.trim()
  if (!k) return
  const r = await patientApi.search({ keyword: k, size: 20 })
  results.value = r.records
  if (r.records.length === 1) await select(r.records[0]!)
  else if (!r.records.length) ElMessage.info(t('common.noData'))
}

async function select(p: Patient, n?: AdmitNotice) {
  patient.value = p
  results.value = []
  resetIns()
  active.value = await ipdApi.active(p.id)
  // 选患者时自动带出该患者待入院的入院证
  notice.value = n ?? (await ipdApi.notices(p.id)).find((x) => x.status === 'ISSUED')
  fillForm()
}
async function selectById(id: string, n?: AdmitNotice) { await select((await patientApi.detail(id)).patient, n) }
async function pickNotice(n: AdmitNotice) { await selectById(n.patientId, n) }

async function readCard(kind: 'id' | 'ss') {
  try {
    const c = kind === 'id' ? await agent.readIdCard() : await agent.readSsCard()
    const idNo = kind === 'id' ? (c as { idNo: string }).idNo : (c as { certNo: string }).certNo
    const r = await patientApi.search({ keyword: idNo, size: 5 })
    if (r.records.length) {
      await select(r.records[0]!)
      if (kind === 'ss') { form.settleType = 'INSURANCE'; ins.certType = '02'; ins.certNo = idNo; await queryIns() }
    } else {
      ElMessage.warning(t('opd.cardNotFound'))
      formDialog.value?.open()
    }
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : String(e))
  }
}

// ---------------- 登记表单
const form = reactive({
  deptId: '' as string, wardId: '' as string, admitSource: 'OUTPATIENT', admitCondition: 'GENERAL', diagName: '', diagCode: '',
  noNoticeReason: '', settleType: 'SELF' as 'SELF' | 'INSURANCE', deposit: 3000 as number | undefined, remark: '',
})
const deptWards = computed(() => wards.value.filter((w) => !form.deptId || w.parentId === form.deptId))
watch(() => form.deptId, () => {
  if (notice.value) return
  const l = deptWards.value
  form.wardId = l.length === 1 ? l[0]!.id! : ''
})

function fillForm() {
  const n = notice.value
  Object.assign(form, {
    deptId: n?.deptId ?? '', wardId: n?.wardId ?? '', admitSource: n ? 'OUTPATIENT' : 'EMERGENCY', admitCondition: n?.admitCondition ?? 'GENERAL',
    diagName: n?.diagName ?? '', diagCode: n?.diagCode ?? '', noNoticeReason: '', remark: '',
    deposit: n?.suggestedDeposit != null ? Number(n.suggestedDeposit) : settings.value.defaultDeposit,
  })
  if (n && !n.wardId) {
    const l = wards.value.filter((w) => w.parentId === n.deptId)
    form.wardId = l.length === 1 ? l[0]!.id! : ''
  }
}

// ---------------- 医保
const ins = reactive({ certType: '02', certNo: '', insutype: '' })
const insPerson = ref<InsPerson>()
const querying = ref(false)
function resetIns() { form.settleType = 'SELF'; Object.assign(ins, { certType: '02', certNo: '', insutype: '' }); insPerson.value = undefined }
async function queryIns() {
  if (!patient.value) return
  querying.value = true
  try {
    insPerson.value = await ipdApi.insPerson({ patientId: patient.value.id, certType: ins.certType, certNo: ins.certNo || undefined })
    ins.insutype = insPerson.value.insuinfo[0]?.insutype ?? ''
  } finally { querying.value = false }
}
const insReady = computed(() => form.settleType === 'SELF' || (!!insPerson.value && !!ins.insutype))

const canSubmit = computed(() => !!patient.value && !active.value && insReady.value && !!form.deptId && !!form.diagName.trim()
  && (!!notice.value || !!form.noNoticeReason.trim()))

// ---------------- 办理入院 + 押金
const submitting = ref(false)
const pay = ref<InstanceType<typeof PaymentDialog>>()
let paying: { admission: Admission; settlementId: string } | undefined

async function submit() {
  if (!patient.value) return
  submitting.value = true
  try {
    const a = await ipdApi.admit({
      noticeId: notice.value?.id, patientId: patient.value.id, deptId: form.deptId, wardId: form.wardId || null,
      admitSource: form.admitSource, admitCondition: form.admitCondition, diagName: form.diagName.trim(), diagCode: form.diagCode || null,
      noNoticeReason: notice.value ? null : form.noNoticeReason.trim(), remark: form.remark.trim() || null, settleType: form.settleType,
      ins: form.settleType === 'INSURANCE' && insPerson.value
        ? { certType: ins.certType, certNo: ins.certNo || undefined, psnNo: insPerson.value.psnNo, insutype: ins.insutype } : undefined,
    })
    active.value = a
    notice.value = undefined
    ElMessage.success(t('ipd.admittedOk', { no: a.admissionNo, ward: wardName(a) }))
    loadNotices()
    if (form.deposit && form.deposit > 0) await collect(a, form.deposit)
    else await askWristband(a)
  } finally { submitting.value = false }
}

async function collect(a: Admission, amount: number) {
  const s = await ipdApi.deposit(a.id, amount)
  paying = { admission: a, settlementId: s.id }
  pay.value?.open(s.id, `${a.patientName} · ${a.admissionNo} · ${t('ipd.deposit')}`)
}

async function collectMore() {
  if (!active.value) return
  const { value } = await ElMessageBox.prompt(t('ipd.depositAmount'), t('ipd.collectDeposit'), {
    inputValue: String(settings.value.defaultDeposit), inputPattern: /^\d+(\.\d{1,2})?$/, inputErrorMessage: t('ipd.amountInvalid'),
  })
  await collect(active.value, Number(value))
}

async function onPaid() {
  if (!paying) return
  const { admission, settlementId } = paying
  paying = undefined
  const d = await ipdApi.detail(admission.id)
  active.value = d.admission
  const row = d.deposits.find((x) => x.id === settlementId)
  ElMessage.success(t('ipd.depositOk', { amount: money(row?.amount), balance: money(d.admission.balance) }))
  if (row) await printDeposit(d.admission, row)
  await askWristband(d.admission)
}

async function onCancelPay() {
  if (paying) await ipdApi.cancelDeposit(paying.admission.id, paying.settlementId).catch(() => undefined)
  if (paying) await askWristband(paying.admission)
  paying = undefined
}

async function askWristband(a: Admission) {
  try {
    await ElMessageBox.confirm(t('ipd.printWristbandAsk'), t('ipd.wristband'), { confirmButtonText: t('ipd.printWristband'), type: 'info' })
    await printWristband(a)
  } catch { /* 不打印 */ }
}

onMounted(async () => {
  dict.load(['GENDER'])
  const [s, all, w] = await Promise.all([ipdApi.settings(), orgApi.depts({}), ipdApi.wards()])
  settings.value = s
  form.deposit = s.defaultDeposit
  depts.value = all.filter((d) => d.inpatient === 1 && d.unitType !== 'WARD' && d.status === 1)
  wards.value = w
  canIdCard.value = await hasCapability('idcard')
  canSsCard.value = await hasCapability('sscard')
  loadNotices()
})
</script>

<template>
  <div class="page admit">
    <!-- 左：待入院 + 患者 -->
    <div class="card col-left">
      <div class="sub">{{ t('ipd.pendingNotices') }}</div>
      <div class="toolbar">
        <el-input v-model="noticeKw" :placeholder="t('ipd.noticeSearch')" clearable style="flex: 1" @keyup.enter="loadNotices" @clear="loadNotices">
          <template #append><el-button icon="Search" @click="loadNotices" /></template>
        </el-input>
      </div>
      <el-table v-loading="loadingNotices" :data="notices" size="small" max-height="260" highlight-current-row :empty-text="t('ipd.noPending')"
                data-test="notice-table" @row-click="pickNotice">
        <el-table-column :label="t('patient.name')" min-width="80">
          <template #default="{ row }">{{ row.patientName }} <span class="hint">{{ dictLabel('GENDER', row.genderCode) }} {{ age(row.age) }}</span></template>
        </el-table-column>
        <el-table-column :label="t('ipd.dept')" min-width="80"><template #default="{ row }">{{ deptName(row) }}</template></el-table-column>
        <el-table-column :label="t('ipd.diagnosis')" prop="diagName" min-width="110" show-overflow-tooltip />
        <el-table-column :label="t('ipd.condition')" width="64">
          <template #default="{ row }"><el-tag size="small" :type="conditionTag(row.admitCondition)">{{ enumLabel('admitCondition', row.admitCondition) }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('ipd.issuedAt')" width="96"><template #default="{ row }">{{ dateTime(row.issuedAt).slice(5, 16) }}</template></el-table-column>
      </el-table>

      <div class="sub">{{ t('ipd.byPatient') }}</div>
      <div class="toolbar">
        <el-input v-model="keyword" :placeholder="t('opd.searchPatient')" clearable style="flex: 1" data-test="patient-search" @keyup.enter="search">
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
        <el-button v-if="auth.has('patient:edit')" icon="Plus" @click="formDialog?.open()">{{ t('opd.newPatient') }}</el-button>
      </div>
      <el-table v-if="results.length" :data="results" size="small" highlight-current-row @row-click="(p: Patient) => select(p)">
        <el-table-column :label="t('patient.name')" prop="name" />
        <el-table-column :label="t('patient.sex')" width="60"><template #default="{ row }">{{ dictLabel('GENDER', row.genderCode) }}</template></el-table-column>
        <el-table-column :label="t('patient.age')" width="70"><template #default="{ row }">{{ age(row.age) }}</template></el-table-column>
        <el-table-column :label="t('patient.patientNo')" prop="patientNo" width="110" />
        <el-table-column :label="t('patient.idNo')" prop="idNoMasked" width="170" />
      </el-table>
    </div>

    <!-- 右：登记 -->
    <div class="card col-right">
      <el-empty v-if="!patient" :description="t('ipd.choosePatientOrNotice')" :image-size="80" />
      <template v-else>
        <div class="pcard" data-test="admit-patient">
          <div class="pname">{{ patient.name }} <span class="hint">{{ dictLabel('GENDER', patient.genderCode) }} · {{ age(patient.age) }} · {{ patient.patientNo }}</span></div>
          <div class="hint">{{ patient.idNoMasked }} {{ patient.phoneMasked }}</div>
          <el-tag v-if="patient.allergy" type="danger" size="small" style="margin-top: 4px">{{ t('patient.allergy') }}</el-tag>
        </div>

        <!-- 已在院：显示当前住院，可续交押金、补打腕带 -->
        <div v-if="active" class="active" data-test="active-admission">
          <el-alert type="warning" :closable="false" show-icon :title="t('ipd.alreadyIn', { no: active.admissionNo })" />
          <el-descriptions :column="3" border size="small" style="margin-top: 10px">
            <el-descriptions-item :label="t('ipd.admissionNo')">{{ active.admissionNo }}</el-descriptions-item>
            <el-descriptions-item :label="t('common.status')"><el-tag size="small" :type="statusTag(active.status)">{{ enumLabel('admissionStatus', active.status) }}</el-tag></el-descriptions-item>
            <el-descriptions-item :label="t('ipd.admittedAt')">{{ dateTime(active.admittedAt) }}</el-descriptions-item>
            <el-descriptions-item :label="t('ipd.dept')">{{ deptName(active) }}</el-descriptions-item>
            <el-descriptions-item :label="t('ipd.ward')">{{ wardName(active) }} {{ active.bedNo ? t('ipd.bedNoFmt', { no: active.bedNo }) : '' }}</el-descriptions-item>
            <el-descriptions-item :label="t('opd.settleType')">{{ enumLabel('settleType', active.settleType) }}</el-descriptions-item>
            <el-descriptions-item :label="t('ipd.depositTotal')">{{ money(active.deposit) }}</el-descriptions-item>
            <el-descriptions-item :label="t('ipd.chargesTotal')">{{ money(active.charges) }}</el-descriptions-item>
            <el-descriptions-item :label="t('ipd.balance')">
              <span :class="{ low: active.lowBalance }" data-test="active-balance">{{ money(active.balance) }}</span>
              <el-tag v-if="active.lowBalance" type="danger" size="small" style="margin-left: 6px">{{ t('ipd.lowBalance') }}</el-tag>
            </el-descriptions-item>
          </el-descriptions>
          <div class="toolbar" style="margin-top: 10px">
            <el-button v-if="auth.has('ipd:deposit')" type="primary" data-test="collect-more" @click="collectMore">{{ t('ipd.collectDeposit') }}</el-button>
            <el-button @click="printWristband(active)">{{ t('ipd.printWristband') }}</el-button>
          </div>
        </div>

        <el-form v-else label-width="110px" class="form" data-test="admit-form">
          <el-form-item :label="t('ipd.notice')">
            <template v-if="notice">
              <el-tag type="success">{{ notice.noticeNo }}</el-tag>
              <span class="hint" style="margin-left: 8px">{{ notice.doctorName }} · {{ dateTime(notice.issuedAt) }}</span>
              <el-button link type="primary" style="margin-left: 8px" @click="printNotice(notice)">{{ t('ipd.reprintNotice') }}</el-button>
              <el-button link style="margin-left: 4px" @click="notice = undefined; fillForm()">{{ t('ipd.registerWithoutNotice') }}</el-button>
            </template>
            <span v-else class="hint">{{ t('ipd.noNotice') }}</span>
          </el-form-item>
          <el-form-item v-if="!notice" :label="t('ipd.noNoticeReason')" required>
            <el-input v-model="form.noNoticeReason" :placeholder="t('ipd.noNoticeReasonHint')" maxlength="200" data-test="no-notice-reason" />
          </el-form-item>
          <el-form-item :label="t('ipd.dept')" required>
            <el-select v-model="form.deptId" filterable :disabled="!!notice" style="width: 200px" data-test="admit-dept">
              <el-option v-for="d in depts" :key="d.id" :value="d.id!" :label="ln(d)" />
            </el-select>
            <span class="lbl">{{ t('ipd.ward') }}</span>
            <el-select v-model="form.wardId" clearable style="width: 200px" :placeholder="t('ipd.wardAuto')" data-test="admit-ward">
              <el-option v-for="w in deptWards" :key="w.id" :value="w.id!" :label="ln(w)" />
            </el-select>
          </el-form-item>
          <el-form-item :label="t('ipd.diagnosis')" required>
            <el-input v-model="form.diagName" :disabled="!!notice" maxlength="200" style="width: 420px" data-test="admit-diag" />
          </el-form-item>
          <el-form-item :label="t('ipd.source')">
            <el-radio-group v-model="form.admitSource">
              <el-radio-button v-for="s in SOURCES" :key="s" :value="s">{{ enumLabel('admitSource', s) }}</el-radio-button>
            </el-radio-group>
          </el-form-item>
          <el-form-item :label="t('ipd.condition')">
            <el-radio-group v-model="form.admitCondition">
              <el-radio-button v-for="c in CONDITIONS" :key="c" :value="c">{{ enumLabel('admitCondition', c) }}</el-radio-button>
            </el-radio-group>
          </el-form-item>
          <el-form-item :label="t('opd.settleType')">
            <el-radio-group v-model="form.settleType" data-test="admit-settle">
              <el-radio-button value="SELF">{{ enumLabel('settleType', 'SELF') }}</el-radio-button>
              <el-radio-button value="INSURANCE">{{ enumLabel('settleType', 'INSURANCE') }}</el-radio-button>
            </el-radio-group>
          </el-form-item>
          <template v-if="form.settleType === 'INSURANCE'">
            <el-form-item :label="t('opd.certType')">
              <el-select v-model="ins.certType" style="width: 160px">
                <el-option v-for="c in ['01', '02', '03']" :key="c" :value="c" :label="enumLabel('certType', c)" />
              </el-select>
              <el-input v-model="ins.certNo" :placeholder="t('opd.certNoHint')" clearable style="width: 220px; margin-left: 8px" />
              <el-button :loading="querying" style="margin-left: 8px" data-test="query-ins" @click="queryIns">{{ t('opd.queryIns') }}</el-button>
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
          <el-form-item v-if="auth.has('ipd:deposit')" :label="t('ipd.depositAmount')">
            <el-input-number v-model="form.deposit" :min="0" :max="999999" :precision="2" :step="500" controls-position="right" style="width: 180px" data-test="admit-deposit" />
            <span class="hint" style="margin-left: 8px">{{ t('ipd.depositHint') }}</span>
          </el-form-item>
          <el-form-item :label="t('common.remarks')">
            <el-input v-model="form.remark" maxlength="200" style="width: 420px" />
          </el-form-item>
          <el-form-item>
            <el-button type="primary" size="large" :loading="submitting" :disabled="!canSubmit" data-test="do-admit" @click="submit">{{ t('ipd.doAdmit') }}</el-button>
          </el-form-item>
        </el-form>
      </template>
    </div>

    <PatientFormDialog ref="formDialog" @saved="(id: string) => selectById(id)" @use-existing="(id: string) => selectById(id)" />
    <PaymentDialog ref="pay" @paid="onPaid" @cancel="onCancelPay" />
  </div>
</template>

<style scoped>
.admit { display: flex; gap: 12px; align-items: flex-start; }
.col-left { width: 540px; flex-shrink: 0; }
.col-right { flex: 1; min-width: 0; }
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 10px; flex-wrap: wrap; }
.sub { margin: 4px 0 8px; font-weight: 600; }
.col-left .sub + .toolbar { margin-top: 0; }
.col-left .el-table + .sub { margin-top: 16px; }
.pcard { padding: 10px; border: 1px solid var(--el-border-color-lighter); border-radius: 6px; background: var(--el-fill-color-light); margin-bottom: 12px; }
.pname { font-size: 18px; font-weight: 600; }
.lbl { margin: 0 8px 0 16px; color: var(--el-text-color-regular); }
.low { color: var(--el-color-danger); font-weight: 600; }
.form { max-width: 760px; }
</style>
