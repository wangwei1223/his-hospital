<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { patientApi } from '@/api'
import type { Allergy, Patient, PatientChange } from '@/api/types'
import { useAuthStore } from '@/stores/auth'
import { useDictStore } from '@/stores/dict'
import { useFormat } from '@/composables/useFormat'
import { printDocument } from '@/print'
import CatalogPicker from '@/components/CatalogPicker.vue'
import PatientHistoryPanel from './PatientHistoryPanel.vue'

const emit = defineEmits<{ edit: [id: string] }>()
const { t, te } = useI18n()
const auth = useAuthStore()
const dict = useDictStore()
const { date, dateTime, age, dictLabel, enumLabel } = useFormat()

const visible = ref(false)
const tab = ref('info')
const p = ref<Patient | null>(null)
const allergies = ref<Allergy[]>([])
const changes = ref<PatientChange[]>([])
const sensitive = ref<{ idNo?: string; phone?: string; address?: string; contactPhone?: string } | null>(null)
const allergyForm = reactive({ allergenType: 'DRUG', allergenCode: null as string | null | undefined, allergenName: '', reaction: '', severity: 'MODERATE', source: 'SELF' })
const addingAllergy = ref(false)

async function open(id: string) {
  dict.load(['GENDER', 'ID_TYPE', 'MARITAL', 'ETHNICITY', 'NATIONALITY', 'OCCUPATION', 'CONTACT_RELATION', 'ABO', 'INSURANCE_TYPE'])
  sensitive.value = null
  tab.value = 'info'
  const d = await patientApi.detail(id)
  p.value = d.patient
  allergies.value = d.allergies
  changes.value = await patientApi.changes(id)
  visible.value = true
}

/** 打印患者条码标签（模板：PATIENT_LABEL）。 */
async function printLabel() {
  const x = p.value!
  const allergyText = allergies.value.length ? allergies.value.map((a) => a.allergenName).join('、') : ''
  await printDocument('PATIENT_LABEL', {
    patient: { name: x.name, genderName: dictLabel('GENDER', x.genderCode), ageText: age(x.age), patientNo: x.patientNo,
      birthDate: x.birthDate, phoneMasked: x.phoneMasked, idNoMasked: x.idNoMasked, allergyText },
  }, { bizId: x.id })
}

// 病史在另一页签维护，切到变更记录时重新获取
watch(tab, async (v) => { if (v === 'changes' && p.value) changes.value = await patientApi.changes(p.value.id) })

async function reload() { if (p.value) await open(p.value.id) }

async function showSensitive() {
  await ElMessageBox.confirm(t('patient.sensitiveAudited'), t('common.confirmTitle'), { type: 'warning' })
  sensitive.value = await patientApi.sensitive(p.value!.id)
}

async function addAllergy() {
  if (!allergyForm.allergenName.trim()) return ElMessage.warning(t('common.required', { field: t('patient.allergen') }))
  await patientApi.addAllergy(p.value!.id, { ...allergyForm, allergenCode: allergyForm.allergenType === 'DRUG' ? allergyForm.allergenCode : null })
  ElMessage.success(t('common.saved'))
  allergyForm.allergenName = ''
  allergyForm.allergenCode = null
  allergyForm.reaction = ''
  addingAllergy.value = false
  reload()
}

async function voidAllergy(a: Allergy) {
  await ElMessageBox.confirm(t('patient.voidAllergyConfirm'), t('common.confirmTitle'), { type: 'warning' })
  await patientApi.voidAllergy(p.value!.id, a.id)
  reload()
}

async function setAllergyStatus(status: 'NONE' | 'UNKNOWN') {
  if (status === 'NONE') await ElMessageBox.confirm(t('patient.markNoneConfirm'), t('common.confirmTitle'), { type: 'info' })
  p.value = await patientApi.allergyStatus(p.value!.id, status)
  reload()
}
/** 变更记录里的过敏状态、病史类别显示为文字（病史变更只记类别，不记病名）。 */
const FIELD_DICT: Record<string, string> = {
  genderCode: 'GENDER', idTypeCode: 'ID_TYPE', nationalityCode: 'NATIONALITY', ethnicityCode: 'ETHNICITY', maritalCode: 'MARITAL',
  occupationCode: 'OCCUPATION', bloodAboCode: 'ABO', contactRelation: 'CONTACT_RELATION', insuranceType: 'INSURANCE_TYPE',
}
const changeValue = (field: string | undefined, v?: string) => {
  if (!v) return v
  if (field === 'allergyStatus') return t(`patient.allergyStatusOpt.${v}`)
  if (field?.startsWith('history')) return t(`patient.history.cat.${v}`)
  const dictType = field ? FIELD_DICT[field] : undefined
  return dictType ? dictLabel(dictType, v) || v : v
}
/** 变更记录字段名 → 界面标签：先按别名，再按原名、去掉 Code 后缀查找；用 te 判断键是否存在，避免控制台缺键警告。 */
const FIELD_ALIAS: Record<string, string> = { genderCode: 'sex', bloodAboCode: 'abo', mergedFrom: 'merge', mergedInto: 'merged' }
const fieldLabel = (f?: string) => {
  if (!f) return ''
  const key = [FIELD_ALIAS[f], f, f.replace(/Code$/, '')].find((k) => k && te(`patient.${k}`))
  return key ? t(`patient.${key}`) : f
}
defineExpose({ open })
</script>

<template>
  <el-drawer v-model="visible" size="720px" :title="p ? `${p.name}  ${p.patientNo}` : ''">
    <template v-if="p">
      <div class="tags">
        <el-tag v-if="p.temporary" type="warning">{{ t('patient.temporary') }}</el-tag>
        <el-tag v-if="p.mergedIntoId" type="info">{{ t('patient.merged') }}</el-tag>
        <el-tag :type="p.allergyStatus === 'HAS' ? 'danger' : p.allergyStatus === 'NONE' ? 'success' : 'info'" data-test="allergy-status">{{ t(`patient.allergyStatusOpt.${p.allergyStatus}`) }}</el-tag>
        <span class="spacer" />
        <el-button size="small" icon="Printer" @click="printLabel">{{ t('patient.printLabel') }}</el-button>
        <el-button v-if="auth.has('patient:sensitive') && !sensitive" size="small" icon="View" @click="showSensitive">{{ t('patient.showSensitive') }}</el-button>
        <el-button v-if="auth.has('patient:edit') && !p.mergedIntoId" size="small" type="primary" icon="Edit" @click="visible = false; emit('edit', p.id)">{{ t('common.edit') }}</el-button>
      </div>
      <el-tabs v-model="tab">
        <el-tab-pane :label="t('patient.basic')" name="info">
          <el-descriptions :column="2" border>
            <el-descriptions-item :label="t('patient.patientNo')"><span class="mono">{{ p.patientNo }}</span></el-descriptions-item>
            <el-descriptions-item :label="t('patient.name')">{{ p.name }}</el-descriptions-item>
            <el-descriptions-item :label="t('patient.sex')">{{ dictLabel('GENDER', p.genderCode) }}</el-descriptions-item>
            <el-descriptions-item :label="t('patient.age')">{{ age(p.age) }}（{{ date(p.birthDate) }}）</el-descriptions-item>
            <el-descriptions-item :label="t('patient.idType')">{{ dictLabel('ID_TYPE', p.idTypeCode) }}</el-descriptions-item>
            <el-descriptions-item :label="t('patient.idNo')"><span class="mono">{{ sensitive?.idNo ?? p.idNoMasked }}</span></el-descriptions-item>
            <el-descriptions-item :label="t('patient.phone')"><span class="mono">{{ sensitive?.phone ?? p.phoneMasked }}</span></el-descriptions-item>
            <el-descriptions-item :label="t('patient.insuranceType')">{{ dictLabel('INSURANCE_TYPE', p.insuranceType) }}</el-descriptions-item>
            <el-descriptions-item :label="t('patient.address')" :span="2">{{ sensitive?.address ?? p.addressMasked }}</el-descriptions-item>
            <el-descriptions-item :label="t('patient.nationality')">{{ dictLabel('NATIONALITY', p.nationalityCode) }}</el-descriptions-item>
            <el-descriptions-item :label="t('patient.ethnicity')">{{ dictLabel('ETHNICITY', p.ethnicityCode) }}</el-descriptions-item>
            <el-descriptions-item :label="t('patient.marital')">{{ dictLabel('MARITAL', p.maritalCode) }}</el-descriptions-item>
            <el-descriptions-item :label="t('patient.occupation')">{{ dictLabel('OCCUPATION', p.occupationCode) }}</el-descriptions-item>
            <el-descriptions-item :label="t('patient.abo')">{{ dictLabel('ABO', p.bloodAboCode) }}</el-descriptions-item>
            <el-descriptions-item :label="t('patient.insuranceNo')">{{ p.insuranceNo }}</el-descriptions-item>
            <el-descriptions-item :label="t('patient.contactName')">{{ p.contactName }} {{ dictLabel('CONTACT_RELATION', p.contactRelation) }}</el-descriptions-item>
            <el-descriptions-item :label="t('patient.contactPhone')"><span class="mono">{{ sensitive?.contactPhone ?? p.contactPhoneMasked }}</span></el-descriptions-item>
          </el-descriptions>
        </el-tab-pane>

        <el-tab-pane :label="`${t('patient.allergies')} (${allergies.length})`" name="allergy">
          <div class="toolbar">
            <span v-if="!allergies.length" class="hint">{{ t(p.allergyStatus === 'NONE' ? 'patient.noAllergyConfirmed' : 'patient.allergyNotAsked') }}</span>
            <span class="spacer" />
            <template v-if="auth.has('patient:edit') && !allergies.length && !p.mergedIntoId">
              <el-button v-if="p.allergyStatus !== 'NONE'" size="small" data-test="mark-none" @click="setAllergyStatus('NONE')">{{ t('patient.markNone') }}</el-button>
              <el-button v-else size="small" @click="setAllergyStatus('UNKNOWN')">{{ t('patient.markUnknown') }}</el-button>
            </template>
            <el-button v-if="auth.has('patient:edit')" size="small" icon="Plus" @click="addingAllergy = !addingAllergy">{{ t('patient.addAllergy') }}</el-button>
          </div>
          <el-form v-if="addingAllergy" inline class="card" style="background: #fafbfc">
            <el-form-item :label="t('patient.allergenType')">
              <el-select v-model="allergyForm.allergenType" style="width: 100px">
                <el-option v-for="k in ['DRUG', 'FOOD', 'OTHER']" :key="k" :value="k" :label="enumLabel('allergenType', k)" />
              </el-select>
            </el-form-item>
            <el-form-item :label="t('patient.allergen')">
              <div style="width: 200px">
                <CatalogPicker v-if="allergyForm.allergenType === 'DRUG'" v-model="allergyForm.allergenName" v-model:code="allergyForm.allergenCode" kind="drugs" :placeholder="t('patient.drugAllergenHint')" />
                <el-input v-else v-model="allergyForm.allergenName" maxlength="100" />
              </div>
            </el-form-item>
            <el-form-item :label="t('patient.reaction')"><el-input v-model="allergyForm.reaction" style="width: 160px" /></el-form-item>
            <el-form-item :label="t('patient.severity')">
              <el-select v-model="allergyForm.severity" style="width: 100px">
                <el-option v-for="k in ['MILD', 'MODERATE', 'SEVERE']" :key="k" :value="k" :label="enumLabel('severity', k)" />
              </el-select>
            </el-form-item>
            <el-form-item :label="t('patient.allergySource')">
              <el-select v-model="allergyForm.source" style="width: 110px">
                <el-option v-for="k in ['SELF', 'RECORD', 'TEST']" :key="k" :value="k" :label="enumLabel('allergySource', k)" />
              </el-select>
            </el-form-item>
            <el-button type="primary" @click="addAllergy">{{ t('common.save') }}</el-button>
          </el-form>
          <el-table :data="allergies" border>
            <el-table-column :label="t('patient.allergenType')" width="90"><template #default="{ row }">{{ enumLabel('allergenType', row.allergenType) }}</template></el-table-column>
            <el-table-column :label="t('patient.allergen')">
              <template #default="{ row }">
                {{ row.allergenName }}
                <el-tooltip v-if="row.allergenCode" :content="t('patient.linkedCatalog', { code: row.allergenCode })"><el-icon class="linked"><Link /></el-icon></el-tooltip>
              </template>
            </el-table-column>
            <el-table-column :label="t('patient.reaction')" prop="reaction" />
            <el-table-column :label="t('patient.severity')" width="90">
              <template #default="{ row }"><el-tag :type="row.severity === 'SEVERE' ? 'danger' : 'warning'" size="small">{{ enumLabel('severity', row.severity) }}</el-tag></template>
            </el-table-column>
            <el-table-column :label="t('patient.allergySource')" width="100"><template #default="{ row }">{{ enumLabel('allergySource', row.source) }}</template></el-table-column>
            <el-table-column v-if="auth.has('patient:edit')" width="80">
              <template #default="{ row }"><el-button link type="danger" @click="voidAllergy(row)">{{ t('common.void') }}</el-button></template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane v-if="auth.has('patient:history')" :label="t('patient.history.tab')" name="history" lazy>
          <PatientHistoryPanel :patient="p" />
        </el-tab-pane>

        <el-tab-pane :label="t('patient.changes')" name="changes">
          <el-table :data="changes" border size="small">
            <el-table-column :label="t('audit.time')" width="160"><template #default="{ row }">{{ dateTime(row.createdAt) }}</template></el-table-column>
            <el-table-column :label="t('audit.action')" width="110"><template #default="{ row }">{{ enumLabel('changeType', row.changeType) }}</template></el-table-column>
            <el-table-column :label="t('patient.field')" width="110"><template #default="{ row }">{{ fieldLabel(row.fieldName) }}</template></el-table-column>
            <el-table-column :label="t('patient.oldValue')"><template #default="{ row }">{{ changeValue(row.fieldName, row.oldValue) }}</template></el-table-column>
            <el-table-column :label="t('patient.newValue')"><template #default="{ row }">{{ changeValue(row.fieldName, row.newValue) }}</template></el-table-column>
            <el-table-column :label="t('common.reason')" prop="reason" />
            <el-table-column :label="t('patient.changedBy')" prop="createdByName" width="100" />
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </template>
  </el-drawer>
</template>

<style scoped>
.tags { display: flex; gap: 8px; align-items: center; margin-bottom: 8px; }
.spacer { flex: 1; }
.linked { color: var(--el-color-success); vertical-align: middle; margin-left: 4px; }
</style>
