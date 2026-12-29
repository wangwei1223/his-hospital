<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { emgApi, orgApi } from '@/api'
import type { EmgBill, EmgItemHit, EmgOptions, EmgVisit } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'
import { useFormat } from '@/composables/useFormat'
import { useDictStore } from '@/stores/dict'
import { roundCent } from '@/utils/money'
import EmgPatientPicker, { type Picked } from './EmgPatientPicker.vue'
import { printReceipt } from './emgPrint'

/**
 * 应急收费（EMG-02）：按同步下来的价格收费；药品选发药药房，库存不足只提醒（应急期间以救治为先），回传入账时再核对库存。
 * 未上传、未发药的收费单可以在应急服务器上退费；上传后的退费等主系统恢复后处理。
 */
const { t } = useI18n()
/** 拼接枚举键；值为空（表格列初始化时 row 为空对象）返回空串，避免缺键告警。 */
const tv = (prefix: string, v?: string | null) => (v ? t(prefix + v) : '')
const { ln } = useLocaleName()
const { dateTime } = useFormat()
const dict = useDictStore()

interface Row { item: EmgItemHit; qty: number; pharmacyId: string | null }

const opts = ref<EmgOptions>()
const hospital = ref('')
const picker = ref<InstanceType<typeof EmgPatientPicker>>()
const patient = ref<Picked | null>(null)
const visits = ref<EmgVisit[]>([])
const visitId = ref<string | null>(null)
const deptId = ref<string | null>(null)
const doctorId = ref<string | null>(null)
const rows = ref<Row[]>([])
const payMethod = ref('CASH')
const payRef = ref('')
const saving = ref(false)
const last = ref<EmgBill | null>(null)

const nm = (name?: string | null, nameEn?: string | null) => (name ? ln({ name, nameEn }) : '')
const pharmName = (id?: string | null) => { const p = opts.value?.pharmacies.find((x) => x.id === id); return p ? ln(p) : '' }
const stockAt = (it: EmgItemHit, pid: string | null) => Number(it.stock.find((s) => s.pharmacyId === pid)?.qty ?? 0)
const amount = (r: Row) => roundCent(Number(r.item.price) * Number(r.qty || 0))
const total = computed(() => roundCent(rows.value.reduce((s, r) => s + amount(r), 0)))

onMounted(async () => {
  dict.load(['GENDER'])
  opts.value = await emgApi.options()
  orgApi.institution().then((i) => { hospital.value = ln(i) }).catch(() => undefined)
  await loadBills()
})

watch(patient, async (p) => {
  visits.value = []
  visitId.value = null
  if (!p || (!p.mainPatientId && !p.emgPatientId)) return
  visits.value = await emgApi.visits({ emgPatientId: p.emgPatientId, mainPatientId: p.mainPatientId })
  if (visits.value.length) pickVisit(visits.value[0]!.id)
})

function pickVisit(id: string | null) {
  visitId.value = id
  const v = visits.value.find((x) => x.id === id)
  if (v) { deptId.value = v.deptId; doctorId.value = v.doctorId }
}

// ---------------------------------------------------------------- 项目
async function searchItems(q: string, cb: (r: EmgItemHit[]) => void) {
  if (q.trim().length < 1) { cb([]); return }
  cb(await emgApi.items(q.trim()))
}
const itemKw = ref('')
function addItem(it: EmgItemHit) {
  itemKw.value = ''
  if (rows.value.length >= 50) { ElMessage.warning(t('emg.tooManyLines')); return }
  let pid: string | null = null
  if (it.itemType === 'DRUG') {
    const ph = opts.value?.pharmacies ?? []
    pid = (ph.find((p) => stockAt(it, p.id) > 0) ?? ph[0])?.id ?? null
  }
  rows.value.push({ item: it, qty: 1, pharmacyId: pid })
}
function onSelect(it: Record<string, unknown>) { addItem(it as unknown as EmgItemHit) }
const removeRow = (i: number) => rows.value.splice(i, 1)
const short = (r: Row) => r.item.itemType === 'DRUG' && r.pharmacyId && stockAt(r.item, r.pharmacyId) < Number(r.qty || 0)

async function submit() {
  if (!patient.value) { ElMessage.warning(t('emg.patientRequired')); return }
  if (!deptId.value) { ElMessage.warning(t('emg.deptRequired')); return }
  if (!rows.value.length) { ElMessage.warning(t('emg.linesRequired')); return }
  const miss = rows.value.find((r) => r.item.itemType === 'DRUG' && !r.pharmacyId)
  if (miss) { ElMessage.warning(t('emg.pharmacyRequired', [ln(miss.item)])); return }
  if (rows.value.some(short)) await ElMessageBox.confirm(t('emg.shortConfirm'), t('common.confirmTitle'), { type: 'warning' })
  saving.value = true
  try {
    const b = await emgApi.charge({
      patient: patient.value.ref, visitId: visitId.value, deptId: deptId.value, doctorId: doctorId.value, payMethod: payMethod.value,
      payRef: payRef.value.trim() || null,
      lines: rows.value.map((r) => ({ kind: r.item.itemType, code: r.item.code, qty: Number(r.qty), pharmacyId: r.item.itemType === 'DRUG' ? r.pharmacyId : null })),
    })
    last.value = b
    ElMessage.success(t('emg.charged', { billNo: b.billNo, total: Number(b.total).toFixed(2) }))
    if (b.warnings?.length) ElMessage.warning(t('emg.stockWarned', { n: b.warnings.length }))
    if (!patient.value.mainPatientId && !patient.value.emgPatientId) picker.value?.setEmgPatient(b.patientId, b.patientName)
    rows.value = []
    payRef.value = ''
    await loadBills()
  } finally { saving.value = false }
}

function nextPatient() {
  picker.value?.clear()
  rows.value = []
  deptId.value = null
  doctorId.value = null
  last.value = null
}

// ---------------------------------------------------------------- 今日收费单
const bills = ref<EmgBill[]>([])
const billKw = ref('')
const billStatus = ref('')
async function loadBills() { bills.value = await emgApi.bills({ keyword: billKw.value.trim() || undefined, status: billStatus.value || undefined }) }

async function refund(b: EmgBill) {
  const { value } = await ElMessageBox.prompt(t('emg.refundPrompt', { billNo: b.billNo, total: Number(b.total).toFixed(2) }), t('emg.refund'), {
    inputValidator: (v) => (!!v && v.trim().length > 0) || t('emg.reasonRequired'), type: 'warning',
  })
  await emgApi.refund(b.id, value.trim())
  ElMessage.success(t('emg.refunded'))
  await loadBills()
}
async function reprint(b: EmgBill) { await printReceipt(await emgApi.bill(b.id), hospital.value) }
const canRefund = (b: EmgBill) => b.status === 'PAID' && b.uploadStatus === 'LOCAL' && b.dispenseStatus !== 'DONE'
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="sec-title">{{ t('emg.stepPatient') }}</div>
      <EmgPatientPicker ref="picker" @picked="(p) => (patient = p)" />
      <el-form v-if="patient" inline class="visit" @submit.prevent>
        <el-form-item :label="t('emg.f.visit')">
          <el-select :model-value="visitId" clearable :placeholder="t('emg.noVisit')" style="width: 260px" data-test="emg-ch-visit" @update:model-value="pickVisit">
            <el-option v-for="v in visits" :key="v.id" :value="v.id" :label="`${v.visitNo} ${nm(v.deptName, v.deptNameEn)} ${nm(v.doctorName, v.doctorNameEn)}`" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('emg.f.orderDept')" required>
          <el-select v-model="deptId" filterable style="width: 160px" data-test="emg-ch-dept">
            <el-option v-for="d in opts?.depts ?? []" :key="d.id" :value="d.id" :label="ln(d)" />
          </el-select>
        </el-form-item>
      </el-form>
    </div>
    <div class="card">
      <div class="sec-title">
        {{ t('emg.stepItems') }}
        <el-autocomplete v-model="itemKw" :fetch-suggestions="searchItems" value-key="code" :placeholder="t('emg.itemHint')" style="width: 320px"
                         :trigger-on-focus="false" data-test="emg-item-kw" @select="onSelect">
          <template #default="{ item }">
            <div class="opt">
              <el-tag size="small" :type="item.itemType === 'DRUG' ? 'success' : 'info'">{{ tv('emg.kind.', item.itemType) }}</el-tag>
              <span>{{ ln(item) }}</span><span class="muted">{{ item.spec }}</span>
              <span class="price">{{ Number(item.price).toFixed(2) }}/{{ item.unit }}</span>
            </div>
          </template>
        </el-autocomplete>
      </div>
      <el-table :data="rows" size="small" data-test="emg-lines">
        <el-table-column :label="t('emg.f.kind')" width="70"><template #default="{ row }">{{ tv('emg.kind.', row.item.itemType) }}</template></el-table-column>
        <el-table-column :label="t('emg.f.item')" min-width="160"><template #default="{ row }">{{ ln(row.item) }} <span class="muted">{{ row.item.spec }}</span></template></el-table-column>
        <el-table-column :label="t('emg.f.price')" width="90" align="right"><template #default="{ row }">{{ Number(row.item.price).toFixed(4).replace(/0{1,2}$/, '') }}</template></el-table-column>
        <el-table-column :label="t('emg.f.qty')" width="140">
          <template #default="{ row }">
            <el-input-number v-model="row.qty" :min="0" :precision="row.item.qtyDecimals ?? 0" :step="1" size="small" controls-position="right" style="width: 100px" data-test="emg-line-qty" />
            {{ row.item.unit }}
          </template>
        </el-table-column>
        <el-table-column :label="t('emg.f.pharmacy')" width="200">
          <template #default="{ row }">
            <template v-if="row.item.itemType === 'DRUG'">
              <el-select v-model="row.pharmacyId" size="small" style="width: 120px" data-test="emg-line-pharm">
                <el-option v-for="p in opts?.pharmacies ?? []" :key="p.id" :value="p.id" :label="ln(p)" />
              </el-select>
              <span :class="short(row) ? 'warn' : 'muted'"> {{ t('emg.stockLeft', { n: stockAt(row.item, row.pharmacyId) }) }}</span>
            </template>
          </template>
        </el-table-column>
        <el-table-column :label="t('emg.f.amount')" width="100" align="right"><template #default="{ row }">{{ amount(row).toFixed(2) }}</template></el-table-column>
        <el-table-column width="60"><template #default="{ $index }"><el-button link type="danger" @click="removeRow($index)">{{ t('common.delete') }}</el-button></template></el-table-column>
      </el-table>
      <el-form inline class="pay" @submit.prevent="submit">
        <el-form-item :label="t('emg.f.payMethod')">
          <el-radio-group v-model="payMethod" data-test="emg-ch-pay">
            <el-radio-button v-for="m in opts?.payMethods ?? []" :key="m" :value="m">{{ tv('emg.pay.', m) }}</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="payMethod !== 'CASH'" :label="t('emg.f.payRef')"><el-input v-model="payRef" style="width: 180px" maxlength="64" /></el-form-item>
        <el-form-item>
          <span class="amount" data-test="emg-ch-total">{{ t('emg.payable') }}：{{ total.toFixed(2) }}</span>
          <el-button type="primary" native-type="submit" :loading="saving" :disabled="!patient || !rows.length" data-test="emg-ch-submit">{{ t('emg.doCharge') }}</el-button>
        </el-form-item>
      </el-form>
      <el-alert v-if="last" type="success" :closable="false" data-test="emg-ch-done">
        <template #title>{{ t('emg.charged', { billNo: last.billNo, total: Number(last.total).toFixed(2) }) }}</template>
        <div v-for="w in last.warnings ?? []" :key="w.code + w.pharmacyId" class="warn">{{ t('emg.stockWarnLine', { name: w.name, pharmacy: pharmName(w.pharmacyId), need: w.need, available: w.available }) }}</div>
        <el-button size="small" data-test="emg-ch-print" @click="printReceipt(last!, hospital)">{{ t('common.print') }}</el-button>
        <el-button size="small" type="primary" @click="nextPatient">{{ t('emg.nextPatient') }}</el-button>
      </el-alert>
    </div>
    <div class="card">
      <el-form inline class="bar" @submit.prevent="loadBills">
        <span class="sec-title">{{ t('emg.todayBills') }}</span>
        <el-form-item><el-input v-model="billKw" clearable :placeholder="t('emg.billKwHint')" style="width: 180px" data-test="emg-bill-kw" /></el-form-item>
        <el-form-item>
          <el-select v-model="billStatus" style="width: 110px">
            <el-option value="" :label="t('common.all')" />
            <el-option value="PAID" :label="t('emg.billStatus.PAID')" />
            <el-option value="REFUNDED" :label="t('emg.billStatus.REFUNDED')" />
          </el-select>
        </el-form-item>
        <el-form-item><el-button type="primary" native-type="submit">{{ t('common.search') }}</el-button></el-form-item>
      </el-form>
      <el-table :data="bills" size="small" max-height="360" data-test="emg-bills">
        <el-table-column prop="billNo" :label="t('emg.f.billNo')" width="130" />
        <el-table-column prop="patientName" :label="t('emg.f.name')" width="100" />
        <el-table-column prop="visitNo" :label="t('emg.f.visitNo')" width="130" />
        <el-table-column :label="t('emg.f.amount')" width="90" align="right"><template #default="{ row }">{{ Number(row.total).toFixed(2) }}</template></el-table-column>
        <el-table-column :label="t('emg.f.payMethod')" width="120"><template #default="{ row }">{{ tv('emg.pay.', row.payMethod) }}</template></el-table-column>
        <el-table-column :label="t('common.status')" width="80">
          <template #default="{ row }"><el-tag size="small" :type="row.status === 'PAID' ? 'success' : 'info'">{{ tv('emg.billStatus.', row.status) }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('emg.f.dispense')" width="80"><template #default="{ row }">{{ tv('emg.dispStatus.', row.dispenseStatus) }}</template></el-table-column>
        <el-table-column :label="t('emg.f.upload')" width="80"><template #default="{ row }">{{ tv('emg.upStatus.', row.uploadStatus) }}</template></el-table-column>
        <el-table-column prop="cashierName" :label="t('emg.f.cashier')" width="90" />
        <el-table-column :label="t('emg.f.paidAt')" width="160"><template #default="{ row }">{{ dateTime(row.paidAt) }}</template></el-table-column>
        <el-table-column :label="t('common.actions')" width="120" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="reprint(row)">{{ t('common.print') }}</el-button>
            <el-button v-if="canRefund(row)" link type="danger" data-test="emg-refund" @click="refund(row)">{{ t('emg.refund') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>
  </div>
</template>

<style scoped>
.card + .card { margin-top: 12px; }
.sec-title { font-weight: 600; margin-bottom: 10px; display: flex; align-items: center; gap: 12px; }
.bar .sec-title { margin: 0 16px 18px 0; }
.visit { margin-top: 12px; }
.pay { margin-top: 12px; }
.muted { color: #909399; font-size: 12px; }
.warn { color: #e6a23c; }
.amount { font-size: 16px; font-weight: 600; margin-right: 12px; }
.opt { display: flex; gap: 8px; align-items: center; }
.opt .price { margin-left: auto; color: #606266; }
</style>
