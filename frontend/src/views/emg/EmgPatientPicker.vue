<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { emgApi } from '@/api'
import type { EmgPatientHit, EmgPatientRef } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import DictSelect from '@/components/DictSelect.vue'
import { parseIdCard } from '@/utils/idcard'
import { isValidPhone, normalizePhone } from '@/utils/phone'

/**
 * 应急患者选择：先在同步下来的患者主索引和应急期间新登记的患者中查找（姓名 / 拼音 / 门诊号 / 完整身份证号 / 完整手机号），
 * 找不到再登记新患者；新患者回传主系统后由操作员确认关联已有档案或新建。
 */
export interface Picked { ref: EmgPatientRef; label: string; mainPatientId: string | null; emgPatientId: string | null }
const emit = defineEmits<{ picked: [p: Picked | null] }>()
const { t } = useI18n()
/** 拼接枚举键；值为空（表格列初始化时 row 为空对象）返回空串，避免缺键告警。 */
const tv = (prefix: string, v?: string | null) => (v ? t(prefix + v) : '')
const { dictLabel, date } = useFormat()

const keyword = ref('')
const hits = ref<EmgPatientHit[]>([])
const searched = ref(false)
const searching = ref(false)
const picked = ref<Picked | null>(null)
const showNew = ref(false)
const np = reactive({ name: '', genderCode: '' as string | null, birthDate: null as string | null, idNo: '', phone: '' })

async function search() {
  const k = keyword.value.trim()
  if (k.length < 2) { ElMessage.warning(t('emg.keywordShort')); return }
  searching.value = true
  try { hits.value = await emgApi.patients(k); searched.value = true } finally { searching.value = false }
}

function choose(h: EmgPatientHit) {
  const label = `${h.name}${h.patientNo ? ' ' + h.patientNo : ''}`
  picked.value = { ref: h.mainPatientId ? { mainPatientId: h.mainPatientId } : { emgPatientId: h.emgPatientId }, label, mainPatientId: h.mainPatientId, emgPatientId: h.emgPatientId }
  showNew.value = false
  emit('picked', picked.value)
}

function onIdNo() {
  const r = parseIdCard(np.idNo)
  if (r.ok) { np.birthDate = r.birthDate; np.genderCode = r.genderCode }
}

const newValid = computed(() => np.name.trim() && np.genderCode)

function useNew() {
  if (!np.name.trim() || !np.genderCode) { ElMessage.warning(t('emg.newPatientRequired')); return }
  if (np.idNo.trim() && !parseIdCard(np.idNo).ok) { ElMessage.warning(t('emg.idInvalid')); return }
  if (np.phone.trim() && !isValidPhone(np.phone)) { ElMessage.warning(t('emg.phoneInvalid')); return }
  const newPatient = { name: np.name.trim(), genderCode: np.genderCode!, birthDate: np.birthDate || null, idNo: np.idNo.trim() || null, phone: np.phone.trim() ? normalizePhone(np.phone) : null }
  picked.value = { ref: { newPatient }, label: `${newPatient.name}（${t('emg.newPatientTag')}）`, mainPatientId: null, emgPatientId: null }
  showNew.value = false
  emit('picked', picked.value)
}

function clear() {
  picked.value = null
  hits.value = []
  searched.value = false
  keyword.value = ''
  Object.assign(np, { name: '', genderCode: '', birthDate: null, idNo: '', phone: '' })
  emit('picked', null)
}

/** 新患者登记后由后端返回应急患者 ID，后续收费直接引用，避免重复建档。 */
function setEmgPatient(emgPatientId: string, label: string) {
  picked.value = { ref: { emgPatientId }, label, mainPatientId: null, emgPatientId }
  emit('picked', picked.value)
}

defineExpose({ clear, setEmgPatient, picked })
</script>

<template>
  <div class="picker">
    <div v-if="picked" class="picked" data-test="emg-picked">
      <el-tag size="large" type="success">{{ picked.label }}</el-tag>
      <el-button link type="primary" data-test="emg-repick" @click="clear">{{ t('emg.repick') }}</el-button>
    </div>
    <template v-else>
      <div class="row">
        <el-input v-model="keyword" :placeholder="t('emg.patientHint')" clearable style="width: 320px" data-test="emg-pat-kw" @keyup.enter="search" />
        <el-button type="primary" :loading="searching" data-test="emg-pat-search" @click="search">{{ t('common.search') }}</el-button>
        <el-button data-test="emg-pat-new" @click="showNew = !showNew">{{ t('emg.newPatient') }}</el-button>
      </div>
      <el-table v-if="searched" :data="hits" size="small" max-height="240" class="hits" data-test="emg-pat-hits" @row-dblclick="choose">
        <el-table-column :label="t('emg.f.source')" width="90">
          <template #default="{ row }"><el-tag size="small" :type="row.source === 'MAIN' ? 'info' : 'warning'">{{ tv('emg.source.', row.source) }}</el-tag></template>
        </el-table-column>
        <el-table-column prop="patientNo" :label="t('emg.f.patientNo')" width="130" />
        <el-table-column prop="name" :label="t('emg.f.name')" width="100" />
        <el-table-column :label="t('emg.f.gender')" width="60"><template #default="{ row }">{{ dictLabel('GENDER', row.genderCode) }}</template></el-table-column>
        <el-table-column :label="t('emg.f.birthDate')" width="110"><template #default="{ row }">{{ date(row.birthDate) }}</template></el-table-column>
        <el-table-column prop="idNoMasked" :label="t('emg.f.idNo')" min-width="160" />
        <el-table-column prop="phoneMasked" :label="t('emg.f.phone')" width="120" />
        <el-table-column :label="t('emg.f.allergy')" width="70">
          <template #default="{ row }"><el-tag v-if="row.allergy" size="small" type="danger">{{ t('emg.allergyYes') }}</el-tag></template>
        </el-table-column>
        <el-table-column width="80">
          <template #default="{ row }"><el-button link type="primary" data-test="emg-pat-choose" @click="choose(row)">{{ t('emg.choose') }}</el-button></template>
        </el-table-column>
      </el-table>
      <el-form v-if="showNew" inline class="newp" data-test="emg-newp" @submit.prevent="useNew">
        <el-form-item :label="t('emg.f.idNo')"><el-input v-model="np.idNo" style="width: 200px" data-test="emg-np-id" @blur="onIdNo" /></el-form-item>
        <el-form-item :label="t('emg.f.name')" required><el-input v-model="np.name" style="width: 120px" data-test="emg-np-name" /></el-form-item>
        <el-form-item :label="t('emg.f.gender')" required><div style="width: 90px"><DictSelect v-model="np.genderCode" type="GENDER" :clearable="false" /></div></el-form-item>
        <el-form-item :label="t('emg.f.birthDate')">
          <el-date-picker v-model="np.birthDate" type="date" value-format="YYYY-MM-DD" style="width: 140px" />
        </el-form-item>
        <el-form-item :label="t('emg.f.phone')"><el-input v-model="np.phone" style="width: 140px" data-test="emg-np-phone" /></el-form-item>
        <el-form-item><el-button type="primary" native-type="submit" :disabled="!newValid" data-test="emg-np-use">{{ t('emg.useNew') }}</el-button></el-form-item>
        <div class="hint">{{ t('emg.newPatientNote') }}</div>
      </el-form>
    </template>
  </div>
</template>

<style scoped>
.row { display: flex; gap: 8px; align-items: center; }
.hits { margin-top: 8px; }
.newp { margin-top: 10px; padding: 10px 10px 0; background: #fafafa; border: 1px dashed #dcdfe6; border-radius: 4px; }
.hint { width: 100%; color: #909399; font-size: 12px; padding-bottom: 8px; }
.picked { display: flex; align-items: center; gap: 8px; }
</style>
