<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { examApi } from '@/api'
import type { ExamDetail, ExamResultVO } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { ageCode, EXAM_TAG, useExam } from './useExam'

/** 检查检验报告（EXM-03）：检验结果异常标红（↑↓），危急值醒目提示；检查 / 病理显示所见与诊断意见。医生站、报告查询共用。 */
const emit = defineEmits<{ viewed: [] }>()
const { t } = useI18n()
const { dictLabel, dateTime, age } = useFormat()
const { ln } = useLocaleName()
const { statusText, itemsText, flagText, printReport } = useExam()
const show = ref(false)
const loading = ref(false)
const d = ref<ExamDetail>()

async function open(orderId: string, visitId?: string, admissionId?: string) {
  show.value = true
  loading.value = true
  d.value = undefined
  try {
    d.value = await examApi.order(orderId, visitId, admissionId)
    emit('viewed')
  } finally { loading.value = false }
}
defineExpose({ open })

const o = computed(() => d.value?.order)
const r = computed(() => d.value?.report)
const rowClass = ({ row }: { row: ExamResultVO }) => (row.critical ? 'crit' : row.flag && row.flag !== 'N' ? 'abn' : '')
/** 多项目检验：结果按申请项目分组显示。 */
const groups = computed(() => {
  const rs = r.value?.results ?? []
  const codes = [...new Set(rs.map((x) => x.itemCode ?? ''))]
  return codes.map((c) => ({ code: c, name: o.value?.items.find((i) => i.itemCode === c), rows: rs.filter((x) => (x.itemCode ?? '') === c) }))
})
const timeline = computed(() => {
  const x = o.value
  if (!x) return []
  return [
    ['examTime.created', x.createdAt], ['examTime.paid', x.paidAt], ['examTime.collected', x.collectedAt], ['examTime.sent', x.sentAt],
    [x.requestType === 'EXAM' ? 'examTime.examined' : 'examTime.received', x.receivedAt], ['examTime.reported', x.reportedAt],
  ].filter(([, v]) => v) as [string, string][]
})
</script>

<template>
  <el-dialog v-model="show" :title="t('exam.reportTitle')" width="860px" top="6vh" data-test="report-dialog">
    <div v-loading="loading" style="min-height: 120px">
      <template v-if="o">
        <el-descriptions :column="3" size="small" border>
          <el-descriptions-item :label="t('exam.patient')">
            {{ o.patientName }} · {{ dictLabel('GENDER', o.genderCode) }} · {{ age(ageCode(o.birthDate)) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('exam.patientNo')">{{ o.patientNo }}</el-descriptions-item>
          <el-descriptions-item :label="t('exam.reqNo')">{{ o.reqNo }}</el-descriptions-item>
          <el-descriptions-item :label="t('exam.items')" :span="2">{{ itemsText(o.items) }}</el-descriptions-item>
          <el-descriptions-item :label="t('common.status')">
            <el-tag size="small" :type="EXAM_TAG[o.status]">{{ statusText(o.status, o.requestType) }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item :label="t('exam.dept')">{{ ln({ name: o.deptName ?? '', nameEn: o.deptNameEn ?? undefined }) }} · {{ o.doctorName }}</el-descriptions-item>
          <el-descriptions-item :label="t('exam.execDept')">{{ o.execDeptName ? ln({ name: o.execDeptName, nameEn: o.execDeptNameEn ?? undefined }) : '' }}</el-descriptions-item>
          <el-descriptions-item :label="o.target === 'LIS' ? t('exam.specimenBarcode') : t('exam.accessionNo')">
            <template v-if="o.target === 'LIS'">{{ dictLabel('SPECIMEN', o.specimen) }} {{ o.barcode }}</template>
            <template v-else>{{ r?.accessionNo }}</template>
          </el-descriptions-item>
          <el-descriptions-item v-if="d?.diagnosisText || d?.clinicalNote" :label="t('exam.clinical')" :span="3">
            {{ d?.diagnosisText }}<template v-if="d?.clinicalNote"> · {{ d?.clinicalNote }}</template>
          </el-descriptions-item>
        </el-descriptions>
        <div class="times">
          <span v-for="[k, v] in timeline" :key="k">{{ t(k) }} {{ dateTime(v) }}</span>
        </div>

        <el-alert v-if="o.status === 'REVOKED'" type="error" :closable="false" show-icon class="mt"
                  :title="t('exam.revokedHint', { reason: o.revokeReason ?? '' })" />
        <el-alert v-if="o.rejectReason && o.status === 'WAIT_COLLECT'" type="warning" :closable="false" show-icon class="mt"
                  :title="t('exam.rejectedHint', { reason: o.rejectReason })" />
        <el-empty v-if="!r" :description="t('exam.noReport')" :image-size="60" />
        <template v-else>
          <el-alert v-if="r.withdrawn" type="error" :closable="false" show-icon class="mt" :title="t('exam.withdrawnHint')" />
          <el-alert v-else-if="r.critical" type="error" :closable="false" show-icon class="mt" data-test="critical-alert"
                    :title="t('exam.criticalHint')" />
          <div :class="{ withdrawn: r.withdrawn }">
            <template v-if="r.kind === 'RESULT'">
              <div v-for="g in groups" :key="g.code" class="mt">
                <div v-if="groups.length > 1" class="grp">{{ g.name ? ln({ name: g.name.itemName, nameEn: g.name.itemNameEn ?? undefined }) : g.code }}</div>
                <el-table :data="g.rows" size="small" border :row-class-name="rowClass" data-test="result-table">
                  <el-table-column :label="t('exam.resultItem')" min-width="190">
                    <template #default="{ row }">{{ ln({ name: row.name, nameEn: row.nameEn ?? undefined }) }} <span class="muted">{{ row.code }}</span></template>
                  </el-table-column>
                  <el-table-column :label="t('exam.result')" width="150" align="right">
                    <template #default="{ row }"><b>{{ row.value }}</b></template>
                  </el-table-column>
                  <el-table-column :label="t('exam.flag')" width="70" align="center">
                    <template #default="{ row }">
                      <span class="flag">{{ flagText(row.flag) }}</span>
                    </template>
                  </el-table-column>
                  <el-table-column :label="t('exam.unit')" prop="unit" width="100" />
                  <el-table-column :label="t('exam.refRange')" prop="refRange" min-width="140" />
                </el-table>
              </div>
            </template>
            <template v-else>
              <div class="sec mt">{{ t('exam.findings') }}</div>
              <div class="txt" data-test="findings">{{ r.findings }}</div>
              <div class="sec">{{ t('exam.impression') }}</div>
              <div class="txt imp" :class="{ red: r.abnormal }" data-test="impression">{{ r.impression }}</div>
              <div v-if="r.imageCount" class="muted">{{ t('exam.imageCount', { n: r.imageCount }) }}</div>
            </template>
            <div class="foot">
              <span>{{ t('exam.reporter') }}：{{ r.reporter }}</span>
              <span>{{ t('exam.verifier') }}：{{ r.verifier }}</span>
              <span>{{ t('exam.reportedAt') }}：{{ dateTime(r.reportedAt) }}</span>
              <span>{{ t('exam.reportNo') }}：{{ r.reportNo }}</span>
              <el-tag v-if="r.revision > 1" size="small" type="warning">{{ t('exam.revision', { n: r.revision }) }}</el-tag>
            </div>
          </div>
        </template>
      </template>
    </div>
    <template #footer>
      <el-button @click="show = false">{{ t('common.close') }}</el-button>
      <el-button v-if="d && r && !r.withdrawn" type="primary" data-test="print-report" @click="printReport(d)">{{ t('exam.printReport') }}</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.mt { margin-top: 10px; }
.times { display: flex; flex-wrap: wrap; gap: 4px 16px; margin-top: 8px; color: var(--el-text-color-secondary); font-size: 12px; }
.grp { font-weight: 600; margin-bottom: 4px; }
.sec { font-weight: 600; margin: 10px 0 4px; }
.txt { white-space: pre-wrap; line-height: 1.7; padding: 6px 10px; background: var(--el-fill-color-lighter); border-radius: 4px; }
.imp { font-weight: 600; }
.red { color: var(--el-color-danger); }
.foot { display: flex; flex-wrap: wrap; gap: 6px 18px; margin-top: 10px; font-size: 13px; align-items: center; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.withdrawn { opacity: 0.5; text-decoration: line-through; }
:deep(.abn) { color: var(--el-color-danger); }
:deep(.crit) { color: var(--el-color-danger); background: var(--el-color-danger-light-9) !important; font-weight: 600; }
:deep(.crit td) { background: var(--el-color-danger-light-9) !important; }
.flag { font-weight: 700; }
</style>
