<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import dayjs from 'dayjs'
import { examApi } from '@/api'
import type { ExamOrderRow } from '@/api/types'
import { useScanner } from '@/agent/useScanner'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useDictStore } from '@/stores/dict'
import { ageCode, containerOf, EXAM_TAG, useExam } from './useExam'

/**
 * 门诊标本采集（OPD-09）：扫码或查患者 → 选中已缴费的检验申请 → 打印条码贴管 → 确认采集（立即送检，发送 LIS）。
 * 被检验科拒收的标本回到待采集并显示拒收原因，用原条码重新采集。
 */
const { t } = useI18n()
const { dictLabel, enumLabel, dateTime, age } = useFormat()
const { ln } = useLocaleName()
const dict = useDictStore()
const { statusText, itemsText, printLabels } = useExam()
const q = reactive({ status: 'PENDING' as 'PENDING' | 'DONE', keyword: '', date: dayjs().format('YYYY-MM-DD') })
const rows = ref<ExamOrderRow[]>([])
const loading = ref(false)
const busy = ref('')
const selected = ref<ExamOrderRow[]>([])
const table = ref<{ clearSelection: () => void; toggleRowSelection: (r: ExamOrderRow, s: boolean) => void }>()

const CONTAINER: Record<string, string> = { EDTA: 'container-purple', SST: 'container-yellow', CITRATE: 'container-blue' }

async function load() {
  loading.value = true
  try {
    rows.value = await examApi.collectQueue({ status: q.status, keyword: q.keyword.trim() || undefined, date: q.status === 'DONE' ? q.date : undefined })
    // 扫条码 / 查到单个患者时自动全选，护士直接打印或确认
    if (q.status === 'PENDING' && q.keyword.trim() && new Set(rows.value.map((r) => r.patientId)).size === 1) {
      setTimeout(() => rows.value.forEach((r) => table.value?.toggleRowSelection(r, true)))
    }
  } finally { loading.value = false }
}
function search() { load() }
useScanner((code) => { q.keyword = code; load() })

const ids = computed(() => selected.value.map((r) => r.id))
async function print(list?: ExamOrderRow[]) {
  const target = list ?? selected.value
  if (!target.length) return ElMessage.warning(t('exam.selectOrders'))
  busy.value = 'print'
  try {
    const labels = await examApi.labels(target.map((r) => r.id))
    await printLabels(labels)
    await load()
  } finally { busy.value = '' }
}
async function collect() {
  if (!ids.value.length) return ElMessage.warning(t('exam.selectOrders'))
  busy.value = 'collect'
  try {
    const res = await examApi.collect(ids.value)
    const failed = res.filter((r) => !r.sentAt)
    if (failed.length) ElMessage.warning(t('exam.collectedSendFailed', { n: failed.length }))
    else ElMessage.success(t('exam.collected', { n: res.length }))
    await load()
  } finally { busy.value = '' }
}
const selectable = (r: ExamOrderRow) => r.status === 'WAIT_COLLECT'

let timer: number | undefined
onMounted(async () => {
  dict.load(['GENDER', 'SPECIMEN'])
  await load()
  timer = window.setInterval(() => { if (q.status === 'PENDING' && !q.keyword && !busy.value) load() }, 30_000)
})
onBeforeUnmount(() => window.clearInterval(timer))
</script>

<template>
  <el-card shadow="never">
    <div class="bar">
      <el-radio-group v-model="q.status" data-test="collect-tab" @change="load">
        <el-radio-button value="PENDING">{{ t('exam.pending') }}</el-radio-button>
        <el-radio-button value="DONE">{{ t('exam.done') }}</el-radio-button>
      </el-radio-group>
      <el-input v-model="q.keyword" clearable :placeholder="t('exam.collectKeyword')" style="width: 300px" data-test="collect-keyword"
                @keyup.enter="search" @clear="search" />
      <el-date-picker v-if="q.status === 'DONE'" v-model="q.date" type="date" value-format="YYYY-MM-DD" :clearable="false" style="width: 150px" @change="load" />
      <el-button icon="Search" @click="search">{{ t('common.search') }}</el-button>
      <span class="grow" />
      <template v-if="q.status === 'PENDING'">
        <el-button icon="Printer" :loading="busy === 'print'" :disabled="!selected.length" data-test="print-labels" @click="print()">{{ t('exam.printLabels') }}</el-button>
        <el-button type="primary" icon="Check" :loading="busy === 'collect'" :disabled="!selected.length" data-test="collect" @click="collect">
          {{ t('exam.confirmCollect') }}
        </el-button>
      </template>
    </div>
    <el-alert v-if="q.status === 'PENDING'" type="info" :closable="false" show-icon class="hint" :title="t('exam.collectHint')" />
    <el-table ref="table" v-loading="loading" :data="rows" border size="small" :empty-text="t('exam.noCollect')" data-test="collect-table"
              @selection-change="(v: ExamOrderRow[]) => (selected = v)">
      <el-table-column v-if="q.status === 'PENDING'" type="selection" width="40" :selectable="selectable" />
      <el-table-column :label="t('exam.patient')" min-width="150">
        <template #default="{ row }">
          <b>{{ row.patientName }}</b> {{ dictLabel('GENDER', row.genderCode) }} {{ age(ageCode(row.birthDate)) }}
          <div class="muted">{{ row.patientNo }} · {{ row.visitNo }}</div>
        </template>
      </el-table-column>
      <el-table-column :label="t('exam.reqNo')" prop="reqNo" width="130" />
      <el-table-column :label="t('exam.items')" min-width="200">
        <template #default="{ row }">
          {{ itemsText(row.items) }}
          <div v-if="row.rejectReason && row.status === 'WAIT_COLLECT'"><el-tag type="danger" size="small">{{ t('exam.rejected') }}：{{ row.rejectReason }}</el-tag></div>
        </template>
      </el-table-column>
      <el-table-column :label="t('exam.specimen')" width="150">
        <template #default="{ row }">
          {{ dictLabel('SPECIMEN', row.specimen) }}
          <div><span class="tube" :class="CONTAINER[containerOf(row.specimen)]" />{{ enumLabel('specimenContainer', containerOf(row.specimen)) }}</div>
        </template>
      </el-table-column>
      <el-table-column :label="t('exam.barcode')" prop="barcode" width="110" />
      <el-table-column :label="t('exam.dept')" width="130">
        <template #default="{ row }">{{ ln({ name: row.deptName ?? '', nameEn: row.deptNameEn ?? undefined }) }}<div class="muted">{{ row.doctorName }}</div></template>
      </el-table-column>
      <el-table-column v-if="q.status === 'PENDING'" :label="t('exam.paidAt')" width="150"><template #default="{ row }">{{ dateTime(row.paidAt) }}</template></el-table-column>
      <template v-else>
        <el-table-column :label="t('exam.collectedAt')" width="150">
          <template #default="{ row }">{{ dateTime(row.collectedAt) }}<div class="muted">{{ row.collectorName }}</div></template>
        </el-table-column>
        <el-table-column :label="t('common.status')" width="130">
          <template #default="{ row }">
            <el-tag size="small" :type="EXAM_TAG[row.status]">{{ statusText(row.status, row.requestType) }}</el-tag>
            <div v-if="row.status === 'COLLECTED' && !row.sentAt" class="err">{{ t('exam.sendFailed') }}</div>
          </template>
        </el-table-column>
        <el-table-column :label="t('common.actions')" width="90">
          <template #default="{ row }"><el-button link type="primary" @click="print([row])">{{ t('exam.reprint') }}</el-button></template>
        </el-table-column>
      </template>
    </el-table>
  </el-card>
</template>

<style scoped>
.bar { display: flex; gap: 8px; align-items: center; margin-bottom: 10px; flex-wrap: wrap; }
.grow { flex: 1; }
.hint { margin-bottom: 10px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.err { color: var(--el-color-danger); font-size: 12px; }
.tube { display: inline-block; width: 8px; height: 8px; border-radius: 50%; margin-right: 4px; background: var(--el-color-info-light-5); }
.container-purple { background: #8e44ad; }
.container-yellow { background: #f1c40f; }
.container-blue { background: #3498db; }
</style>
