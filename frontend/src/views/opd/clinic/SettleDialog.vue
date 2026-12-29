<script setup lang="ts">
import { computed, nextTick, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { billingApi } from '@/api'
import type { Patient, PendingCharge, PendingSource, PendingVisit, SettlementVO } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import PaymentDialog from '../PaymentDialog.vue'
import { money, useBilling } from '@/views/billing/useBilling'

/** 诊间结算：医生在诊室为本次就诊收费（扫付款码 / 患者扫码 / 现金），收费后自动开票、打印费用清单。不能打折，退费到收费处办理。 */
interface Row extends PendingCharge { source: PendingSource }
const emit = defineEmits<{ paid: [] }>()
const { t } = useI18n()
const { enumLabel } = useFormat()
const { printCharge } = useBilling()

const visible = ref(false)
const busy = ref(false)
const patient = ref<Patient>()
const visitId = ref('')
const group = ref<PendingVisit>()
const settleType = ref<'SELF' | 'INSURANCE'>('SELF')
const picked = ref<Row[]>([])
const table = ref<{ toggleRowSelection: (r: Row, v: boolean) => void }>()
const pay = ref<InstanceType<typeof PaymentDialog>>()

const rows = computed<Row[]>(() => group.value?.sources.flatMap((s) => s.charges.map((c) => ({ ...c, source: s }))) ?? [])
const pickedTotal = computed(() => picked.value.reduce((a, c) => a + Number(c.amount), 0))

async function open(p: Patient, vid: string) {
  patient.value = p
  visitId.value = vid
  group.value = undefined
  visible.value = true
  await load()
}
async function load() {
  group.value = (await billingApi.pending(patient.value!.id, visitId.value))[0]
  settleType.value = group.value?.settleType ?? 'SELF'
  nextTick(() => rows.value.filter((r) => !r.source.blocked).forEach((r) => table.value?.toggleRowSelection(r, true)))
}
const sourceLabel = (s: PendingSource) => `${s.sourceType === 'RX' ? enumLabel('rxKind', s.kind) : enumLabel('requestType', s.kind)} ${s.no ?? ''}`
const title = () => `${patient.value?.name ?? ''} · ${t('charge.pointOfCare')}`

async function collect() {
  if (!picked.value.length) { ElMessage.warning(t('charge.selectItems')); return }
  busy.value = true
  try {
    const s = await billingApi.create({ patientId: patient.value!.id, visitId: visitId.value, chargeIds: picked.value.map((r) => r.id), settleType: settleType.value })
    pay.value?.open(s.id, title())
  } finally { busy.value = false }
}
const resume = (id: string) => pay.value?.open(id, title())
async function cancelBill(id: string) { await billingApi.cancel(id); ElMessage.success(t('common.operationDone')); load() }

async function onPaid(s: SettlementVO) {
  const full = await billingApi.get(s.id)
  if (patient.value) printCharge(full, patient.value).catch(() => undefined)
  emit('paid')
}
async function onPayCancel(s: SettlementVO) { await billingApi.cancel(s.id); load() }
async function onPayClosed() {
  await load()
  if (!rows.value.length && !group.value?.pendingSettlementIds.length) visible.value = false
}

defineExpose({ open })
</script>

<template>
  <el-dialog v-model="visible" :title="title()" width="760px" :close-on-click-modal="false" data-test="settle-dialog">
    <el-alert v-for="id in group?.pendingSettlementIds ?? []" :key="id" type="warning" :closable="false" show-icon style="margin-bottom: 8px">
      <template #title>
        {{ t('charge.pendingBillShort') }}
        <el-button size="small" type="primary" link @click="resume(id)">{{ t('charge.resume') }}</el-button>
        <el-button size="small" type="danger" link @click="cancelBill(id)">{{ t('charge.cancelBill') }}</el-button>
      </template>
    </el-alert>
    <el-empty v-if="!rows.length" :image-size="60" :description="t('charge.nothingPending')" />
    <el-table v-else ref="table" :data="rows" size="small" border row-key="id" max-height="360" @selection-change="(v: Row[]) => (picked = v)">
      <el-table-column type="selection" width="40" :selectable="(r: Row) => !r.source.blocked" />
      <el-table-column :label="t('charge.source')" width="210">
        <template #default="{ row }">
          {{ sourceLabel(row.source) }}
          <el-tag v-if="row.source.blocked" size="small" type="warning" data-test="settle-blocked">{{ enumLabel('payBlock', row.source.blocked) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column :label="t('billing.item')" min-width="180"><template #default="{ row }">{{ row.itemName }} <span class="hint">{{ row.spec }}</span></template></el-table-column>
      <el-table-column :label="t('billing.qty')" width="90" align="right"><template #default="{ row }">{{ row.qty }} {{ row.unit }}</template></el-table-column>
      <el-table-column :label="t('billing.amount')" width="90" align="right"><template #default="{ row }">{{ money(row.amount) }}</template></el-table-column>
    </el-table>
    <template #footer>
      <div class="footer">
        <span>{{ t('charge.selected', { n: picked.length }) }}</span>
        <span class="total">{{ money(pickedTotal) }}</span>
        <span class="grow" />
        <el-select v-model="settleType" style="width: 110px">
          <el-option value="SELF" :label="enumLabel('settleType', 'SELF')" />
          <el-option value="INSURANCE" :label="enumLabel('settleType', 'INSURANCE')" :disabled="group?.settleType !== 'INSURANCE'" />
        </el-select>
        <el-button @click="visible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="busy" :disabled="!picked.length" data-test="settle-collect" @click="collect">{{ t('charge.collect') }}</el-button>
      </div>
    </template>
    <PaymentDialog ref="pay" @paid="onPaid" @cancel="onPayCancel" @closed="onPayClosed" />
  </el-dialog>
</template>

<style scoped>
.hint { color: var(--el-text-color-secondary); font-size: 12px; }
.footer { display: flex; align-items: center; gap: 8px; }
.total { font-size: 18px; font-weight: 600; color: var(--el-color-danger); }
.grow { flex: 1; }
</style>
