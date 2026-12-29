<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { catalogApi, clinicApi } from '@/api'
import type { CatalogRow, ClinicWorkspace, RequestVO } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import ReportDialog from '@/views/exam/ReportDialog.vue'
import { EXAM_TAG, useExam } from '@/views/exam/useExam'
import OrderSetButton from './OrderSetButton.vue'
import SaveSetDialog from './SaveSetDialog.vue'
import { num, useClinic } from './useClinic'

/** 检查检验申请（OPD-09）/ 治疗处置（OPD-10）：选项目 → 按类别、执行科室、标本自动分单 → 打印申请单（申请号条码）。 */
const props = defineProps<{ ws: ClinicWorkspace; types: string[]; editable: boolean }>()
const emit = defineEmits<{ changed: [] }>()
const { t } = useI18n()
const { enumLabel, dictLabel, dateTime } = useFormat()
const { ln } = useLocaleName()
const { printRequest } = useClinic()
const { statusText } = useExam()
const report = ref<InstanceType<typeof ReportDialog>>()
/** 执行状态：已缴费后才有意义（未缴费的仍显示缴费状态）。 */
const showExam = (r: RequestVO) => r.status === 'SUBMITTED' && r.exam && r.exam.status !== 'NEW' && r.exam.status !== 'CANCELLED'

interface Line { code: string; name: string; type: string; price?: number | null; qty: number }
const options = ref<CatalogRow[]>([])
const searching = ref(false)
const cart = ref<Line[]>([])
const note = ref('')
const busy = ref(false)

const list = computed(() => props.ws.requests.filter((r) => props.types.includes(r.requestType)))

async function search(q: string) {
  if (!q?.trim()) return
  searching.value = true
  try {
    const parts = await Promise.all(props.types.map((rt) => catalogApi('items').options({ keyword: q.trim(), limit: 15, requestType: rt })))
    options.value = parts.flat()
  } finally { searching.value = false }
}
function add(code: string) {
  const it = options.value.find((o) => o.code === code)
  if (!it || cart.value.some((l) => l.code === code)) return
  cart.value.push({ code, name: ln(it), type: it.requestType as string, price: it.currentPrice, qty: 1 })
}
/** 组套只存编码：逐个按编码查出名称。 */
async function onSet(content: string) {
  const items = JSON.parse(content) as { itemCode: string; qty?: number }[]
  for (const i of items) {
    if (cart.value.some((l) => l.code === i.itemCode)) continue
    const it = (await catalogApi('items').options({ keyword: i.itemCode, limit: 5 })).find((o) => o.code === i.itemCode)
    if (it) cart.value.push({ code: it.code!, name: ln(it), type: it.requestType as string, price: it.currentPrice, qty: i.qty ?? 1 })
  }
}
const saveSet = ref<InstanceType<typeof SaveSetDialog>>()
function openSaveSet() {
  if (!cart.value.length) return ElMessage.warning(t('clinic.selectItems'))
  saveSet.value?.open('REQUEST', JSON.stringify(cart.value.map((l) => ({ itemCode: l.code, qty: l.qty }))))
}

async function submit() {
  if (!cart.value.length) return ElMessage.warning(t('clinic.selectItems'))
  busy.value = true
  try {
    const created = await clinicApi.createRequests(props.ws.visit.id, { items: cart.value.map((l) => ({ itemCode: l.code, qty: l.qty })), clinicalNote: note.value.trim() || undefined })
    ElMessage.success(t('clinic.requestCreated', { n: created.length }))
    cart.value = []
    note.value = ''
    emit('changed')
  } finally { busy.value = false }
}
async function cancel(r: RequestVO) {
  const { value } = await ElMessageBox.prompt(t('clinic.voidReason'), t('clinic.voidRx'), {
    inputValidator: (v: string) => !!v?.trim() || t('common.required', { field: t('clinic.voidReason') }),
  })
  await clinicApi.cancelRequest(r.id, value.trim())
  ElMessage.success(t('common.operationDone'))
  emit('changed')
}
const PAY_TAG: Record<string, 'success' | 'warning' | 'info' | 'danger'> = { PAID: 'success', UNPAID: 'warning', PARTIAL: 'warning', REFUNDED: 'info', CANCELLED: 'info' }
</script>

<template>
  <div>
    <div v-if="editable" class="new" data-test="req-new">
      <div class="row">
        <el-select :model-value="undefined" filterable remote :remote-method="search" :loading="searching" :placeholder="t('clinic.searchItem')"
                   style="width: 360px" data-test="item-search" @change="add">
          <el-option v-for="o in options" :key="o.code" :value="o.code!" :label="ln(o)">
            <span>{{ ln(o) }}</span>
            <span class="muted"> {{ enumLabel('requestType', o.requestType as string) }}<template v-if="o.currentPrice != null"> · {{ Number(o.currentPrice).toFixed(2) }}</template></span>
          </el-option>
        </el-select>
        <OrderSetButton kind="REQUEST" @apply="onSet" />
        <el-button size="small" @click="openSaveSet">{{ t('clinic.saveAsSet') }}</el-button>
      </div>
      <el-table v-if="cart.length" :data="cart" size="small" border style="margin-top: 8px" data-test="req-cart">
        <el-table-column :label="t('clinic.items')" prop="name" min-width="200" />
        <el-table-column :label="t('catalog.requestType')" width="90"><template #default="{ row }">{{ enumLabel('requestType', row.type) }}</template></el-table-column>
        <el-table-column :label="t('clinic.qty')" width="110">
          <template #default="{ row }"><el-input-number v-model="row.qty" :min="1" :max="99" size="small" style="width: 90px" /></template>
        </el-table-column>
        <el-table-column width="50">
          <template #default="{ $index }"><el-button link type="danger" icon="Delete" @click="cart.splice($index, 1)" /></template>
        </el-table-column>
      </el-table>
      <div class="row" style="margin-top: 8px">
        <el-input v-model="note" :placeholder="t('clinic.clinicalNote')" maxlength="500" style="flex: 1" data-test="clinical-note" />
        <el-button type="primary" :loading="busy" :disabled="!cart.length" data-test="req-submit" @click="submit">{{ t('clinic.submitRequest') }}</el-button>
      </div>
    </div>

    <el-table :data="list" size="small" style="margin-top: 12px" :empty-text="t('clinic.noRequest')" data-test="req-list">
      <el-table-column :label="t('clinic.reqNo')" prop="reqNo" width="125" />
      <el-table-column :label="t('catalog.requestType')" width="85"><template #default="{ row }">{{ enumLabel('requestType', row.requestType) }}</template></el-table-column>
      <el-table-column :label="t('clinic.items')" min-width="170">
        <template #default="{ row }">{{ row.items.map((i: RequestVO['items'][number]) => ln({ name: i.itemName, nameEn: i.itemNameEn ?? undefined }) + (Number(i.qty) > 1 ? ` ×${num(i.qty)}` : '')).join('、') }}</template>
      </el-table-column>
      <el-table-column :label="t('clinic.execDept')" width="95">
        <template #default="{ row }">{{ row.execDeptName ? ln({ name: row.execDeptName, nameEn: row.execDeptNameEn }) : '' }}</template>
      </el-table-column>
      <el-table-column :label="t('clinic.specimen')" width="75"><template #default="{ row }">{{ dictLabel('SPECIMEN', row.specimen) }}</template></el-table-column>
      <el-table-column :label="t('clinic.amount')" width="80" align="right"><template #default="{ row }">{{ Number(row.totalAmount).toFixed(2) }}</template></el-table-column>
      <el-table-column :label="t('clinic.status')" width="190">
        <template #default="{ row }">
          <el-tag v-if="!showExam(row)" size="small" :type="row.status === 'CANCELLED' ? 'info' : 'primary'">{{ enumLabel('requestStatus', row.status) }}</el-tag>
          <el-tag v-if="row.status !== 'CANCELLED' && row.payStatus && !showExam(row)" size="small" :type="PAY_TAG[row.payStatus]" style="margin-left: 4px">{{ enumLabel('chargeStatus', row.payStatus) }}</el-tag>
          <template v-if="showExam(row)">
            <el-tag size="small" :type="EXAM_TAG[row.exam.status]" data-test="exam-status">{{ statusText(row.exam.status, row.requestType) }}</el-tag>
            <el-tag v-if="row.exam.status === 'REPORTED' && row.exam.critical" size="small" type="danger" effect="dark" style="margin-left: 4px">{{ t('exam.critical') }}</el-tag>
            <el-tag v-else-if="row.exam.status === 'REPORTED' && row.exam.abnormal" size="small" type="danger" style="margin-left: 4px">{{ t('exam.abnormal') }}</el-tag>
            <div v-if="row.exam.status === 'WAIT_COLLECT' && row.exam.rejectReason" class="warn">{{ t('exam.rejected') }}：{{ row.exam.rejectReason }}</div>
            <div v-if="row.exam.status === 'REVOKED'" class="warn">{{ t('exam.revoked') }}：{{ row.exam.revokeReason }}</div>
          </template>
        </template>
      </el-table-column>
      <el-table-column :label="t('clinic.doctor')" width="130">
        <template #default="{ row }">{{ row.doctorName }}<div class="muted">{{ dateTime(row.submittedAt) }}</div></template>
      </el-table-column>
      <el-table-column :label="t('common.actions')" width="140" fixed="right">
        <template #default="{ row }">
          <template v-if="row.status === 'SUBMITTED'">
            <el-badge v-if="row.exam?.status === 'REPORTED'" is-dot :hidden="!row.exam.unread" class="dot">
              <el-button link type="primary" data-test="req-report" @click="report?.open(row.exam.orderId, ws.visit.id)">{{ t('exam.report') }}</el-button>
            </el-badge>
            <el-button link type="primary" data-test="req-print" @click="printRequest(ws, row)">{{ t('clinic.print') }}</el-button>
            <el-button v-if="editable && row.payStatus === 'UNPAID'" link type="danger" data-test="req-cancel" @click="cancel(row)">{{ t('clinic.voidRx') }}</el-button>
          </template>
          <span v-else class="muted">{{ row.cancelReason }}</span>
        </template>
      </el-table-column>
    </el-table>
    <SaveSetDialog ref="saveSet" />
    <ReportDialog ref="report" @viewed="emit('changed')" />
  </div>
</template>

<style scoped>
.row { display: flex; gap: 8px; align-items: center; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.warn { color: var(--el-color-danger); font-size: 12px; }
.dot { margin-right: 10px; }
.new { padding: 10px; background: var(--el-fill-color-lighter); border-radius: 4px; }
</style>
