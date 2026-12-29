<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { assetApi as api } from '@/api'
import type { AssetCard, AssetRepair, AssetScrap, DeptOption } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useAuthStore } from '@/stores/auth'
import AssetDetailDrawer from '@/views/asset/AssetDetailDrawer.vue'
import { ASSET_TAG, DISPOSALS, REPAIR_TAG, SCRAP_TAG } from '@/views/asset/useAsset'

/** 科室设备：查看本科室在用设备，报修（设备科接单维修）、申请报废（财务审批），查看报修和报废记录。领用、调拨由设备科登记。 */
const { t } = useI18n()
const { enumLabel, dateTime } = useFormat()
const { ln } = useLocaleName()
const auth = useAuthStore()
const canEdit = computed(() => auth.has('material:asset:edit'))
const depts = ref<DeptOption[]>([])
const current = ref('')
const tab = ref<'cards' | 'repairs' | 'scraps'>('cards')
const q = reactive({ keyword: '', status: '', page: 1, size: 20 })
const cards = ref<AssetCard[]>([])
const repairs = ref<AssetRepair[]>([])
const scraps = ref<AssetScrap[]>([])
const total = ref(0)
const openRepairs = ref(0)
const loading = ref(false)
const detail = ref<InstanceType<typeof AssetDetailDrawer>>()

async function load() {
  if (!current.value) return
  loading.value = true
  try {
    const p = { deptId: current.value, keyword: q.keyword.trim() || undefined, status: q.status || undefined, page: q.page, size: q.size }
    if (tab.value === 'cards') {
      const r = await api.deptCards(p)
      cards.value = r.page.records
      total.value = r.page.total
      const rs = await api.deptRepairs({ deptId: current.value, status: 'REPORTED,REPAIRING', size: 1 })
      openRepairs.value = Number(rs.stats.reported) + Number(rs.stats.repairing)
    } else if (tab.value === 'repairs') {
      const r = await api.deptRepairs(p)
      repairs.value = r.page.records
      total.value = r.page.total
      openRepairs.value = Number(r.stats.reported) + Number(r.stats.repairing)
    } else {
      const r = await api.deptScraps(p)
      scraps.value = r.page.records
      total.value = r.page.total
    }
  } finally { loading.value = false }
}
function search() { q.page = 1; load() }
watch(current, search)
watch(tab, () => { q.status = ''; search() })
const STATUSES = { cards: ['IN_USE', 'SCRAPPED'], repairs: ['REPORTED', 'REPAIRING', 'DONE', 'CANCELLED'], scraps: ['SUBMITTED', 'APPROVED', 'REJECTED', 'CANCELLED'] }
const statusEnum = computed(() => ({ cards: 'assetStatus', repairs: 'repairStatus', scraps: 'scrapStatus' })[tab.value])

const rp = reactive({ show: false, busy: false, row: undefined as AssetCard | undefined, faultDesc: '', contact: '', urgent: false })
function openRepair(r: AssetCard) { Object.assign(rp, { row: r, faultDesc: '', contact: '', urgent: false, show: true }) }
async function doRepair() {
  if (!rp.faultDesc.trim()) return ElMessage.warning(t('common.required', { field: t('asset.faultDesc') }))
  rp.busy = true
  try {
    const r = await api.deptReport({ assetId: rp.row!.id, faultDesc: rp.faultDesc, contact: rp.contact, urgent: rp.urgent })
    ElMessage.success(t('asset.repairCreated', { no: r.repairNo }))
    rp.show = false
    load()
  } finally { rp.busy = false }
}
const sc = reactive({ show: false, busy: false, row: undefined as AssetCard | undefined, reason: '', disposalMode: 'DESTROY' })
function openScrap(r: AssetCard) { Object.assign(sc, { row: r, reason: '', disposalMode: 'DESTROY', show: true }) }
async function doScrap() {
  if (!sc.reason.trim()) return ElMessage.warning(t('common.required', { field: t('asset.scrapReason') }))
  sc.busy = true
  try {
    const r = await api.deptApplyScrap({ assetId: sc.row!.id, reason: sc.reason, disposalMode: sc.disposalMode })
    ElMessage.success(t('asset.scrapCreated', { no: r.scrapNo }))
    sc.show = false
    load()
  } finally { sc.busy = false }
}
const reasonPrompt = async (msg: string) => (await ElMessageBox.prompt(msg, t('common.confirmTitle'), {
  inputValidator: (v) => !!v?.trim() || t('common.required', { field: t('common.reason') }), inputPlaceholder: t('common.reason') })).value.trim()
async function cancelRepair(r: AssetRepair) {
  await api.deptCancelRepair(r.id, await reasonPrompt(t('asset.cancelRepairPrompt', { no: r.repairNo })))
  ElMessage.success(t('common.operationDone'))
  load()
}
async function cancelScrap(r: AssetScrap) {
  await api.deptCancelScrap(r.id, await reasonPrompt(t('asset.withdrawPrompt', { no: r.scrapNo })))
  ElMessage.success(t('common.operationDone'))
  load()
}

onMounted(async () => {
  depts.value = await api.myDepts()
  if (depts.value.length) current.value = depts.value[0]!.id
})
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <span>{{ t('asset.myDept') }}</span>
        <el-select v-model="current" filterable style="width: 200px" data-test="ma-dept">
          <el-option v-for="d in depts" :key="d.id" :value="d.id" :label="`${d.code} ${ln(d)}`" />
        </el-select>
        <el-radio-group v-model="tab" data-test="ma-tab">
          <el-radio-button value="cards">{{ t('asset.deptCards') }}</el-radio-button>
          <el-radio-button value="repairs"><el-badge :value="openRepairs || undefined" :offset="[10, -4]">{{ t('asset.deptRepairs') }}</el-badge></el-radio-button>
          <el-radio-button value="scraps">{{ t('asset.deptScraps') }}</el-radio-button>
        </el-radio-group>
        <el-select v-model="q.status" clearable :placeholder="tab === 'cards' ? t('enums.assetStatus.IN_USE') : t('common.all')" style="width: 130px" data-test="ma-status" @change="search">
          <el-option v-for="s in STATUSES[tab]" :key="s" :value="s" :label="enumLabel(statusEnum, s)" />
        </el-select>
        <el-input v-model="q.keyword" :placeholder="t('asset.keywordPh')" clearable style="width: 200px" data-test="ma-keyword" @keyup.enter="search" @clear="search" />
        <el-button type="primary" @click="search">{{ t('common.search') }}</el-button>
      </div>
      <el-alert type="info" :closable="false" class="mb8" :title="t('asset.deptHint')" />

      <el-table v-if="tab === 'cards'" v-loading="loading" :data="cards" border stripe size="small" data-test="ma-cards">
        <el-table-column :label="t('asset.assetNo')" width="130">
          <template #default="{ row }"><el-link v-if="row?.id" type="primary" @click="detail?.open(row.id)">{{ row.assetNo }}</el-link></template>
        </el-table-column>
        <el-table-column :label="t('asset.name')" min-width="170" show-overflow-tooltip><template #default="{ row }"><template v-if="row?.id">{{ ln(row) }} <span class="muted">{{ row.model }}</span></template></template></el-table-column>
        <el-table-column :label="t('asset.serialNo')" prop="serialNo" width="140" show-overflow-tooltip />
        <el-table-column :label="t('common.status')" width="140">
          <template #default="{ row }">
            <template v-if="row?.id">
              <el-tag :type="ASSET_TAG[row.status]" size="small">{{ enumLabel('assetStatus', row.status) }}</el-tag>
              <el-tag v-if="row.repairing" type="warning" size="small" class="ml4">{{ t('asset.repairingShort') }}</el-tag>
              <el-tag v-if="row.scrapPending" type="danger" effect="plain" size="small" class="ml4">{{ t('asset.scrapPendingShort') }}</el-tag>
            </template>
          </template>
        </el-table-column>
        <el-table-column :label="t('asset.keeper')" prop="keeper" width="90" />
        <el-table-column :label="t('asset.location')" prop="location" min-width="120" show-overflow-tooltip />
        <el-table-column :label="t('asset.startDate')" prop="startDate" width="100" />
        <el-table-column :label="t('asset.warrantyUntil')" width="110">
          <template #default="{ row }"><span v-if="row?.warrantyUntil" :class="{ muted: !row.warrantyValid }">{{ row.warrantyUntil }}</span></template>
        </el-table-column>
        <el-table-column v-if="canEdit" :label="t('common.actions')" width="150" fixed="right">
          <template #default="{ row }">
            <template v-if="row?.status === 'IN_USE'">
              <el-button link type="primary" :disabled="row.repairing" data-test="ma-report" @click="openRepair(row)">{{ t('asset.report') }}</el-button>
              <el-button link type="danger" :disabled="row.scrapPending" data-test="ma-scrap" @click="openScrap(row)">{{ t('asset.applyScrap') }}</el-button>
            </template>
          </template>
        </el-table-column>
      </el-table>

      <el-table v-else-if="tab === 'repairs'" v-loading="loading" :data="repairs" border stripe size="small" data-test="ma-repairs">
        <el-table-column :label="t('asset.repairNo')" width="130"><template #default="{ row }"><template v-if="row?.id">{{ row.repairNo }} <el-tag v-if="row.urgent" type="danger" size="small">{{ t('asset.urgentShort') }}</el-tag></template></template></el-table-column>
        <el-table-column :label="t('asset.asset')" min-width="180" show-overflow-tooltip><template #default="{ row }">{{ row?.assetNo }} {{ row?.assetName }}</template></el-table-column>
        <el-table-column :label="t('common.status')" width="86"><template #default="{ row }"><el-tag v-if="row?.id" :type="REPAIR_TAG[row.status]" size="small">{{ enumLabel('repairStatus', row.status) }}</el-tag></template></el-table-column>
        <el-table-column :label="t('asset.faultDesc')" prop="faultDesc" min-width="180" show-overflow-tooltip />
        <el-table-column :label="t('asset.reporter')" width="150"><template #default="{ row }"><template v-if="row?.id">{{ row.reporterName }}<div class="muted">{{ dateTime(row.reportedAt) }}</div></template></template></el-table-column>
        <el-table-column :label="t('asset.accepter')" width="150"><template #default="{ row }"><template v-if="row?.accepterName">{{ row.accepterName }}<div class="muted">{{ dateTime(row.acceptedAt) }}</div></template></template></el-table-column>
        <el-table-column :label="t('asset.resultDesc')" min-width="150" show-overflow-tooltip><template #default="{ row }">{{ row?.status === 'CANCELLED' ? row.cancelReason : row?.resultDesc }}</template></el-table-column>
        <el-table-column :label="t('asset.finishedAt')" width="150"><template #default="{ row }">{{ dateTime(row?.finishedAt) }}</template></el-table-column>
        <el-table-column v-if="canEdit" :label="t('common.actions')" width="90" fixed="right">
          <template #default="{ row }"><el-button v-if="row?.status === 'REPORTED'" link type="danger" data-test="ma-repair-cancel" @click="cancelRepair(row)">{{ t('asset.cancelRepair') }}</el-button></template>
        </el-table-column>
      </el-table>

      <el-table v-else v-loading="loading" :data="scraps" border stripe size="small" data-test="ma-scraps">
        <el-table-column :label="t('asset.scrapNo')" prop="scrapNo" width="130" />
        <el-table-column :label="t('asset.asset')" min-width="180" show-overflow-tooltip><template #default="{ row }">{{ row?.assetNo }} {{ row?.assetName }}</template></el-table-column>
        <el-table-column :label="t('common.status')" width="86"><template #default="{ row }"><el-tag v-if="row?.id" :type="SCRAP_TAG[row.status]" size="small">{{ enumLabel('scrapStatus', row.status) }}</el-tag></template></el-table-column>
        <el-table-column :label="t('asset.scrapReason')" prop="reason" min-width="180" show-overflow-tooltip />
        <el-table-column :label="t('asset.disposalMode')" width="90"><template #default="{ row }">{{ row ? enumLabel('disposalMode', row.disposalMode) : '' }}</template></el-table-column>
        <el-table-column :label="t('asset.applicant')" width="150"><template #default="{ row }"><template v-if="row?.id">{{ row.applicantName }}<div class="muted">{{ dateTime(row.appliedAt) }}</div></template></template></el-table-column>
        <el-table-column :label="t('asset.reviewer')" width="160">
          <template #default="{ row }"><template v-if="row?.reviewerName">{{ row.reviewerName }}<div class="muted">{{ row.reviewRemark || dateTime(row.reviewedAt) }}</div></template>
            <span v-else-if="row?.cancelReason" class="muted">{{ row.cancelReason }}</span></template>
        </el-table-column>
        <el-table-column v-if="canEdit" :label="t('common.actions')" width="90" fixed="right">
          <template #default="{ row }"><el-button v-if="row?.status === 'SUBMITTED'" link type="info" data-test="ma-scrap-cancel" @click="cancelScrap(row)">{{ t('asset.withdraw') }}</el-button></template>
        </el-table-column>
      </el-table>
      <el-pagination v-model:current-page="q.page" v-model:page-size="q.size" class="pager" layout="total, sizes, prev, pager, next" :total="total"
                     :page-sizes="[20, 50, 100]" @current-change="load" @size-change="search" />
    </div>

    <el-dialog v-model="rp.show" :title="t('asset.report')" width="520px" :close-on-click-modal="false" data-test="ma-repair-dialog">
      <p v-if="rp.row" class="mb8"><b>{{ rp.row.assetNo }}</b> {{ ln(rp.row) }} <span class="muted">{{ rp.row.model }}</span></p>
      <el-form label-width="96px">
        <el-form-item :label="t('asset.faultDesc')" required><el-input v-model="rp.faultDesc" type="textarea" :rows="3" maxlength="500" data-test="ma-fault" /></el-form-item>
        <el-form-item :label="t('asset.contact')"><el-input v-model="rp.contact" maxlength="50" data-test="ma-contact" /></el-form-item>
        <el-form-item :label="t('asset.urgent')"><el-switch v-model="rp.urgent" data-test="ma-urgent" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="rp.show = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="rp.busy" data-test="ma-repair-ok" @click="doRepair">{{ t('common.confirm') }}</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="sc.show" :title="t('asset.applyScrap')" width="520px" :close-on-click-modal="false" data-test="ma-scrap-dialog">
      <p v-if="sc.row" class="mb8"><b>{{ sc.row.assetNo }}</b> {{ ln(sc.row) }} <span class="muted">{{ t('asset.startDate') }} {{ sc.row.startDate }}</span></p>
      <el-form label-width="96px">
        <el-form-item :label="t('asset.scrapReason')" required><el-input v-model="sc.reason" type="textarea" :rows="3" maxlength="500" data-test="ma-scrap-reason" /></el-form-item>
        <el-form-item :label="t('asset.disposalMode')">
          <el-radio-group v-model="sc.disposalMode"><el-radio v-for="m in DISPOSALS" :key="m" :value="m">{{ enumLabel('disposalMode', m) }}</el-radio></el-radio-group>
        </el-form-item>
      </el-form>
      <el-alert type="info" :closable="false" :title="t('asset.scrapHint')" />
      <template #footer>
        <el-button @click="sc.show = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="sc.busy" data-test="ma-scrap-ok" @click="doScrap">{{ t('common.confirm') }}</el-button>
      </template>
    </el-dialog>

    <AssetDetailDrawer ref="detail" dept-side />
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 12px; flex-wrap: wrap; }
.mb8 { margin-bottom: 8px; }
.ml4 { margin-left: 4px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.pager { margin-top: 12px; justify-content: flex-end; }
</style>
