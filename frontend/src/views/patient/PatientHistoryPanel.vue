<script setup lang="ts">
/**
 * 病史：既往疾病、手术、外伤、输血、家族史、传染病、预防接种（多条，可"否认"），
 * 以及个人史、婚育史、月经史。需要 patient:history（查看）/ patient:history:edit（维护）。
 */
import { computed, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { patientApi } from '@/api'
import type { HealthProfile, HistoryCategory, HistoryEntry, Patient, PatientHealth } from '@/api/types'
import { useAuthStore } from '@/stores/auth'
import CatalogPicker from '@/components/CatalogPicker.vue'
import { CATEGORIES, OCCUR_TIME, RELATIONS, categoryConfig } from './health'

const props = defineProps<{ patient: Patient }>()
const { t, locale } = useI18n()
const auth = useAuthStore()
const canEdit = computed(() => auth.has('patient:history:edit') && !props.patient.mergedIntoId)
const female = computed(() => props.patient.genderCode !== '1')

const health = ref<PatientHealth | null>(null)
const loading = ref(false)
async function load() {
  loading.value = true
  try {
    health.value = await patientApi.health(props.patient.id)
    Object.assign(profile, emptyProfile(), health.value.profile ?? {}, { menopause: health.value.profile?.menopause === 1 })
  } finally { loading.value = false }
}
watch(() => props.patient.id, load, { immediate: true })

const entries = (k: HistoryCategory) => health.value?.history.filter((h) => h.category === k) ?? []
const denied = (k: HistoryCategory) => !!health.value?.denied.includes(k)
const suggestionsOf = (k: HistoryCategory) => categoryConfig(k).suggestions?.map((s) => (locale.value === 'en-US' ? s.en : s.zh))

async function toggleDeny(k: HistoryCategory, v: boolean) {
  health.value = await patientApi.denyHistory(props.patient.id, k, v)
}

// ---------------- 病史条目
const dlg = reactive({
  show: false, id: '' as string | undefined, category: 'DISEASE' as HistoryCategory,
  itemName: '', itemCode: null as string | null | undefined, relation: '' as string, occurTime: '', chronic: false, detail: '',
})
function openEntry(k: HistoryCategory, e?: HistoryEntry) {
  Object.assign(dlg, {
    show: true, id: e?.id, category: k, itemName: e?.itemName ?? '', itemCode: e?.itemCode ?? null, relation: e?.relation ?? '',
    occurTime: e?.occurTime ?? '', chronic: e?.chronic === 1, detail: e?.detail ?? '',
  })
}
async function saveEntry() {
  const c = categoryConfig(dlg.category)
  if (!dlg.itemName.trim()) return ElMessage.warning(t('common.required', { field: t(`patient.history.itemName.${dlg.category}`) }))
  if (c.relation && !dlg.relation) return ElMessage.warning(t('common.required', { field: t('patient.history.relation') }))
  if (dlg.occurTime && !OCCUR_TIME.test(dlg.occurTime.trim())) return ElMessage.warning(t('patient.history.occurTimeHint'))
  const f = {
    category: dlg.category, itemName: dlg.itemName.trim(), itemCode: c.catalog ? dlg.itemCode : null,
    relation: c.relation ? dlg.relation : null, occurTime: dlg.occurTime.trim() || null, chronic: !!c.chronic && dlg.chronic,
    detail: dlg.detail.trim() || null,
  }
  if (dlg.id) await patientApi.updateHistory(props.patient.id, dlg.id, f)
  else await patientApi.addHistory(props.patient.id, f)
  dlg.show = false
  ElMessage.success(t('common.saved'))
  load()
}
async function voidEntry(e: HistoryEntry) {
  await ElMessageBox.confirm(t('patient.history.voidConfirm', { name: e.itemName }), t('common.confirmTitle'), { type: 'warning' })
  await patientApi.voidHistory(props.patient.id, e.id)
  load()
}

// ---------------- 个人史、婚育史、月经史
const emptyProfile = (): HealthProfile & { menopause: boolean } => ({
  smoking: null, smokingDetail: '', drinking: null, drinkingDetail: '', personalNote: '', pregnancies: null, births: null,
  obstetricNote: '', menarcheAge: null, cycleDays: '', periodDays: '', lmp: null, menopause: false, menopauseAge: null, menstrualNote: '',
})
const profile = reactive(emptyProfile())
const savingProfile = ref(false)
async function saveProfile() {
  savingProfile.value = true
  try {
    const f = Object.fromEntries(Object.keys(emptyProfile()).map((k) => [k, profile[k as keyof typeof profile]])) as HealthProfile
    health.value = await patientApi.saveHealthProfile(props.patient.id, f)
    ElMessage.success(t('common.saved'))
  } finally { savingProfile.value = false }
}
const relationLabel = (r?: string | null) => (r ? t(`patient.history.relations.${r}`) : '')
</script>

<template>
  <div v-loading="loading" class="history">
    <!-- 各类病史 -->
    <section v-for="c in CATEGORIES" :key="c.key" class="sec" :data-test="`sec-${c.key}`">
      <div class="sec-head">
        <b>{{ t(`patient.history.cat.${c.key}`) }}</b>
        <el-tag v-if="denied(c.key)" size="small" type="success">{{ t('patient.history.deniedTag') }}</el-tag>
        <span v-else-if="!entries(c.key).length" class="hint">{{ t('patient.history.notAsked') }}</span>
        <span class="spacer" />
        <el-checkbox v-if="canEdit && !entries(c.key).length" :model-value="denied(c.key)" size="small" :data-test="`deny-${c.key}`"
                     @change="(v: string | number | boolean) => toggleDeny(c.key, !!v)">{{ t('patient.history.deny') }}</el-checkbox>
        <el-button v-if="canEdit" link type="primary" icon="Plus" :data-test="`add-${c.key}`" @click="openEntry(c.key)">{{ t('common.add') }}</el-button>
      </div>
      <div v-for="e in entries(c.key)" :key="e.id" class="entry">
        <span class="name">
          <template v-if="e.relation">{{ relationLabel(e.relation) }}{{ locale === 'en-US' ? ': ' : '：' }}</template>{{ e.itemName }}
          <el-tag v-if="e.chronic" size="small" type="warning">{{ t('patient.history.chronic') }}</el-tag>
          <span v-if="e.stdCode" class="std-code" data-test="history-std-code">{{ e.stdCode }}</span>
          <el-icon v-if="e.itemCode" class="linked" :title="t('patient.history.linkedCode', { code: e.itemCode })"><Link /></el-icon>
        </span>
        <span class="time">{{ e.occurTime }}</span>
        <span class="detail">{{ e.detail }}</span>
        <span v-if="canEdit" class="ops">
          <el-button link type="primary" @click="openEntry(c.key, e)">{{ t('common.edit') }}</el-button>
          <el-button link type="danger" @click="voidEntry(e)">{{ t('common.void') }}</el-button>
        </span>
      </div>
    </section>

    <!-- 个人史、婚育史、月经史 -->
    <el-form label-width="96px" class="profile" :disabled="!canEdit" size="small">
      <el-divider content-position="left">{{ t('patient.history.personal') }}</el-divider>
      <el-row :gutter="12">
        <el-col :span="10">
          <el-form-item :label="t('patient.history.smoking')">
            <el-select v-model="profile.smoking" clearable data-test="smoking">
              <el-option v-for="k in ['NEVER', 'CURRENT', 'FORMER']" :key="k" :value="k" :label="t(`patient.history.smokingOpt.${k}`)" />
            </el-select>
          </el-form-item>
        </el-col>
        <el-col :span="14">
          <el-form-item label-width="0"><el-input v-model="profile.smokingDetail" :disabled="!canEdit || !profile.smoking || profile.smoking === 'NEVER'" :placeholder="t('patient.history.smokingHint')" maxlength="100" /></el-form-item>
        </el-col>
        <el-col :span="10">
          <el-form-item :label="t('patient.history.drinking')">
            <el-select v-model="profile.drinking" clearable>
              <el-option v-for="k in ['NEVER', 'OCCASIONAL', 'REGULAR', 'FORMER']" :key="k" :value="k" :label="t(`patient.history.drinkingOpt.${k}`)" />
            </el-select>
          </el-form-item>
        </el-col>
        <el-col :span="14">
          <el-form-item label-width="0"><el-input v-model="profile.drinkingDetail" :disabled="!canEdit || !profile.drinking || profile.drinking === 'NEVER'" :placeholder="t('patient.history.drinkingHint')" maxlength="100" /></el-form-item>
        </el-col>
        <el-col :span="24">
          <el-form-item :label="t('patient.history.personalNote')"><el-input v-model="profile.personalNote" :placeholder="t('patient.history.personalNoteHint')" maxlength="500" /></el-form-item>
        </el-col>
      </el-row>

      <el-divider content-position="left">{{ t('patient.history.obstetric') }}</el-divider>
      <el-row :gutter="12">
        <template v-if="female">
          <el-col :span="8"><el-form-item :label="t('patient.history.pregnancies')"><el-input-number v-model="profile.pregnancies" :min="0" :max="30" controls-position="right" style="width: 100%" /></el-form-item></el-col>
          <el-col :span="8"><el-form-item :label="t('patient.history.births')"><el-input-number v-model="profile.births" :min="0" :max="30" controls-position="right" style="width: 100%" /></el-form-item></el-col>
        </template>
        <el-col :span="24"><el-form-item :label="t('patient.history.obstetricNote')"><el-input v-model="profile.obstetricNote" :placeholder="t('patient.history.obstetricHint')" maxlength="200" /></el-form-item></el-col>
      </el-row>

      <template v-if="female">
        <el-divider content-position="left">{{ t('patient.history.menstrual') }}</el-divider>
        <el-row :gutter="12">
          <el-col :span="8"><el-form-item :label="t('patient.history.menarche')"><el-input-number v-model="profile.menarcheAge" :min="8" :max="20" controls-position="right" style="width: 100%" /></el-form-item></el-col>
          <el-col :span="8"><el-form-item :label="t('patient.history.cycle')"><el-input v-model="profile.cycleDays" placeholder="28-30" maxlength="5" /></el-form-item></el-col>
          <el-col :span="8"><el-form-item :label="t('patient.history.period')"><el-input v-model="profile.periodDays" placeholder="5" maxlength="5" /></el-form-item></el-col>
          <el-col :span="8"><el-form-item :label="t('patient.history.menopause')"><el-switch v-model="profile.menopause" /></el-form-item></el-col>
          <el-col v-if="profile.menopause" :span="8"><el-form-item :label="t('patient.history.menopauseAge')"><el-input-number v-model="profile.menopauseAge" :min="30" :max="65" controls-position="right" style="width: 100%" /></el-form-item></el-col>
          <el-col v-else :span="16"><el-form-item :label="t('patient.history.lmp')"><el-date-picker v-model="profile.lmp" type="date" value-format="YYYY-MM-DD" :disabled-date="(d: Date) => d > new Date()" style="width: 100%" /></el-form-item></el-col>
          <el-col :span="24"><el-form-item :label="t('patient.history.menstrualNote')"><el-input v-model="profile.menstrualNote" :placeholder="t('patient.history.menstrualHint')" maxlength="200" /></el-form-item></el-col>
        </el-row>
      </template>
      <div v-if="canEdit" class="save"><el-button type="primary" :loading="savingProfile" data-test="save-profile" @click="saveProfile">{{ t('common.save') }}</el-button></div>
    </el-form>

    <!-- 病史条目 -->
    <el-dialog v-model="dlg.show" :title="t(`patient.history.cat.${dlg.category}`)" width="520px" append-to-body>
      <el-form label-width="96px">
        <el-form-item v-if="categoryConfig(dlg.category).relation" :label="t('patient.history.relation')" required>
          <el-select v-model="dlg.relation" data-test="relation">
            <el-option v-for="r in RELATIONS" :key="r" :value="r" :label="relationLabel(r)" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t(`patient.history.itemName.${dlg.category}`)" required>
          <CatalogPicker v-model="dlg.itemName" v-model:code="dlg.itemCode" :kind="categoryConfig(dlg.category).catalog"
                         :suggestions="suggestionsOf(dlg.category)" data-test="item-name" />
        </el-form-item>
        <el-form-item :label="t('patient.history.occurTime')">
          <el-input v-model="dlg.occurTime" :placeholder="t('patient.history.occurTimeHint')" maxlength="10" data-test="occur-time" />
        </el-form-item>
        <el-form-item v-if="categoryConfig(dlg.category).chronic">
          <el-checkbox v-model="dlg.chronic">{{ t('patient.history.chronicLabel') }}</el-checkbox>
        </el-form-item>
        <el-form-item :label="t('patient.history.detail')">
          <el-input v-model="dlg.detail" type="textarea" :rows="2" maxlength="500" :placeholder="t(`patient.history.detailHint.${dlg.category}`)" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dlg.show = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" data-test="entry-ok" @click="saveEntry">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.sec { border-bottom: 1px solid var(--el-border-color-lighter); padding: 6px 0; }
.sec-head { display: flex; align-items: center; gap: 8px; min-height: 28px; }
.spacer { flex: 1; }
.hint { color: var(--el-text-color-placeholder); font-size: 12px; }
.entry { display: flex; gap: 12px; align-items: center; padding: 3px 0 3px 12px; font-size: 13px; }
.entry .name { min-width: 180px; display: inline-flex; gap: 6px; align-items: center; }
.entry .time { width: 80px; color: var(--el-text-color-secondary); }
.entry .detail { flex: 1; color: var(--el-text-color-regular); }
.linked { color: var(--el-color-success); }
.std-code { font-family: var(--el-font-family); color: var(--el-text-color-secondary); font-size: 12px; }
.profile { margin-top: 8px; }
.save { text-align: right; }
</style>
