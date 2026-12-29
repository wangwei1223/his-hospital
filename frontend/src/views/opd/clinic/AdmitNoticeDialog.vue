<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ipdApi, orgApi } from '@/api'
import type { AdmitNotice, ClinicWorkspace, Dept } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { CONDITIONS, conditionTag, useIpd } from '@/views/ipd/useIpd'

/** 门诊医生开入院证（IPD-01）：收治科室、病区、入院诊断、病情、建议预交金；开好后打印交患者到住院处办理。 */
const { t } = useI18n()
const { enumLabel, dateTime } = useFormat()
const { ln } = useLocaleName()
const { deptName, printNotice } = useIpd()

const visible = ref(false)
const ws = ref<ClinicWorkspace>()
const depts = ref<Dept[]>([])
const wards = ref<Dept[]>([])
const existing = ref<AdmitNotice>()
const busy = ref(false)
const form = reactive({ deptId: '', wardId: '', diag: '', diagName: '', admitCondition: 'GENERAL', suggestedDeposit: 3000 as number | undefined, remark: '' })

const deptWards = computed(() => wards.value.filter((w) => w.parentId === form.deptId))
const diagOptions = computed(() => ws.value?.diagnoses ?? [])
/** 下拉显示按界面语言；写入入院证的诊断名统一用中文名（病历文书语言）。 */
const diagText = (d: { name: string; nameEn?: string | null; suspected: boolean }) => `${ln({ name: d.name, nameEn: d.nameEn ?? undefined })}${d.suspected ? '？' : ''}`
const diagValue = (d: { name: string; suspected: boolean }) => `${d.name}${d.suspected ? '（待查）' : ''}`

async function open(w: ClinicWorkspace) {
  ws.value = w
  const [all, wl, s, mine] = await Promise.all([orgApi.depts({}), ipdApi.wards(), ipdApi.settings(), ipdApi.notices(w.patient.id)])
  depts.value = all.filter((d) => d.inpatient === 1 && d.unitType !== 'WARD' && d.status === 1)
  wards.value = wl
  existing.value = mine.find((x) => x.status === 'ISSUED')
  const main = w.diagnoses.find((d) => d.main) ?? w.diagnoses[0]
  Object.assign(form, {
    deptId: depts.value.some((d) => d.id === w.visit.deptId) ? w.visit.deptId : '', wardId: '',
    diag: main?.code ?? '', diagName: main ? diagValue(main) : '', admitCondition: 'GENERAL', suggestedDeposit: s.defaultDeposit, remark: '',
  })
  pickDept()
  visible.value = true
}

function pickDept() {
  const l = deptWards.value
  form.wardId = l.length === 1 ? l[0]!.id! : ''
}
function pickDiag(code: string) {
  const d = diagOptions.value.find((x) => x.code === code)
  if (d) form.diagName = diagValue(d)
}

async function submit() {
  busy.value = true
  try {
    const n = await ipdApi.issueNotice({
      patientId: ws.value!.patient.id, visitId: ws.value!.visit.id, deptId: form.deptId, wardId: form.wardId || null,
      diagCode: diagOptions.value.some((d) => d.code === form.diag) ? form.diag : null, diagName: form.diagName.trim(),
      admitCondition: form.admitCondition, suggestedDeposit: form.suggestedDeposit ?? null, remark: form.remark.trim() || null,
    })
    ElMessage.success(t('ipd.noticeIssued', { no: n.noticeNo }))
    visible.value = false
    await printNotice(n, ws.value!.patient)
  } finally { busy.value = false }
}

async function cancelExisting() {
  const n = existing.value!
  const { value } = await ElMessageBox.prompt(t('ipd.cancelNoticeConfirm', { no: n.noticeNo }), t('ipd.cancelNotice'), {
    inputPlaceholder: t('ipd.reason'), type: 'warning',
    inputValidator: (x: string) => !!x?.trim() || t('common.required', { field: t('ipd.reason') }),
  })
  await ipdApi.cancelNotice(n.id, value.trim())
  ElMessage.success(t('common.operationDone'))
  existing.value = undefined
}

defineExpose({ open })
</script>

<template>
  <el-dialog v-model="visible" :title="t('ipd.issueNotice')" width="560px" data-test="notice-dialog">
    <template v-if="ws">
      <div class="pname">{{ ws.patient.name }} <span class="hint">{{ ws.patient.patientNo }} · {{ ws.visit.visitNo }}</span></div>
      <template v-if="existing">
        <el-alert type="warning" :closable="false" show-icon :title="t('ipd.noticeExists', { no: existing.noticeNo })" style="margin: 10px 0" />
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item :label="t('ipd.dept')">{{ deptName(existing) }}</el-descriptions-item>
          <el-descriptions-item :label="t('ipd.condition')"><el-tag size="small" :type="conditionTag(existing.admitCondition)">{{ enumLabel('admitCondition', existing.admitCondition) }}</el-tag></el-descriptions-item>
          <el-descriptions-item :label="t('ipd.diagnosis')" :span="2">{{ existing.diagName }}</el-descriptions-item>
          <el-descriptions-item :label="t('ipd.issuedBy')">{{ existing.doctorName }}</el-descriptions-item>
          <el-descriptions-item :label="t('ipd.issuedAt')">{{ dateTime(existing.issuedAt) }}</el-descriptions-item>
        </el-descriptions>
      </template>
      <el-form v-else label-width="100px" style="margin-top: 12px">
        <el-form-item :label="t('ipd.dept')" required>
          <el-select v-model="form.deptId" filterable style="width: 100%" data-test="notice-dept" @change="pickDept">
            <el-option v-for="d in depts" :key="d.id" :value="d.id!" :label="ln(d)" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('ipd.ward')">
          <el-select v-model="form.wardId" clearable style="width: 100%" :placeholder="t('ipd.wardAuto')">
            <el-option v-for="w in deptWards" :key="w.id" :value="w.id!" :label="ln(w)" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('ipd.diagnosis')" required>
          <el-select v-if="diagOptions.length" v-model="form.diag" style="width: 100%; margin-bottom: 6px" :placeholder="t('ipd.pickVisitDiag')" @change="pickDiag">
            <el-option v-for="d in diagOptions" :key="d.code" :value="d.code" :label="diagText(d)" />
          </el-select>
          <el-input v-model="form.diagName" maxlength="200" :placeholder="t('ipd.diagHint')" data-test="notice-diag" />
        </el-form-item>
        <el-form-item :label="t('ipd.condition')">
          <el-radio-group v-model="form.admitCondition">
            <el-radio-button v-for="c in CONDITIONS" :key="c" :value="c">{{ enumLabel('admitCondition', c) }}</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('ipd.suggestedDeposit')">
          <el-input-number v-model="form.suggestedDeposit" :min="0" :max="999999" :step="500" :precision="0" controls-position="right" style="width: 180px" />
        </el-form-item>
        <el-form-item :label="t('common.remarks')"><el-input v-model="form.remark" maxlength="200" type="textarea" :rows="2" /></el-form-item>
      </el-form>
    </template>
    <template #footer>
      <el-button @click="visible = false">{{ t('common.close') }}</el-button>
      <template v-if="existing">
        <el-button @click="printNotice(existing, ws!.patient)">{{ t('ipd.reprintNotice') }}</el-button>
        <el-button type="danger" plain data-test="notice-cancel" @click="cancelExisting">{{ t('ipd.cancelNotice') }}</el-button>
      </template>
      <el-button v-else type="primary" :loading="busy" :disabled="!form.deptId || !form.diagName.trim()" data-test="notice-submit" @click="submit">
        {{ t('ipd.issueAndPrint') }}</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.pname { font-weight: 600; font-size: 16px; }
</style>
