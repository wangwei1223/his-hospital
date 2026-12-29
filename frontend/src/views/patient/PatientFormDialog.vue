<script setup lang="ts">
import { computed, h, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox, type FormInstance } from 'element-plus'
import { patientApi } from '@/api'
import type { AllergyForm, AllergyStatus, DuplicateCandidate, PatientForm } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import DictSelect from '@/components/DictSelect.vue'
import CatalogPicker from '@/components/CatalogPicker.vue'
import { agent, agentStatus } from '@/agent'
import { ageOf, normalizeIdNo, parseIdCard } from '@/utils/idcard'
import { isValidPhone } from '@/utils/phone'

const emit = defineEmits<{ saved: [id: string]; useExisting: [id: string] }>()
const { t, locale } = useI18n()
const { age, dictLabel, enumLabel } = useFormat()

const visible = ref(false)
const editId = ref<string>()
const saving = ref(false)
const formRef = ref<FormInstance>()
const masked = reactive({ idNo: '', phone: '', address: '', contactPhone: '' })
const duplicates = ref<DuplicateCandidate[]>([])
/** 修改前的身份信息：正式档改这些字段要填原因并二次确认（PAT-03） */
const original = ref<{ name: string; genderCode: string; birthDate: string; idTypeCode: string; temporary: boolean } | null>(null)
const maskId = (v: string) => (v.length > 7 ? v.slice(0, 3) + '*'.repeat(v.length - 7) + v.slice(-4) : '*'.repeat(v.length))
const identityChanges = computed(() => {
  const o = original.value
  if (!editId.value || !o || o.temporary) return []
  const list: { label: string; before: string; after: string }[] = []
  const cmp = (label: string, before: string | undefined, after: string | undefined) => {
    if ((before ?? '') !== (after ?? '')) list.push({ label, before: before || '—', after: after || '—' })
  }
  cmp(t('patient.name'), o.name, form.name.trim())
  cmp(t('patient.sex'), dictLabel('GENDER', o.genderCode), dictLabel('GENDER', form.genderCode))
  cmp(t('patient.birthDate'), o.birthDate, form.birthDate)
  cmp(t('patient.idType'), dictLabel('ID_TYPE', o.idTypeCode), dictLabel('ID_TYPE', form.idTypeCode))
  const idNo = normalizeIdNo(form.idNo ?? '')
  if (idNo) list.push({ label: t('patient.idNo'), before: masked.idNo || '—', after: maskId(idNo) })
  return list
})
const sameIdNo = computed(() => duplicates.value.some((d) => d.reason === 'ID_NO'))
const dupVisible = ref(false)

const empty = (): PatientForm => ({
  name: '', genderCode: undefined, birthDate: undefined, idTypeCode: '01', idNo: '', phone: '', address: '',
  nationalityCode: 'CHN', ethnicityCode: undefined, maritalCode: undefined, occupationCode: undefined,
  bloodAboCode: undefined, contactName: '', contactRelation: undefined, contactPhone: '', insuranceType: 'SELF',
  insuranceNo: '', reason: '',
})
const form = reactive<PatientForm>(empty())

// ---------------- 过敏史（建档时录入；修改档案时在详情中维护）
const allergyStatus = ref<AllergyStatus>('UNKNOWN')
const allergyRows = ref<AllergyForm[]>([])
const newAllergyRow = (): AllergyForm => ({ allergenType: 'DRUG', allergenCode: null, allergenName: '', reaction: '', severity: 'MODERATE', source: 'SELF' })
function onAllergyStatusChange(v: string | number | boolean | undefined) { onAllergyStatus(v as AllergyStatus) }
function onAllergyStatus(v: AllergyStatus) {
  allergyStatus.value = v
  if (v === 'HAS' && !allergyRows.value.length) allergyRows.value.push(newAllergyRow())
}
const isIdCard = computed(() => form.idTypeCode === '01' && !!form.idNo)

// ---------------- 身份证号识别：录满 18 位且校验通过即自动填出生日期、性别（后端保存时同样以证件为准）
const idParsed = computed(() => (form.idTypeCode === '01' && form.idNo ? parseIdCard(form.idNo) : null))
watch(idParsed, (r) => {
  if (r?.ok) { form.birthDate = r.birthDate; form.genderCode = r.genderCode }
})
/** 性别、出生日期由身份证决定，不允许手工改（新录入的有效身份证，或修改时原档案即按身份证建档）。 */
const lockedByIdCard = computed(() => !!idParsed.value?.ok || (!!editId.value && !form.idNo && form.idTypeCode === '01' && !!masked.idNo))
const idHint = computed(() => {
  const r = idParsed.value
  return r?.ok ? t('patient.idParsed', { sex: dictLabel('GENDER', r.genderCode), birth: r.birthDate, age: age(ageOf(r.birthDate)) }) : ''
})
watch(() => form.idTypeCode, () => formRef.value?.clearValidate('idNo'))
function onIdInput(v: string) {
  // 小写 x 自动转大写，去掉误输入的空格
  form.idNo = form.idTypeCode === '01' ? normalizeIdNo(v).replace(/\s/g, '') : v
}

// ---------------- 读身份证（本地助手，PAT-01/02）
const canReadCard = ref(false)
const reading = ref(false)
async function checkReader() { canReadCard.value = !!(await agentStatus())?.capabilities.includes('idcard') }
async function readIdCard() {
  reading.value = true
  try {
    const c = await agent.readIdCard()
    Object.assign(form, {
      idTypeCode: '01', idNo: c.idNo, name: c.name, genderCode: c.genderCode, birthDate: c.birthDate,
      address: c.address, ethnicityCode: c.ethnicityCode || form.ethnicityCode, nationalityCode: 'CHN',
    })
    ElMessage.success(t('patient.cardRead', { name: c.name }))
  } catch (e) {
    ElMessage.error(t('patient.cardReadFailed', { msg: e instanceof Error ? e.message : String(e) }))
  } finally {
    reading.value = false
  }
}

type Cb = (e?: Error) => void
function idCheck(v: string, onBlur: boolean, cb: Cb) {
  if (!v || form.idTypeCode !== '01') return cb()
  const r = parseIdCard(v)
  if (r.ok || (r.error === 'length' && !onBlur)) return cb()
  cb(new Error(t(`patient.idError.${r.error}`)))
}
const phoneRule = () => [{
  trigger: 'blur',
  validator: (_r: unknown, v: string, cb: Cb) => (!v || isValidPhone(v) ? cb() : cb(new Error(t('patient.phoneInvalid')))),
}]
const rules = {
  // 输入过程中只提示格式、地区、日期、校验位错误；位数不足等离开输入框时再提示
  idNo: [
    { trigger: 'change', validator: (_r: unknown, v: string, cb: Cb) => idCheck(v, false, cb) },
    { trigger: 'blur', validator: (_r: unknown, v: string, cb: Cb) => idCheck(v, true, cb) },
  ],
  phone: phoneRule(),
  contactPhone: phoneRule(),
  name: [{ required: true, message: () => t('common.required', { field: t('patient.name') }) }],
  genderCode: [{
    validator: (_r: unknown, v: string, cb: Cb) =>
      v || isIdCard.value || (editId.value && !form.idNo && masked.idNo) ? cb() : cb(new Error(t('common.required', { field: t('patient.sex') }))),
  }],
}

async function open(id?: string) {
  Object.assign(form, empty())
  allergyStatus.value = 'UNKNOWN'
  allergyRows.value = []
  Object.assign(masked, { idNo: '', phone: '', address: '', contactPhone: '' })
  editId.value = id
  original.value = null
  if (id) {
    const { patient: p } = await patientApi.detail(id)
    original.value = { name: p.name, genderCode: p.genderCode ?? '', birthDate: p.birthDate ?? '', idTypeCode: p.idTypeCode ?? '01', temporary: !!p.temporary }
    Object.assign(form, {
      name: p.name, genderCode: p.genderCode, birthDate: p.birthDate, idTypeCode: p.idTypeCode ?? '01',
      idNo: '', phone: '', address: '', contactPhone: '', nationalityCode: p.nationalityCode, ethnicityCode: p.ethnicityCode,
      maritalCode: p.maritalCode, occupationCode: p.occupationCode, bloodAboCode: p.bloodAboCode, contactName: p.contactName,
      contactRelation: p.contactRelation, insuranceType: p.insuranceType, insuranceNo: p.insuranceNo, reason: '',
    })
    Object.assign(masked, { idNo: p.idNoMasked ?? '', phone: p.phoneMasked ?? '', address: p.addressMasked ?? '', contactPhone: p.contactPhoneMasked ?? '' })
  }
  visible.value = true
  checkReader()
  formRef.value?.clearValidate()
}

/** 修改时，敏感字段留空表示不修改（发送 null）。 */
function payload(): PatientForm {
  const p: PatientForm = { ...form }
  if (!editId.value) {
    p.allergyStatus = allergyStatus.value
    p.allergies = allergyStatus.value === 'HAS'
      ? allergyRows.value.map((r) => ({ ...r, allergenName: r.allergenName.trim(), allergenCode: r.allergenType === 'DRUG' ? r.allergenCode : null }))
      : []
  }
  if (editId.value) {
    if (!form.idNo) p.idNo = null
    if (!form.phone) p.phone = null
    if (!form.address) p.address = null
    if (!form.contactPhone) p.contactPhone = null
  }
  return p
}

async function submit(skipDuplicateCheck = false) {
  if (!(await formRef.value?.validate().catch(() => false))) return
  if (!editId.value && allergyStatus.value === 'HAS') {
    allergyRows.value = allergyRows.value.filter((r) => r.allergenName.trim())
    if (!allergyRows.value.length) { allergyRows.value.push(newAllergyRow()); return ElMessage.warning(t('patient.allergyRowRequired')) }
  }
  if (!editId.value && !skipDuplicateCheck) {
    const d = await patientApi.duplicates({ name: form.name, genderCode: form.genderCode, birthDate: form.birthDate, idNo: form.idNo, phone: form.phone })
    if (d.length) { duplicates.value = d; dupVisible.value = true; return }
  }
  if (editId.value && identityChanges.value.length) {
    if (!form.reason?.trim()) return ElMessage.warning(t('patient.reasonRequired'))
    const cell = (tag: 'th' | 'td', text: string) => h(tag, { style: 'border: 1px solid #ebeef5; padding: 4px 10px; text-align: left' }, text)
    const table = h('div', [
      h('p', { style: 'margin: 0 0 8px' }, t('patient.identityConfirm')),
      h('table', { style: 'border-collapse: collapse; width: 100%' }, [
        h('tr', [cell('th', ''), cell('th', t('patient.oldValue')), cell('th', t('patient.newValue'))]),
        ...identityChanges.value.map((c) => h('tr', [cell('td', c.label), cell('td', c.before), cell('td', c.after)])),
      ]),
      h('p', { style: 'margin: 8px 0 0' }, `${t('patient.changeReason')}${locale.value === 'en-US' ? ': ' : '：'}${form.reason.trim()}`),
    ])
    try {
      await ElMessageBox.confirm(table, t('patient.identityConfirmTitle'), { type: 'warning', confirmButtonText: t('patient.confirmChange') })
    } catch { return }
  }
  saving.value = true
  try {
    let id = editId.value
    if (id) {
      await patientApi.update(id, payload())
      ElMessage.success(t('common.saved'))
    } else {
      const p = await patientApi.create(payload())
      id = p.id
      ElMessage.success(t('patient.created', { no: p.patientNo }))
    }
    visible.value = false
    dupVisible.value = false
    emit('saved', id!)
  } finally {
    saving.value = false
  }
}

function useExisting(id: string) {
  dupVisible.value = false
  visible.value = false
  emit('useExisting', id)
}

defineExpose({ open })
</script>

<template>
  <el-dialog v-model="visible" :title="editId ? t('common.edit') : t('patient.new')" width="860px" :close-on-click-modal="false" destroy-on-close>
    <el-form ref="formRef" :model="form" :rules="rules" label-width="140px">
      <el-divider content-position="left">{{ t('patient.basic') }}</el-divider>
      <el-row :gutter="16">
        <el-col :span="9">
          <el-form-item :label="t('patient.idType')">
            <DictSelect v-model="form.idTypeCode" type="ID_TYPE" />
          </el-form-item>
        </el-col>
        <el-col :span="15">
          <el-form-item :label="t('patient.idNo')" prop="idNo">
            <el-input :model-value="form.idNo" :placeholder="editId ? masked.idNo || t('org.sensitiveKeep') : ''"
                      :maxlength="form.idTypeCode === '01' ? 18 : 30" data-test="id-no" @update:model-value="onIdInput">
              <template #append>
                <el-tooltip :content="t('patient.readCardOffline')" :disabled="canReadCard">
                  <el-button icon="Postcard" :disabled="!canReadCard" :loading="reading" @click="readIdCard">{{ t('patient.readCard') }}</el-button>
                </el-tooltip>
              </template>
            </el-input>
            <div v-if="idHint" class="id-hint" data-test="id-hint">{{ idHint }}</div>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item :label="t('patient.name')" prop="name"><el-input v-model="form.name" maxlength="50" /></el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item :label="t('patient.sex')" prop="genderCode">
            <DictSelect v-model="form.genderCode" type="GENDER" :disabled="lockedByIdCard" :placeholder="isIdCard ? '← ' + t('patient.idNo') : ''" />
            <div v-if="lockedByIdCard" class="id-hint">{{ t('patient.fromIdCard') }}</div>
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item :label="t('patient.birthDate')">
            <el-date-picker v-model="form.birthDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" :disabled="lockedByIdCard"
                            :disabled-date="(d: Date) => d > new Date()" :placeholder="isIdCard ? '← ' + t('patient.idNo') : ''" />
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item :label="t('patient.phone')" prop="phone">
            <el-input v-model="form.phone" :placeholder="editId ? masked.phone || t('org.sensitiveKeep') : t('patient.phoneHint')" maxlength="20" data-test="phone" />
          </el-form-item>
        </el-col>
        <el-col :span="24">
          <el-form-item :label="t('patient.address')">
            <el-input v-model="form.address" :placeholder="editId ? masked.address || t('org.sensitiveKeep') : ''" maxlength="200" />
          </el-form-item>
        </el-col>
      </el-row>
      <p class="hint" style="margin: -8px 0 0 140px">{{ t('patient.tempHint') }}</p>

      <el-divider content-position="left">{{ t('patient.other') }}</el-divider>
      <el-row :gutter="16">
        <el-col :span="8"><el-form-item :label="t('patient.nationality')"><DictSelect v-model="form.nationalityCode" type="NATIONALITY" /></el-form-item></el-col>
        <el-col :span="8"><el-form-item :label="t('patient.ethnicity')"><DictSelect v-model="form.ethnicityCode" type="ETHNICITY" /></el-form-item></el-col>
        <el-col :span="8"><el-form-item :label="t('patient.marital')"><DictSelect v-model="form.maritalCode" type="MARITAL" /></el-form-item></el-col>
        <el-col :span="8"><el-form-item :label="t('patient.occupation')"><DictSelect v-model="form.occupationCode" type="OCCUPATION" /></el-form-item></el-col>
        <el-col :span="8"><el-form-item :label="t('patient.abo')"><DictSelect v-model="form.bloodAboCode" type="ABO" /></el-form-item></el-col>
        <el-col :span="8"><el-form-item :label="t('patient.insuranceType')"><DictSelect v-model="form.insuranceType" type="INSURANCE_TYPE" :clearable="false" /></el-form-item></el-col>
        <el-col :span="8"><el-form-item :label="t('patient.insuranceNo')"><el-input v-model="form.insuranceNo" /></el-form-item></el-col>
      </el-row>

      <el-divider content-position="left">{{ t('patient.allergies') }}</el-divider>
      <template v-if="!editId">
        <el-form-item :label="t('patient.allergyStatusLabel')">
          <el-radio-group :model-value="allergyStatus" data-test="allergy-status" @update:model-value="onAllergyStatusChange">
            <el-radio-button v-for="k in ['UNKNOWN', 'NONE', 'HAS']" :key="k" :value="k">{{ t(`patient.allergyStatusOpt.${k}`) }}</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <template v-if="allergyStatus === 'HAS'">
          <div v-for="(r, i) in allergyRows" :key="i" class="allergy-row" :data-test="`allergy-row-${i}`">
            <el-select v-model="r.allergenType" style="width: 90px" @change="r.allergenCode = null">
              <el-option v-for="k in ['DRUG', 'FOOD', 'OTHER']" :key="k" :value="k" :label="enumLabel('allergenType', k)" />
            </el-select>
            <div class="allergen">
              <CatalogPicker v-if="r.allergenType === 'DRUG'" v-model="r.allergenName" v-model:code="r.allergenCode" kind="drugs" :placeholder="t('patient.drugAllergenHint')" />
              <el-input v-else v-model="r.allergenName" :placeholder="t('patient.allergen')" maxlength="100" />
            </div>
            <el-input v-model="r.reaction" :placeholder="t('patient.reaction')" maxlength="200" style="width: 120px" />
            <el-select v-model="r.severity" style="width: 90px">
              <el-option v-for="k in ['MILD', 'MODERATE', 'SEVERE']" :key="k" :value="k" :label="enumLabel('severity', k)" />
            </el-select>
            <el-select v-model="r.source" style="width: 100px">
              <el-option v-for="k in ['SELF', 'RECORD', 'TEST']" :key="k" :value="k" :label="enumLabel('allergySource', k)" />
            </el-select>
            <el-button link type="danger" icon="Delete" :disabled="allergyRows.length === 1" @click="allergyRows.splice(i, 1)" />
          </div>
          <el-button link type="primary" icon="Plus" style="margin-left: 140px" data-test="add-allergy-row" @click="allergyRows.push(newAllergyRow())">{{ t('patient.addAllergy') }}</el-button>
        </template>
      </template>
      <p v-else class="hint" style="margin: 0 0 8px 140px">{{ t('patient.allergyInDetail') }}</p>

      <el-divider content-position="left">{{ t('patient.contact') }}</el-divider>
      <el-row :gutter="16">
        <el-col :span="8"><el-form-item :label="t('patient.contactName')"><el-input v-model="form.contactName" /></el-form-item></el-col>
        <el-col :span="8"><el-form-item :label="t('patient.contactRelation')"><DictSelect v-model="form.contactRelation" type="CONTACT_RELATION" /></el-form-item></el-col>
        <el-col :span="8">
          <el-form-item :label="t('patient.contactPhone')" prop="contactPhone">
            <el-input v-model="form.contactPhone" :placeholder="editId ? masked.contactPhone || t('org.sensitiveKeep') : ''" maxlength="20" data-test="contact-phone" />
          </el-form-item>
        </el-col>
      </el-row>
      <el-form-item v-if="editId" :label="t('patient.changeReason')" :required="identityChanges.length > 0">
        <el-input v-model="form.reason" maxlength="200" data-test="change-reason" :placeholder="identityChanges.length ? t('patient.reasonRequired') : t('patient.reasonOptional')" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="visible = false">{{ t('common.cancel') }}</el-button>
      <el-button type="primary" :loading="saving" @click="submit()">{{ t('common.save') }}</el-button>
    </template>

    <el-dialog v-model="dupVisible" :title="t('patient.duplicatesFound')" width="820px" append-to-body>
      <el-alert :title="t(sameIdNo ? 'patient.duplicateIdNoHint' : 'patient.duplicatesHint')" :type="sameIdNo ? 'error' : 'warning'" :closable="false" show-icon style="margin-bottom: 12px" />
      <el-table :data="duplicates" border>
        <el-table-column :label="t('patient.patientNo')" width="120"><template #default="{ row }">{{ row.patient.patientNo }}</template></el-table-column>
        <el-table-column :label="t('patient.name')" width="100"><template #default="{ row }">{{ row.patient.name }}</template></el-table-column>
        <el-table-column :label="t('patient.sex')" width="70"><template #default="{ row }">{{ dictLabel('GENDER', row.patient.genderCode) }}</template></el-table-column>
        <el-table-column :label="t('patient.age')" width="80"><template #default="{ row }">{{ age(row.patient.age) }}</template></el-table-column>
        <el-table-column :label="t('patient.phone')" width="130"><template #default="{ row }">{{ row.patient.phoneMasked }}</template></el-table-column>
        <el-table-column :label="t('common.reason')" min-width="150"><template #default="{ row }">{{ enumLabel('duplicateReason', row.reason) }}</template></el-table-column>
        <el-table-column width="120">
          <template #default="{ row }"><el-button link type="primary" @click="useExisting(row.patient.id)">{{ t('patient.useExisting') }}</el-button></template>
        </el-table-column>
      </el-table>
      <template #footer>
        <el-button @click="dupVisible = false">{{ t('common.cancel') }}</el-button>
        <!-- 身份证号相同：同一身份证只能建档一次（PAT-01），不提供"仍然新建" -->
        <el-button v-if="!sameIdNo" type="warning" :loading="saving" @click="submit(true)">{{ t('patient.continueCreate') }}</el-button>
      </template>
    </el-dialog>
  </el-dialog>
</template>

<style scoped>
.allergy-row { display: flex; gap: 8px; align-items: center; margin: 0 0 8px 140px; }
.allergy-row .allergen { flex: 1; min-width: 240px; }
.id-hint { font-size: 12px; line-height: 1.6; color: var(--el-color-success); }
</style>
