<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import { ElMessage, ElMessageBox } from 'element-plus'
import { priceApi } from '@/api'
import type { PriceItemInfo, PriceListRow, PriceQuote, PriceVO } from '@/api/types'
import { useAuthStore } from '@/stores/auth'
import { useLocaleName } from '@/composables/useLocaleName'
import { useFormat } from '@/composables/useFormat'
import CatalogSelect from '@/components/catalog/CatalogSelect.vue'

/** 价格管理（PLT-07）：价目表、调价提交与审批、价格历史、计价试算。 */
const { t } = useI18n()
const auth = useAuthStore()
const { ln, locale } = useLocaleName()
const { dateTime, enumLabel } = useFormat()
const canEdit = computed(() => auth.has('catalog:price:edit'))
const canApprove = computed(() => auth.has('catalog:price:approve'))
const TYPES = ['CHARGE', 'DRUG', 'MATERIAL']
const KIND: Record<string, string> = { CHARGE: 'charges', DRUG: 'drugs', MATERIAL: 'materials' }
const DT = 'YYYY-MM-DDTHH:mm:ss'
const tab = ref('list')

// ---------- 价目表 ----------
const lq = reactive({ itemType: 'CHARGE', keyword: '', page: 1, size: 20 })
const listRows = ref<PriceListRow[]>([])
const listTotal = ref(0)
async function loadList() { const r = await priceApi.list(lq); listRows.value = r.records; listTotal.value = r.total }

// ---------- 调价记录 / 待审批 ----------
const rq = reactive({ status: 'PENDING', itemType: '', page: 1, size: 20 })
const recRows = ref<PriceVO[]>([])
const recTotal = ref(0)
async function loadRecords() { const r = await priceApi.records(rq); recRows.value = r.records; recTotal.value = r.total }
watch(tab, (v) => {
  if (v === 'pending') { rq.status = 'PENDING'; rq.page = 1; loadRecords() }
  if (v === 'records') { rq.status = ''; rq.page = 1; loadRecords() }
  if (v === 'list') loadList()
})

const num = (v?: number | null) => (v == null ? '' : String(Number(v)))
const period = (p: PriceVO) => `${p.status === 'PENDING' && p.effectiveOnApproval ? t('price.onApproval') : dateTime(p.effectiveFrom)} ~ ${p.effectiveTo ? dateTime(p.effectiveTo) : t('price.ongoing')}`
const statusType = (s: string) => ({ PENDING: 'warning', APPROVED: 'success', REJECTED: 'danger', VOID: 'info' })[s] as 'success'
const phaseType = (s?: string | null) => ({ CURRENT: 'success', FUTURE: 'primary', EXPIRED: 'info' })[s ?? ''] as 'success'

// ---------- 调价 ----------
const submitVisible = ref(false)
const submitItem = ref<PriceItemInfo>()
const sf = reactive({ mode: 'unit', packPrice: undefined as number | undefined, unitPrice: undefined as number | undefined,
  insurancePrice: undefined as number | undefined, effectiveFrom: '', effectiveTo: '' as string | null, reason: '', onApproval: false })
function openSubmit(row: PriceListRow) {
  submitItem.value = row.item
  const isPack = row.item.itemType !== 'CHARGE'
  Object.assign(sf, {
    mode: isPack ? 'pack' : 'unit', packPrice: row.current?.packPrice ?? undefined, unitPrice: row.current?.unitPrice ?? undefined,
    insurancePrice: row.current?.insurancePrice ?? undefined, effectiveFrom: dayjs().add(1, 'day').startOf('day').format(DT),
    effectiveTo: null, reason: '', onApproval: false,
  })
  submitVisible.value = true
}
const previewUnit = computed(() => {
  const i = submitItem.value
  if (!i || sf.mode !== 'pack' || sf.packPrice == null || !i.packQty) return null
  const f = 10 ** i.priceDecimals
  return (Math.round((sf.packPrice / Number(i.packQty)) * f + 1e-9) / f).toFixed(i.priceDecimals)
})
async function submit() {
  const i = submitItem.value!
  await priceApi.submit({
    itemType: i.itemType, itemCode: i.code, packPrice: sf.mode === 'pack' ? sf.packPrice : null,
    unitPrice: sf.mode === 'unit' ? sf.unitPrice : null, insurancePrice: sf.insurancePrice ?? null,
    effectiveFrom: sf.onApproval ? null : sf.effectiveFrom, effectiveTo: sf.effectiveTo || null, reason: sf.reason,
  })
  ElMessage.success(t('price.submitted'))
  submitVisible.value = false
  loadList()
}

// ---------- 审批 ----------
const selected = ref<PriceVO[]>([])
async function approveSelected() {
  const r = await ElMessageBox.prompt(t('price.approveBatchConfirm', { n: selected.value.length }), t('price.approveBatch'), { inputPlaceholder: t('price.commentPh') })
  const n = await priceApi.approveBatch(selected.value.map((x) => x.id), r.value || undefined)
  ElMessage.success(t('price.approvedN', { n }))
  refresh()
}
async function approve(p: PriceVO) {
  const r = await ElMessageBox.prompt(t('price.approveConfirm'), t('price.approve'), { inputPlaceholder: t('price.commentPh') })
  await priceApi.approve(p.id, r.value || undefined)
  ElMessage.success(t('common.operationDone'))
  refresh()
}
async function withComment(p: PriceVO, action: 'reject' | 'revoke') {
  const r = await ElMessageBox.prompt(action === 'revoke' ? t('price.revokeHint') : t('price.commentPh'), t(`price.${action}`), {
    inputPlaceholder: t('price.commentPh'), inputValidator: (v) => !!v?.trim(), inputErrorMessage: t('price.commentPh'), type: 'warning',
  })
  await priceApi[action](p.id, r.value)
  ElMessage.success(t('common.operationDone'))
  refresh()
}
async function withdraw(p: PriceVO) {
  await ElMessageBox.confirm(`${t('price.withdraw')}?`, t('common.confirmTitle'), { type: 'warning' })
  await priceApi.withdraw(p.id)
  refresh()
}
function refresh() {
  if (tab.value === 'list') loadList(); else loadRecords()
  if (historyVisible.value) loadHistory()
}

// ---------- 历史 ----------
const historyVisible = ref(false)
const historyItem = ref<PriceItemInfo>()
const historyRows = ref<PriceVO[]>([])
async function loadHistory() { historyRows.value = await priceApi.history(historyItem.value!.itemType, historyItem.value!.code) }
function openHistory(item: PriceItemInfo) { historyItem.value = item; historyVisible.value = true; loadHistory() }

// ---------- 试算 ----------
const qf = reactive({ itemType: 'DRUG', itemCode: undefined as string | undefined, qty: 1, at: '' as string | null })
const quote = ref<PriceQuote>()
watch(() => qf.itemType, () => { qf.itemCode = undefined; quote.value = undefined })
async function calc() {
  quote.value = undefined
  quote.value = await priceApi.quote({ itemType: qf.itemType, itemCode: qf.itemCode, qty: qf.qty, at: qf.at || undefined })
}

onMounted(loadList)
</script>

<template>
  <div class="page">
    <div class="card">
      <el-alert :title="t('price.rule')" type="info" :closable="false" show-icon style="margin-bottom: 12px" />
      <el-tabs v-model="tab">
        <el-tab-pane :label="t('price.list')" name="list">
          <div class="toolbar">
            <el-radio-group v-model="lq.itemType" @change="lq.page = 1; loadList()">
              <el-radio-button v-for="k in TYPES" :key="k" :value="k">{{ enumLabel('itemType', k) }}</el-radio-button>
            </el-radio-group>
            <el-input v-model="lq.keyword" :placeholder="t('catalog.searchPh')" clearable style="width: 240px" @keyup.enter="lq.page = 1; loadList()" />
            <el-button type="primary" @click="lq.page = 1; loadList()">{{ t('common.search') }}</el-button>
          </div>
          <el-table :data="listRows" border stripe>
            <el-table-column :label="t('catalog.code')" width="100" class-name="mono"><template #default="{ row }">{{ row.item.code }}</template></el-table-column>
            <el-table-column :label="t('catalog.name')" min-width="220">
              <template #default="{ row }">
                {{ ln(row.item) }}
                <el-tag v-if="row.item.status !== 1" type="info" size="small">{{ t('common.disabled') }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column :label="t('catalog.unit')" width="140">
              <template #default="{ row }">
                {{ row.item.unit }}
                <div v-if="row.item.packUnit" class="hint">{{ t('catalog.packText', { pack: row.item.packUnit, qty: num(row.item.packQty), unit: row.item.unit }) }}</div>
              </template>
            </el-table-column>
            <el-table-column :label="t('price.current')" width="130" align="right">
              <template #default="{ row }">
                <template v-if="row.current">
                  <b>{{ num(row.current.unitPrice) }}</b>
                  <div v-if="row.current.packPrice != null" class="hint">{{ num(row.current.packPrice) }}/{{ row.item.packUnit }}</div>
                </template>
                <el-tag v-else type="danger" size="small">{{ t('catalog.noPrice') }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column :label="t('price.insurancePrice')" width="130" align="right"><template #default="{ row }">{{ num(row.current?.insurancePrice) }}</template></el-table-column>
            <el-table-column :label="t('price.period')" min-width="200"><template #default="{ row }"><span v-if="row.current" class="hint">{{ period(row.current) }}</span></template></el-table-column>
            <el-table-column :label="t('price.next')" min-width="180">
              <template #default="{ row }">
                <span v-if="row.next">{{ num(row.next.unitPrice) }} <span class="hint">{{ dateTime(row.next.effectiveFrom) }}</span></span>
              </template>
            </el-table-column>
            <el-table-column :label="t('price.pendingCount')" width="90" align="center">
              <template #default="{ row }"><el-tag v-if="row.pendingCount" type="warning" size="small">{{ row.pendingCount }}</el-tag></template>
            </el-table-column>
            <el-table-column :label="t('common.actions')" :width="locale === 'en-US' ? 250 : 160" fixed="right">
              <template #default="{ row }">
                <el-button v-if="canEdit && row.item.status === 1" link type="primary" @click="openSubmit(row)">{{ t('price.change') }}</el-button>
                <el-button link type="primary" @click="openHistory(row.item)">{{ t('price.history') }}</el-button>
              </template>
            </el-table-column>
          </el-table>
          <div class="pager"><el-pagination v-model:current-page="lq.page" v-model:page-size="lq.size" :total="listTotal" layout="total, prev, pager, next" @change="loadList" /></div>
        </el-tab-pane>

        <el-tab-pane v-for="name in ['pending', 'records']" :key="name" :label="t(`price.${name}`)" :name="name">
          <div class="toolbar">
            <el-select v-model="rq.itemType" clearable :placeholder="t('price.itemType')" style="width: 140px" @change="rq.page = 1; loadRecords()">
              <el-option v-for="k in TYPES" :key="k" :value="k" :label="enumLabel('itemType', k)" />
            </el-select>
            <el-select v-if="name === 'records'" v-model="rq.status" clearable :placeholder="t('common.status')" style="width: 130px" @change="rq.page = 1; loadRecords()">
              <el-option v-for="s in ['PENDING', 'APPROVED', 'REJECTED', 'VOID']" :key="s" :value="s" :label="enumLabel('priceStatus', s)" />
            </el-select>
            <el-button @click="loadRecords">{{ t('common.refresh') }}</el-button>
            <el-button v-if="name === 'pending' && canApprove" type="success" :disabled="!selected.length" @click="approveSelected">
              {{ t('price.approveBatch') }}<template v-if="selected.length"> ({{ selected.length }})</template>
            </el-button>
          </div>
          <el-table :data="recRows" border stripe row-key="id" @selection-change="(v: PriceVO[]) => (selected = v)">
            <el-table-column v-if="name === 'pending' && canApprove" type="selection" width="40" />
            <el-table-column :label="t('price.itemType')" width="100"><template #default="{ row }">{{ enumLabel('itemType', row.itemType) }}</template></el-table-column>
            <el-table-column :label="t('catalog.name')" min-width="200">
              <template #default="{ row }">{{ ln({ name: row.itemName, nameEn: row.itemNameEn }) }} <span class="hint mono">{{ row.itemCode }}</span></template>
            </el-table-column>
            <el-table-column :label="t('price.version')" prop="priceVersion" width="70" />
            <el-table-column :label="t('price.unitPrice')" width="110" align="right">
              <template #default="{ row }">{{ num(row.unitPrice) }}<div v-if="row.packPrice != null" class="hint">{{ num(row.packPrice) }}/{{ row.packUnit }}</div></template>
            </el-table-column>
            <el-table-column :label="t('price.insurancePrice')" width="120" align="right"><template #default="{ row }">{{ num(row.insurancePrice) }}</template></el-table-column>
            <el-table-column :label="t('price.period')" min-width="200"><template #default="{ row }"><span class="hint">{{ period(row) }}</span></template></el-table-column>
            <el-table-column :label="t('price.reason')" prop="reason" min-width="160" show-overflow-tooltip />
            <el-table-column :label="t('price.submittedBy')" width="150">
              <template #default="{ row }">{{ row.submittedByName }}<div class="hint">{{ dateTime(row.submittedAt) }}</div></template>
            </el-table-column>
            <el-table-column :label="t('common.status')" width="100">
              <template #default="{ row }">
                <el-tag :type="statusType(row.status)" size="small">{{ enumLabel('priceStatus', row.status) }}</el-tag>
                <div v-if="row.phase" class="hint">{{ enumLabel('pricePhase', row.phase) }}</div>
              </template>
            </el-table-column>
            <el-table-column v-if="name === 'records'" :label="t('price.reviewedBy')" width="160">
              <template #default="{ row }">{{ row.reviewedByName }}<div class="hint">{{ row.reviewComment }}</div></template>
            </el-table-column>
            <el-table-column :label="t('common.actions')" width="150" fixed="right">
              <template #default="{ row }">
                <template v-if="row.status === 'PENDING'">
                  <el-button v-if="canApprove" link type="success" @click="approve(row)">{{ t('price.approve') }}</el-button>
                  <el-button v-if="canApprove" link type="danger" @click="withComment(row, 'reject')">{{ t('price.reject') }}</el-button>
                  <el-button v-if="canEdit" link type="warning" @click="withdraw(row)">{{ t('price.withdraw') }}</el-button>
                </template>
              </template>
            </el-table-column>
          </el-table>
          <div class="pager"><el-pagination v-model:current-page="rq.page" v-model:page-size="rq.size" :total="recTotal" layout="total, prev, pager, next" @change="loadRecords" /></div>
        </el-tab-pane>

        <el-tab-pane :label="t('price.quote')" name="quote">
          <el-form :model="qf" label-width="140px" style="max-width: 640px">
            <el-form-item :label="t('price.itemType')">
              <el-radio-group v-model="qf.itemType"><el-radio-button v-for="k in TYPES" :key="k" :value="k">{{ enumLabel('itemType', k) }}</el-radio-button></el-radio-group>
            </el-form-item>
            <el-form-item :label="t('catalog.name')"><CatalogSelect :key="qf.itemType" v-model="qf.itemCode" :kind="KIND[qf.itemType]!" :placeholder="t('itemCharge.pick')" /></el-form-item>
            <el-form-item :label="t('price.qty')"><el-input-number v-model="qf.qty" :min="0.0001" :precision="4" controls-position="right" style="width: 200px" /></el-form-item>
            <el-form-item :label="t('price.at')"><el-date-picker v-model="qf.at" type="datetime" :value-format="DT" :placeholder="t('price.atPh')" /></el-form-item>
            <el-form-item><el-button type="primary" :disabled="!qf.itemCode" @click="calc">{{ t('price.calc') }}</el-button></el-form-item>
          </el-form>
          <el-descriptions v-if="quote" :column="2" border style="max-width: 760px">
            <el-descriptions-item :label="t('catalog.name')">{{ quote.itemName }}</el-descriptions-item>
            <el-descriptions-item :label="t('price.version')">{{ quote.priceVersion }}</el-descriptions-item>
            <el-descriptions-item :label="t('price.unitPrice')">{{ num(quote.unitPrice) }} / {{ quote.unit }}</el-descriptions-item>
            <el-descriptions-item :label="t('price.qty')">{{ num(quote.qty) }} {{ quote.unit }}</el-descriptions-item>
            <el-descriptions-item :label="t('price.amount')"><b>{{ Number(quote.amount).toFixed(2) }}</b></el-descriptions-item>
            <el-descriptions-item :label="t('price.selfPay')">{{ Number(quote.selfPayExcess).toFixed(2) }}</el-descriptions-item>
          </el-descriptions>
          <p class="hint">{{ t('price.amountRule') }}</p>
        </el-tab-pane>
      </el-tabs>
    </div>

    <el-dialog v-model="submitVisible" :title="`${t('price.change')}: ${ln(submitItem)}`" width="620px">
      <el-form :model="sf" label-width="150px">
        <el-form-item v-if="submitItem?.itemType !== 'CHARGE'" :label="t('catalog.packing')">
          {{ t('catalog.packText', { pack: submitItem?.packUnit, qty: num(submitItem?.packQty), unit: submitItem?.unit }) }}
          <el-radio-group v-model="sf.mode" style="margin-left: 16px">
            <el-radio value="pack">{{ t('price.byPack') }}</el-radio><el-radio value="unit">{{ t('price.byUnit') }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="sf.mode === 'pack'" :label="`${t('price.packPrice')} /${submitItem?.packUnit}`" required>
          <el-input-number v-model="sf.packPrice" :min="0" :precision="4" controls-position="right" style="width: 200px" />
          <span class="hint" style="margin-left: 12px">→ {{ previewUnit ?? '' }} /{{ submitItem?.unit }}</span>
        </el-form-item>
        <el-form-item v-if="sf.mode === 'pack'" label=" "><span class="hint">{{ t('price.unitFromPack', { n: submitItem?.priceDecimals }) }}</span></el-form-item>
        <el-form-item v-else :label="`${t('price.unitPrice')} /${submitItem?.unit}`" required>
          <el-input-number v-model="sf.unitPrice" :min="0" :precision="submitItem?.priceDecimals" controls-position="right" style="width: 200px" />
        </el-form-item>
        <el-form-item :label="`${t('price.insurancePrice')} /${submitItem?.unit}`">
          <el-input-number v-model="sf.insurancePrice" :min="0" :precision="4" controls-position="right" :value-on-clear="null" style="width: 200px" />
        </el-form-item>
        <el-form-item :label="t('price.effectiveFrom')" :required="!sf.onApproval">
          <el-date-picker v-model="sf.effectiveFrom" type="datetime" :value-format="DT" :disabled="sf.onApproval" />
          <el-checkbox v-model="sf.onApproval" style="margin-left: 12px">{{ t('price.onApproval') }}</el-checkbox>
        </el-form-item>
        <el-form-item :label="t('price.effectiveTo')"><el-date-picker v-model="sf.effectiveTo" type="datetime" :value-format="DT" :placeholder="t('price.ongoing')" /></el-form-item>
        <el-form-item :label="t('price.reason')" required><el-input v-model="sf.reason" type="textarea" :rows="2" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="submitVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" @click="submit">{{ t('common.confirm') }}</el-button>
      </template>
    </el-dialog>

    <el-drawer v-model="historyVisible" :title="`${t('price.history')}: ${ln(historyItem)}`" size="980px">
      <el-table :data="historyRows" border stripe>
        <el-table-column :label="t('price.version')" prop="priceVersion" width="70" />
        <el-table-column :label="t('price.unitPrice')" width="100" align="right">
          <template #default="{ row }">{{ num(row.unitPrice) }}<div v-if="row.packPrice != null" class="hint">{{ num(row.packPrice) }}/{{ row.packUnit }}</div></template>
        </el-table-column>
        <el-table-column :label="t('price.insurancePrice')" width="120" align="right"><template #default="{ row }">{{ num(row.insurancePrice) }}</template></el-table-column>
        <el-table-column :label="t('price.period')" min-width="210"><template #default="{ row }">{{ period(row) }}</template></el-table-column>
        <el-table-column :label="t('common.status')" width="110">
          <template #default="{ row }">
            <el-tag v-if="row.phase" :type="phaseType(row.phase)" size="small">{{ enumLabel('pricePhase', row.phase) }}</el-tag>
            <el-tag v-else :type="statusType(row.status)" size="small">{{ enumLabel('priceStatus', row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('price.reason')" min-width="150" show-overflow-tooltip>
          <template #default="{ row }">{{ row.reviewComment === 'AUTO_CONTINUE' ? t('price.autoContinue') : row.reason }}</template>
        </el-table-column>
        <el-table-column :label="t('price.submittedBy')" width="90" prop="submittedByName" />
        <el-table-column :label="t('price.reviewedBy')" width="140">
          <template #default="{ row }">{{ row.reviewedByName }}<div v-if="row.reviewComment && row.reviewComment !== 'AUTO_CONTINUE'" class="hint">{{ row.reviewComment }}</div></template>
        </el-table-column>
        <el-table-column v-if="canApprove" :label="t('common.actions')" width="80" fixed="right">
          <template #default="{ row }">
            <el-button v-if="row.phase === 'FUTURE'" link type="danger" @click="withComment(row, 'revoke')">{{ t('price.revoke') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-drawer>
  </div>
</template>
