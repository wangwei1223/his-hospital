<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { clinicApi } from '@/api'
import type { CatalogRow, HistoryVisit, RxForm, RxVO } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import ReportDialog from '@/views/exam/ReportDialog.vue'
import { num, useClinic } from './useClinic'

/** 历次就诊（OPD-05）：诊断、处方、申请；可把以前的处方复制到本次再修改。 */
const props = defineProps<{ visitId: string; freqs: CatalogRow[]; editable: boolean }>()
const emit = defineEmits<{ copy: [kind: RxVO['rxKind'], preset: Partial<RxForm>] }>()
const { t } = useI18n()
const { enumLabel, dictLabel, date } = useFormat()
const { ln } = useLocaleName()
const { usage } = useClinic()
const list = ref<HistoryVisit[]>([])
const report = ref<InstanceType<typeof ReportDialog>>()
const loading = ref(false)

async function load() {
  loading.value = true
  try { list.value = await clinicApi.history(props.visitId) } finally { loading.value = false }
}
onMounted(load)
watch(() => props.visitId, load)

const freqName = (c?: string | null) => { const f = props.freqs.find((x) => x.code === c); return f ? ln(f) : (c ?? '') }
function copy(rx: RxVO) {
  emit('copy', rx.rxKind, {
    herbForm: rx.herbForm, herbDoses: rx.herbDoses, decoction: rx.decoction, herbFrequency: rx.herbFrequency, herbUsage: rx.herbUsage,
    items: rx.items.map((i) => ({ drugCode: i.drugCode, dose: Number(i.dose), route: i.route, frequency: i.frequency, days: i.days,
      groupNo: i.groupNo, decoctMethod: i.decoctMethod, remark: i.remark })),
  })
}
const diagText = (h: HistoryVisit) => h.diagnoses.map((d) => ln(d) + (d.suspected ? '？' : '')).join('；')
</script>

<template>
  <div v-loading="loading" data-test="history">
    <el-empty v-if="!loading && !list.length" :description="t('clinic.noHistory')" :image-size="60" />
    <el-timeline>
      <el-timeline-item v-for="h in list" :key="h.visit.visitId" :timestamp="date(h.visit.visitDate)" placement="top">
        <div class="card">
          <div class="head">
            <b>{{ ln({ name: h.visit.deptName, nameEn: h.visit.deptNameEn ?? undefined }) }}</b>
            <span>{{ h.visit.doctorName ? ln({ name: h.visit.doctorName, nameEn: h.visit.doctorNameEn ?? undefined }) : '' }}</span>
            <el-tag size="small" type="info">{{ enumLabel('visitStatus', h.visit.status) }}</el-tag>
            <span class="muted">{{ h.visit.visitNo }}</span>
          </div>
          <div v-if="h.diagnoses.length"><span class="lbl">{{ t('clinic.diagnoses') }}：</span>{{ diagText(h) }}</div>
          <div v-for="rx in h.prescriptions.filter((r) => r.status === 'SUBMITTED')" :key="rx.id" class="rx">
            <span class="lbl">{{ enumLabel('rxKind', rx.rxKind) }}：</span>
            <template v-if="rx.rxKind === 'HERBAL'">
              {{ rx.items.map((i) => `${ln({ name: i.drugName, nameEn: i.drugNameEn ?? undefined })} ${num(i.dose)}${i.doseUnit ?? ''}`).join('、') }}
              · {{ rx.herbDoses }}{{ t('clinic.herbDosesUnit') }}
            </template>
            <template v-else>
              {{ rx.items.map((i) => `${ln({ name: i.drugName, nameEn: i.drugNameEn ?? undefined })} ${usage(i, freqName)}`).join('；') }}
            </template>
            <el-button v-if="editable" link type="primary" size="small" data-test="copy-rx" @click="copy(rx)">{{ t('clinic.copyRx') }}</el-button>
          </div>
          <div v-for="r in h.requests.filter((x) => x.status === 'SUBMITTED')" :key="r.id">
            <span class="lbl">{{ enumLabel('requestType', r.requestType) }}：</span>
            {{ r.items.map((i) => ln({ name: i.itemName, nameEn: i.itemNameEn ?? undefined })).join('、') }}
            <span class="muted">{{ dictLabel('SPECIMEN', r.specimen) }}</span>
            <el-button v-if="r.exam?.status === 'REPORTED'" link :type="r.exam.abnormal ? 'danger' : 'primary'" size="small" data-test="history-report"
                       @click="report?.open(r.exam.orderId, visitId)">{{ t('exam.report') }}<template v-if="r.exam.critical">（{{ t('exam.critical') }}）</template></el-button>
          </div>
          <div v-if="h.emrStatus" class="muted">{{ t(h.emrStatus === 'SUBMITTED' ? 'clinic.emrSubmitted' : 'clinic.emrDraft') }}</div>
        </div>
      </el-timeline-item>
    </el-timeline>
    <ReportDialog ref="report" />
  </div>
</template>

<style scoped>
.card { font-size: 13px; line-height: 1.8; }
.head { display: flex; gap: 8px; align-items: center; }
.lbl { color: var(--el-text-color-secondary); }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
</style>
