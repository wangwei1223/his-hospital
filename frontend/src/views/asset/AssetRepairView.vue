<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { assetApi as api } from '@/api'
import type { AssetCard, AssetFinishForm, AssetRepair, AssetRepairStats, DeptOption } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useAuthStore } from '@/stores/auth'
import AssetDetailDrawer from './AssetDetailDrawer.vue'
import { REPAIR_MODES, REPAIR_TAG, amt, assetLabel } from './useAsset'

/** 维修管理（设备科）：科室报修 → 接单 → 完成登记（维修方式、单位、费用、结果）；也可以直接登记报修。统计维修次数、费用和停机时长。 */
const { t } = useI18n()
const { enumLabel, dateTime } = useFormat()
const { ln } = useLocaleName()
const auth = useAuthStore()
const canEdit = computed(() => auth.has('asset:repair:edit'))

const depts = ref<DeptOption[]>([])
const tab = ref<'open' | 'DONE' | 'CANCELLED' | 'all'>('open')
const q = reactive({ keyword: '', deptId: '', range: [] as string[], page: 1, size: 20 })
const rows = ref<AssetRepair[]>([])
const total = ref(0)
const stats = ref<AssetRepairStats>()
const loading = ref(false)
const detail = ref<InstanceType<typeof AssetDetailDrawer>>()

async function load() {
  loading.value = true
  try {
    const status = tab.value === 'open' ? 'REPORTED,REPAIRING' : tab.value === 'all' ? undefined : tab.value
    const r = await api.repairs({ status, keyword: q.keyword.trim() || undefined, deptId: q.deptId || undefined, from: q.range?.[0], to: q.range?.[1],
      page: q.page, size: q.size })
    rows.value = r.page.records
    total.value = r.page.total
    stats.value = r.stats
  } finally { loading.value = false }
}
function search() { q.page = 1; load() }
watch(tab, search)
const openCount = computed(() => (stats.value ? Number(stats.value.reported) + Number(stats.value.repairing) : 0))

async function accept(r: AssetRepair) {
  await ElMessageBox.confirm(t('asset.acceptConfirm', { no: r.repairNo, name: r.assetName }), t('common.confirmTitle'))
  await api.acceptRepair(r.id)
  ElMessage.success(t('common.operationDone'))
  load()
}
async function cancel(r: AssetRepair) {
  const { value } = await ElMessageBox.prompt(t('asset.cancelRepairPrompt', { no: r.repairNo }), t('common.confirmTitle'), {
    inputValidator: (v) => !!v?.trim() || t('common.required', { field: t('common.reason') }), inputPlaceholder: t('common.reason') })
  await api.cancelRepair(r.id, value.trim())
  ElMessage.success(t('common.operationDone'))
  load()
}

// ---------------------------------------------------------------- 完成登记
const fin = reactive({ show: false, busy: false, row: undefined as AssetRepair | undefined,
  f: { repairer: '', repairMode: 'SELF', vendorName: '', cost: null, resultDesc: '', finishedAt: null } as AssetFinishForm })
function openFinish(r: AssetRepair) {
  fin.row = r
  fin.f = { repairer: '', repairMode: 'SELF', vendorName: '', cost: null, resultDesc: '', finishedAt: null }
  fin.show = true
}
async function doFinish() {
  if (fin.f.repairMode !== 'SELF' && !fin.f.vendorName?.trim()) return ElMessage.warning(t('common.required', { field: t('asset.vendorName') }))
  if (!fin.f.resultDesc.trim()) return ElMessage.warning(t('common.required', { field: t('asset.resultDesc') }))
  fin.busy = true
  try {
    await api.finishRepair(fin.row!.id, fin.f)
    ElMessage.success(t('common.operationDone'))
    fin.show = false
    load()
  } finally { fin.busy = false }
}

// ---------------------------------------------------------------- 直接登记报修
const nw = reactive({ show: false, busy: false, assetId: '', options: [] as AssetCard[], faultDesc: '', contact: '', urgent: false })
async function searchAsset(kw: string) { nw.options = await api.cardOptions(kw?.trim() || undefined) }
function openNew() {
  Object.assign(nw, { assetId: '', options: [], faultDesc: '', contact: '', urgent: false, show: true })
  searchAsset('')
}
async function doNew() {
  if (!nw.assetId) return ElMessage.warning(t('asset.pickAsset'))
  if (!nw.faultDesc.trim()) return ElMessage.warning(t('common.required', { field: t('asset.faultDesc') }))
  nw.busy = true
  try {
    const r = await api.createRepair({ assetId: nw.assetId, faultDesc: nw.faultDesc, contact: nw.contact, urgent: nw.urgent })
    ElMessage.success(t('asset.repairCreated', { no: r.repairNo }))
    nw.show = false
    tab.value = 'open'
    load()
  } finally { nw.busy = false }
}

onMounted(async () => {
  depts.value = await api.depts()
  load()
})
</script>

<template>
  <div class="page">
    <div class="card">
      <el-tabs v-model="tab">
        <el-tab-pane name="open"><template #label><el-badge :value="openCount || undefined" :offset="[8, 0]" data-test="repair-open-badge">{{ t('asset.tabOpen') }}</el-badge></template></el-tab-pane>
        <el-tab-pane :label="t('enums.repairStatus.DONE')" name="DONE" />
        <el-tab-pane :label="t('enums.repairStatus.CANCELLED')" name="CANCELLED" />
        <el-tab-pane :label="t('common.all')" name="all" />
      </el-tabs>
      <div class="toolbar">
        <el-input v-model="q.keyword" :placeholder="t('asset.repairKeywordPh')" clearable style="width: 220px" data-test="repair-keyword" @keyup.enter="search" @clear="search" />
        <el-select v-model="q.deptId" clearable filterable :placeholder="t('asset.allDepts')" style="width: 170px" @change="search">
          <el-option v-for="d in depts" :key="d.id" :value="d.id" :label="`${d.code} ${ln(d)}`" />
        </el-select>
        <el-date-picker v-model="q.range" type="daterange" value-format="YYYY-MM-DD" style="width: 240px" @change="search" />
        <el-button type="primary" @click="search">{{ t('common.search') }}</el-button>
        <span class="flex1" />
        <el-button v-if="canEdit" type="primary" data-test="repair-new" @click="openNew">{{ t('asset.newRepair') }}</el-button>
      </div>
      <div v-if="stats" class="summary" data-test="repair-stats">
        <span>{{ t('enums.repairStatus.REPORTED') }}：<b>{{ stats.reported }}</b></span>
        <span>{{ t('enums.repairStatus.REPAIRING') }}：<b>{{ stats.repairing }}</b></span>
        <span>{{ t('enums.repairStatus.DONE') }}：<b>{{ stats.done }}</b></span>
        <span>{{ t('asset.totalCost') }}：<b data-test="repair-total-cost">{{ amt(stats.cost) }}</b></span>
        <span>{{ t('asset.downtime') }}：<b>{{ t('asset.hours', { n: stats.downtimeHours }) }}</b></span>
      </div>
      <el-table v-loading="loading" :data="rows" border stripe size="small" data-test="repair-table">
        <el-table-column :label="t('asset.repairNo')" width="124">
          <template #default="{ row }"><template v-if="row?.id">{{ row.repairNo }} <el-tag v-if="row.urgent" type="danger" size="small">{{ t('asset.urgentShort') }}</el-tag></template></template>
        </el-table-column>
        <el-table-column :label="t('asset.asset')" min-width="170" show-overflow-tooltip>
          <template #default="{ row }"><el-link v-if="row?.id" type="primary" @click="detail?.open(row.assetId)">{{ row.assetNo }}</el-link> {{ row?.assetName }}</template>
        </el-table-column>
        <el-table-column :label="t('asset.repairDept')" prop="deptName" width="100" show-overflow-tooltip />
        <el-table-column :label="t('common.status')" width="86"><template #default="{ row }"><el-tag v-if="row?.id" :type="REPAIR_TAG[row.status]" size="small">{{ enumLabel('repairStatus', row.status) }}</el-tag></template></el-table-column>
        <el-table-column :label="t('asset.faultDesc')" prop="faultDesc" min-width="150" show-overflow-tooltip />
        <el-table-column :label="t('asset.reporter')" width="140"><template #default="{ row }"><template v-if="row?.id">{{ row.reporterName }}<div class="muted">{{ dateTime(row.reportedAt) }}</div></template></template></el-table-column>
        <el-table-column v-if="tab !== 'open'" :label="t('asset.repairMode')" width="116">
          <template #default="{ row }"><template v-if="row?.repairMode">{{ enumLabel('repairMode', row.repairMode) }}<div v-if="row.vendorName" class="muted">{{ row.vendorName }}</div></template></template>
        </el-table-column>
        <el-table-column v-if="tab !== 'open'" :label="t('asset.cost')" width="90" align="right"><template #default="{ row }">{{ amt(row?.cost) }}</template></el-table-column>
        <el-table-column v-if="tab === 'open'" :label="t('asset.accepter')" width="146">
          <template #default="{ row }"><template v-if="row?.accepterName">{{ row.accepterName }}<div class="muted">{{ dateTime(row.acceptedAt) }}</div></template></template>
        </el-table-column>
        <el-table-column :label="t('asset.downtimeCol')" width="90" align="right"><template #default="{ row }">{{ row?.downtimeHours != null ? t('asset.hours', { n: row.downtimeHours }) : '' }}</template></el-table-column>
        <el-table-column v-if="tab !== 'open'" :label="t('asset.resultDesc')" min-width="130" show-overflow-tooltip>
          <template #default="{ row }">{{ row?.status === 'CANCELLED' ? row.cancelReason : row?.resultDesc }}</template>
        </el-table-column>
        <el-table-column v-if="canEdit && (tab === 'open' || tab === 'all')" :label="t('common.actions')" width="170" fixed="right">
          <template #default="{ row }">
            <template v-if="row?.id && (row.status === 'REPORTED' || row.status === 'REPAIRING')">
              <el-button v-if="row.status === 'REPORTED'" link type="primary" data-test="repair-accept" @click="accept(row)">{{ t('asset.accept') }}</el-button>
              <el-button link type="primary" data-test="repair-finish" @click="openFinish(row)">{{ t('asset.finish') }}</el-button>
              <el-button link type="danger" data-test="repair-cancel" @click="cancel(row)">{{ t('asset.cancelRepair') }}</el-button>
            </template>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination v-model:current-page="q.page" v-model:page-size="q.size" class="pager" layout="total, sizes, prev, pager, next" :total="total"
                     :page-sizes="[20, 50, 100]" @current-change="load" @size-change="search" />
    </div>

    <el-dialog v-model="fin.show" :title="t('asset.finishTitle')" width="560px" :close-on-click-modal="false" data-test="repair-finish-dialog">
      <p v-if="fin.row" class="mb8"><b>{{ fin.row.repairNo }}</b> · {{ fin.row.assetNo }} {{ fin.row.assetName }}<br><span class="muted">{{ fin.row.faultDesc }}</span></p>
      <el-form label-width="100px">
        <el-form-item :label="t('asset.repairMode')" required>
          <el-radio-group v-model="fin.f.repairMode" data-test="repair-f-mode"><el-radio v-for="m in REPAIR_MODES" :key="m" :value="m">{{ enumLabel('repairMode', m) }}</el-radio></el-radio-group>
        </el-form-item>
        <el-form-item v-if="fin.f.repairMode !== 'SELF'" :label="t('asset.vendorName')" required><el-input v-model="fin.f.vendorName" maxlength="100" data-test="repair-f-vendor" /></el-form-item>
        <el-form-item :label="t('asset.repairer')"><el-input v-model="fin.f.repairer" maxlength="50" data-test="repair-f-repairer" /></el-form-item>
        <el-form-item :label="t('asset.cost')"><el-input-number v-model="fin.f.cost" :min="0" :precision="2" :controls="false" :placeholder="t('asset.costPh')" style="width: 160px" data-test="repair-f-cost" /></el-form-item>
        <el-form-item :label="t('asset.resultDesc')" required><el-input v-model="fin.f.resultDesc" type="textarea" :rows="3" maxlength="500" data-test="repair-f-result" /></el-form-item>
        <el-form-item :label="t('asset.finishedAt')">
          <el-date-picker v-model="fin.f.finishedAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" :placeholder="t('asset.nowPh')" style="width: 220px" />
        </el-form-item>
      </el-form>
      <el-alert type="info" :closable="false" :title="t('asset.costHint')" />
      <template #footer>
        <el-button @click="fin.show = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="fin.busy" data-test="repair-f-ok" @click="doFinish">{{ t('common.confirm') }}</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="nw.show" :title="t('asset.newRepair')" width="560px" :close-on-click-modal="false" data-test="repair-new-dialog">
      <el-form label-width="96px">
        <el-form-item :label="t('asset.asset')" required>
          <el-select v-model="nw.assetId" filterable remote :remote-method="searchAsset" :placeholder="t('asset.assetSearchPh')" style="width: 100%" data-test="repair-new-asset">
            <el-option v-for="a in nw.options" :key="a.id" :value="a.id" :label="assetLabel(a, ln)" :disabled="a.repairing">
              {{ assetLabel(a, ln) }} <span class="muted">{{ a.useDeptName ?? t('asset.inStore') }}{{ a.repairing ? ' · ' + t('asset.repairingShort') : '' }}</span>
            </el-option>
          </el-select>
        </el-form-item>
        <el-form-item :label="t('asset.faultDesc')" required><el-input v-model="nw.faultDesc" type="textarea" :rows="3" maxlength="500" data-test="repair-new-fault" /></el-form-item>
        <el-form-item :label="t('asset.contact')"><el-input v-model="nw.contact" maxlength="50" /></el-form-item>
        <el-form-item :label="t('asset.urgent')"><el-switch v-model="nw.urgent" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="nw.show = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="nw.busy" data-test="repair-new-ok" @click="doNew">{{ t('common.confirm') }}</el-button>
      </template>
    </el-dialog>

    <AssetDetailDrawer ref="detail" />
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 12px; flex-wrap: wrap; }
.flex1 { flex: 1; }
.mb8 { margin-bottom: 8px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.summary { display: flex; gap: 24px; margin-bottom: 8px; }
.pager { margin-top: 12px; justify-content: flex-end; }
</style>
