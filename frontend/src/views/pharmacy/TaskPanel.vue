<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import type { PharmTaskDetail, RxItemVO } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { money } from '@/views/billing/useBilling'
import { num, useClinic } from '@/views/opd/clinic/useClinic'
import { ITEM_TAG, PAY_TAG, REVIEW_TAG, TASK_TAG, qtyText } from './usePharmacy'
import LotUseText from './LotUseText.vue'

/** 处方详情（审方 / 发药共用）：患者与过敏史、诊断、药品明细与缴费状态、开方时的用药提示与医生理由、审核与发药记录、退药记录。 */
const props = defineProps<{ d: PharmTaskDetail }>()
const { t } = useI18n()
const { enumLabel, dictLabel, dateTime, age } = useFormat()
const { ln } = useLocaleName()
const { usage, alertText, ALERT_TAG } = useClinic()

const p = computed(() => props.d.patient.patient)
const rxItem = (id: string): RxItemVO | undefined => props.d.rx.items.find((x) => x.id === id)
const herbal = computed(() => props.d.rx.rxKind === 'HERBAL')
const nameOf = (code: string) => { const i = props.d.rx.items.find((x) => x.drugCode === code); return i ? ln({ name: i.drugName, nameEn: i.drugNameEn ?? undefined }) : undefined }
const itemUsage = (id: string) => {
  const i = rxItem(id)
  if (!i) return ''
  return herbal.value ? [`${num(i.dose)}${i.doseUnit ?? 'g'}`, dictLabel('DECOCT_METHOD', i.decoctMethod)].filter(Boolean).join(' ') : usage(i, (c) => c ?? '')
}
</script>

<template>
  <div class="panel" data-test="task-panel">
    <div class="head">
      <b class="no">{{ d.task.rxNo }}</b>
      <el-tag size="small" type="info">{{ enumLabel('rxKind', d.task.rxKind) }}</el-tag>
      <el-tag size="small" :type="REVIEW_TAG[d.task.reviewStatus]" data-test="task-review">{{ t('pharmacy.reviewTag', { s: enumLabel('reviewStatus', d.task.reviewStatus) }) }}</el-tag>
      <el-tag size="small" :type="TASK_TAG[d.task.status]" data-test="task-status">
        {{ enumLabel('taskStatus', d.task.status) }}<template v-if="d.task.closeReason"> · {{ enumLabel('closeReason', d.task.closeReason) }}</template>
      </el-tag>
      <el-tag size="small" :type="PAY_TAG[d.task.payState]">{{ enumLabel('payState', d.task.payState) }}</el-tag>
      <el-tag v-if="d.task.expired" size="small" type="danger">{{ t('pharmacy.expired') }}</el-tag>
      <span class="grow" />
      <b>{{ money(d.task.amount) }}</b>
    </div>
    <div class="patient">
      <b class="pname">{{ p.name }}</b>
      <span>{{ dictLabel('GENDER', p.genderCode) }} {{ age(p.age) }}</span>
      <span class="muted">{{ p.patientNo }}</span>
      <span class="muted">{{ ln({ name: d.task.deptName ?? '', nameEn: d.task.deptNameEn ?? undefined }) }} · {{ d.task.doctorName }} · {{ dateTime(d.rx.submittedAt ?? d.task.createdAt) }}</span>
    </div>
    <div class="line">
      <span class="lbl">{{ t('pharmacy.allergies') }}</span>
      <template v-if="d.patient.allergies.length">
        <el-tag v-for="a in d.patient.allergies" :key="a.id" type="danger" size="small" effect="dark" data-test="task-allergy">
          {{ a.allergenName }}<template v-if="a.reaction"> · {{ a.reaction }}</template>
        </el-tag>
      </template>
      <span v-else class="muted">{{ p.allergyStatus === 'NONE' ? t('pharmacy.noAllergy') : t('pharmacy.allergyUnknown') }}</span>
    </div>
    <div class="line"><span class="lbl">{{ t('pharmacy.diagnosis') }}</span><span>{{ d.rx.diagnosisText }}</span></div>
    <div v-if="herbal" class="line herb" data-test="task-herb">
      <span class="lbl">{{ enumLabel('drugCategory', d.rx.herbForm) }}</span>
      <b>{{ t('pharmacy.herbInfo', { doses: d.rx.herbDoses, decoction: enumLabel('decoction', d.rx.decoction), freq: d.rx.herbFrequency ?? '', usage: d.rx.herbUsage ?? '' }) }}</b>
    </div>

    <el-table :data="d.items" size="small" border row-key="id" data-test="task-items">
      <el-table-column type="index" width="40" />
      <el-table-column :label="t('pharmacy.item')" min-width="170">
        <template #default="{ row }">{{ ln({ name: row.drugName, nameEn: rxItem(row.rxItemId)?.drugNameEn ?? undefined }) }} <span class="muted">{{ row.spec }}</span></template>
      </el-table-column>
      <el-table-column :label="herbal ? t('pharmacy.perDose') : t('pharmacy.usage')" min-width="150">
        <template #default="{ row }">{{ itemUsage(row.rxItemId) }}</template>
      </el-table-column>
      <el-table-column :label="t('pharmacy.qty')" width="130" align="right">
        <template #default="{ row }"><b>{{ qtyText(row.qty, row.unit, rxItem(row.rxItemId)?.packQty, rxItem(row.rxItemId)?.packUnit) }}</b></template>
      </el-table-column>
      <el-table-column v-if="d.items.some((i) => i.lots?.length)" :label="t('pharmacy.batchNo')" min-width="140">
        <template #default="{ row }"><LotUseText :lots="row.lots" :unit="row.unit" /></template>
      </el-table-column>
      <el-table-column :label="t('pharmacy.charge')" width="120">
        <template #default="{ row }">
          <span>{{ enumLabel('chargeStatus', row.chargeStatus) }}</span>
          <el-tag v-if="row.refunding" size="small" type="warning">{{ t('pharmacy.refunding') }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column :label="t('pharmacy.itemStatus')" width="110">
        <template #default="{ row }"><el-tag size="small" :type="ITEM_TAG[row.status]">{{ enumLabel('taskItemStatus', row.status) }}</el-tag></template>
      </el-table-column>
    </el-table>

    <div v-if="d.rx.alerts.length" class="alerts">
      <div class="lbl">{{ t('pharmacy.doctorAlerts') }}</div>
      <div v-for="a in d.rx.alerts" :key="a.key" class="alert">
        <el-tag :type="ALERT_TAG[a.level]" size="small">{{ enumLabel('alertLevel', a.level) }}</el-tag>
        <span>{{ alertText(a, nameOf) }}</span>
        <span v-if="a.reason" class="reason">{{ t('pharmacy.doctorReason', { reason: a.reason }) }}</span>
      </div>
    </div>

    <div class="trail">
      <span v-if="d.task.reviewerName">{{ t('pharmacy.reviewer') }}：{{ d.task.reviewerName }} {{ dateTime(d.task.reviewedAt) }}
        <template v-if="d.task.reviewComment">（{{ d.task.reviewComment }}）</template></span>
      <span v-if="d.task.preparedName">{{ t('pharmacy.preparer') }}：{{ d.task.preparedName }} {{ dateTime(d.task.preparedAt) }}</span>
      <span v-if="d.task.dispensedName">{{ t('pharmacy.dispenser') }}：{{ d.task.dispensedName }} {{ dateTime(d.task.dispensedAt) }}</span>
    </div>

    <div v-if="d.returns.length" class="returns" data-test="task-returns">
      <div class="lbl">{{ t('pharmacy.returns') }}</div>
      <div v-for="r in d.returns" :key="r.id" class="ret">
        <b>{{ r.returnNo }}</b> · {{ r.reason }} · {{ money(r.amount) }} · {{ r.operatorName }} {{ dateTime(r.createdAt) }}
        <span class="muted">{{ t('pharmacy.refundReqs') }} {{ r.refundRequestIds.length }}</span>
      </div>
    </div>
  </div>
</template>

<style scoped>
.panel { display: flex; flex-direction: column; gap: 8px; }
.head, .patient, .line, .trail { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
.no { font-size: 16px; }
.pname { font-size: 16px; }
.grow { flex: 1; }
.lbl { color: var(--el-text-color-secondary); font-size: 12px; min-width: 56px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.herb b { color: var(--el-color-primary); }
.alerts, .returns { padding: 6px 10px; background: var(--el-fill-color-light); border-radius: 4px; }
.alert, .ret { display: flex; gap: 6px; align-items: center; font-size: 12px; margin: 3px 0; flex-wrap: wrap; }
.reason { color: var(--el-color-primary); }
.trail { font-size: 12px; color: var(--el-text-color-regular); gap: 16px; }
</style>
