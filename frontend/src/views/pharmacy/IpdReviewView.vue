<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { pharmacyApi } from '@/api'
import type { IpOrder, PatientOrders } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useDictStore } from '@/stores/dict'
import OrderTable from '@/views/ipd/OrderTable.vue'
import { loadFreqs } from '@/views/ipd/useOrders'
import { usePharmacies } from './usePharmacy'

/**
 * 住院医嘱审核（IPD-05 药师）：本药房执行的药品医嘱，按患者分组。通过后护士才能校对；不通过退回医生（填原因）。
 * 临时"立即"医嘱可先执行，这里做事后审核：不通过只记录意见，由医生决定停止或作废。成组医嘱选一条即整组审核。
 */
const { t } = useI18n()
const { dictLabel, age } = useFormat()
const { ln } = useLocaleName()
const dict = useDictStore()
const { list: pharmacies, current, load: loadPharmacies } = usePharmacies()

const queue = ref<PatientOrders[]>([])
const loading = ref(false)
const busy = ref(false)
const picked = reactive<Record<string, IpOrder[]>>({})
const ids = computed(() => Object.values(picked).flat().map((o) => o.id))
const total = computed(() => queue.value.reduce((s, p) => s + p.orders.length, 0))
const postN = computed(() => queue.value.reduce((s, p) => s + p.orders.filter((o) => o.pharmPost && o.status !== 'SUBMITTED').length, 0))

async function load() {
  if (!current.value) return
  loading.value = true
  try {
    queue.value = await pharmacyApi.ipdQueue(current.value)
    for (const k of Object.keys(picked)) delete picked[k]
  } finally { loading.value = false }
}
watch(current, load)

async function approve() {
  busy.value = true
  try {
    const r = await pharmacyApi.ipdReview(current.value, ids.value, true)
    ElMessage.success(t('ipo.approvedN', { n: r.length }))
    load()
  } finally { busy.value = false }
}
async function reject() {
  const { value } = await ElMessageBox.prompt(t('ipo.pharmRejectPrompt', { n: ids.value.length }), t('ipo.pharmReject'), {
    type: 'warning', inputValidator: (v) => !!v?.trim() || t('ipo.reasonRequired'), confirmButtonText: t('ipo.pharmReject') })
  busy.value = true
  try {
    const r = await pharmacyApi.ipdReview(current.value, ids.value, false, value.trim())
    ElMessage.success(t('ipo.pharmRejectedN', { n: r.length }))
    load()
  } finally { busy.value = false }
}

onMounted(async () => {
  dict.load(['GENDER', 'ROUTE', 'DECOCT_METHOD'])
  loadFreqs()
  await loadPharmacies()
  load()
})
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-select v-model="current" style="width: 160px" data-test="pharmacy-select">
          <el-option v-for="p in pharmacies" :key="p.id" :value="p.id" :label="ln(p)" />
        </el-select>
        <span class="hint">{{ t('ipo.reviewSummary', { n: total, post: postN }) }}</span>
        <span class="grow" />
        <el-button type="success" size="small" :disabled="!ids.length" :loading="busy" data-test="approve" @click="approve">{{ t('ipo.approveN', { n: ids.length }) }}</el-button>
        <el-button type="danger" size="small" plain :disabled="!ids.length" :loading="busy" data-test="pharm-reject" @click="reject">{{ t('ipo.pharmReject') }}</el-button>
        <el-button size="small" icon="Refresh" @click="load" />
      </div>
      <el-alert type="info" :closable="false" show-icon :title="t('ipo.reviewHint')" style="margin-bottom: 10px" />
      <div v-loading="loading" class="list">
        <el-empty v-if="!queue.length" :description="t('ipo.noReview')" />
        <div v-for="p in queue" :key="p.admission.id" class="pcard" :data-test="`review-${p.admission.admissionNo}`">
          <div class="phead">
            <b>{{ p.admission.patientName }}</b>
            <span class="hint">{{ dictLabel('GENDER', p.admission.genderCode) }} {{ age(p.admission.age) }} · {{ p.admission.admissionNo }}
              · {{ ln({ name: p.admission.wardName, nameEn: p.admission.wardNameEn ?? undefined }) }} {{ p.admission.bedNo ? t('ipd.bedNoFmt', { no: p.admission.bedNo }) : '' }}
              · {{ p.admission.diagName }}</span>
            <el-tag v-if="p.admission.allergyStatus === 'HAS'" type="danger" effect="dark" size="small">{{ t('patient.allergy') }}</el-tag>
          </div>
          <OrderTable :orders="p.orders" :selectable="() => true" show-type @selection="(r) => (picked[p.admission.id] = r)" />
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
</style>
