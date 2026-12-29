<script setup lang="ts">
import { onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import dayjs from 'dayjs'
import { pharmacyApi } from '@/api'
import type { PharmTask, PharmTaskDetail } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useDictStore } from '@/stores/dict'
import TaskPanel from './TaskPanel.vue'
import { REVIEW_TAG, usePharmacies } from './usePharmacy'

/** 处方审核（OPD-16）：PRE 模式在缴费前审方，通过后患者才能缴费；退回时原因回到医生站，医生作废重开。 */
const { t } = useI18n()
const { enumLabel, dictLabel, age } = useFormat()
const { ln } = useLocaleName()
const dict = useDictStore()
const { list: pharmacies, current, load: loadPharmacies } = usePharmacies()

const q = reactive({ state: 'PENDING', date: dayjs().format('YYYY-MM-DD'), page: 1, size: 50 })
const rows = ref<PharmTask[]>([])
const total = ref(0)
const loading = ref(false)
const detail = ref<PharmTaskDetail>()
const busy = ref(false)
const preReview = ref(true)

async function load() {
  if (!current.value) return
  loading.value = true
  try {
    const r = await pharmacyApi.reviewQueue({ pharmacyId: current.value, state: q.state, date: q.state === 'DONE' ? q.date : undefined, page: q.page, size: q.size })
    rows.value = r.records
    total.value = r.total
    if (detail.value && !rows.value.some((x) => x.id === detail.value!.task.id) && q.state === 'PENDING') detail.value = undefined
  } finally { loading.value = false }
}
async function open(row: PharmTask) { detail.value = await pharmacyApi.task(row.id) }

async function approve() {
  const d = detail.value!
  busy.value = true
  try {
    await pharmacyApi.review(d.task.id, true)
    ElMessage.success(t('pharmacy.approved'))
    await next(d.task.id)
  } finally { busy.value = false }
}
async function reject() {
  const d = detail.value!
  const { value } = await ElMessageBox.prompt(t('pharmacy.rejectPrompt', { no: d.task.rxNo }), t('pharmacy.reject'), {
    type: 'warning', inputPlaceholder: t('pharmacy.rejectReason'),
    inputValidator: (x: string) => !!x?.trim() || t('common.required', { field: t('pharmacy.rejectReason') }),
  })
  busy.value = true
  try {
    await pharmacyApi.review(d.task.id, false, value.trim())
    ElMessage.success(t('pharmacy.rejected'))
    await next(d.task.id)
  } finally { busy.value = false }
}
/** 审完自动打开下一张。 */
async function next(doneId: string) {
  const idx = rows.value.findIndex((x) => x.id === doneId)
  await load()
  const n = rows.value[Math.min(Math.max(idx, 0), rows.value.length - 1)]
  if (n && q.state === 'PENDING') await open(n)
  else detail.value = await pharmacyApi.task(doneId)
}

let timer: number | undefined
onMounted(async () => {
  dict.load(['GENDER', 'ROUTE', 'DECOCT_METHOD'])
  const [, s] = await Promise.all([loadPharmacies(), pharmacyApi.settings()])
  preReview.value = s.preReview
  await load()
  timer = window.setInterval(() => { if (q.state === 'PENDING') load() }, 30_000)
})
onUnmounted(() => clearInterval(timer))
watch(current, () => { detail.value = undefined; q.page = 1; load() })
watch(() => q.state, () => { q.page = 1; detail.value = undefined; load() })
</script>

<template>
  <div class="page split">
    <div class="card left">
      <div class="toolbar">
        <el-select v-model="current" :placeholder="t('pharmacy.selectPharmacy')" style="width: 170px" data-test="pharmacy-select">
          <el-option v-for="p in pharmacies" :key="p.id" :value="p.id" :label="ln(p)" />
        </el-select>
        <el-radio-group v-model="q.state" size="small" data-test="review-tabs">
          <el-radio-button value="PENDING">{{ t('pharmacy.tabPending') }}</el-radio-button>
          <el-radio-button value="DONE">{{ t('pharmacy.tabReviewed') }}</el-radio-button>
        </el-radio-group>
        <el-date-picker v-if="q.state === 'DONE'" v-model="q.date" type="date" value-format="YYYY-MM-DD" style="width: 140px" :clearable="false" @change="load" />
        <el-button icon="Refresh" circle size="small" @click="load" />
      </div>
      <div class="hint">{{ preReview ? t('pharmacy.preModeHint') : t('pharmacy.postModeHint') }} · {{ t('pharmacy.autoRefresh') }}</div>
      <el-table v-loading="loading" :data="rows" size="small" highlight-current-row row-key="id" data-test="review-list"
                :row-class-name="({ row }: { row: PharmTask }) => (row.id === detail?.task.id ? 'current-row' : '')" @row-click="open">
        <el-table-column :label="t('pharmacy.rxNo')" width="120" prop="rxNo" />
        <el-table-column :label="t('pharmacy.patient')" min-width="120">
          <template #default="{ row }">{{ row.patientName }} <span class="hint">{{ dictLabel('GENDER', row.genderCode) }} {{ age(row.age) }}</span></template>
        </el-table-column>
        <el-table-column :label="t('pharmacy.doctor')" min-width="110">
          <template #default="{ row }">{{ row.doctorName }}<div class="hint">{{ ln({ name: row.deptName ?? '', nameEn: row.deptNameEn ?? undefined }) }}</div></template>
        </el-table-column>
        <el-table-column :label="t('common.status')" width="100">
          <template #default="{ row }"><el-tag size="small" :type="REVIEW_TAG[row.reviewStatus]">{{ enumLabel('reviewStatus', row.reviewStatus) }}</el-tag></template>
        </el-table-column>
      </el-table>
      <el-pagination v-if="total > q.size" v-model:current-page="q.page" :page-size="q.size" :total="total" layout="total, prev, next" small
                     style="margin-top: 8px" @current-change="load" />
    </div>
    <div class="card right">
      <el-empty v-if="!detail" :description="t('pharmacy.selectTask')" />
      <template v-else>
        <TaskPanel :d="detail" />
        <div v-if="detail.task.reviewStatus === 'PENDING' && detail.task.status !== 'CLOSED'" class="actions">
          <el-button type="danger" plain :loading="busy" data-test="review-reject" @click="reject">{{ t('pharmacy.reject') }}</el-button>
          <el-button type="primary" :loading="busy" data-test="review-approve" @click="approve">{{ t('pharmacy.approve') }}</el-button>
        </div>
      </template>
    </div>
  </div>
</template>

<style scoped>
.split { display: flex; gap: 12px; align-items: flex-start; }
.left { width: 470px; flex: none; }
.right { flex: 1; min-width: 0; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; margin-bottom: 6px; }
.actions { display: flex; justify-content: flex-end; gap: 8px; margin-top: 12px; }
:deep(.el-table__row) { cursor: pointer; }
</style>
