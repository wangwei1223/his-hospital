<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { assetApi as api } from '@/api'
import type { AssetCard, AssetCardForm, AssetCategory, AssetCategoryForm, AssetMoveForm, AssetTotals, DeptOption } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import { useAuthStore } from '@/stores/auth'
import AssetDetailDrawer from './AssetDetailDrawer.vue'
import { ASSET_TAG, DISPOSALS, amt, pct, todayStr } from './useAsset'

/**
 * 设备台账（设备科）：一物一卡，可一次建多台；领用（在库 → 科室）、调拨（科室 → 科室）、退回（科室 → 在库）直接登记并留变动记录。
 * 卡片开始计提后（超过期初月数）原值、残值率、使用月数、启用日期锁定。也可以从这里直接报修、申请报废。
 */
const { t, locale } = useI18n()
const { enumLabel } = useFormat()
const { ln } = useLocaleName()
const auth = useAuthStore()
const router = useRouter()
const canEdit = computed(() => auth.has('asset:card:edit'))
const canRepair = computed(() => auth.has('asset:repair:edit'))
const canScrap = computed(() => auth.has('asset:scrap:edit'))

const cats = ref<AssetCategory[]>([])
const depts = ref<DeptOption[]>([])
const q = reactive({ keyword: '', categoryId: '', status: '', deptId: '', flag: '', page: 1, size: 20 })
const rows = ref<AssetCard[]>([])
const total = ref(0)
const totals = ref<AssetTotals>()
const loading = ref(false)
const exporting = ref(false)
const detail = ref<InstanceType<typeof AssetDetailDrawer>>()

const params = () => ({ keyword: q.keyword.trim() || undefined, categoryId: q.categoryId || undefined, status: q.status || undefined,
  deptId: q.deptId || undefined, flag: q.flag || undefined })
async function load() {
  loading.value = true
  try {
    const r = await api.cards({ ...params(), page: q.page, size: q.size })
    rows.value = r.page.records
    total.value = r.page.total
    totals.value = r.totals
  } finally { loading.value = false }
}
function search() { q.page = 1; load() }
async function exportXlsx() {
  exporting.value = true
  try { await api.cardsExport(params()) } finally { exporting.value = false }
}
const activeCats = computed(() => cats.value.filter((c) => c.status === 1))
const deptLabel = (d: DeptOption) => `${d.code} ${ln(d)}`

// ---------------------------------------------------------------- 建卡 / 修改
const blank = (): AssetCardForm => ({ name: '', nameEn: '', categoryId: '', model: '', brand: '', serialNo: '', supplierName: '', purchaseDate: null,
  startDate: todayStr(), invoiceNo: '', warrantyUntil: null, originalValue: null, residualRate: null, lifeMonths: null, useDeptId: null, keeper: '',
  location: '', remark: '', copies: 1 })
const ed = reactive({ show: false, busy: false, id: '', locked: false, f: blank(), residualPct: null as number | null })
function onCat(id: string) {
  const c = cats.value.find((x) => x.id === id)
  if (!c || ed.locked) return
  ed.f.lifeMonths = c.lifeYears * 12
  ed.residualPct = +(Number(c.residualRate) * 100).toFixed(2)
}
function openCreate(copyFrom?: AssetCard) {
  ed.id = ''
  ed.locked = false
  ed.f = blank()
  ed.residualPct = null
  if (copyFrom) {
    Object.assign(ed.f, { name: copyFrom.name, nameEn: copyFrom.nameEn ?? '', categoryId: copyFrom.categoryId, model: copyFrom.model ?? '',
      brand: copyFrom.brand ?? '', supplierName: copyFrom.supplierName ?? '', purchaseDate: copyFrom.purchaseDate ?? null, startDate: copyFrom.startDate,
      invoiceNo: copyFrom.invoiceNo ?? '', warrantyUntil: copyFrom.warrantyUntil ?? null, originalValue: Number(copyFrom.originalValue),
      lifeMonths: copyFrom.lifeMonths, useDeptId: null, location: '', remark: '' })
    ed.residualPct = +(Number(copyFrom.residualRate) * 100).toFixed(2)
  }
  ed.show = true
}
function openEdit(r: AssetCard) {
  ed.id = r.id
  ed.locked = r.financeLocked
  ed.f = { name: r.name, nameEn: r.nameEn ?? '', categoryId: r.categoryId, model: r.model ?? '', brand: r.brand ?? '', serialNo: r.serialNo ?? '',
    supplierName: r.supplierName ?? '', purchaseDate: r.purchaseDate ?? null, startDate: r.startDate, invoiceNo: r.invoiceNo ?? '',
    warrantyUntil: r.warrantyUntil ?? null, originalValue: Number(r.originalValue), residualRate: Number(r.residualRate), lifeMonths: r.lifeMonths,
    useDeptId: r.useDeptId ?? null, keeper: r.keeper ?? '', location: r.location ?? '', remark: r.remark ?? '' }
  ed.residualPct = +(Number(r.residualRate) * 100).toFixed(2)
  ed.show = true
}
const monthlyPreview = computed(() => {
  const v = Number(ed.f.originalValue ?? 0), r = Number(ed.residualPct ?? 0) / 100, m = Number(ed.f.lifeMonths ?? 0)
  return v > 0 && m > 0 ? amt(Math.round(v * (1 - r) * 100) / 100 / m) : ''
})
async function save() {
  if (!ed.f.name.trim()) return ElMessage.warning(t('common.required', { field: t('asset.name') }))
  if (!ed.f.categoryId) return ElMessage.warning(t('common.required', { field: t('asset.category') }))
  if (!ed.f.startDate) return ElMessage.warning(t('common.required', { field: t('asset.startDate') }))
  if (!ed.f.originalValue) return ElMessage.warning(t('common.required', { field: t('asset.originalValue') }))
  ed.busy = true
  try {
    const f = { ...ed.f, residualRate: ed.residualPct == null ? null : +(ed.residualPct / 100).toFixed(4) }
    if (ed.id) {
      await api.update(ed.id, f)
      ElMessage.success(t('common.saved'))
    } else {
      const made = await api.create(f)
      ElMessage.success(made.length > 1 ? t('asset.createdMany', { n: made.length, from: made[0]!.assetNo, to: made[made.length - 1]!.assetNo })
        : t('asset.created', { no: made[0]!.assetNo }))
    }
    ed.show = false
    load()
  } finally { ed.busy = false }
}

// ---------------------------------------------------------------- 领用 / 调拨 / 退回
type MoveAct = 'assign' | 'transfer' | 'return'
const mv = reactive({ show: false, busy: false, act: 'assign' as MoveAct, row: undefined as AssetCard | undefined,
  f: { deptId: null, keeper: '', location: '', moveDate: todayStr(), remark: '' } as AssetMoveForm })
function openMove(r: AssetCard, act: MoveAct) {
  mv.row = r
  mv.act = act
  mv.f = { deptId: null, keeper: '', location: act === 'return' ? '' : (r.location ?? ''), moveDate: todayStr(), remark: '' }
  mv.show = true
}
async function doMove() {
  if (mv.act !== 'return' && !mv.f.deptId) return ElMessage.warning(t('asset.pickDept'))
  mv.busy = true
  try {
    await api.move(mv.row!.id, mv.act, { ...mv.f, location: mv.f.location?.trim() || undefined })
    ElMessage.success(t('common.operationDone'))
    mv.show = false
    load()
  } finally { mv.busy = false }
}
const moveDepts = computed(() => depts.value.filter((d) => d.id !== mv.row?.useDeptId))

// ---------------------------------------------------------------- 报修 / 申请报废
const rp = reactive({ show: false, busy: false, row: undefined as AssetCard | undefined, faultDesc: '', contact: '', urgent: false })
function openRepair(r: AssetCard) { Object.assign(rp, { row: r, faultDesc: '', contact: '', urgent: false, show: true }) }
async function doRepair() {
  if (!rp.faultDesc.trim()) return ElMessage.warning(t('common.required', { field: t('asset.faultDesc') }))
  rp.busy = true
  try {
    const r = await api.createRepair({ assetId: rp.row!.id, faultDesc: rp.faultDesc, contact: rp.contact, urgent: rp.urgent })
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
    const r = await api.applyScrap({ assetId: sc.row!.id, reason: sc.reason, disposalMode: sc.disposalMode })
    ElMessage.success(t('asset.scrapCreated', { no: r.scrapNo }))
    sc.show = false
    load()
  } finally { sc.busy = false }
}

// ---------------------------------------------------------------- 类别
const ct = reactive({ show: false, edit: false, busy: false, id: '', f: { code: '', name: '', nameEn: '', lifeYears: 5, residualRate: 5, sortNo: 0, status: 1, remark: '' } as AssetCategoryForm })
function editCat(c?: AssetCategory) {
  ct.id = c?.id ?? ''
  ct.f = c ? { code: c.code, name: c.name, nameEn: c.nameEn ?? '', lifeYears: c.lifeYears, residualRate: +(Number(c.residualRate) * 100).toFixed(2),
    sortNo: c.sortNo, status: c.status, remark: c.remark ?? '' }
    : { code: '', name: '', nameEn: '', lifeYears: 5, residualRate: 5, sortNo: (cats.value.at(-1)?.sortNo ?? 0) + 1, status: 1, remark: '' }
  ct.edit = true
}
async function saveCat() {
  ct.busy = true
  try {
    const f = { ...ct.f, residualRate: ct.f.residualRate == null ? null : +(ct.f.residualRate / 100).toFixed(4) }
    if (ct.id) await api.updateCategory(ct.id, f)
    else await api.createCategory(f)
    ElMessage.success(t('common.saved'))
    ct.edit = false
    cats.value = await api.categories()
  } finally { ct.busy = false }
}

const FLAGS = ['REPAIRING', 'SCRAP_PENDING', 'WARRANTY', 'FULL']
onMounted(async () => {
  ;[cats.value, depts.value] = await Promise.all([api.categories(), api.depts()])
  load()
})
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <el-input v-model="q.keyword" :placeholder="t('asset.keywordPh')" clearable style="width: 200px" data-test="asset-keyword" @keyup.enter="search" @clear="search" />
        <el-select v-model="q.categoryId" clearable :placeholder="t('asset.allCategories')" style="width: 136px" data-test="asset-cat" @change="search">
          <el-option v-for="c in cats" :key="c.id" :value="c.id" :label="ln(c)" />
        </el-select>
        <el-select v-model="q.status" clearable :placeholder="t('asset.notScrapped')" style="width: 120px" data-test="asset-status" @change="search">
          <el-option v-for="s in ['IDLE', 'IN_USE', 'SCRAPPED']" :key="s" :value="s" :label="enumLabel('assetStatus', s)" />
        </el-select>
        <el-select v-model="q.deptId" clearable filterable :placeholder="t('asset.allDepts')" style="width: 150px" data-test="asset-dept" @change="search">
          <el-option value="0" :label="t('asset.inStore')" />
          <el-option v-for="d in depts" :key="d.id" :value="d.id" :label="deptLabel(d)" />
        </el-select>
        <el-select v-model="q.flag" clearable :placeholder="t('asset.flagPh')" style="width: 124px" data-test="asset-flag" @change="search">
          <el-option v-for="f in FLAGS" :key="f" :value="f" :label="t(`asset.flag.${f}`)" />
        </el-select>
        <el-button type="primary" data-test="asset-search" @click="search">{{ t('common.search') }}</el-button>
        <span class="flex1" />
        <el-button v-if="canEdit" type="primary" data-test="asset-new" @click="openCreate()">{{ t('asset.newCard') }}</el-button>
        <el-button v-if="canEdit" data-test="asset-import" @click="router.push('/asset/import')">{{ t('asset.import') }}</el-button>
        <el-button data-test="asset-cats" @click="ct.show = true">{{ t('asset.categories') }}</el-button>
        <el-button :loading="exporting" data-test="asset-export" @click="exportXlsx">{{ t('asset.export') }}</el-button>
      </div>
      <div v-if="totals" class="summary" data-test="asset-totals">
        <span>{{ t('asset.count') }}：<b>{{ totals.count }}</b></span>
        <span>{{ t('asset.originalValue') }}：<b>{{ amt(totals.originalValue) }}</b></span>
        <span>{{ t('asset.accDep') }}：<b>{{ amt(totals.accDep) }}</b></span>
        <span>{{ t('asset.netValue') }}：<b data-test="asset-total-net">{{ amt(totals.netValue) }}</b></span>
      </div>
      <el-table v-loading="loading" :data="rows" border stripe size="small" data-test="asset-table">
        <el-table-column :label="t('asset.assetNo')" width="124">
          <template #default="{ row }"><el-link v-if="row?.id" type="primary" data-test="asset-row-no" @click="detail?.open(row.id)">{{ row.assetNo }}</el-link></template>
        </el-table-column>
        <el-table-column :label="t('asset.name')" min-width="156" show-overflow-tooltip>
          <template #default="{ row }"><template v-if="row?.id">{{ ln(row) }} <span class="muted">{{ row.model }} · {{ row.categoryName }}</span></template></template>
        </el-table-column>
        <el-table-column :label="t('common.status')" :width="locale === 'en-US' ? 136 : 126">
          <template #default="{ row }">
            <template v-if="row?.id">
              <el-tag :type="ASSET_TAG[row.status]" size="small">{{ enumLabel('assetStatus', row.status) }}</el-tag>
              <el-tag v-if="row.repairing" type="warning" size="small" class="ml4">{{ t('asset.repairingShort') }}</el-tag>
              <el-tag v-if="row.scrapPending" type="danger" effect="plain" size="small" class="ml4">{{ t('asset.scrapPendingShort') }}</el-tag>
            </template>
          </template>
        </el-table-column>
        <el-table-column :label="t('asset.useDept')" width="110" show-overflow-tooltip>
          <template #default="{ row }">{{ row?.id ? (row.useDeptName ?? (row.status === 'IDLE' ? t('asset.inStore') : '')) : '' }}</template>
        </el-table-column>
        <el-table-column :label="t('asset.originalValue')" width="116" align="right"><template #default="{ row }">{{ amt(row?.originalValue) }}</template></el-table-column>
        <el-table-column :label="t('asset.depProgress')" width="84" align="center">
          <template #default="{ row }"><span v-if="row?.id" :class="{ full: row.depMonths >= row.lifeMonths }">{{ row.depMonths }}/{{ row.lifeMonths }}</span></template>
        </el-table-column>
        <el-table-column :label="t('asset.accDep')" width="116" align="right"><template #default="{ row }">{{ amt(row?.accDep) }}</template></el-table-column>
        <el-table-column :label="t('asset.netValue')" width="116" align="right"><template #default="{ row }"><b>{{ amt(row?.netValue) }}</b></template></el-table-column>
        <el-table-column :label="t('common.actions')" :width="locale === 'en-US' ? 240 : 186" fixed="right">
          <template #default="{ row }">
            <template v-if="row?.id && row.status !== 'SCRAPPED'">
              <template v-if="canEdit && !row.scrapPending">
                <el-button v-if="row.status === 'IDLE'" link type="primary" data-test="asset-assign" @click="openMove(row, 'assign')">{{ t('asset.assign') }}</el-button>
                <template v-else>
                  <el-button link type="primary" data-test="asset-transfer" @click="openMove(row, 'transfer')">{{ t('asset.transfer') }}</el-button>
                  <el-button link type="primary" data-test="asset-return" @click="openMove(row, 'return')">{{ t('asset.returnBack') }}</el-button>
                </template>
              </template>
              <el-button v-if="canEdit" link type="primary" data-test="asset-edit" @click="openEdit(row)">{{ t('common.edit') }}</el-button>
              <el-dropdown v-if="canEdit || canRepair || canScrap" trigger="click" class="ml8">
                <el-button link type="primary" data-test="asset-more">{{ t('asset.more') }}</el-button>
                <template #dropdown>
                  <el-dropdown-menu>
                    <el-dropdown-item v-if="canEdit" data-test="asset-copy" @click="openCreate(row)">{{ t('asset.copy') }}</el-dropdown-item>
                    <el-dropdown-item v-if="canRepair" :disabled="row.repairing" data-test="asset-repair" @click="openRepair(row)">{{ t('asset.report') }}</el-dropdown-item>
                    <el-dropdown-item v-if="canScrap" :disabled="row.scrapPending" data-test="asset-scrap" @click="openScrap(row)">{{ t('asset.applyScrap') }}</el-dropdown-item>
                  </el-dropdown-menu>
                </template>
              </el-dropdown>
            </template>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination v-model:current-page="q.page" v-model:page-size="q.size" class="pager" layout="total, sizes, prev, pager, next" :total="total"
                     :page-sizes="[20, 50, 100]" @current-change="load" @size-change="search" />
    </div>

    <!-- 建卡 / 修改 -->
    <el-dialog v-model="ed.show" :title="ed.id ? t('asset.editCard') : t('asset.newCard')" width="820px" :close-on-click-modal="false" data-test="asset-dialog">
      <el-alert v-if="ed.locked" type="warning" :closable="false" class="mb8" :title="t('asset.lockedHint')" />
      <el-form :label-width="locale === 'en-US' ? '132px' : '96px'" size="default" class="grid">
        <el-form-item :label="t('asset.name')" required><el-input v-model="ed.f.name" maxlength="100" data-test="asset-f-name" /></el-form-item>
        <el-form-item :label="t('asset.nameEn')"><el-input v-model="ed.f.nameEn" maxlength="200" /></el-form-item>
        <el-form-item :label="t('asset.category')" required>
          <el-select v-model="ed.f.categoryId" filterable style="width: 100%" data-test="asset-f-cat" @change="onCat">
            <el-option v-for="c in activeCats" :key="c.id" :value="c.id" :label="`${c.code} ${ln(c)}`" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('asset.model')"><el-input v-model="ed.f.model" maxlength="100" data-test="asset-f-model" /></el-form-item>
        <el-form-item :label="t('asset.brand')"><el-input v-model="ed.f.brand" maxlength="100" /></el-form-item>
        <el-form-item :label="t('asset.serialNo')"><el-input v-model="ed.f.serialNo" maxlength="64" :placeholder="(ed.f.copies ?? 1) > 1 ? t('asset.serialFirstOnly') : ''" /></el-form-item>
        <el-form-item :label="t('asset.supplier')"><el-input v-model="ed.f.supplierName" maxlength="100" /></el-form-item>
        <el-form-item :label="t('asset.invoiceNo')"><el-input v-model="ed.f.invoiceNo" maxlength="50" /></el-form-item>
        <el-form-item :label="t('asset.purchaseDate')"><el-date-picker v-model="ed.f.purchaseDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" /></el-form-item>
        <el-form-item :label="t('asset.startDate')" required>
          <el-date-picker v-model="ed.f.startDate" type="date" value-format="YYYY-MM-DD" :disabled="ed.locked" style="width: 100%" />
        </el-form-item>
        <el-form-item :label="t('asset.originalValue')" required>
          <el-input-number v-model="ed.f.originalValue" :min="0.01" :precision="2" :controls="false" :disabled="ed.locked" style="width: 100%" data-test="asset-f-value" />
        </el-form-item>
        <el-form-item :label="t('asset.residualRate')">
          <el-input-number v-model="ed.residualPct" :min="0" :max="50" :precision="2" :controls="false" :disabled="ed.locked" style="width: 120px" data-test="asset-f-rate" /><span class="ml8">%</span>
        </el-form-item>
        <el-form-item :label="t('asset.lifeMonths')">
          <el-input-number v-model="ed.f.lifeMonths" :min="1" :max="600" :controls="false" :disabled="ed.locked" style="width: 120px" data-test="asset-f-life" />
          <span class="muted ml8">{{ t('asset.monthlyPreview') }} {{ monthlyPreview }}</span>
        </el-form-item>
        <el-form-item :label="t('asset.warrantyUntil')"><el-date-picker v-model="ed.f.warrantyUntil" type="date" value-format="YYYY-MM-DD" style="width: 100%" /></el-form-item>
        <el-form-item v-if="!ed.id" :label="t('asset.useDept')">
          <el-select v-model="ed.f.useDeptId" clearable filterable :placeholder="t('asset.inStore')" style="width: 100%" data-test="asset-f-dept">
            <el-option v-for="d in depts" :key="d.id" :value="d.id" :label="deptLabel(d)" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('asset.keeper')"><el-input v-model="ed.f.keeper" maxlength="50" /></el-form-item>
        <el-form-item :label="t('asset.location')"><el-input v-model="ed.f.location" maxlength="100" /></el-form-item>
        <el-form-item v-if="!ed.id" :label="t('asset.copies')">
          <el-input-number v-model="ed.f.copies" :min="1" :max="50" style="width: 120px" data-test="asset-f-copies" /><span class="muted ml8">{{ t('asset.copiesHint') }}</span>
        </el-form-item>
        <el-form-item :label="t('common.remarks')" class="span2"><el-input v-model="ed.f.remark" maxlength="200" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="ed.show = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="ed.busy" data-test="asset-f-save" @click="save">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>

    <!-- 领用 / 调拨 / 退回 -->
    <el-dialog v-model="mv.show" :title="t(`asset.moveTitle.${mv.act}`)" width="520px" :close-on-click-modal="false" data-test="asset-move-dialog">
      <p v-if="mv.row" class="mb8"><b>{{ mv.row.assetNo }}</b> {{ ln(mv.row) }}<span v-if="mv.row.useDeptName" class="muted">（{{ t('asset.currentDept') }}：{{ mv.row.useDeptName }}）</span></p>
      <el-form label-width="96px">
        <el-form-item v-if="mv.act !== 'return'" :label="mv.act === 'assign' ? t('asset.assignDept') : t('asset.toDept')" required>
          <el-select v-model="mv.f.deptId" filterable style="width: 100%" data-test="asset-move-dept">
            <el-option v-for="d in moveDepts" :key="d.id" :value="d.id" :label="deptLabel(d)" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="mv.act !== 'return'" :label="t('asset.keeper')"><el-input v-model="mv.f.keeper" maxlength="50" data-test="asset-move-keeper" /></el-form-item>
        <el-form-item :label="t('asset.location')"><el-input v-model="mv.f.location" maxlength="100" :placeholder="mv.act === 'return' ? t('asset.returnLocationPh') : ''" /></el-form-item>
        <el-form-item :label="t('asset.moveDate')"><el-date-picker v-model="mv.f.moveDate" type="date" value-format="YYYY-MM-DD" :clearable="false" style="width: 100%" /></el-form-item>
        <el-form-item :label="t('common.remarks')"><el-input v-model="mv.f.remark" maxlength="200" /></el-form-item>
      </el-form>
      <el-alert type="info" :closable="false" :title="t('asset.moveDepHint')" />
      <template #footer>
        <el-button @click="mv.show = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="mv.busy" data-test="asset-move-ok" @click="doMove">{{ t('common.confirm') }}</el-button>
      </template>
    </el-dialog>

    <!-- 报修 -->
    <el-dialog v-model="rp.show" :title="t('asset.report')" width="520px" :close-on-click-modal="false" data-test="asset-repair-dialog">
      <p v-if="rp.row" class="mb8"><b>{{ rp.row.assetNo }}</b> {{ ln(rp.row) }}</p>
      <el-form label-width="96px">
        <el-form-item :label="t('asset.faultDesc')" required><el-input v-model="rp.faultDesc" type="textarea" :rows="3" maxlength="500" data-test="asset-repair-fault" /></el-form-item>
        <el-form-item :label="t('asset.contact')"><el-input v-model="rp.contact" maxlength="50" /></el-form-item>
        <el-form-item :label="t('asset.urgent')"><el-switch v-model="rp.urgent" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="rp.show = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="rp.busy" data-test="asset-repair-ok" @click="doRepair">{{ t('common.confirm') }}</el-button>
      </template>
    </el-dialog>

    <!-- 申请报废 -->
    <el-dialog v-model="sc.show" :title="t('asset.applyScrap')" width="520px" :close-on-click-modal="false" data-test="asset-scrap-dialog">
      <p v-if="sc.row" class="mb8"><b>{{ sc.row.assetNo }}</b> {{ ln(sc.row) }} · {{ t('asset.netValue') }} {{ amt(sc.row.netValue) }}</p>
      <el-form label-width="96px">
        <el-form-item :label="t('asset.scrapReason')" required><el-input v-model="sc.reason" type="textarea" :rows="3" maxlength="500" data-test="asset-scrap-reason" /></el-form-item>
        <el-form-item :label="t('asset.disposalMode')">
          <el-radio-group v-model="sc.disposalMode"><el-radio v-for="m in DISPOSALS" :key="m" :value="m">{{ enumLabel('disposalMode', m) }}</el-radio></el-radio-group>
        </el-form-item>
      </el-form>
      <el-alert type="info" :closable="false" :title="t('asset.scrapHint')" />
      <template #footer>
        <el-button @click="sc.show = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="sc.busy" data-test="asset-scrap-ok" @click="doScrap">{{ t('common.confirm') }}</el-button>
      </template>
    </el-dialog>

    <!-- 类别 -->
    <el-dialog v-model="ct.show" :title="t('asset.categories')" width="760px" data-test="asset-cat-dialog">
      <div v-if="canEdit" class="mb8"><el-button type="primary" size="small" data-test="asset-cat-new" @click="editCat()">{{ t('common.add') }}</el-button></div>
      <el-table :data="cats" border size="small" max-height="460">
        <el-table-column :label="t('common.code')" prop="code" width="80" />
        <el-table-column :label="t('common.name')" min-width="140"><template #default="{ row }">{{ row ? ln(row) : '' }}</template></el-table-column>
        <el-table-column :label="t('asset.lifeYears')" prop="lifeYears" width="100" align="center" />
        <el-table-column :label="t('asset.residualRate')" width="90" align="center"><template #default="{ row }">{{ pct(row?.residualRate) }}</template></el-table-column>
        <el-table-column :label="t('asset.inUseCount')" prop="assetCount" width="90" align="center" />
        <el-table-column :label="t('common.status')" width="80"><template #default="{ row }"><el-tag v-if="row" :type="row.status === 1 ? 'success' : 'info'" size="small">{{ row.status === 1 ? t('common.enabled') : t('common.disabled') }}</el-tag></template></el-table-column>
        <el-table-column v-if="canEdit" :label="t('common.actions')" width="80"><template #default="{ row }"><el-button v-if="row" link type="primary" @click="editCat(row)">{{ t('common.edit') }}</el-button></template></el-table-column>
      </el-table>
      <p class="muted mt8">{{ t('asset.catHint') }}</p>
    </el-dialog>
    <el-dialog v-model="ct.edit" :title="ct.id ? t('common.edit') : t('common.add')" width="480px" append-to-body :close-on-click-modal="false">
      <el-form label-width="110px">
        <el-form-item :label="t('common.code')" required><el-input v-model="ct.f.code" maxlength="16" data-test="cat-f-code" /></el-form-item>
        <el-form-item :label="t('common.name')" required><el-input v-model="ct.f.name" maxlength="50" data-test="cat-f-name" /></el-form-item>
        <el-form-item :label="t('common.nameEn')"><el-input v-model="ct.f.nameEn" maxlength="100" /></el-form-item>
        <el-form-item :label="t('asset.lifeYears')" required><el-input-number v-model="ct.f.lifeYears" :min="1" :max="50" /></el-form-item>
        <el-form-item :label="t('asset.residualRate')"><el-input-number v-model="ct.f.residualRate" :min="0" :max="50" :precision="2" :controls="false" style="width: 120px" /><span class="ml8">%</span></el-form-item>
        <el-form-item :label="t('common.sort')"><el-input-number v-model="ct.f.sortNo" :min="0" /></el-form-item>
        <el-form-item :label="t('common.status')"><el-switch v-model="ct.f.status" :active-value="1" :inactive-value="0" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="ct.edit = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="ct.busy" data-test="cat-f-save" @click="saveCat">{{ t('common.save') }}</el-button>
      </template>
    </el-dialog>

    <AssetDetailDrawer ref="detail" />
  </div>
</template>

<style scoped>
.toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 12px; flex-wrap: wrap; }
.flex1 { flex: 1; }
.mb8 { margin-bottom: 8px; }
.mt8 { margin-top: 8px; }
.ml4 { margin-left: 4px; }
.ml8 { margin-left: 8px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.summary { display: flex; gap: 24px; margin-bottom: 8px; }
.full { color: var(--el-text-color-secondary); }
.pager { margin-top: 12px; justify-content: flex-end; }
.grid { display: grid; grid-template-columns: 1fr 1fr; column-gap: 12px; }
.span2 { grid-column: span 2; }
</style>
