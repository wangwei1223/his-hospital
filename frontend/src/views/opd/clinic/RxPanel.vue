<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { clinicApi } from '@/api'
import type { CatalogRow, ClinicWorkspace, RxForm, RxKind, RxVO } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import RxEditor from './RxEditor.vue'
import { num, useClinic } from './useClinic'

/** 本次就诊的处方：草稿可改可删，已签发未缴费可作废，签发后打印处方笺。 */
const props = defineProps<{ ws: ClinicWorkspace; freqs: CatalogRow[]; editable: boolean }>()
const emit = defineEmits<{ changed: [] }>()
const { t } = useI18n()
const { enumLabel, dictLabel, dateTime } = useFormat()
const { ln } = useLocaleName()
const { usage, printRx, alertText, ALERT_TAG } = useClinic()
const editor = ref<InstanceType<typeof RxEditor>>()

const hasMain = computed(() => props.ws.diagnoses.some((d) => d.main))
const freqName = (c?: string | null) => { const f = props.freqs.find((x) => x.code === c); return f ? ln(f) : (c ?? '') }

function create(kind: RxKind, preset?: Partial<RxForm>) {
  if (!hasMain.value) return ElMessage.warning(t('clinic.diagnosisFirst'))
  editor.value?.open(kind, undefined, preset)
}
defineExpose({ create })

async function remove(rx: RxVO) {
  await ElMessageBox.confirm(t('clinic.deleteConfirm'), t('common.confirmTitle'), { type: 'warning' })
  await clinicApi.deleteRx(rx.id)
  ElMessage.success(t('clinic.rxDeleted'))
  emit('changed')
}
async function cancel(rx: RxVO) {
  const { value } = await ElMessageBox.prompt(t('clinic.voidReason'), t('clinic.voidRx'), {
    inputValidator: (v: string) => !!v?.trim() || t('common.required', { field: t('clinic.voidReason') }),
  })
  await clinicApi.cancelRx(rx.id, value.trim())
  ElMessage.success(t('common.operationDone'))
  emit('changed')
}
const nameIn = (rx: RxVO) => (code: string) => { const i = rx.items.find((x) => x.drugCode === code); return i ? ln({ name: i.drugName, nameEn: i.drugNameEn ?? undefined }) : undefined }
const STATUS_TAG = { DRAFT: 'warning', SUBMITTED: 'success', CANCELLED: 'info' } as const
const PAY_TAG: Record<string, 'success' | 'warning' | 'info'> = { PAID: 'success', UNPAID: 'warning', PARTIAL: 'warning', REFUNDED: 'info', CANCELLED: 'info' }
/** 药房状态：待审方 / 审核通过 / 审方退回 / 已发药 / 已退药 / 已过期 / 已退费（医生作废的不显示）。 */
function pharmKey(rx: RxVO): string | null {
  const p = rx.pharmacy
  if (!p || rx.status !== 'SUBMITTED') return null
  if (p.reviewStatus === 'REJECTED') return 'REJECTED'
  if (p.status === 'CLOSED') return p.closeReason === 'CANCELLED' ? null : (p.closeReason ?? null)
  if (p.status === 'DISPENSED') return 'DISPENSED'
  return p.reviewStatus
}
const PHARM_TAG: Record<string, 'success' | 'warning' | 'info' | 'danger' | 'primary'> = {
  PENDING: 'warning', APPROVED: 'primary', REJECTED: 'danger', DISPENSED: 'success', RETURNED: 'info', EXPIRED: 'info', REFUNDED: 'info',
}
/** 退回或过期且未缴费的处方：作废后按原处方内容重开一张草稿。 */
const reopenable = (rx: RxVO) => props.editable && rx.status === 'SUBMITTED' && ['REJECTED', 'EXPIRED'].includes(pharmKey(rx) ?? '')
  && rx.payStatus !== 'PAID' && rx.payStatus !== 'PARTIAL'
async function reopen(rx: RxVO) {
  const { value } = await ElMessageBox.prompt(t('clinic.voidReason'), t('clinic.voidAndReopen'), {
    inputValue: t('clinic.reopenReason'),
    inputValidator: (v: string) => !!v?.trim() || t('common.required', { field: t('clinic.voidReason') }),
  })
  await clinicApi.cancelRx(rx.id, value.trim())
  emit('changed')
  editor.value?.open(rx.rxKind, { ...rx, id: '' })
}
const itemText = (rx: RxVO, i: RxVO['items'][number]) => (rx.rxKind === 'HERBAL'
  ? [`${num(i.dose)}${i.doseUnit ?? ''}`, dictLabel('DECOCT_METHOD', i.decoctMethod)].filter(Boolean).join(' ')
  : usage(i, freqName))
</script>

<template>
  <div data-test="rx-panel">
    <div v-if="editable" class="row">
      <el-button type="primary" icon="Plus" data-test="new-western" @click="create('WESTERN')">{{ t('clinic.newWestern') }}</el-button>
      <el-button type="primary" plain icon="Plus" data-test="new-herbal" @click="create('HERBAL')">{{ t('clinic.newHerbal') }}</el-button>
      <span v-if="!hasMain" class="muted">{{ t('clinic.diagnosisFirst') }}</span>
    </div>
    <el-empty v-if="!ws.prescriptions.length" :description="t('clinic.noRx')" :image-size="60" />
    <div v-for="rx in ws.prescriptions" :key="rx.id" class="rx" :class="rx.status" data-test="rx-card">
      <div class="rx-head">
        <b>{{ enumLabel('rxKind', rx.rxKind) }}</b>
        <el-tag v-if="rx.rxKind === 'WESTERN'" size="small" type="info">{{ enumLabel('rxType', rx.rxType) }}</el-tag>
        <el-tag size="small" :type="STATUS_TAG[rx.status]" data-test="rx-status">{{ enumLabel('rxStatus', rx.status) }}</el-tag>
        <el-tag v-if="rx.status === 'SUBMITTED' && rx.payStatus" size="small" :type="PAY_TAG[rx.payStatus]">{{ enumLabel('chargeStatus', rx.payStatus) }}</el-tag>
        <el-tag v-if="pharmKey(rx)" size="small" effect="plain" :type="PHARM_TAG[pharmKey(rx)!]" data-test="rx-pharm">{{ enumLabel('pharmStatus', pharmKey(rx)!) }}</el-tag>
        <span class="muted">{{ rx.rxNo }} · {{ rx.doctorName }} · {{ dateTime(rx.submittedAt ?? rx.createdAt) }}</span>
        <span class="grow" />
        <b>{{ t('clinic.total', { amount: Number(rx.totalAmount).toFixed(2) }) }}</b>
        <template v-if="rx.status === 'DRAFT' && editable">
          <el-button link type="primary" data-test="rx-edit" @click="editor?.open(rx.rxKind, rx)">{{ t('clinic.editRx') }}</el-button>
          <el-button link type="danger" data-test="rx-delete" @click="remove(rx)">{{ t('clinic.deleteDraft') }}</el-button>
        </template>
        <template v-if="rx.status === 'SUBMITTED'">
          <el-button link type="primary" data-test="rx-print" @click="printRx(ws, rx, freqName)">{{ t('clinic.print') }}</el-button>
          <el-button v-if="reopenable(rx)" link type="warning" data-test="rx-reopen" @click="reopen(rx)">{{ t('clinic.voidAndReopen') }}</el-button>
          <el-button v-else-if="editable && rx.payStatus === 'UNPAID'" link type="danger" data-test="rx-cancel" @click="cancel(rx)">{{ t('clinic.voidRx') }}</el-button>
        </template>
      </div>
      <div v-if="rx.rxKind === 'HERBAL'" class="herb">
        <span v-for="i in rx.items" :key="i.sortNo" class="herb-item">{{ ln({ name: i.drugName, nameEn: i.drugNameEn ?? undefined }) }} {{ itemText(rx, i) }}</span>
        <div class="muted">
          {{ enumLabel('drugCategory', rx.herbForm) }} · {{ rx.herbDoses }}{{ t('clinic.herbDosesUnit') }} · {{ enumLabel('decoction', rx.decoction) }}
          · {{ freqName(rx.herbFrequency) }} · {{ rx.herbUsage }}
        </div>
      </div>
      <table v-else class="items">
        <tr v-for="i in rx.items" :key="i.sortNo">
          <td class="grp">{{ i.groupNo ?? '' }}</td>
          <td>{{ ln({ name: i.drugName, nameEn: i.drugNameEn ?? undefined }) }} <span class="muted">{{ i.spec }}</span>
            <el-tag v-if="i.skinTest" size="small" type="danger">{{ t('clinic.skinTest') }}</el-tag></td>
          <td>{{ itemText(rx, i) }}</td>
          <td class="r">{{ num(i.qty) }}{{ i.unit }}</td>
          <td class="r">{{ Number(i.amount).toFixed(2) }}</td>
        </tr>
      </table>
      <div v-if="rx.alerts.length && rx.status !== 'DRAFT'" class="alerts">
        <div v-for="a in rx.alerts" :key="a.key" class="alert">
          <el-tag :type="ALERT_TAG[a.level]" size="small">{{ enumLabel('alertLevel', a.level) }}</el-tag>
          <span>{{ alertText(a, nameIn(rx)) }}</span>
          <span v-if="a.reason" class="reason">{{ t('clinic.doctorReason', { reason: a.reason }) }}</span>
        </div>
      </div>
      <div v-if="pharmKey(rx) === 'REJECTED'" class="reject" data-test="rx-reject">
        {{ t('clinic.pharmRejected', { name: rx.pharmacy?.reviewerName ?? '', reason: rx.pharmacy?.reviewComment ?? '' }) }}
      </div>
      <div v-if="rx.status === 'CANCELLED'" class="muted">{{ t('clinic.voidReason') }}：{{ rx.cancelReason }}</div>
    </div>
    <RxEditor ref="editor" :ws="ws" :freqs="freqs" @saved="emit('changed')" />
  </div>
</template>

<style scoped>
.row { display: flex; gap: 8px; align-items: center; margin-bottom: 10px; }
.grow { flex: 1; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.rx { border: 1px solid var(--el-border-color-lighter); border-radius: 6px; padding: 8px 12px; margin-bottom: 10px; }
.rx.CANCELLED { opacity: 0.6; }
.rx.DRAFT { border-style: dashed; }
.rx-head { display: flex; gap: 8px; align-items: center; margin-bottom: 6px; }
.items { width: 100%; border-collapse: collapse; font-size: 13px; }
.items td { padding: 3px 6px; border-top: 1px solid var(--el-border-color-extra-light); }
.items .grp { width: 20px; color: var(--el-color-primary); }
.items .r { text-align: right; white-space: nowrap; }
.herb { font-size: 13px; }
.herb-item { display: inline-block; min-width: 150px; margin: 2px 12px 2px 0; }
.alerts { margin-top: 6px; }
.alert { display: flex; gap: 6px; align-items: center; font-size: 12px; margin: 2px 0; }
.reason { color: var(--el-color-primary); }
.reject { color: var(--el-color-danger); font-size: 12px; margin-top: 4px; }
</style>
