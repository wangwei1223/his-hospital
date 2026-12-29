<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import { ElMessage } from 'element-plus'
import { feeApi } from '@/api'
import type { FeeDetail, FeeItemOption, FeeRow } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useDictStore } from '@/stores/dict'
import { money } from './useIpd'
import { qtyText, sourceKey, sourceTag, useFees } from './useFees'

/**
 * 住院费用（IPD-08）：账户、费用明细（日期 / 类别筛选）、分类与按日汇总、打印一日清单。
 * editable：病区护士补记账、冲账。
 */
const props = defineProps<{ admissionId: string; editable?: boolean }>()
const emit = defineEmits<{ changed: [] }>()
const { t } = useI18n()
const { dateTime, enumLabel } = useFormat()
const dict = useDictStore()
const { itemName, categoryName, printDailyLists } = useFees()

const d = ref<FeeDetail | null>(null)
const loading = ref(false)
const range = ref<[string, string] | null>(null)
const category = ref('')
const tab = ref<'rows' | 'category' | 'day'>('rows')
const hideReversed = ref(false)

async function load() {
  loading.value = true
  try {
    d.value = await feeApi.detail(props.admissionId, { from: range.value?.[0], to: range.value?.[1], category: category.value || undefined })
  } finally { loading.value = false }
}
watch(() => props.admissionId, () => { range.value = null; category.value = ''; load() }, { immediate: true })
watch([range, category], load)
dict.load(['FEE_CATEGORY', 'GENDER'])

const canEdit = computed(() => props.editable && !!d.value?.writable)
/** 隐藏已冲完的原明细和对应冲账行，方便核对。 */
const rows = computed(() => {
  const list = d.value?.rows ?? []
  if (!hideReversed.value) return list
  const fully = new Set(list.filter((r) => Number(r.qty) > 0 && Number(r.reversedQty) >= Number(r.qty)).map((r) => r.id))
  return list.filter((r) => !fully.has(r.id) && !(r.origChargeId && fully.has(r.origChargeId)))
})
const categories = computed(() => (dict.items.FEE_CATEGORY ?? []).map((x) => x.itemCode))
const total = (list: { amount: number }[]) => list.reduce((s, x) => s + Number(x.amount), 0)

function dayRange(days: number) {
  range.value = [dayjs().subtract(days - 1, 'day').format('YYYY-MM-DD'), dayjs().format('YYYY-MM-DD')]
}

// ---------------------------------------------------------------- 一日清单
const listDate = ref(dayjs().subtract(1, 'day').format('YYYY-MM-DD'))
const printing = ref(false)
async function printList() {
  printing.value = true
  try {
    const lists = await feeApi.dailyList({ admissionIds: [props.admissionId], date: listDate.value })
    if (!lists.length) { ElMessage.warning(t('ipc.noList')); return }
    await printDailyLists(lists)
  } finally { printing.value = false }
}

// ---------------------------------------------------------------- 冲账
const rev = reactive({ open: false, row: null as FeeRow | null, qty: 1, reason: '', busy: false })
const REASONS = ['leave', 'wrong', 'own', 'notUsed'] as const
function openReverse(r: FeeRow) {
  Object.assign(rev, { open: true, row: r, qty: Number(r.reversibleQty), reason: '', busy: false })
}
async function doReverse() {
  if (!rev.row) return
  if (!rev.reason.trim()) { ElMessage.warning(t('ipc.reasonRequired')); return }
  rev.busy = true
  try {
    const n = await feeApi.reverse(props.admissionId, rev.row.id, rev.qty, rev.reason.trim())
    ElMessage.success(t('ipc.reversedOk', { name: itemName(n), amount: money(-Number(n.amount)) }))
    rev.open = false
    await load(); emit('changed')
  } finally { rev.busy = false }
}

// ---------------------------------------------------------------- 补记账
interface Line { item: FeeItemOption; qty: number }
const add = reactive({ open: false, lines: [] as Line[], remark: '', busy: false })
const options = ref<FeeItemOption[]>([])
const picker = ref('')
const searching = ref(false)
async function search(k: string) {
  searching.value = true
  try { options.value = await feeApi.items(k || undefined) } finally { searching.value = false }
}
function openAdd() {
  Object.assign(add, { open: true, lines: [], remark: '', busy: false })
  picker.value = ''
  search('')
}
function pick(key: string) {
  const o = options.value.find((x) => `${x.itemType}:${x.code}` === key)
  picker.value = ''
  if (!o) return
  const ex = add.lines.find((l) => l.item.itemType === o.itemType && l.item.code === o.code)
  if (ex) ex.qty += 1
  else add.lines.push({ item: o, qty: 1 })
}
const addTotal = computed(() => add.lines.reduce((s, l) => s + Number(l.item.unitPrice) * (l.qty || 0), 0))
async function doAdd() {
  if (!add.lines.length) { ElMessage.warning(t('ipc.emptyLines')); return }
  add.busy = true
  try {
    const rows = await feeApi.add(props.admissionId, {
      lines: add.lines.map((l) => ({ itemType: l.item.itemType, itemCode: l.item.code, qty: l.qty })), remark: add.remark.trim() || undefined,
    })
    ElMessage.success(t('ipc.addedOk', { n: rows.length, amount: money(total(rows)) }))
    add.open = false
    await load(); emit('changed')
  } finally { add.busy = false }
}

defineExpose({ reload: load })
</script>

<template>
  <div v-loading="loading" class="fee-panel">
    <template v-if="d">
      <div class="money">
        <div><span>{{ t('ipd.depositTotal') }}</span><b data-test="fee-deposit">{{ money(d.deposit) }}</b></div>
        <div><span>{{ t('ipd.chargesTotal') }}</span><b data-test="fee-charges">{{ money(d.charges) }}</b></div>
        <div><span>{{ t('ipd.balance') }}</span><b :class="{ low: Number(d.balance) < 0 }" data-test="fee-balance">{{ money(d.balance) }}</b></div>
      </div>
      <div class="toolbar">
        <el-date-picker v-model="range" type="daterange" value-format="YYYY-MM-DD" size="small" :start-placeholder="t('ipc.from')"
                        :end-placeholder="t('ipc.to')" style="width: 240px" data-test="fee-range" />
        <el-button-group>
          <el-button size="small" @click="dayRange(1)">{{ t('ipc.today') }}</el-button>
          <el-button size="small" @click="dayRange(3)">{{ t('ipc.last3') }}</el-button>
          <el-button size="small" @click="range = null">{{ t('ipc.allDays') }}</el-button>
        </el-button-group>
        <el-select v-model="category" size="small" clearable :placeholder="t('ipc.allCategories')" style="width: 130px" data-test="fee-category">
          <el-option v-for="c in categories" :key="c" :value="c" :label="categoryName(c)" />
        </el-select>
        <span style="flex: 1" />
        <el-date-picker v-model="listDate" type="date" value-format="YYYY-MM-DD" size="small" style="width: 130px" :clearable="false" data-test="list-date" />
        <el-button size="small" :loading="printing" data-test="print-list" @click="printList">{{ t('ipc.printList') }}</el-button>
        <el-button v-if="canEdit" size="small" type="primary" data-test="fee-add" @click="openAdd">{{ t('ipc.add') }}</el-button>
      </div>

      <el-tabs v-model="tab" data-test="fee-tabs">
        <el-tab-pane name="rows" :label="t('ipc.rowsTab', { n: d.rows.length })">
          <div class="sumline">
            <span>{{ t('ipc.rangeTotal') }} <b data-test="fee-range-total">{{ money(d.rangeTotal) }}</b></span>
            <el-checkbox v-model="hideReversed" size="small">{{ t('ipc.hideReversed') }}</el-checkbox>
          </div>
          <el-table :data="rows" size="small" max-height="calc(100vh - 380px)" :empty-text="t('ipc.noRows')" data-test="fee-table"
                    :row-class-name="({ row }: { row: FeeRow }) => (Number(row.qty) < 0 ? 'neg' : '')">
            <el-table-column :label="t('ipc.chargeTime')" width="128"><template #default="{ row }">{{ dateTime(row.chargeTime).slice(0, 16) }}</template></el-table-column>
            <el-table-column :label="t('ipc.category')" width="108" show-overflow-tooltip><template #default="{ row }">{{ categoryName(row.feeCategory) }}</template></el-table-column>
            <el-table-column :label="t('ipc.item')" min-width="150" show-overflow-tooltip>
              <template #default="{ row }">
                {{ itemName(row) }}<span v-if="row.spec" class="hint"> {{ row.spec }}</span>
              </template>
            </el-table-column>
            <el-table-column :label="t('ipc.qty')" width="70" align="right">
              <template #default="{ row }">{{ qtyText(row.qty) }}{{ row.unit ?? '' }}</template>
            </el-table-column>
            <el-table-column :label="t('ipc.price')" width="80" align="right"><template #default="{ row }">{{ money(row.unitPrice) }}</template></el-table-column>
            <el-table-column :label="t('ipc.amount')" width="86" align="right"><template #default="{ row }"><b>{{ money(row.amount) }}</b></template></el-table-column>
            <el-table-column :label="t('ipc.source')" width="104">
              <template #default="{ row }"><el-tag size="small" :type="sourceTag(sourceKey(row))" effect="plain">{{ enumLabel('feeSource', sourceKey(row)) }}</el-tag></template>
            </el-table-column>
            <el-table-column :label="t('ipc.remark')" min-width="120" show-overflow-tooltip>
              <template #default="{ row }">
                <span v-if="Number(row.reversedQty) > 0" class="rev">{{ t('ipc.reversedQty', { n: qtyText(row.reversedQty) }) }}</span>
                {{ row.remark ?? '' }}<span v-if="row.operatorName" class="hint"> · {{ row.operatorName }}</span>
              </template>
            </el-table-column>
            <el-table-column v-if="canEdit" :label="t('common.actions')" width="86" fixed="right">
              <template #default="{ row }">
                <el-button v-if="Number(row.reversibleQty) > 0" link type="danger" :data-test="`rev-${row.id}`" @click="openReverse(row)">{{ t('ipc.reverse') }}</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
        <el-tab-pane name="category" :label="t('ipc.byCategory')">
          <el-table :data="d.byCategory" size="small" show-summary :summary-method="() => [t('ipc.total'), money(total(d!.byCategory))]" style="max-width: 420px" data-test="fee-by-cat">
            <el-table-column :label="t('ipc.category')"><template #default="{ row }">{{ categoryName(row.key) }}</template></el-table-column>
            <el-table-column :label="t('ipc.amount')" align="right"><template #default="{ row }">{{ money(row.amount) }}</template></el-table-column>
          </el-table>
        </el-tab-pane>
        <el-tab-pane name="day" :label="t('ipc.byDay')">
          <el-table :data="[...d.byDay].reverse()" size="small" show-summary :summary-method="() => [t('ipc.total'), money(total(d!.byDay))]" style="max-width: 420px" data-test="fee-by-day">
            <el-table-column :label="t('ipc.date')" prop="key" />
            <el-table-column :label="t('ipc.amount')" align="right"><template #default="{ row }">{{ money(row.amount) }}</template></el-table-column>
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </template>

    <el-dialog v-model="rev.open" :title="t('ipc.reverseTitle')" width="460px" append-to-body data-test="reverse-dialog">
      <template v-if="rev.row">
        <p class="rev-item"><b>{{ itemName(rev.row) }}</b> {{ qtyText(rev.row.qty) }}{{ rev.row.unit ?? '' }} × {{ money(rev.row.unitPrice) }}
          <span class="hint">{{ dateTime(rev.row.chargeTime).slice(0, 16) }}</span></p>
        <el-form label-width="90px" size="small">
          <el-form-item :label="t('ipc.reverseQty')">
            <el-input-number v-model="rev.qty" :min="0.01" :max="Number(rev.row.reversibleQty)" :step="1" :precision="2" data-test="rev-qty" />
            <span class="hint" style="margin-left: 8px">{{ t('ipc.maxQty', { n: qtyText(rev.row.reversibleQty) }) }}</span>
          </el-form-item>
          <el-form-item :label="t('ipc.reason')" required>
            <el-input v-model="rev.reason" maxlength="200" data-test="rev-reason" />
            <div class="quick">
              <el-tag v-for="r in REASONS" :key="r" size="small" effect="plain" @click="rev.reason = t(`ipc.reasons.${r}`)">{{ t(`ipc.reasons.${r}`) }}</el-tag>
            </div>
          </el-form-item>
          <el-form-item :label="t('ipc.amount')"><b class="low">-{{ money(Number(rev.row.unitPrice) * rev.qty) }}</b></el-form-item>
        </el-form>
      </template>
      <template #footer>
        <el-button @click="rev.open = false">{{ t('common.cancel') }}</el-button>
        <el-button type="danger" :loading="rev.busy" data-test="rev-ok" @click="doReverse">{{ t('ipc.reverse') }}</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="add.open" :title="t('ipc.addTitle')" width="680px" append-to-body data-test="add-dialog">
      <el-select v-model="picker" filterable remote :remote-method="search" :loading="searching" :placeholder="t('ipc.itemPh')" style="width: 100%"
                 data-test="add-picker" @change="pick">
        <el-option v-for="o in options" :key="`${o.itemType}:${o.code}`" :value="`${o.itemType}:${o.code}`" :label="itemName(o)">
          <span>{{ itemName(o) }}</span><span class="hint"> {{ o.spec ?? '' }} · {{ categoryName(o.feeCategory) }}</span>
          <span class="opt-price">{{ money(o.unitPrice) }}/{{ o.unit }}</span>
        </el-option>
      </el-select>
      <el-table :data="add.lines" size="small" :empty-text="t('ipc.addHint')" style="margin-top: 8px" data-test="add-lines">
        <el-table-column :label="t('ipc.item')" min-width="180">
          <template #default="{ row }">{{ itemName(row.item) }}<span class="hint"> {{ row.item.spec ?? '' }}</span></template>
        </el-table-column>
        <el-table-column :label="t('ipc.category')" width="80"><template #default="{ row }">{{ categoryName(row.item.feeCategory) }}</template></el-table-column>
        <el-table-column :label="t('ipc.price')" width="80" align="right"><template #default="{ row }">{{ money(row.item.unitPrice) }}</template></el-table-column>
        <el-table-column :label="t('ipc.qty')" width="140">
          <template #default="{ row }">
            <el-input-number v-model="row.qty" :min="row.item.qtyDecimals ? 0.01 : 1" :max="9999" :precision="row.item.qtyDecimals || 0" size="small" style="width: 100px" />
            {{ row.item.unit }}
          </template>
        </el-table-column>
        <el-table-column :label="t('ipc.amount')" width="80" align="right"><template #default="{ row }">{{ money(Number(row.item.unitPrice) * (row.qty || 0)) }}</template></el-table-column>
        <el-table-column width="50">
          <template #default="{ $index }"><el-button link type="danger" @click="add.lines.splice($index, 1)">✕</el-button></template>
        </el-table-column>
      </el-table>
      <el-input v-model="add.remark" size="small" maxlength="200" :placeholder="t('ipc.remarkPh')" style="margin-top: 8px" data-test="add-remark" />
      <template #footer>
        <span class="add-total">{{ t('ipc.total') }} <b>{{ money(addTotal) }}</b></span>
        <el-button @click="add.open = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="add.busy" data-test="add-ok" @click="doAdd">{{ t('ipc.addOk') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.money { display: flex; gap: 12px; margin-bottom: 10px; }
.money > div { flex: 1; padding: 8px 12px; border-radius: 6px; background: var(--el-fill-color-light); display: flex; flex-direction: column; gap: 2px; }
.money span { color: var(--el-text-color-secondary); font-size: 12px; }
.money b { font-size: 18px; }
.low { color: var(--el-color-danger); }
.toolbar { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
.sumline { display: flex; gap: 16px; align-items: center; margin-bottom: 6px; }
.rev { color: var(--el-color-danger); margin-right: 4px; }
:deep(.neg) td { color: var(--el-color-danger); }
.quick { display: flex; gap: 6px; margin-top: 6px; flex-wrap: wrap; }
.quick .el-tag { cursor: pointer; }
.rev-item { margin: 0 0 12px; }
.opt-price { float: right; color: var(--el-text-color-secondary); }
.add-total { margin-right: 16px; }
</style>
