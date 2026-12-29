<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ipdApi } from '@/api'
import type { Dept, IpOrder, PatientOrders } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useDictStore } from '@/stores/dict'
import { useAuthStore } from '@/stores/auth'
import OrderTable from './OrderTable.vue'
import { loadFreqs } from './useOrders'

/**
 * 医嘱校对（IPD-05 护士）：按病区列出新下达的医嘱与停止待校对的医嘱，按患者分组。药品医嘱须药师审核通过后才能校对（临时"立即"医嘱除外）。
 * 可批量校对、退回（填原因，医生修改后重新下达）、停止校对。成组医嘱选一条即整组处理。
 */
const { t } = useI18n()
const { dictLabel, age } = useFormat()
const { ln } = useLocaleName()
const dict = useDictStore()
const auth = useAuthStore()

const KEY = 'his.ipd.ward'
const wards = ref<Dept[]>([])
const wardId = ref('')
const queue = ref<PatientOrders[]>([])
const loading = ref(false)
const busy = ref(false)
/** 每位患者表格里勾选的医嘱。 */
const picked = reactive<Record<string, IpOrder[]>>({})
const pickedStops = reactive<Record<string, IpOrder[]>>({})

async function load() {
  if (!wardId.value) return
  loading.value = true
  try {
    queue.value = await ipdApi.verifyQueue(wardId.value)
    for (const k of Object.keys(picked)) delete picked[k]
    for (const k of Object.keys(pickedStops)) delete pickedStops[k]
  } finally { loading.value = false }
}
watch(wardId, (v) => { localStorage.setItem(KEY, v); load() })

const newIds = computed(() => Object.values(picked).flat().map((o) => o.id))
const stopIds = computed(() => Object.values(pickedStops).flat().map((o) => o.id))
const totals = computed(() => ({
  news: queue.value.reduce((s, p) => s + p.orders.length, 0), stops: queue.value.reduce((s, p) => s + p.stops.length, 0),
  waiting: queue.value.reduce((s, p) => s + p.waitingPharm, 0),
}))

async function verify(ids: string[]) {
  if (!ids.length) return
  busy.value = true
  try {
    const r = await ipdApi.verify(ids)
    ElMessage.success(t('ipo.verifiedN', { n: r.length }))
    load()
  } finally { busy.value = false }
}
/** 一键校对全部可校对的新医嘱。 */
const allVerifiable = computed(() => queue.value.flatMap((p) => p.orders.filter((o) => o.verifiable)).map((o) => o.id))

async function reject() {
  const { value } = await ElMessageBox.prompt(t('ipo.rejectPrompt', { n: newIds.value.length }), t('ipo.reject'), {
    inputValidator: (v) => !!v?.trim() || t('ipo.reasonRequired'), confirmButtonText: t('ipo.reject'), type: 'warning' })
  busy.value = true
  try {
    const r = await ipdApi.rejectOrders(newIds.value, value.trim())
    ElMessage.success(t('ipo.rejectedN', { n: r.length }))
    load()
  } finally { busy.value = false }
}
async function verifyStop(ids: string[]) {
  if (!ids.length) return
  busy.value = true
  try {
    const r = await ipdApi.verifyStop(ids)
    ElMessage.success(t('ipo.stopVerifiedN', { n: r.length }))
    load()
  } finally { busy.value = false }
}

onMounted(async () => {
  dict.load(['GENDER', 'ROUTE', 'DIET', 'ILL_STATE', 'DECOCT_METHOD'])
  loadFreqs()
  const all = await ipdApi.wards()
  const scope = auth.me?.scopeDeptIds ?? []
  wards.value = scope.length ? all.filter((w) => scope.includes(w.id!)) : all
  const saved = localStorage.getItem(KEY)
  wardId.value = wards.value.find((w) => w.id === saved)?.id ?? wards.value[0]?.id ?? ''
})
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-select v-model="wardId" style="width: 160px" data-test="ward-select">
          <el-option v-for="w in wards" :key="w.id" :value="w.id!" :label="ln(w)" />
        </el-select>
        <span class="hint">{{ t('ipo.verifySummary', totals) }}</span>
        <span class="grow" />
        <el-button type="primary" size="small" :disabled="!newIds.length" :loading="busy" data-test="verify-selected" @click="verify(newIds)">
          {{ t('ipo.verifyN', { n: newIds.length }) }}</el-button>
        <el-button size="small" :disabled="!allVerifiable.length" :loading="busy" data-test="verify-all" @click="verify(allVerifiable)">
          {{ t('ipo.verifyAllN', { n: allVerifiable.length }) }}</el-button>
        <el-button type="danger" size="small" plain :disabled="!newIds.length" :loading="busy" data-test="reject-selected" @click="reject">
          {{ t('ipo.reject') }}</el-button>
        <el-button type="warning" size="small" :disabled="!stopIds.length" :loading="busy" data-test="verify-stop" @click="verifyStop(stopIds)">
          {{ t('ipo.verifyStopN', { n: stopIds.length }) }}</el-button>
        <el-button size="small" icon="Refresh" @click="load" />
      </div>
      <div v-loading="loading" class="list">
        <el-empty v-if="!queue.length" :description="t('ipo.noVerify')" />
        <div v-for="p in queue" :key="p.admission.id" class="pcard" :data-test="`verify-${p.admission.admissionNo}`">
          <div class="phead">
            <b class="bno">{{ p.admission.bedNo }}</b> <b>{{ p.admission.patientName }}</b>
            <span class="hint">{{ dictLabel('GENDER', p.admission.genderCode) }} {{ age(p.admission.age) }} · {{ p.admission.admissionNo }} · {{ p.admission.diagName }}</span>
            <el-tag v-if="p.admission.allergyStatus === 'HAS'" type="danger" effect="dark" size="small">{{ t('patient.allergy') }}</el-tag>
            <el-tag v-if="p.admission.illState" size="small" effect="dark" :type="p.admission.illState === 'CRITICAL' ? 'danger' : 'warning'">{{ dictLabel('ILL_STATE', p.admission.illState) }}</el-tag>
            <el-tag v-if="p.admission.nursingLevelName" size="small" effect="plain">{{ ln({ name: p.admission.nursingLevelName, nameEn: p.admission.nursingLevelNameEn ?? undefined }) }}</el-tag>
            <el-tag v-if="p.admission.diet" size="small" effect="plain" type="success">{{ dictLabel('DIET', p.admission.diet) }}</el-tag>
            <span class="grow" />
            <el-tag v-if="p.waitingPharm" type="warning" size="small">{{ t('ipo.waitingPharmN', { n: p.waitingPharm }) }}</el-tag>
          </div>
          <template v-if="p.orders.length">
            <div class="sub">{{ t('ipo.newOrders') }}</div>
            <OrderTable :orders="p.orders" :selectable="(o) => o.verifiable" show-type show-exec @selection="(r) => (picked[p.admission.id] = r)" />
          </template>
          <template v-if="p.stops.length">
            <div class="sub">{{ t('ipo.stopOrders') }}</div>
            <OrderTable :orders="p.stops" :selectable="() => true" show-type show-stop @selection="(r) => (pickedStops[p.admission.id] = r)" />
          </template>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 10px; align-items: center; margin-bottom: 12px; flex-wrap: wrap; }
.grow { flex: 1; }
.list { min-height: 120px; }
.pcard { border: 1px solid var(--el-border-color-lighter); border-radius: 8px; padding: 10px; margin-bottom: 12px; }
.phead { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; margin-bottom: 6px; }
.bno { color: var(--el-color-primary); font-size: 16px; }
.sub { font-weight: 600; font-size: 13px; margin: 8px 0 4px; }
</style>
