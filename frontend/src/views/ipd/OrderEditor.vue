<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { catalogApi, ipdApi, orgApi } from '@/api'
import type { Admission, CatalogRow, Dept, IpItemOption, IpOrder, IpOrderForm, OrderCategory, OrderType } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import DictSelect from '@/components/DictSelect.vue'
import { useClinic } from '@/views/opd/clinic/useClinic'
import { CATEGORIES, loadFreqs, useOrders } from './useOrders'

/**
 * 住院医嘱开立 / 修改（IPD-04）。按类别录入：西药 / 中成药（可成组）、中药、治疗、护理等级、饮食、检查检验、嘱托、
 * 转科（转入科室 / 病区，IPD-03）、出院（离院方式、计划出院时间，IPD-13）。
 * 保存为草稿；"保存并下达"由父页面接着做合理用药检查和下达。修改只针对一条医嘱（成组的频次、途径、开始时间由服务端同步到全组）。
 */
const props = defineProps<{ admission: Admission }>()
const emit = defineEmits<{ saved: [orders: IpOrder[], submit: boolean] }>()
const { t } = useI18n()
const { enumLabel } = useFormat()
const { ln } = useLocaleName()
const { freqLabel } = useClinic()
const { freqs } = useOrders()

interface Row {
  key: number; code: string; name: string; spec: string; doseUnit: string; unit: string; skinTest: boolean; abxLevel: string | null
  dose: number | null; route: string | null; frequency: string | null; days: number | null; qty: number | null; groupNo: number | null
  decoctMethod: string | null; remark: string; clinicalNote: string; price: number | null; options: (CatalogRow | IpItemOption)[]
}
let seq = 0
const blank = (): Row => ({ key: ++seq, code: '', name: '', spec: '', doseUnit: '', unit: '', skinTest: false, abxLevel: null, dose: null, route: null,
  frequency: null, days: null, qty: null, groupNo: null, decoctMethod: null, remark: '', clinicalNote: '', price: null, options: [] })

const show = ref(false)
const busy = ref(false)
const editId = ref<string>()
const cat = ref<OrderCategory>('DRUG')
const orderType = ref<OrderType>('LONG')
const startAt = ref<string | null>(null)
const remark = ref('')
const rows = ref<Row[]>([blank()])
const head = reactive({ herbForm: 'HERB_PIECE', herbDoses: 7 as number | null, decoction: 'SELF', herbFrequency: 'BID' as string | null, herbUsage: '',
  content: '', frequency: null as string | null, diet: null as string | null, illState: null as string | null,
  targetDeptId: '' as string, targetWardId: '' as string, dischargeWay: '1' as string | null })
const ipDepts = ref<Dept[]>([])
const ipWards = ref<Dept[]>([])
const nursingOptions = ref<IpItemOption[]>([])

/** 只能开临时 / 只能开长期的类别。 */
const fixedType = computed<OrderType | null>(() => (['HERBAL', 'EXAM', 'TRANSFER', 'DISCHARGE'].includes(cat.value) ? 'TEMP' : ['NURSING', 'DIET', 'CONDITION'].includes(cat.value) ? 'LONG' : null))
/** 出入转医嘱（转科、出院）：在院患者才能开。 */
const adtDisabled = computed(() => props.admission.status !== 'IN_WARD')
const multi = computed(() => ['DRUG', 'HERBAL', 'TREAT', 'EXAM'].includes(cat.value))
const isItem = computed(() => ['TREAT', 'EXAM'].includes(cat.value))

async function open(c: OrderCategory = 'DRUG', o?: IpOrder) {
  loadFreqs()
  editId.value = o?.id
  setCat(c)
  if (o) fromOrder(o)
  show.value = true
}
defineExpose({ open })

function setCat(c: OrderCategory) {
  cat.value = c
  orderType.value = fixedType.value ?? (c === 'EXAM' ? 'TEMP' : orderType.value)
  rows.value = [blank()]
  Object.assign(head, { herbForm: 'HERB_PIECE', herbDoses: 7, decoction: 'SELF', herbFrequency: 'BID', herbUsage: t('ipo.herbUsageDefault'),
    content: '', frequency: null, diet: null, illState: null, targetDeptId: '', targetWardId: '', dischargeWay: '1' })
  startAt.value = null
  remark.value = ''
  if (c === 'NURSING' && !nursingOptions.value.length) ipdApi.orderItems('NURSING').then((l) => { nursingOptions.value = l })
  if (c === 'TRANSFER' && !ipDepts.value.length) {
    Promise.all([orgApi.depts({}), ipdApi.wards()]).then(([d, w]) => {
      ipDepts.value = d.filter((x) => x.inpatient === 1 && x.unitType === 'DEPT' && x.status === 1)
      ipWards.value = w
    })
  }
}
/** 选转入科室时默认它下属的病区。 */
function pickTargetDept(id: string) {
  head.targetDeptId = id
  const w = ipWards.value.filter((x) => x.parentId === id)
  if (w.length === 1) head.targetWardId = w[0]!.id!
}

function fromOrder(o: IpOrder) {
  orderType.value = o.orderType
  startAt.value = o.startAt
  remark.value = o.remark ?? ''
  const name = ln({ name: o.itemName, nameEn: o.itemNameEn ?? undefined })
  if (o.category === 'HERBAL') {
    Object.assign(head, { herbForm: o.herbForm, herbDoses: o.herbDoses, decoction: o.decoction, herbFrequency: o.herbFrequency, herbUsage: o.herbUsage ?? '' })
    rows.value = o.herbs.map((h) => ({ ...blank(), code: h.drugCode, name: ln({ name: h.drugName, nameEn: h.drugNameEn ?? undefined }), unit: h.unit,
      dose: Number(h.dose), decoctMethod: h.decoctMethod ?? null, remark: h.remark ?? '' }))
  } else if (o.category === 'DIET') head.diet = o.itemCode ?? null
  else if (o.category === 'CONDITION') head.illState = o.itemCode ?? null
  else if (o.category === 'TEXT') Object.assign(head, { content: o.itemName, frequency: o.frequency ?? null })
  else if (o.category === 'NURSING') rows.value = [{ ...blank(), code: o.itemCode ?? '', name }]
  else if (o.category === 'TRANSFER') Object.assign(head, { targetDeptId: o.targetDeptId ?? '', targetWardId: o.targetWardId ?? '' })
  else if (o.category === 'DISCHARGE') head.dischargeWay = o.dischargeWay ?? '1'
  else rows.value = [{ ...blank(), code: o.itemCode ?? '', name, spec: o.spec ?? '', doseUnit: o.doseUnit ?? '', unit: o.unit ?? '', skinTest: o.skinTest,
    abxLevel: o.abxLevel ?? null, dose: o.dose == null ? null : Number(o.dose), route: o.route ?? null, frequency: o.frequency ?? null, days: o.days ?? null,
    qty: o.orderType === 'TEMP' && o.qty != null ? Number(o.qty) : null, clinicalNote: o.clinicalNote ?? '' }]
}

// ---------------------------------------------------------------- 检索
async function search(r: Row, q: string) {
  const k = q?.trim() ?? ''
  if (cat.value === 'DRUG' || cat.value === 'HERBAL') {
    if (!k) return
    const list = await catalogApi('drugs').options({ keyword: k, limit: 20, drugCategory: cat.value === 'HERBAL' ? head.herbForm : undefined })
    r.options = cat.value === 'HERBAL' ? list : list.filter((d) => d.drugCategory === 'WESTERN' || d.drugCategory === 'PATENT')
  } else r.options = await ipdApi.orderItems(cat.value, k || undefined)
}
function pick(r: Row, code: string) {
  const d = r.options.find((o) => o.code === code) as Record<string, unknown> | undefined
  if (!d) return
  const n = (v: unknown) => (v == null ? null : Number(v))
  const name = ln(d as { name: string; nameEn?: string })
  if (cat.value === 'DRUG') {
    Object.assign(r, { code, name, spec: d.spec ?? '', unit: d.unit ?? '', doseUnit: d.doseUnit ?? '', skinTest: d.skinTest === 1,
      abxLevel: d.antibacterialLevel ?? null, dose: n(d.defaultDose) ?? n(d.dosePerUnit), route: d.defaultRoute ?? 'PO',
      frequency: orderType.value === 'TEMP' ? 'ST' : (d.defaultFrequency ?? 'QD'), days: null, qty: null })
  } else if (cat.value === 'HERBAL') {
    Object.assign(r, { code, name, unit: d.unit ?? 'g', dose: n(d.defaultDose), decoctMethod: d.decoctMethod ?? null })
  } else {
    Object.assign(r, { code, name, unit: d.unit ?? '', price: n(d.price), frequency: cat.value === 'TREAT' && orderType.value === 'LONG' ? 'QD' : null })
  }
  if (multi.value && rows.value[rows.value.length - 1]?.code) rows.value.push(blank())
}
const removeRow = (r: Row) => { rows.value = rows.value.filter((x) => x !== r); if (!rows.value.length) rows.value.push(blank()) }
function changeType() {
  // 换长期 / 临时：西药"立即"只能临时用
  if (orderType.value === 'LONG') rows.value.forEach((r) => { if (r.frequency === 'ST') r.frequency = 'QD'; r.days = null; r.qty = null })
}

// ---------------------------------------------------------------- 保存
function forms(): IpOrderForm[] {
  const base = { orderType: orderType.value, category: cat.value, startAt: startAt.value, remark: remark.value || null }
  switch (cat.value) {
    case 'HERBAL': {
      const herbs = rows.value.filter((r) => r.code).map((r) => ({ drugCode: r.code, dose: r.dose, decoctMethod: r.decoctMethod, remark: r.remark || null }))
      return herbs.length ? [{ ...base, herbForm: head.herbForm, herbDoses: head.herbDoses, decoction: head.decoction, herbFrequency: head.herbFrequency,
        herbUsage: head.herbUsage, herbs }] : []
    }
    case 'DIET': return head.diet ? [{ ...base, itemCode: head.diet }] : []
    case 'CONDITION': return head.illState ? [{ ...base, itemCode: head.illState }] : []
    case 'TEXT': return head.content.trim() ? [{ ...base, content: head.content.trim(), frequency: head.frequency }] : []
    case 'TRANSFER': return head.targetDeptId ? [{ ...base, targetDeptId: head.targetDeptId, targetWardId: head.targetWardId || null }] : []
    case 'DISCHARGE': return [{ ...base, dischargeWay: head.dischargeWay }]
    default:
      return rows.value.filter((r) => r.code).map((r) => ({ ...base, itemCode: r.code, dose: r.dose, route: r.route, frequency: r.frequency, days: r.days,
        qty: r.qty, groupNo: cat.value === 'DRUG' ? r.groupNo : null, clinicalNote: r.clinicalNote || null }))
  }
}
async function save(submit: boolean) {
  const list = forms()
  if (!list.length) return ElMessage.warning(t('ipo.nothingToSave'))
  busy.value = true
  try {
    const saved = editId.value ? [await ipdApi.updateOrder(editId.value, list[0]!)] : await ipdApi.createOrders(props.admission.id, list)
    show.value = false
    if (!submit) ElMessage.success(t('ipo.draftSaved', { n: saved.length }))
    emit('saved', saved, submit)
  } finally { busy.value = false }
}
const title = computed(() => (editId.value ? t('ipo.editTitle') : t('ipo.newTitle')))
</script>

<template>
  <el-dialog v-model="show" :title="title" width="1080px" top="4vh" :close-on-click-modal="false" data-test="order-editor">
    <div class="head">
      <el-radio-group :model-value="cat" size="small" :disabled="!!editId" data-test="order-cat" @update:model-value="(c: unknown) => setCat(c as OrderCategory)">
        <el-radio-button v-for="c in CATEGORIES" :key="c" :value="c" :disabled="['TRANSFER', 'DISCHARGE'].includes(c) && adtDisabled">{{ enumLabel('orderCategory', c) }}</el-radio-button>
      </el-radio-group>
      <span class="grow" />
      <span class="lbl">{{ t('ipo.orderType') }}</span>
      <el-radio-group v-model="orderType" size="small" :disabled="!!fixedType" data-test="order-type" @change="changeType">
        <el-radio-button value="LONG">{{ enumLabel('orderType', 'LONG') }}</el-radio-button>
        <el-radio-button value="TEMP">{{ enumLabel('orderType', 'TEMP') }}</el-radio-button>
      </el-radio-group>
      <span class="lbl">{{ cat === 'DISCHARGE' ? t('ipo.dischargeAt') : t('ipo.startAt') }}</span>
      <el-date-picker v-model="startAt" type="datetime" size="small" value-format="YYYY-MM-DDTHH:mm:ss" format="YYYY-MM-DD HH:mm"
                      :placeholder="t('ipo.startNow')" style="width: 170px" data-test="start-at" />
    </div>

    <!-- 西药 / 中成药 -->
    <el-table v-if="cat === 'DRUG'" :data="rows" size="small" border row-key="key" data-test="order-rows">
      <el-table-column v-if="!editId" :label="t('clinic.group')" width="62">
        <template #default="{ row }"><el-input-number v-model="row.groupNo" :min="1" :max="9" :controls="false" size="small" style="width: 44px" data-test="group-no" /></template>
      </el-table-column>
      <el-table-column :label="t('clinic.drug')" min-width="240">
        <template #default="{ row }">
          <el-select :key="`${row.key}|${row.name}`" :model-value="row.code || undefined" filterable remote :remote-method="(q: string) => search(row, q)" size="small"
                     :placeholder="row.name || t('clinic.searchDrug')" class="w100" data-test="drug" @change="(c: string) => pick(row, c)">
            <el-option v-if="row.code && !row.options.some((o: { code?: string }) => o.code === row.code)" :value="row.code" :label="row.name" />
            <el-option v-for="d in row.options" :key="d.code" :value="d.code!" :label="ln(d as CatalogRow)">
              <span>{{ ln(d as CatalogRow) }}</span><span class="muted"> {{ (d as CatalogRow).spec }} · {{ enumLabel('drugCategory', (d as CatalogRow).drugCategory as string) }}</span>
            </el-option>
          </el-select>
          <div v-if="row.code" class="sub">
            {{ row.spec }}
            <el-tag v-if="row.skinTest" type="danger" size="small">{{ t('clinic.skinTest') }}</el-tag>
            <el-tag v-if="row.abxLevel && row.abxLevel !== 'NONE'" type="warning" size="small">{{ enumLabel('antibacterial', row.abxLevel) }}</el-tag>
          </div>
        </template>
      </el-table-column>
      <el-table-column :label="t('clinic.dose')" width="130">
        <template #default="{ row }"><el-input-number v-model="row.dose" :min="0" :controls="false" size="small" style="width: 70px" data-test="dose" /> {{ row.doseUnit }}</template>
      </el-table-column>
      <el-table-column :label="t('clinic.route')" width="120">
        <template #default="{ row }"><DictSelect v-model="row.route" type="ROUTE" /></template>
      </el-table-column>
      <el-table-column :label="t('clinic.frequency')" width="140">
        <template #default="{ row }">
          <el-select v-model="row.frequency" size="small" filterable data-test="freq">
            <el-option v-for="f in freqs" :key="f.code" :value="f.code!" :label="freqLabel(f)" :disabled="orderType === 'LONG' && f.code === 'ST'" />
          </el-select>
        </template>
      </el-table-column>
      <template v-if="orderType === 'TEMP'">
        <el-table-column :label="t('clinic.days')" width="70">
          <template #default="{ row }"><el-input-number v-model="row.days" :min="1" :max="30" :controls="false" size="small" style="width: 50px" /></template>
        </el-table-column>
        <el-table-column :label="t('clinic.totalQty')" width="100">
          <template #default="{ row }"><el-input-number v-model="row.qty" :min="0" :controls="false" size="small" style="width: 56px" :placeholder="t('ipo.auto')" /> {{ row.unit }}</template>
        </el-table-column>
      </template>
      <el-table-column v-if="!editId" width="44">
        <template #default="{ row }"><el-button link type="danger" icon="Delete" @click="removeRow(row)" /></template>
      </el-table-column>
    </el-table>

    <!-- 中药 -->
    <template v-else-if="cat === 'HERBAL'">
      <div class="head">
        <span class="lbl">{{ t('clinic.herbForm') }}</span>
        <el-radio-group v-model="head.herbForm" size="small" @change="rows = [blank()]">
          <el-radio-button v-for="v in ['HERB_PIECE', 'HERB_GRANULE']" :key="v" :value="v">{{ enumLabel('drugCategory', v) }}</el-radio-button>
        </el-radio-group>
        <span class="lbl">{{ t('clinic.herbDoses') }}</span>
        <el-input-number v-model="head.herbDoses" :min="1" :max="99" size="small" style="width: 100px" data-test="herb-doses" />
        <span class="lbl">{{ t('clinic.decoction') }}</span>
        <el-radio-group v-model="head.decoction" size="small">
          <el-radio-button v-for="v in ['SELF', 'AGENT']" :key="v" :value="v">{{ enumLabel('decoction', v) }}</el-radio-button>
        </el-radio-group>
      </div>
      <el-table :data="rows" size="small" border row-key="key" data-test="order-rows">
        <el-table-column type="index" width="44" />
        <el-table-column :label="t('clinic.drug')" min-width="220">
          <template #default="{ row }">
            <el-select :key="`${row.key}|${row.name}`" :model-value="row.code || undefined" filterable remote :remote-method="(q: string) => search(row, q)" size="small"
                       :placeholder="row.name || t('clinic.searchDrug')" class="w100" data-test="drug" @change="(c: string) => pick(row, c)">
              <el-option v-if="row.code && !row.options.some((o: { code?: string }) => o.code === row.code)" :value="row.code" :label="row.name" />
              <el-option v-for="d in row.options" :key="d.code" :value="d.code!" :label="ln(d as CatalogRow)" />
            </el-select>
          </template>
        </el-table-column>
        <el-table-column :label="t('clinic.dose')" width="130">
          <template #default="{ row }"><el-input-number v-model="row.dose" :min="0" :precision="1" :controls="false" size="small" style="width: 70px" data-test="dose" /> {{ row.unit || 'g' }}</template>
        </el-table-column>
        <el-table-column :label="t('clinic.decoctMethod')" width="140">
          <template #default="{ row }"><DictSelect v-model="row.decoctMethod" type="DECOCT_METHOD" /></template>
        </el-table-column>
        <el-table-column :label="t('common.remarks')" min-width="120">
          <template #default="{ row }"><el-input v-model="row.remark" size="small" maxlength="200" /></template>
        </el-table-column>
        <el-table-column width="44">
          <template #default="{ row }"><el-button link type="danger" icon="Delete" @click="removeRow(row)" /></template>
        </el-table-column>
      </el-table>
      <div class="head foot">
        <span class="lbl">{{ t('clinic.herbFrequency') }}</span>
        <el-select v-model="head.herbFrequency" size="small" filterable style="width: 150px">
          <el-option v-for="f in freqs" :key="f.code" :value="f.code!" :label="freqLabel(f)" />
        </el-select>
        <span class="lbl">{{ t('clinic.herbUsage') }}</span>
        <el-input v-model="head.herbUsage" size="small" maxlength="100" style="width: 360px" />
      </div>
    </template>

    <!-- 治疗 / 检查检验 -->
    <el-table v-else-if="isItem" :data="rows" size="small" border row-key="key" data-test="order-rows">
      <el-table-column :label="t('clinic.items')" min-width="260">
        <template #default="{ row }">
          <el-select :key="`${row.key}|${row.name}`" :model-value="row.code || undefined" filterable remote :remote-method="(q: string) => search(row, q)" size="small"
                     :placeholder="row.name || t('clinic.searchItem')" class="w100" data-test="item" @change="(c: string) => pick(row, c)"
                     @visible-change="(v: boolean) => v && !row.options.length && search(row, ' ')">
            <el-option v-if="row.code && !row.options.some((o: { code?: string }) => o.code === row.code)" :value="row.code" :label="row.name" />
            <el-option v-for="d in row.options" :key="d.code" :value="d.code!" :label="ln(d as IpItemOption)">
              <span>{{ ln(d as IpItemOption) }}</span>
              <span class="muted"> {{ (d as IpItemOption).price != null ? Number((d as IpItemOption).price).toFixed(2) : '' }}</span>
            </el-option>
          </el-select>
        </template>
      </el-table-column>
      <el-table-column v-if="cat === 'TREAT'" :label="t('clinic.frequency')" width="150">
        <template #default="{ row }">
          <el-select v-model="row.frequency" size="small" filterable :clearable="orderType === 'TEMP'" data-test="freq">
            <el-option v-for="f in freqs" :key="f.code" :value="f.code!" :label="freqLabel(f)" />
          </el-select>
        </template>
      </el-table-column>
      <el-table-column v-if="orderType === 'TEMP'" :label="t('clinic.qty')" width="100">
        <template #default="{ row }"><el-input-number v-model="row.qty" :min="1" :controls="false" size="small" style="width: 56px" placeholder="1" /> {{ row.unit }}</template>
      </el-table-column>
      <el-table-column v-if="cat === 'EXAM'" :label="t('clinic.clinicalNote')" min-width="200">
        <template #default="{ row }"><el-input v-model="row.clinicalNote" size="small" maxlength="500" /></template>
      </el-table-column>
      <el-table-column :label="t('ipo.price')" width="80" align="right">
        <template #default="{ row }">{{ row.price != null ? Number(row.price).toFixed(2) : '' }}</template>
      </el-table-column>
      <el-table-column v-if="!editId" width="44">
        <template #default="{ row }"><el-button link type="danger" icon="Delete" @click="removeRow(row)" /></template>
      </el-table-column>
    </el-table>

    <!-- 护理等级 / 饮食 / 嘱托 -->
    <el-form v-else label-width="110px" class="single">
      <el-form-item v-if="cat === 'NURSING'" :label="t('ipo.nursingLevel')" required>
        <el-select :model-value="rows[0]!.code || undefined" style="width: 320px" data-test="nursing"
                   @change="(c: string) => { rows[0]!.code = c; rows[0]!.name = ln(nursingOptions.find((o) => o.code === c)!) }">
          <el-option v-for="o in nursingOptions" :key="o.code" :value="o.code" :label="ln(o)">
            <span>{{ ln(o) }}</span><span class="muted"> {{ o.price != null ? Number(o.price).toFixed(2) : '' }}</span>
          </el-option>
        </el-select>
        <div class="muted w100">{{ t('ipo.replaceHint') }}</div>
      </el-form-item>
      <template v-else-if="cat === 'TRANSFER'">
        <el-form-item :label="t('ipo.currentDept')">
          <span>{{ ln({ name: admission.deptName, nameEn: admission.deptNameEn ?? undefined }) }} / {{ ln({ name: admission.wardName, nameEn: admission.wardNameEn ?? undefined }) }}</span>
        </el-form-item>
        <el-form-item :label="t('ipo.targetDept')" required>
          <el-select :model-value="head.targetDeptId || undefined" style="width: 320px" data-test="target-dept" @change="pickTargetDept">
            <el-option v-for="d in ipDepts" :key="d.id" :value="d.id!" :label="ln(d)" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('ipo.targetWard')" required>
          <el-select v-model="head.targetWardId" style="width: 320px" data-test="target-ward">
            <el-option v-for="w in ipWards" :key="w.id" :value="w.id!" :label="ln(w)" />
          </el-select>
          <div class="muted w100">{{ t('ipo.transferHint') }}</div>
        </el-form-item>
      </template>
      <el-form-item v-else-if="cat === 'DISCHARGE'" :label="t('ipo.dischargeWay')" required>
        <div style="width: 320px" data-test="discharge-way"><DictSelect v-model="head.dischargeWay" type="DISCHARGE_WAY" :clearable="false" /></div>
        <div class="muted w100">{{ t('ipo.dischargeHint') }}</div>
      </el-form-item>
      <el-form-item v-else-if="cat === 'DIET'" :label="t('ipo.diet')" required>
        <div style="width: 320px" data-test="diet"><DictSelect v-model="head.diet" type="DIET" :clearable="false" /></div>
        <div class="muted w100">{{ t('ipo.replaceHint') }}</div>
      </el-form-item>
      <el-form-item v-else-if="cat === 'CONDITION'" :label="t('ipo.illState')" required>
        <div style="width: 320px" data-test="ill-state"><DictSelect v-model="head.illState" type="ILL_STATE" :clearable="false" /></div>
        <div class="muted w100">{{ t('ipo.conditionHint') }}</div>
      </el-form-item>
      <template v-else>
        <el-form-item :label="t('ipo.content')" required>
          <el-input v-model="head.content" type="textarea" :rows="3" maxlength="500" show-word-limit data-test="content" />
        </el-form-item>
        <el-form-item :label="t('clinic.frequency')">
          <el-select v-model="head.frequency" filterable clearable style="width: 200px">
            <el-option v-for="f in freqs" :key="f.code" :value="f.code!" :label="freqLabel(f)" />
          </el-select>
        </el-form-item>
      </template>
    </el-form>

    <div class="head foot">
      <span class="lbl">{{ t('common.remarks') }}</span>
      <el-input v-model="remark" size="small" maxlength="200" style="flex: 1" />
    </div>

    <template #footer>
      <el-button @click="show = false">{{ t('common.cancel') }}</el-button>
      <el-button :loading="busy" data-test="order-save" @click="save(false)">{{ t('clinic.saveDraft') }}</el-button>
      <el-button type="primary" :loading="busy" data-test="order-save-submit" @click="save(true)">{{ t('ipo.saveAndSubmit') }}</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.head { display: flex; align-items: center; gap: 8px; margin-bottom: 10px; flex-wrap: wrap; }
.foot { margin-top: 10px; margin-bottom: 0; }
.lbl { color: var(--el-text-color-regular); font-size: 13px; margin-left: 6px; }
.grow { flex: 1; }
.w100 { width: 100%; }
.sub { font-size: 12px; color: var(--el-text-color-secondary); display: flex; gap: 4px; align-items: center; margin-top: 2px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.single { padding: 8px 0; }
</style>
