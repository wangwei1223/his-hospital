<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import { ElMessage, ElMessageBox } from 'element-plus'
import { drugReqApi, ipdApi } from '@/api'
import type { Dept, DrugReq, DrugReqItem, DrugReqKind, DrugReturn, ReturnableDrug } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useAuthStore } from '@/stores/auth'
import DrugReqDetailDialog from '@/views/pharmacy/DrugReqDetailDialog.vue'
import { money } from './useIpd'
import { REQ_TAG, RET_TAG, nq, useDrugReq } from './useDrugReq'

/**
 * 住院领药（IPD-07 病区）：长期医嘱按天领（今天 / 明天），临时医嘱随时领；同一患者同一药品单内合计后按最小单位取整，按执行药房拆单。
 * 退药：列出已发药、因停嘱或未执行而用不完的药，护士提交退药，药房收到实物后确认（回库存、冲药费）。
 */
const { t } = useI18n()
const { enumLabel } = useFormat()
const { ln } = useLocaleName()
const auth = useAuthStore()
const { printReq, drugText } = useDrugReq()

const KEY = 'his.ipd.ward'
const wards = ref<Dept[]>([])
const wardId = ref('')
const tab = ref<'apply' | 'reqs' | 'returns'>('apply')

// ---------------------------------------------------------------- 领药申请
const kind = ref<DrugReqKind>('DAILY')
const today = dayjs().format('YYYY-MM-DD')
const tomorrow = dayjs().add(1, 'day').format('YYYY-MM-DD')
const planDate = ref(tomorrow)
const preview = ref<DrugReqItem[]>([])
const loading = ref(false)
const busy = ref(false)
const picked = ref<string[]>([])

interface PGroup { admissionId: string; bedNo: string; patientName: string; items: DrugReqItem[] }
const groups = computed<PGroup[]>(() => {
  const m = new Map<string, PGroup>()
  for (const it of preview.value) {
    let g = m.get(it.admissionId)
    if (!g) m.set(it.admissionId, (g = { admissionId: it.admissionId, bedNo: it.bedNo ?? '', patientName: it.patientName, items: [] }))
    g.items.push(it)
  }
  return [...m.values()]
})
const shownRows = computed(() => preview.value.filter((i) => picked.value.includes(i.admissionId)))
const pharmacyCount = computed(() => new Set(shownRows.value.map((i) => i.pharmacyId)).size)
const allPicked = computed({
  get: () => !!groups.value.length && picked.value.length === groups.value.length,
  set: (v: boolean) => { picked.value = v ? groups.value.map((g) => g.admissionId) : [] },
})

async function loadPreview() {
  if (!wardId.value) return
  loading.value = true
  try {
    preview.value = await drugReqApi.preview(wardId.value, kind.value, kind.value === 'DAILY' ? planDate.value : undefined)
    picked.value = groups.value.map((g) => g.admissionId)
  } finally { loading.value = false }
}
watch([kind, planDate], loadPreview)

async function submit() {
  await ElMessageBox.confirm(t('ipr.submitConfirm', { n: picked.value.length, m: shownRows.value.length, p: pharmacyCount.value }), t('ipr.submit'), { type: 'info' })
  busy.value = true
  try {
    const r = await drugReqApi.submit({ wardId: wardId.value, kind: kind.value, planDate: kind.value === 'DAILY' ? planDate.value : null, admissionIds: picked.value })
    ElMessage.success(t('ipr.submittedN', { n: r.length, nos: r.map((x) => x.reqNo).join('、') }))
    loadPreview()
  } finally { busy.value = false }
}

// ---------------------------------------------------------------- 领药记录
const range = ref<[string, string]>([dayjs().subtract(7, 'day').format('YYYY-MM-DD'), today])
const reqStatus = ref('ALL')
const reqs = ref<DrugReq[]>([])
const detailId = ref('')
async function loadReqs() {
  if (!wardId.value) return
  reqs.value = await drugReqApi.list(wardId.value, { from: range.value[0], to: range.value[1], status: reqStatus.value })
}
watch([range, reqStatus], loadReqs)
async function cancelReq(r: DrugReq) {
  const { value } = await ElMessageBox.prompt(t('ipr.cancelPrompt', { no: r.reqNo }), t('ipr.cancel'), {
    type: 'warning', inputValidator: (v) => !!v?.trim() || t('ipr.reasonRequired') })
  await drugReqApi.cancel(r.id, value.trim())
  ElMessage.success(t('ipr.cancelled'))
  loadReqs()
}
async function print(r: DrugReq, detail: boolean) {
  await printReq(await drugReqApi.detail(r.id), detail)
}

// ---------------------------------------------------------------- 退药
const returnable = ref<ReturnableDrug[]>([])
const retPicked = ref<ReturnableDrug[]>([])
const retForm = reactive<Record<string, { qty: number; reason: string }>>({})
const returns = ref<DrugReturn[]>([])
const retDetailId = ref('')
async function loadReturns() {
  if (!wardId.value) return
  const [a, b] = await Promise.all([drugReqApi.returnable(wardId.value), drugReqApi.returns(wardId.value, { from: range.value[0], to: range.value[1] })])
  returnable.value = a
  returns.value = b
  for (const k of Object.keys(retForm)) delete retForm[k]
  for (const r of a) retForm[r.reqItemId] = { qty: Number(r.returnableQty), reason: t(`ipr.reasonText.${r.reason}`) }
  retPicked.value = []
}
async function submitReturn() {
  const lines = retPicked.value.map((r) => ({ reqItemId: r.reqItemId, qty: retForm[r.reqItemId]!.qty, reason: retForm[r.reqItemId]!.reason }))
  if (lines.some((l) => !l.qty)) { ElMessage.warning(t('ipr.qtyRequired')); return }
  busy.value = true
  try {
    const r = await drugReqApi.submitReturn({ wardId: wardId.value, lines })
    ElMessage.success(t('ipr.returnSubmittedN', { n: r.length, nos: r.map((x) => x.returnNo).join('、') }))
    loadReturns()
  } finally { busy.value = false }
}
async function cancelReturn(r: DrugReturn) {
  await ElMessageBox.confirm(t('ipr.cancelReturnConfirm', { no: r.returnNo }), t('ipr.cancel'), { type: 'warning' })
  await drugReqApi.cancelReturn(r.id)
  ElMessage.success(t('ipr.cancelled'))
  loadReturns()
}

function reloadTab() {
  if (tab.value === 'apply') loadPreview()
  else if (tab.value === 'reqs') loadReqs()
  else loadReturns()
}
watch(tab, reloadTab)
watch(wardId, (v) => { localStorage.setItem(KEY, v); reloadTab() })

onMounted(async () => {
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
        <el-select v-model="wardId" style="width: 150px" data-test="ward-select">
          <el-option v-for="w in wards" :key="w.id" :value="w.id!" :label="ln(w)" />
        </el-select>
        <el-tabs v-model="tab" class="tabs" data-test="req-tabs">
          <el-tab-pane name="apply" :label="t('ipr.tabApply')" />
          <el-tab-pane name="reqs" :label="t('ipr.tabReqs')" />
          <el-tab-pane name="returns" :label="t('ipr.tabReturns')" />
        </el-tabs>
        <span class="grow" />
        <el-button icon="Refresh" @click="reloadTab" />
      </div>

      <!-- 领药申请 -->
      <template v-if="tab === 'apply'">
        <div class="toolbar">
          <el-radio-group v-model="kind" size="small" data-test="req-kind">
            <el-radio-button value="DAILY">{{ enumLabel('drugReqKind', 'DAILY') }}</el-radio-button>
            <el-radio-button value="TEMP">{{ enumLabel('drugReqKind', 'TEMP') }}</el-radio-button>
          </el-radio-group>
          <el-radio-group v-if="kind === 'DAILY'" v-model="planDate" size="small" data-test="req-date">
            <el-radio-button :value="today">{{ t('ipr.today') }} {{ today.slice(5) }}</el-radio-button>
            <el-radio-button :value="tomorrow">{{ t('ipr.tomorrow') }} {{ tomorrow.slice(5) }}</el-radio-button>
          </el-radio-group>
          <span class="hint">{{ kind === 'DAILY' ? t('ipr.dailyHint') : t('ipr.tempHint') }}</span>
          <span class="grow" />
          <span class="hint">{{ t('ipr.previewSummary', { n: picked.length, m: shownRows.length, p: pharmacyCount }) }}</span>
          <el-button type="primary" size="small" :disabled="!shownRows.length" :loading="busy" data-test="req-submit" @click="submit">{{ t('ipr.submit') }}</el-button>
        </div>
        <div v-if="groups.length" class="pickers">
          <el-checkbox v-model="allPicked" data-test="req-all">{{ t('ipr.allPatients') }}</el-checkbox>
          <el-checkbox-group v-model="picked">
            <el-checkbox v-for="g in groups" :key="g.admissionId" :value="g.admissionId" :data-test="`req-p-${g.bedNo}`">
              <b>{{ g.bedNo }}</b> {{ g.patientName }} <span class="hint">({{ g.items.length }})</span>
            </el-checkbox>
          </el-checkbox-group>
        </div>
        <el-table v-loading="loading" :data="shownRows" size="small" border :empty-text="t('ipr.noNeed')" data-test="req-preview"
                  :span-method="({ row, columnIndex, rowIndex }: { row: DrugReqItem; columnIndex: number; rowIndex: number }) => {
                    if (columnIndex > 0) return [1, 1]
                    if (rowIndex > 0 && shownRows[rowIndex - 1]!.admissionId === row.admissionId) return [0, 0]
                    let n = 1; while (shownRows[rowIndex + n]?.admissionId === row.admissionId) n++; return [n, 1] }">
          <el-table-column :label="t('ipr.patient')" width="130">
            <template #default="{ row }"><b class="bno">{{ row.bedNo }}</b> {{ row.patientName }}</template>
          </el-table-column>
          <el-table-column :label="t('ipr.drug')" min-width="210">
            <template #default="{ row }">{{ drugText(row) }}</template>
          </el-table-column>
          <el-table-column :label="t('ipr.usage')" min-width="150" prop="usage" />
          <el-table-column :label="t('ipr.doseCount')" width="82" align="right" prop="doseCount" />
          <el-table-column :label="t('ipr.needQty')" width="96" align="right">
            <template #default="{ row }">{{ nq(row.needQty) }}{{ row.unit }}</template>
          </el-table-column>
          <el-table-column :label="t('ipr.reqQty')" width="96" align="right">
            <template #default="{ row }"><b>{{ nq(row.qty) }}{{ row.unit }}</b></template>
          </el-table-column>
          <el-table-column :label="t('ipr.pharmacy')" width="140">
            <template #default="{ row }">{{ ln({ name: row.pharmacyName ?? '', nameEn: row.pharmacyNameEn ?? undefined }) }}</template>
          </el-table-column>
        </el-table>
      </template>

      <!-- 领药记录 -->
      <template v-else-if="tab === 'reqs'">
        <div class="toolbar">
          <el-date-picker v-model="range" type="daterange" value-format="YYYY-MM-DD" :clearable="false" style="width: 240px" />
          <el-radio-group v-model="reqStatus" size="small">
            <el-radio-button value="ALL">{{ t('ipr.all') }}</el-radio-button>
            <el-radio-button v-for="s in ['SUBMITTED', 'DISPENSED', 'CANCELLED']" :key="s" :value="s">{{ enumLabel('drugReqStatus', s) }}</el-radio-button>
          </el-radio-group>
        </div>
        <el-table :data="reqs" size="small" border :empty-text="t('ipr.noReqs')" data-test="req-list">
          <el-table-column :label="t('ipr.reqNo')" width="128">
            <template #default="{ row }"><el-button link type="primary" @click="detailId = row.id">{{ row.reqNo }}</el-button></template>
          </el-table-column>
          <el-table-column :label="t('ipr.kind')" width="96">
            <template #default="{ row }">{{ enumLabel('drugReqKind', row.kind) }}</template>
          </el-table-column>
          <el-table-column :label="t('ipr.planDate')" width="100" prop="planDate" />
          <el-table-column :label="t('ipr.pharmacy')" width="120">
            <template #default="{ row }">{{ ln({ name: row.pharmacyName ?? '', nameEn: row.pharmacyNameEn ?? undefined }) }}</template>
          </el-table-column>
          <el-table-column :label="t('common.status')" width="100">
            <template #default="{ row }"><el-tag size="small" :type="REQ_TAG[row.status]">{{ enumLabel('drugReqStatus', row.status) }}</el-tag></template>
          </el-table-column>
          <el-table-column :label="t('ipr.counts')" width="110">
            <template #default="{ row }">{{ t('ipr.countText', { p: row.patientCount, n: row.itemCount }) }}</template>
          </el-table-column>
          <el-table-column :label="t('ipr.amount')" width="96" align="right">
            <template #default="{ row }">{{ row.status === 'DISPENSED' ? money(row.amount) : '' }}</template>
          </el-table-column>
          <el-table-column :label="t('ipr.submitted')" min-width="150">
            <template #default="{ row }">{{ row.submittedName }} {{ dayjs(row.submittedAt).format('MM-DD HH:mm') }}</template>
          </el-table-column>
          <el-table-column :label="t('ipr.dispensed')" min-width="150">
            <template #default="{ row }">
              <span v-if="row.dispensedAt">{{ row.dispensedName }} {{ dayjs(row.dispensedAt).format('MM-DD HH:mm') }}</span>
              <span v-else-if="row.cancelReason" class="hint">{{ row.cancelReason }}</span>
            </template>
          </el-table-column>
          <el-table-column width="150" align="right">
            <template #default="{ row }">
              <el-button link size="small" type="primary" @click="print(row, true)">{{ t('ipr.print') }}</el-button>
              <el-button v-if="row.status === 'SUBMITTED'" link size="small" type="danger" data-test="req-cancel" @click="cancelReq(row)">{{ t('ipr.cancel') }}</el-button>
            </template>
          </el-table-column>
        </el-table>
      </template>

      <!-- 退药 -->
      <template v-else>
        <div class="toolbar">
          <b>{{ t('ipr.returnable') }}</b>
          <span class="hint">{{ t('ipr.returnableHint') }}</span>
          <span class="grow" />
          <el-button type="warning" size="small" :disabled="!retPicked.length" :loading="busy" data-test="ret-submit" @click="submitReturn">
            {{ t('ipr.returnSubmit', { n: retPicked.length }) }}</el-button>
        </div>
        <el-table :data="returnable" size="small" border :empty-text="t('ipr.noReturnable')" data-test="ret-table" row-key="reqItemId"
                  @selection-change="(v: ReturnableDrug[]) => (retPicked = v)">
          <el-table-column type="selection" width="36" />
          <el-table-column :label="t('ipr.patient')" width="120">
            <template #default="{ row }"><b class="bno">{{ row.bedNo }}</b> {{ row.patientName }}</template>
          </el-table-column>
          <el-table-column :label="t('ipr.drug')" min-width="200">
            <template #default="{ row }">{{ drugText(row) }}</template>
          </el-table-column>
          <el-table-column :label="t('ipr.reqNo')" width="120" prop="reqNo" />
          <el-table-column :label="t('ipr.dispensedQty')" width="90" align="right">
            <template #default="{ row }">{{ nq(row.dispensedQty) }}{{ row.unit }}</template>
          </el-table-column>
          <el-table-column :label="t('ipr.returnedQty')" width="90" align="right">
            <template #default="{ row }">{{ Number(row.returnedQty) ? nq(row.returnedQty) + (row.unit ?? '') : '' }}</template>
          </el-table-column>
          <el-table-column :label="t('ipr.returnableQty')" width="90" align="right">
            <template #default="{ row }">{{ nq(row.returnableQty) }}{{ row.unit }}</template>
          </el-table-column>
          <el-table-column :label="t('ipr.returnQty')" width="130">
            <template #default="{ row }">
              <el-input-number v-model="retForm[row.reqItemId]!.qty" :min="0" :max="Number(row.returnableQty)" :step="1" size="small" controls-position="right"
                               style="width: 110px" data-test="ret-qty" />
            </template>
          </el-table-column>
          <el-table-column :label="t('ipr.returnReason')" min-width="150">
            <template #default="{ row }"><el-input v-model="retForm[row.reqItemId]!.reason" size="small" maxlength="100" /></template>
          </el-table-column>
        </el-table>

        <div class="toolbar" style="margin-top: 16px">
          <b>{{ t('ipr.returnRecords') }}</b>
          <el-date-picker v-model="range" type="daterange" value-format="YYYY-MM-DD" :clearable="false" size="small" style="width: 240px" @change="loadReturns" />
        </div>
        <el-table :data="returns" size="small" border :empty-text="t('ipr.noReturns')" data-test="ret-list">
          <el-table-column :label="t('ipr.returnNo')" width="128">
            <template #default="{ row }"><el-button link type="primary" @click="retDetailId = row.id">{{ row.returnNo }}</el-button></template>
          </el-table-column>
          <el-table-column :label="t('ipr.pharmacy')" width="120">
            <template #default="{ row }">{{ ln({ name: row.pharmacyName ?? '', nameEn: row.pharmacyNameEn ?? undefined }) }}</template>
          </el-table-column>
          <el-table-column :label="t('common.status')" width="100">
            <template #default="{ row }"><el-tag size="small" :type="RET_TAG[row.status]">{{ enumLabel('drugReturnStatus', row.status) }}</el-tag></template>
          </el-table-column>
          <el-table-column :label="t('ipr.itemCount')" width="80" align="right" prop="itemCount" />
          <el-table-column :label="t('ipr.amount')" width="96" align="right">
            <template #default="{ row }">{{ money(row.amount) }}</template>
          </el-table-column>
          <el-table-column :label="t('ipr.submitted')" min-width="150">
            <template #default="{ row }">{{ row.submittedName }} {{ dayjs(row.submittedAt).format('MM-DD HH:mm') }}</template>
          </el-table-column>
          <el-table-column :label="t('ipr.confirmed')" min-width="170">
            <template #default="{ row }">
              <span v-if="row.confirmedAt">{{ row.confirmedName }} {{ dayjs(row.confirmedAt).format('MM-DD HH:mm') }}</span>
              <span v-if="row.rejectReason" class="danger"> {{ row.rejectReason }}</span>
            </template>
          </el-table-column>
          <el-table-column width="80" align="right">
            <template #default="{ row }">
              <el-button v-if="row.status === 'SUBMITTED'" link size="small" type="danger" data-test="ret-cancel" @click="cancelReturn(row)">{{ t('ipr.cancel') }}</el-button>
            </template>
          </el-table-column>
        </el-table>
      </template>
    </div>
    <DrugReqDetailDialog v-model:req-id="detailId" v-model:return-id="retDetailId" />
  </div>
</template>

<style scoped>
.tabs { margin-left: 12px; }
.grow { flex: 1; }
.tabs :deep(.el-tabs__header) { margin: 0; }
.pickers { display: flex; gap: 12px; align-items: flex-start; flex-wrap: wrap; margin-bottom: 8px; }
.bno { color: var(--el-color-primary); }
.danger { color: var(--el-color-danger); font-size: 12px; }
</style>
