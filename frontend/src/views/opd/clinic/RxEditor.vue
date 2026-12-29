<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { catalogApi, clinicApi } from '@/api'
import type { CatalogRow, ClinicWorkspace, DrugAvailability, RuleAlert, RxForm, RxItemVO, RxKind, RxType, RxVO } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'
import DictSelect from '@/components/DictSelect.vue'
import OrderSetButton from './OrderSetButton.vue'
import SaveSetDialog from './SaveSetDialog.vue'
import { num, useClinic } from './useClinic'

/**
 * 处方编辑（OPD-07 西药/中成药、OPD-08 中药）。边改边做合理用药检查（RUL-01..04），签发时由服务端最终判定：
 * "不能开立"（抗菌药物分级）必须改处方；"须填理由"（过敏、配伍禁用）写理由后可签发；"提醒"确认后签发。
 */
const props = defineProps<{ ws: ClinicWorkspace; freqs: CatalogRow[] }>()
const emit = defineEmits<{ saved: [rx: RxVO] }>()
const { t } = useI18n()
const { enumLabel } = useFormat()
const { ln } = useLocaleName()
const { alertText, ALERT_TAG, freqLabel } = useClinic()
const nameOf = (code: string) => rows.value.find((r) => r.drugCode === code)?.drugName || undefined

interface Row {
  key: number; drugCode: string; drugName: string; spec: string; doseUnit: string; unit: string; abxLevel?: string | null; skinTest?: boolean
  dose: number | null; route: string | null; frequency: string | null; days: number | null; qty: number | null; groupNo: number | null
  decoctMethod: string | null; remark: string; options: CatalogRow[]
}
let seq = 0
const blank = (): Row => ({ key: ++seq, drugCode: '', drugName: '', spec: '', doseUnit: '', unit: '', dose: null, route: null, frequency: null,
  days: null, qty: null, groupNo: null, decoctMethod: null, remark: '', options: [] })

const show = ref(false)
const busy = ref(false)
const rxId = ref<string>()
const kind = ref<RxKind>('WESTERN')
const head = reactive({ rxType: 'NORMAL' as RxType, weightKg: null as number | null, herbForm: 'HERB_PIECE', herbDoses: 7 as number | null,
  decoction: 'SELF', herbFrequency: 'BID' as string | null, herbUsage: '' })
const rows = ref<Row[]>([])
const herbal = computed(() => kind.value === 'HERBAL')
const pediatric = computed(() => props.ws.defaults.pediatric || head.rxType === 'PEDIATRIC')

function open(k: RxKind, rx?: RxVO, preset?: Partial<RxForm>) {
  kind.value = k
  rxId.value = rx?.id
  checked.value = { alerts: [], items: [], total: 0 }
  checkError.value = ''
  head.rxType = (rx?.rxType ?? props.ws.defaults.rxType) as RxType
  head.weightKg = rx?.weightKg ?? null
  head.herbForm = rx?.herbForm ?? 'HERB_PIECE'
  head.herbDoses = rx?.herbDoses ?? 7
  head.decoction = rx?.decoction ?? 'SELF'
  head.herbFrequency = rx?.herbFrequency ?? 'BID'
  head.herbUsage = rx?.herbUsage ?? t('clinic.herbUsageDefault')
  rows.value = rx ? rx.items.map(fromItem) : []
  stockKey = ''
  stock.value = null
  if (preset) applyPreset(preset)
  if (!rows.value.length) rows.value.push(blank())
  show.value = true
  scheduleCheck(0)
}
defineExpose({ open })

function fromItem(i: RxItemVO): Row {
  return { ...blank(), drugCode: i.drugCode, drugName: ln({ name: i.drugName, nameEn: i.drugNameEn ?? undefined }), spec: i.spec ?? '',
    doseUnit: i.doseUnit ?? '', unit: i.unit, abxLevel: i.abxLevel, skinTest: i.skinTest, dose: Number(i.dose), route: i.route ?? null,
    frequency: i.frequency ?? null, days: i.days ?? null, groupNo: i.groupNo ?? null, decoctMethod: i.decoctMethod ?? null, remark: i.remark ?? '' }
}

/** 引用组套：追加到已有药品后面（空行先去掉）；中药组套同时带出剂数、煎法、用法。 */
function applyPreset(p: Partial<RxForm>) {
  if (herbal.value) {
    if (p.herbForm) head.herbForm = p.herbForm
    if (p.herbDoses) head.herbDoses = p.herbDoses
    if (p.decoction) head.decoction = p.decoction
    if (p.herbFrequency) head.herbFrequency = p.herbFrequency
    if (p.herbUsage) head.herbUsage = p.herbUsage
  }
  rows.value = rows.value.filter((r) => r.drugCode)
  for (const it of p.items ?? []) {
    rows.value.push({ ...blank(), drugCode: it.drugCode, dose: it.dose ?? null, route: it.route ?? null, frequency: it.frequency ?? null,
      days: it.days ?? null, groupNo: it.groupNo ?? null, decoctMethod: it.decoctMethod ?? null, remark: it.remark ?? '' })
  }
}
function onSet(content: string) {
  const c = JSON.parse(content)
  applyPreset(Array.isArray(c) ? { items: c } : c)
  if (!rows.value.length) rows.value.push(blank())
  scheduleCheck(0)
}

// ---------------------------------------------------------------- 药品选择
async function searchDrug(r: Row, q: string) {
  if (!q?.trim()) return
  const list = await catalogApi('drugs').options({ keyword: q.trim(), limit: 20, drugCategory: herbal.value ? head.herbForm : undefined })
  r.options = herbal.value ? list : list.filter((d) => d.drugCategory === 'WESTERN' || d.drugCategory === 'PATENT')
}
function pickDrug(r: Row, code: string) {
  const d = r.options.find((o) => o.code === code)
  if (!d) return
  const n = (v: unknown) => (v == null ? null : Number(v))
  Object.assign(r, {
    drugCode: d.code, drugName: ln(d), spec: (d.spec as string) ?? '', unit: (d.unit as string) ?? '', abxLevel: d.antibacterialLevel as string,
    skinTest: d.skinTest === 1, doseUnit: (herbal.value ? d.unit : d.doseUnit) as string ?? '', qty: null,
    dose: n(d.defaultDose) ?? (herbal.value ? null : n(d.dosePerUnit)),
    route: herbal.value ? null : ((d.defaultRoute as string) ?? 'PO'), frequency: herbal.value ? null : ((d.defaultFrequency as string) ?? null),
    days: herbal.value ? null : Math.min(3, head.rxType === 'EMERGENCY' ? props.ws.defaults.emergencyMaxDays : props.ws.defaults.normalMaxDays),
    decoctMethod: herbal.value ? ((d.decoctMethod as string) ?? null) : null,
  })
  if (rows.value[rows.value.length - 1]?.drugCode) rows.value.push(blank())
}
const removeRow = (r: Row) => { rows.value = rows.value.filter((x) => x !== r); if (!rows.value.length) rows.value.push(blank()) }
/** 换剂型后已选的药品不再适用，清空。 */
function changeHerbForm() { rows.value = [blank()] }

// ---------------------------------------------------------------- 实时检查
const checked = ref<{ alerts: RuleAlert[]; items: RxItemVO[]; total: number }>({ alerts: [], items: [], total: 0 })
const checkError = ref('')
const filled = () => rows.value.filter((r) => r.drugCode && r.dose && r.dose > 0)
const calc = computed(() => {
  const m = new Map<number, RxItemVO>()
  filled().forEach((r, i) => { const it = checked.value.items[i]; if (it && it.drugCode === r.drugCode) m.set(r.key, it) })
  return m
})
function payload(list: Row[]): RxForm {
  return {
    rxKind: kind.value, rxType: herbal.value ? 'NORMAL' : head.rxType, weightKg: head.weightKg,
    herbForm: herbal.value ? head.herbForm : null, herbDoses: herbal.value ? head.herbDoses : null, decoction: herbal.value ? head.decoction : null,
    herbFrequency: herbal.value ? head.herbFrequency : null, herbUsage: herbal.value ? head.herbUsage : null,
    items: list.map((r) => ({ drugCode: r.drugCode, dose: r.dose, route: r.route, frequency: r.frequency, days: r.days, qty: r.qty,
      groupNo: r.groupNo, decoctMethod: r.decoctMethod, remark: r.remark || null })),
  }
}
let timer: number | undefined
let checkSeq = 0
function scheduleCheck(delay = 400) {
  clearTimeout(timer)
  timer = window.setTimeout(runCheck, delay)
}
async function runCheck() {
  loadStock()
  const list = filled()
  const my = ++checkSeq
  if (!list.length) { checked.value = { alerts: [], items: [], total: 0 }; checkError.value = ''; return }
  try {
    const r = await clinicApi.checkRx(props.ws.visit.id, payload(list), rxId.value)
    if (my !== checkSeq) return
    checked.value = r
    checkError.value = ''
    // 组套引用的药品只有编码：用检查结果补全名称、规格、单位
    list.forEach((row, i) => {
      const it = r.items[i]
      if (it && !row.drugName) Object.assign(row, { drugName: ln({ name: it.drugName, nameEn: it.drugNameEn ?? undefined }), spec: it.spec ?? '',
        doseUnit: it.doseUnit ?? '', unit: it.unit, abxLevel: it.abxLevel, skinTest: it.skinTest })
    })
  } catch (e) {
    if (my === checkSeq) checkError.value = (e as { response?: { data?: { message?: string } } }).response?.data?.message ?? t('error.network')
  }
}
watch([rows, head], () => { if (show.value) scheduleCheck() }, { deep: true })

// ---------------------------------------------------------------- 发药药房库存（可用 = 库存 - 已签发未发药；不足不能签发）
const stock = ref<DrugAvailability | null>(null)
let stockKey = ''
async function loadStock() {
  const codes = [...new Set(rows.value.filter((r) => r.drugCode).map((r) => r.drugCode))].sort()
  const key = `${kind.value}|${codes.join(',')}`
  if (key === stockKey) return
  stockKey = key
  if (!codes.length) { stock.value = null; return }
  try { stock.value = await clinicApi.drugStock(kind.value, codes) } catch { stock.value = null }
}
const need = computed(() => {
  const m: Record<string, number> = {}
  rows.value.forEach((r) => {
    if (!r.drugCode) return
    const q = r.qty ?? calc.value.get(r.key)?.qty
    if (q) m[r.drugCode] = (m[r.drugCode] ?? 0) + Number(q)
  })
  return m
})
const avail = (code: string) => (code && stock.value ? Number(stock.value.available[code] ?? 0) : null)
const short = (code: string) => { const a = avail(code); return a != null && (need.value[code] ?? 0) > a }
const shortNames = computed(() => [...new Set(rows.value.filter((r) => short(r.drugCode)).map((r) => r.drugName))])

const perDose = computed(() => rows.value.reduce((s, r) => s + (r.drugCode && r.dose ? r.dose : 0), 0))
const freqName = (c?: string | null) => { const f = props.freqs.find((x) => x.code === c); return f ? ln(f) : (c ?? '') }

// ---------------------------------------------------------------- 保存 / 签发
async function save(close = true): Promise<RxVO | null> {
  const list = rows.value.filter((r) => r.drugCode)
  if (!list.length) { ElMessage.warning(t('clinic.rxEmpty')); return null }
  busy.value = true
  try {
    const rx = rxId.value ? await clinicApi.updateRx(rxId.value, payload(list)) : await clinicApi.createRx(props.ws.visit.id, payload(list))
    rxId.value = rx.id
    emit('saved', rx)
    if (close) { ElMessage.success(t('common.saved')); show.value = false }
    return rx
  } finally { busy.value = false }
}

const alertDlg = reactive({ show: false, rxId: '', alerts: [] as RuleAlert[], reasons: {} as Record<string, string>, confirmed: false })
const denied = computed(() => alertDlg.alerts.some((a) => a.level === 'DENY'))
const hasWarn = computed(() => alertDlg.alerts.some((a) => a.level === 'WARN'))
const canIssue = computed(() => !denied.value && (!hasWarn.value || alertDlg.confirmed)
  && alertDlg.alerts.every((a) => a.level !== 'BLOCK' || alertDlg.reasons[a.key]?.trim()))

async function submit() {
  const rx = await save(false)
  if (!rx) return
  busy.value = true
  try {
    const r = await clinicApi.submitRx(rx.id, {}, false)
    if (r.ok) return issued(r.rx!)
    Object.assign(alertDlg, { show: true, rxId: rx.id, alerts: r.alerts, reasons: {}, confirmed: false })
  } finally { busy.value = false }
}
async function confirmIssue() {
  busy.value = true
  try {
    const reasons = Object.fromEntries(Object.entries(alertDlg.reasons).map(([k, v]) => [k, v.trim()]).filter(([, v]) => v))
    const r = await clinicApi.submitRx(alertDlg.rxId, reasons, alertDlg.confirmed)
    if (r.ok) { alertDlg.show = false; return issued(r.rx!) }
    alertDlg.alerts = r.alerts
  } finally { busy.value = false }
}
function issued(rx: RxVO) {
  ElMessage.success(t('clinic.submitted'))
  emit('saved', rx)
  show.value = false
}

// ---------------------------------------------------------------- 存为组套
const saveSet = ref<InstanceType<typeof SaveSetDialog>>()
function openSaveSet() {
  const p = payload(rows.value.filter((r) => r.drugCode))
  if (!p.items.length) return ElMessage.warning(t('clinic.rxEmpty'))
  const items = p.items.map((i) => Object.fromEntries(Object.entries(i).filter(([k, v]) => v != null && k !== 'qty')))
  const content = herbal.value
    ? { herbForm: p.herbForm, herbDoses: p.herbDoses, decoction: p.decoction, herbFrequency: p.herbFrequency, herbUsage: p.herbUsage, items }
    : items
  saveSet.value?.open(kind.value, JSON.stringify(content))
}
const title = computed(() => t('clinic.newRxTitle', { kind: enumLabel('rxKind', kind.value) }))
</script>

<template>
  <el-dialog v-model="show" :title="title" width="1100px" top="4vh" :close-on-click-modal="false" data-test="rx-editor">
    <div class="head">
      <template v-if="!herbal">
        <span class="lbl">{{ t('clinic.rxType') }}</span>
        <el-radio-group v-model="head.rxType" size="small" data-test="rx-type">
          <el-radio-button v-for="v in ['NORMAL', 'EMERGENCY', 'PEDIATRIC']" :key="v" :value="v">{{ enumLabel('rxType', v) }}</el-radio-button>
        </el-radio-group>
      </template>
      <template v-else>
        <span class="lbl">{{ t('clinic.herbForm') }}</span>
        <el-radio-group v-model="head.herbForm" size="small" data-test="herb-form" @change="changeHerbForm">
          <el-radio-button v-for="v in ['HERB_PIECE', 'HERB_GRANULE']" :key="v" :value="v">{{ enumLabel('drugCategory', v) }}</el-radio-button>
        </el-radio-group>
        <span class="lbl">{{ t('clinic.herbDoses') }}</span>
        <el-input-number v-model="head.herbDoses" :min="1" :max="99" size="small" style="width: 100px" data-test="herb-doses" />
        <span class="lbl">{{ t('clinic.decoction') }}</span>
        <el-radio-group v-model="head.decoction" size="small">
          <el-radio-button v-for="v in ['SELF', 'AGENT']" :key="v" :value="v">{{ enumLabel('decoction', v) }}</el-radio-button>
        </el-radio-group>
      </template>
      <template v-if="pediatric">
        <span class="lbl">{{ t('clinic.weight') }}</span>
        <el-input-number v-model="head.weightKg" :min="0.5" :max="200" :precision="1" :controls="false" size="small" style="width: 80px" data-test="weight" />
      </template>
      <span class="grow" />
      <span v-if="stock" class="muted" data-test="rx-pharmacy">{{ t('clinic.dispensingPharmacy', { name: ln({ name: stock.pharmacyName, nameEn: stock.pharmacyNameEn ?? undefined }) }) }}</span>
      <OrderSetButton :kind="kind" @apply="onSet" />
    </div>

    <!-- 西药 / 中成药 -->
    <el-table v-if="!herbal" :data="rows" size="small" border row-key="key" data-test="rx-rows">
      <el-table-column :label="t('clinic.group')" width="62">
        <template #default="{ row }"><el-input-number v-model="row.groupNo" :min="1" :max="9" :controls="false" size="small" style="width: 44px" /></template>
      </el-table-column>
      <el-table-column :label="t('clinic.drug')" min-width="230">
        <template #default="{ row }">
          <el-select :key="`${row.key}|${row.drugName}`" :model-value="row.drugCode || undefined" filterable remote :remote-method="(q: string) => searchDrug(row, q)" size="small"
                     :placeholder="row.drugName || t('clinic.searchDrug')" class="w100" data-test="drug" @change="(c: string) => pickDrug(row, c)">
            <el-option v-if="row.drugCode && !row.options.some((o: CatalogRow) => o.code === row.drugCode)" :value="row.drugCode" :label="row.drugName" />
            <el-option v-for="d in row.options" :key="d.code" :value="d.code!" :label="ln(d)">
              <span>{{ ln(d) }}</span><span class="muted"> {{ d.spec }} · {{ enumLabel('drugCategory', d.drugCategory as string) }}</span>
            </el-option>
          </el-select>
          <div v-if="row.drugCode" class="sub">
            {{ row.spec }}
            <el-tag v-if="row.skinTest" type="danger" size="small">{{ t('clinic.skinTest') }}</el-tag>
            <el-tag v-if="row.abxLevel && row.abxLevel !== 'NONE'" type="warning" size="small">{{ enumLabel('antibacterial', row.abxLevel) }}</el-tag>
          </div>
        </template>
      </el-table-column>
      <el-table-column :label="t('clinic.dose')" width="130">
        <template #default="{ row }">
          <el-input-number v-model="row.dose" :min="0" :controls="false" size="small" style="width: 70px" data-test="dose" /> {{ row.doseUnit }}
        </template>
      </el-table-column>
      <el-table-column :label="t('clinic.route')" width="110">
        <template #default="{ row }"><DictSelect v-model="row.route" type="ROUTE" size="small" /></template>
      </el-table-column>
      <el-table-column :label="t('clinic.frequency')" width="130">
        <template #default="{ row }">
          <el-select v-model="row.frequency" size="small" filterable data-test="freq">
            <el-option v-for="f in freqs" :key="f.code" :value="f.code!" :label="freqLabel(f)" />
          </el-select>
        </template>
      </el-table-column>
      <el-table-column :label="t('clinic.days')" width="70">
        <template #default="{ row }"><el-input-number v-model="row.days" :min="1" :max="366" :controls="false" size="small" style="width: 50px" data-test="days" /></template>
      </el-table-column>
      <el-table-column :label="t('clinic.totalQty')" width="120">
        <template #default="{ row }">
          <el-input-number v-model="row.qty" :min="0" :controls="false" size="small" style="width: 60px"
                           :placeholder="num(calc.get(row.key)?.qty)" /> {{ row.unit }}
          <div v-if="avail(row.drugCode) != null" class="sub" :class="{ short: short(row.drugCode) }" data-test="stock-avail">
            {{ t('clinic.stockAvail', { n: num(Math.max(0, avail(row.drugCode)!)), unit: row.unit }) }}
          </div>
        </template>
      </el-table-column>
      <el-table-column :label="t('clinic.amount')" width="80" align="right">
        <template #default="{ row }">{{ calc.get(row.key) ? Number(calc.get(row.key)!.amount).toFixed(2) : '' }}</template>
      </el-table-column>
      <el-table-column width="44">
        <template #default="{ row }"><el-button link type="danger" icon="Delete" @click="removeRow(row)" /></template>
      </el-table-column>
    </el-table>

    <!-- 中药 -->
    <template v-else>
      <el-table :data="rows" size="small" border row-key="key" data-test="rx-rows">
        <el-table-column type="index" width="44" />
        <el-table-column :label="t('clinic.drug')" min-width="220">
          <template #default="{ row }">
            <el-select :key="`${row.key}|${row.drugName}`" :model-value="row.drugCode || undefined" filterable remote :remote-method="(q: string) => searchDrug(row, q)" size="small"
                       :placeholder="row.drugName || t('clinic.searchDrug')" class="w100" data-test="drug" @change="(c: string) => pickDrug(row, c)">
              <el-option v-if="row.drugCode && !row.options.some((o: CatalogRow) => o.code === row.drugCode)" :value="row.drugCode" :label="row.drugName" />
              <el-option v-for="d in row.options" :key="d.code" :value="d.code!" :label="ln(d)">
                <span>{{ ln(d) }}</span><span class="muted"> {{ d.spec }}</span>
              </el-option>
            </el-select>
          </template>
        </el-table-column>
        <el-table-column :label="t('clinic.dose')" width="130">
          <template #default="{ row }">
            <el-input-number v-model="row.dose" :min="0" :precision="1" :controls="false" size="small" style="width: 70px" data-test="dose" /> {{ row.doseUnit || 'g' }}
          </template>
        </el-table-column>
        <el-table-column :label="t('clinic.stockCol')" width="110">
          <template #default="{ row }">
            <span v-if="avail(row.drugCode) != null" class="sub" :class="{ short: short(row.drugCode) }" data-test="stock-avail">
              {{ num(Math.max(0, avail(row.drugCode)!)) }}{{ row.unit }}<template v-if="need[row.drugCode]"> / {{ t('clinic.stockNeed', { n: num(need[row.drugCode]) }) }}</template>
            </span>
          </template>
        </el-table-column>
        <el-table-column :label="t('clinic.decoctMethod')" width="130">
          <template #default="{ row }"><DictSelect v-model="row.decoctMethod" type="DECOCT_METHOD" size="small" clearable /></template>
        </el-table-column>
        <el-table-column :label="t('common.remarks')" min-width="120">
          <template #default="{ row }"><el-input v-model="row.remark" size="small" maxlength="200" /></template>
        </el-table-column>
        <el-table-column :label="t('clinic.amount')" width="80" align="right">
          <template #default="{ row }">{{ calc.get(row.key) ? Number(calc.get(row.key)!.amount).toFixed(2) : '' }}</template>
        </el-table-column>
        <el-table-column width="44">
          <template #default="{ row }"><el-button link type="danger" icon="Delete" @click="removeRow(row)" /></template>
        </el-table-column>
      </el-table>
      <div class="head herb-foot">
        <span class="muted">{{ t('clinic.perDose', { g: num(perDose) }) }}</span>
        <span class="lbl">{{ t('clinic.herbFrequency') }}</span>
        <el-select v-model="head.herbFrequency" size="small" filterable style="width: 140px">
          <el-option v-for="f in freqs" :key="f.code" :value="f.code!" :label="freqLabel(f)" />
        </el-select>
        <span class="lbl">{{ t('clinic.herbUsage') }}</span>
        <el-input v-model="head.herbUsage" size="small" maxlength="100" style="width: 320px" data-test="herb-usage" />
      </div>
    </template>

    <div class="alerts" data-test="rx-alerts">
      <div class="alerts-title">{{ t('clinic.alerts') }}
        <span class="grow" />
        <b>{{ t('clinic.total', { amount: Number(checked.total).toFixed(2) }) }}</b>
      </div>
      <div v-if="shortNames.length" class="err" data-test="stock-short">{{ t('clinic.stockShortHint', { names: shortNames.join(t('common.listSep')) }) }}</div>
      <div v-if="checkError" class="err">{{ checkError }}</div>
      <div v-else-if="!checked.alerts.length" class="muted">{{ t('clinic.noAlerts') }}</div>
      <div v-for="a in checked.alerts" :key="a.key" class="alert">
        <el-tag :type="ALERT_TAG[a.level]" size="small" effect="dark">{{ enumLabel('alertLevel', a.level) }}</el-tag>
        <span>{{ alertText(a, nameOf) }}</span>
      </div>
    </div>

    <template #footer>
      <el-button @click="openSaveSet">{{ t('clinic.saveAsSet') }}</el-button>
      <span class="grow" />
      <el-button @click="show = false">{{ t('common.cancel') }}</el-button>
      <el-button :loading="busy" data-test="rx-save" @click="save()">{{ t('clinic.saveDraft') }}</el-button>
      <el-button type="primary" :loading="busy" data-test="rx-submit" @click="submit">{{ t('clinic.submitRx') }}</el-button>
    </template>
  </el-dialog>

  <!-- 签发前的规则确认 -->
  <el-dialog v-model="alertDlg.show" :title="t('clinic.alertTitle')" width="640px" append-to-body data-test="alert-dlg">
    <p class="muted">{{ t('clinic.alertHint') }}</p>
    <div v-for="a in alertDlg.alerts" :key="a.key" class="alert-row">
      <div class="alert">
        <el-tag :type="ALERT_TAG[a.level]" size="small" effect="dark">{{ enumLabel('alertLevel', a.level) }}</el-tag>
        <span>{{ alertText(a, nameOf) }}</span>
      </div>
      <el-input v-if="a.level === 'BLOCK'" v-model="alertDlg.reasons[a.key]" size="small" maxlength="200" :placeholder="t('clinic.reasonPh')"
                data-test="reason" />
    </div>
    <el-alert v-if="denied" type="error" :closable="false" :title="t('clinic.denyHint')" show-icon />
    <el-checkbox v-else-if="hasWarn" v-model="alertDlg.confirmed" data-test="confirm-warn">{{ t('clinic.confirmWarnings') }}</el-checkbox>
    <template #footer>
      <el-button @click="alertDlg.show = false">{{ t('common.cancel') }}</el-button>
      <el-button type="primary" :disabled="!canIssue" :loading="busy" data-test="issue" @click="confirmIssue">{{ t('clinic.submitRx') }}</el-button>
    </template>
  </el-dialog>
  <SaveSetDialog ref="saveSet" />
</template>

<style scoped>
.head { display: flex; align-items: center; gap: 8px; margin-bottom: 10px; flex-wrap: wrap; }
.herb-foot { margin-top: 10px; }
.lbl { color: var(--el-text-color-regular); font-size: 13px; margin-left: 6px; }
.grow { flex: 1; }
.w100 { width: 100%; }
.sub { font-size: 12px; color: var(--el-text-color-secondary); display: flex; gap: 4px; align-items: center; margin-top: 2px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.alerts { margin-top: 12px; padding: 8px 10px; background: var(--el-fill-color-light); border-radius: 4px; }
.alerts-title { display: flex; font-weight: 600; margin-bottom: 6px; }
.alert { display: flex; gap: 8px; align-items: center; font-size: 13px; margin: 3px 0; }
.alert-row { margin-bottom: 8px; }
.err { color: var(--el-color-danger); font-size: 13px; }
.sub.short { color: var(--el-color-danger); font-weight: 600; }
:deep(.el-dialog__footer) { display: flex; gap: 8px; }
</style>
