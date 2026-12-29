<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { assetApi as api } from '@/api'
import type { AssetCard, AssetScrap, AssetScrapStats, DeptOption } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useAuthStore } from '@/stores/auth'
import AssetDetailDrawer from './AssetDetailDrawer.vue'
import { DISPOSALS, SCRAP_TAG, amt, assetLabel } from './useAsset'

/**
 * 报废管理：科室或设备科提交报废申请 → 财务审批。审批通过时补提折旧到当月（当月报废当月照提），
 * 设备转为已报废、停止计提，净值作为报废损失记入报废单。申请人不能审批自己的申请。
 */
const { t } = useI18n()
const { enumLabel, dateTime } = useFormat()
const { ln } = useLocaleName()
const auth = useAuthStore()
const canApply = computed(() => auth.has('asset:scrap:edit'))
const canReview = computed(() => auth.has('asset:scrap:review'))

const depts = ref<DeptOption[]>([])
const tab = ref<'SUBMITTED' | 'APPROVED' | 'REJECTED' | 'CANCELLED' | 'all'>('SUBMITTED')
const q = reactive({ keyword: '', deptId: '', range: [] as string[], page: 1, size: 20 })
const rows = ref<AssetScrap[]>([])
const total = ref(0)
const stats = ref<AssetScrapStats>()
const loading = ref(false)
const detail = ref<InstanceType<typeof AssetDetailDrawer>>()

async function load() {
  loading.value = true
  try {
    const r = await api.scraps({ status: tab.value === 'all' ? undefined : tab.value, keyword: q.keyword.trim() || undefined, deptId: q.deptId || undefined,
      from: q.range?.[0], to: q.range?.[1], page: q.page, size: q.size })
    rows.value = r.page.records
    total.value = r.page.total
    stats.value = r.stats
  } finally { loading.value = false }
}
function search() { q.page = 1; load() }
watch(tab, search)

async function approve(r: AssetScrap) {
  const { value } = await ElMessageBox.prompt(t('asset.approveConfirm', { no: r.scrapNo, name: r.assetName, net: amt(r.netValue) }), t('asset.approve'), {
    inputPlaceholder: t('asset.reviewRemarkPh'), confirmButtonText: t('asset.approve') })
  const s = await api.approveScrap(r.id, value?.trim() || undefined)
  ElMessage.success(t('asset.approved', { net: amt(s.netValue) }))
  load()
}
async function reject(r: AssetScrap) {
  const { value } = await ElMessageBox.prompt(t('asset.rejectPrompt', { no: r.scrapNo }), t('asset.reject'), {
    inputValidator: (v) => !!v?.trim() || t('common.required', { field: t('common.reason') }), inputPlaceholder: t('common.reason') })
  await api.rejectScrap(r.id, value.trim())
  ElMessage.success(t('common.operationDone'))
  load()
}
async function cancel(r: AssetScrap) {
  const { value } = await ElMessageBox.prompt(t('asset.withdrawPrompt', { no: r.scrapNo }), t('common.confirmTitle'), {
    inputValidator: (v) => !!v?.trim() || t('common.required', { field: t('common.reason') }), inputPlaceholder: t('common.reason') })
  await api.cancelScrap(r.id, value.trim())
  ElMessage.success(t('common.operationDone'))
  load()
}

const nw = reactive({ show: false, busy: false, assetId: '', options: [] as AssetCard[], reason: '', disposalMode: 'DESTROY' })
async function searchAsset(kw: string) { nw.options = await api.cardOptions(kw?.trim() || undefined) }
function openNew() {
  Object.assign(nw, { assetId: '', options: [], reason: '', disposalMode: 'DESTROY', show: true })
  searchAsset('')
}
async function doNew() {
  if (!nw.assetId) return ElMessage.warning(t('asset.pickAsset'))
  if (!nw.reason.trim()) return ElMessage.warning(t('common.required', { field: t('asset.scrapReason') }))
  nw.busy = true
  try {
    const r = await api.applyScrap({ assetId: nw.assetId, reason: nw.reason, disposalMode: nw.disposalMode })
    ElMessage.success(t('asset.scrapCreated', { no: r.scrapNo }))
    nw.show = false
    tab.value = 'SUBMITTED'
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
        <el-tab-pane name="SUBMITTED"><template #label><el-badge :value="Number(stats?.submitted ?? 0) || undefined" :offset="[8, 0]" data-test="scrap-badge">{{ t('enums.scrapStatus.SUBMITTED') }}</el-badge></template></el-tab-pane>
        <el-tab-pane :label="t('enums.scrapStatus.APPROVED')" name="APPROVED" />
        <el-tab-pane :label="t('enums.scrapStatus.REJECTED')" name="REJECTED" />
        <el-tab-pane :label="t('enums.scrapStatus.CANCELLED')" name="CANCELLED" />
        <el-tab-pane :label="t('common.all')" name="all" />
      </el-tabs>
      <div class="toolbar">
        <el-input v-model="q.keyword" :placeholder="t('asset.scrapKeywordPh')" clearable style="width: 220px" data-test="scrap-keyword" @keyup.enter="search" @clear="search" />
        <el-select v-model="q.deptId" clearable filterable :placeholder="t('asset.allDepts')" style="width: 170px" @change="search">
          <el-option v-for="d in depts" :key="d.id" :value="d.id" :label="`${d.code} ${ln(d)}`" />
        </el-select>
        <el-date-picker v-model="q.range" type="daterange" value-format="YYYY-MM-DD" style="width: 240px" @change="search" />
        <el-button type="primary" @click="search">{{ t('common.search') }}</el-button>
        <span class="flex1" />
        <el-button v-if="canApply" type="primary" data-test="scrap-new" @click="openNew">{{ t('asset.applyScrap') }}</el-button>
      </div>
      <el-alert type="info" :closable="false" class="mb8" :title="t('asset.scrapHint')" />
      <div v-if="stats" class="summary" data-test="scrap-stats">
        <span>{{ t('enums.scrapStatus.SUBMITTED') }}：<b>{{ stats.submitted }}</b></span>
        <span>{{ t('enums.scrapStatus.APPROVED') }}：<b>{{ stats.approved }}</b></span>
        <span>{{ t('asset.scrapOriginal') }}：<b>{{ amt(stats.approvedOriginal) }}</b></span>
        <span>{{ t('asset.scrapLoss') }}：<b data-test="scrap-loss">{{ amt(stats.approvedNet) }}</b></span>
      </div>
      <el-table v-loading="loading" :data="rows" border stripe size="small" data-test="scrap-table">
        <el-table-column :label="t('asset.scrapNo')" prop="scrapNo" width="124" />
        <el-table-column :label="t('asset.asset')" min-width="160" show-overflow-tooltip>
          <template #default="{ row }"><el-link v-if="row?.id" type="primary" @click="detail?.open(row.assetId)">{{ row.assetNo }}</el-link> {{ row?.assetName }}</template>
        </el-table-column>
        <el-table-column :label="t('asset.useDept')" prop="deptName" width="96" show-overflow-tooltip />
        <el-table-column :label="t('common.status')" width="86"><template #default="{ row }"><el-tag v-if="row?.id" :type="SCRAP_TAG[row.status]" size="small">{{ enumLabel('scrapStatus', row.status) }}</el-tag></template></el-table-column>
        <el-table-column :label="t('asset.scrapReason')" min-width="170" show-overflow-tooltip>
          <template #default="{ row }"><template v-if="row?.id">{{ row.reason }}<div class="muted">{{ t('asset.disposalMode') }}：{{ enumLabel('disposalMode', row.disposalMode) }}</div></template></template>
        </el-table-column>
        <el-table-column :label="t('asset.applicant')" width="140"><template #default="{ row }"><template v-if="row?.id">{{ row.applicantName }}<div class="muted">{{ dateTime(row.appliedAt) }}</div></template></template></el-table-column>
        <el-table-column :label="t('asset.originalValue')" width="112" align="right"><template #default="{ row }">{{ amt(row?.originalValue) }}</template></el-table-column>
        <el-table-column :label="t('asset.netValue')" width="112" align="right"><template #default="{ row }"><b>{{ amt(row?.netValue) }}</b></template></el-table-column>
        <el-table-column v-if="tab !== 'SUBMITTED'" :label="t('asset.reviewer')" width="150">
          <template #default="{ row }"><template v-if="row?.reviewerName">{{ row.reviewerName }}<div class="muted">{{ row.reviewRemark || dateTime(row.reviewedAt) }}</div></template>
            <span v-else-if="row?.cancelReason" class="muted">{{ row.cancelReason }}</span></template>
        </el-table-column>
        <el-table-column v-if="tab === 'SUBMITTED' || tab === 'all'" :label="t('common.actions')" width="150" fixed="right">
          <template #default="{ row }">
            <template v-if="row?.status === 'SUBMITTED'">
              <el-button v-if="canReview" link type="primary" data-test="scrap-approve" @click="approve(row)">{{ t('asset.approve') }}</el-button>
              <el-button v-if="canReview" link type="danger" data-test="scrap-reject" @click="reject(row)">{{ t('asset.reject') }}</el-button>
              <el-button v-if="canApply" link type="info" data-test="scrap-cancel" @click="cancel(row)">{{ t('asset.withdraw') }}</el-button>
            </template>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination v-model:current-page="q.page" v-model:page-size="q.size" class="pager" layout="total, sizes, prev, pager, next" :total="total"
                     :page-sizes="[20, 50, 100]" @current-change="load" @size-change="search" />
    </div>

    <el-dialog v-model="nw.show" :title="t('asset.applyScrap')" width="560px" :close-on-click-modal="false" data-test="scrap-new-dialog">
      <el-form label-width="96px">
        <el-form-item :label="t('asset.asset')" required>
          <el-select v-model="nw.assetId" filterable remote :remote-method="searchAsset" :placeholder="t('asset.assetSearchPh')" style="width: 100%" data-test="scrap-new-asset">
            <el-option v-for="a in nw.options" :key="a.id" :value="a.id" :label="assetLabel(a, ln)" :disabled="a.scrapPending">
              {{ assetLabel(a, ln) }} <span class="muted">{{ a.useDeptName ?? t('asset.inStore') }} · {{ t('asset.netValue') }} {{ amt(a.netValue) }}</span>
            </el-option>
          </el-select>
        </el-form-item>
        <el-form-item :label="t('asset.scrapReason')" required><el-input v-model="nw.reason" type="textarea" :rows="3" maxlength="500" data-test="scrap-new-reason" /></el-form-item>
        <el-form-item :label="t('asset.disposalMode')">
          <el-radio-group v-model="nw.disposalMode"><el-radio v-for="m in DISPOSALS" :key="m" :value="m">{{ enumLabel('disposalMode', m) }}</el-radio></el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="nw.show = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="nw.busy" data-test="scrap-new-ok" @click="doNew">{{ t('common.confirm') }}</el-button>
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
