<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ipdApi } from '@/api'
import type { Admission, Dept } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useDictStore } from '@/stores/dict'
import { useAuthStore } from '@/stores/auth'
import VitalsPanel from './VitalsPanel.vue'
import NursingRecords from './NursingRecords.vue'
import BatchVitalDialog from './BatchVitalDialog.vue'
import AssessPanel from './AssessPanel.vue'

/** 护理文书（IPD-07）：左侧病区在科患者，右侧体温单 / 一般护理记录单 / 护理评估；病区按时间点批量录入生命体征。 */
const { t } = useI18n()
const { dictLabel, age } = useFormat()
const { ln } = useLocaleName()
const dict = useDictStore()
const auth = useAuthStore()

const KEY = 'his.ipd.ward'
const wards = ref<Dept[]>([])
const wardId = ref('')
const patients = ref<Admission[]>([])
const current = ref<Admission | null>(null)
const tab = ref<'vitals' | 'records' | 'assess'>('vitals')
const batchOpen = ref(false)
const keyword = ref('')
const vitals = ref<InstanceType<typeof VitalsPanel>>()

async function load() {
  if (!wardId.value) return
  const b = await ipdApi.board(wardId.value)
  patients.value = b.beds.map((x) => x.patient).filter((p): p is Admission => !!p && p.status === 'IN_WARD')
  if (!current.value || !patients.value.some((p) => p.id === current.value!.id)) current.value = patients.value[0] ?? null
}
watch(wardId, (v) => { localStorage.setItem(KEY, v); current.value = null; load() })
const shown = computed(() => patients.value.filter((p) => !keyword.value || p.patientName.includes(keyword.value) || (p.bedNo ?? '') === keyword.value))

onMounted(async () => {
  dict.load(['GENDER'])
  const all = await ipdApi.wards()
  const scope = auth.me?.scopeDeptIds ?? []
  wards.value = scope.length ? all.filter((w) => scope.includes(w.id!)) : all
  const saved = localStorage.getItem(KEY)
  wardId.value = wards.value.find((w) => w.id === saved)?.id ?? wards.value[0]?.id ?? ''
})
</script>

<template>
  <div class="page nursing">
    <div class="card side">
      <el-select v-model="wardId" size="small" data-test="ward-select">
        <el-option v-for="w in wards" :key="w.id" :value="w.id!" :label="ln(w)" />
      </el-select>
      <el-input v-model="keyword" size="small" :placeholder="t('nur.searchPh')" clearable class="kw" />
      <el-button size="small" type="primary" plain class="batch" data-test="batch-open" @click="batchOpen = true">{{ t('nur.batchTitle') }}</el-button>
      <div class="plist">
        <div v-for="p in shown" :key="p.id" :class="['pitem', { on: current?.id === p.id }]" :data-test="`nur-${p.admissionNo}`" @click="current = p">
          <b class="bno">{{ p.bedNo }}</b>
          <div class="pinfo"><b>{{ p.patientName }}</b><span class="hint">{{ dictLabel('GENDER', p.genderCode) }} {{ age(p.age) }}</span></div>
        </div>
        <el-empty v-if="!shown.length" :image-size="60" :description="t('nur.noPatients')" />
      </div>
    </div>
    <div class="card main">
      <template v-if="current">
        <div class="phead">
          <b class="bno">{{ current.bedNo }}</b> <b>{{ current.patientName }}</b>
          <span class="hint">{{ dictLabel('GENDER', current.genderCode) }} {{ age(current.age) }} · {{ current.admissionNo }} · {{ current.diagName }}</span>
          <el-tag v-if="current.allergyStatus === 'HAS'" type="danger" effect="dark" size="small">{{ t('patient.allergy') }}</el-tag>
          <el-tag v-if="current.nursingLevelName" size="small" effect="plain">{{ ln({ name: current.nursingLevelName, nameEn: current.nursingLevelNameEn ?? undefined }) }}</el-tag>
        </div>
        <el-tabs v-model="tab" data-test="nur-tabs">
          <el-tab-pane name="vitals" :label="t('nur.chartTitle')">
            <VitalsPanel v-if="tab === 'vitals'" ref="vitals" :admission-id="current.id" editable />
          </el-tab-pane>
          <el-tab-pane name="records" :label="t('nur.recordTitle')">
            <NursingRecords v-if="tab === 'records'" :admission="current" editable />
          </el-tab-pane>
          <el-tab-pane name="assess" :label="t('nas.title')">
            <AssessPanel v-if="tab === 'assess'" :admission="current" :editable="auth.has('ipd:assess')" />
          </el-tab-pane>
        </el-tabs>
      </template>
      <el-empty v-else :description="t('nur.pickPatient')" />
    </div>
    <BatchVitalDialog v-model="batchOpen" :ward-id="wardId" @saved="vitals?.reload()" />
  </div>
</template>

<style scoped>
.nursing { display: flex; gap: 12px; align-items: flex-start; }
.side { width: 220px; flex-shrink: 0; display: flex; flex-direction: column; gap: 8px; }
.main { flex: 1; min-width: 0; }
.plist { max-height: calc(100vh - 260px); overflow: auto; }
.pitem { display: flex; gap: 10px; align-items: center; padding: 6px 8px; border-radius: 6px; cursor: pointer; }
.pitem:hover { background: var(--el-fill-color-light); }
.pitem.on { background: var(--el-color-primary-light-9); }
.pinfo { display: flex; flex-direction: column; }
.bno { color: var(--el-color-primary); font-size: 16px; min-width: 24px; }
.phead { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; margin-bottom: 4px; }
</style>
