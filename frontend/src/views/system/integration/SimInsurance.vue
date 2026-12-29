<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import dayjs from 'dayjs'
import { simApi } from '@/api'
import type { DrillStep, SimCatalogItem, SimPerson, SimSettle } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import DrillSteps from './DrillSteps.vue'

/**
 * 医保模拟：联调演练（经院内正式医保客户端调用）、模拟参保人员、模拟医保目录、模拟端结算记录。
 * 参保人员均为虚构测试数据，不得录入真实身份信息。
 */
const { t } = useI18n()
const { dateTime } = useFormat()
const tab = ref('drill')

// ---------------- 联调演练
interface Line { type: string; code: string; qty: number }
const cert = ref({ certType: '02', certNo: '44030519750312901X' })
const lines = ref<Line[]>([
  { type: 'CHARGE', code: '90000001', qty: 1 },
  { type: 'DRUG', code: '82000006', qty: 14 },
  { type: 'MATERIAL', code: '83000003', qty: 2 },
])
const acctUsed = ref(true)
const preSettleOnly = ref(false)
const steps = ref<DrillStep[]>([])
const busy = ref(false)
interface SettleOut { setlId?: string; psnNo: string; mdtrtId: string }
const lastSettle = ref<SettleOut>()

async function run(path: string, body: object) {
  busy.value = true
  try { steps.value = await simApi.drill(path, body) } finally { busy.value = false }
  return steps.value
}
async function query() { await run('ins/query', cert.value) }
async function outpatient() {
  const r = await run('ins/outpatient', { ...cert.value, items: lines.value, acctUsed: acctUsed.value, preSettleOnly: preSettleOnly.value })
  const last = r[r.length - 1]
  lastSettle.value = last?.ok && last.code === '2207' ? (last.result as SettleOut) : undefined
  loadSettles()
}
async function cancelSettle() {
  await ElMessageBox.confirm(t('ext.ins.cancelConfirm'), t('common.confirmTitle'), { type: 'warning' })
  const r = await run('ins/cancel', lastSettle.value!)
  if (r[0]?.ok) lastSettle.value = undefined
  loadSettles()
}
async function querySettle() { await run('ins/query-settle', lastSettle.value!) }
/** 最近一次预结算/结算的分割结果，便于讲解：总额 = 基金 + 个人账户 + 现金。 */
interface SettleView { medfeeSumamt: number; fulamtOwnpayAmt: number; overlmtSelfpay: number; preselfpayAmt: number; inscpScpAmt: number
  actPayDedc: number; hifpPay: number; poolPropSelfpay: number; fundPaySumamt: number; acctPay: number; psnCashPay: number; balc: number }
const settleView = computed(() => {
  const s = [...steps.value].reverse().find((x) => x.ok && ['2206', '2207', '2208', '5203'].includes(x.code) && x.result)
  return s ? { code: s.code, v: s.result as SettleView } : undefined
})
const money = (v?: number) => (v == null ? '' : Number(v).toFixed(2))
function addLine() { lines.value.push({ type: 'CHARGE', code: '', qty: 1 }) }

const today = dayjs().format('YYYY-MM-DD')
const recon = ref({ insutype: '310', begndate: today, enddate: today, medfeeSumamt: 0, fundPaySumamt: 0, acctPay: 0, count: 0 })
async function reconcile() { await run('ins/recon', recon.value) }

// ---------------- 参保人员
const persons = ref<SimPerson[]>([])
const dlg = ref(false)
const editing = ref<Partial<SimPerson>>({})
async function loadPersons() { persons.value = await simApi.persons() }
function newPerson() {
  editing.value = { gend: '1', insutype: '310', psnType: '11', insuStas: '1', acctBalc: 0, brdy: '1980-01-01' }
  dlg.value = true
}
function editPerson(p: SimPerson) { editing.value = { ...p }; dlg.value = true }
async function savePerson() {
  const f = editing.value
  if (f.id) await simApi.updatePerson(f.id, f)
  else await simApi.createPerson(f)
  ElMessage.success(t('common.saved'))
  dlg.value = false
  loadPersons()
}
async function resetPerson(p: SimPerson) {
  await ElMessageBox.confirm(t('ext.ins.resetConfirm', { name: p.psnName }), t('common.confirmTitle'), { type: 'warning' })
  await simApi.resetPerson(p.id)
  ElMessage.success(t('common.operationDone'))
  loadPersons()
}
function useForDrill(p: SimPerson) {
  cert.value = { certType: '02', certNo: p.certno }
  tab.value = 'drill'
}

// ---------------- 医保目录
const catalog = ref<SimCatalogItem[]>([])
const cq = ref({ page: 1, size: 20, keyword: '' })
const ctotal = ref(0)
const cdlg = ref(false)
const citem = ref<SimCatalogItem>()
async function loadCatalog() {
  const r = await simApi.catalog(cq.value.page, cq.value.size, cq.value.keyword || undefined)
  catalog.value = r.records
  ctotal.value = Number(r.total)
}
function editCatalog(c: SimCatalogItem) { citem.value = { ...c }; cdlg.value = true }
async function saveCatalog() {
  const c = citem.value!
  await simApi.saveCatalog(c.id, { chrgitmLv: c.chrgitmLv, selfpayProp: c.selfpayProp, pricUplmtAmt: c.pricUplmtAmt || undefined })
  ElMessage.success(t('common.saved'))
  cdlg.value = false
  loadCatalog()
}
async function sync() {
  const r = await simApi.syncCatalog()
  ElMessage.success(t('ext.ins.synced', { created: r.created, updated: r.updated }))
  loadCatalog()
}

// ---------------- 结算记录
const settles = ref<SimSettle[]>([])
async function loadSettles() { settles.value = await simApi.settlements() }

onMounted(() => { loadPersons(); loadCatalog(); loadSettles() })
</script>

<template>
  <el-tabs v-model="tab" tab-position="left" class="ins">
    <el-tab-pane name="drill" :label="t('ext.drill')">
      <el-alert type="info" :closable="false" show-icon :title="t('ext.drillHint')" class="hint" />
      <el-form label-width="110px" size="small">
        <el-form-item :label="t('ext.ins.cert')">
          <el-select v-model="cert.certType" style="width: 150px">
            <el-option v-for="c in ['01', '02', '03']" :key="c" :value="c" :label="t(`ext.ins.certType.${c}`)" />
          </el-select>
          <el-input v-model="cert.certNo" style="width: 240px; margin-left: 8px" />
          <el-button :loading="busy" style="margin-left: 8px" @click="query">{{ t('ext.ins.query') }}</el-button>
        </el-form-item>
        <el-form-item :label="t('ext.ins.items')">
          <div class="lines">
            <div v-for="(l, i) in lines" :key="i" class="line">
              <el-select v-model="l.type" style="width: 110px">
                <el-option v-for="ty in ['CHARGE', 'DRUG', 'MATERIAL']" :key="ty" :value="ty" :label="t(`ext.ins.itemType.${ty}`)" />
              </el-select>
              <el-input v-model="l.code" :placeholder="t('ext.ins.internalCode')" style="width: 140px" />
              <el-input-number v-model="l.qty" :min="0.0001" :precision="4" :step="1" controls-position="right" style="width: 130px" />
              <el-button link type="danger" :disabled="lines.length <= 1" @click="lines.splice(i, 1)">{{ t('common.delete') }}</el-button>
            </div>
            <el-button link type="primary" @click="addLine">+ {{ t('ext.ins.addItem') }}</el-button>
          </div>
        </el-form-item>
        <el-form-item>
          <el-checkbox v-model="acctUsed">{{ t('ext.ins.acctUsed') }}</el-checkbox>
          <el-checkbox v-model="preSettleOnly">{{ t('ext.ins.preSettleOnly') }}</el-checkbox>
          <el-button type="primary" :loading="busy" style="margin-left: 16px" @click="outpatient">{{ t('ext.ins.runOutpatient') }}</el-button>
          <template v-if="lastSettle">
            <el-button :loading="busy" @click="querySettle">{{ t('ext.ins.querySettle') }}</el-button>
            <el-button type="danger" plain :loading="busy" @click="cancelSettle">{{ t('ext.ins.cancelSettle') }}</el-button>
          </template>
        </el-form-item>
      </el-form>
      <DrillSteps :steps="steps" />
      <el-descriptions v-if="settleView" :title="t('ext.ins.split', { code: settleView.code })" :column="4" size="small" border class="split">
        <el-descriptions-item :label="t('ext.ins.medfee')">{{ money(settleView.v.medfeeSumamt) }}</el-descriptions-item>
        <el-descriptions-item :label="t('ext.ins.fulamtOwnpay')">{{ money(settleView.v.fulamtOwnpayAmt) }}</el-descriptions-item>
        <el-descriptions-item :label="t('ext.ins.overlmt')">{{ money(settleView.v.overlmtSelfpay) }}</el-descriptions-item>
        <el-descriptions-item :label="t('ext.ins.preselfpay')">{{ money(settleView.v.preselfpayAmt) }}</el-descriptions-item>
        <el-descriptions-item :label="t('ext.ins.inscp')">{{ money(settleView.v.inscpScpAmt) }}</el-descriptions-item>
        <el-descriptions-item :label="t('ext.ins.dedc')">{{ money(settleView.v.actPayDedc) }}</el-descriptions-item>
        <el-descriptions-item :label="t('ext.ins.poolSelf')">{{ money(settleView.v.poolPropSelfpay) }}</el-descriptions-item>
        <el-descriptions-item :label="t('ext.ins.fund')"><b>{{ money(settleView.v.fundPaySumamt) }}</b></el-descriptions-item>
        <el-descriptions-item :label="t('ext.ins.acct')"><b>{{ money(settleView.v.acctPay) }}</b></el-descriptions-item>
        <el-descriptions-item :label="t('ext.ins.cash')"><b>{{ money(settleView.v.psnCashPay) }}</b></el-descriptions-item>
        <el-descriptions-item :label="t('ext.ins.balanceAfter')">{{ money(settleView.v.balc) }}</el-descriptions-item>
      </el-descriptions>
      <el-divider content-position="left">{{ t('ext.ins.recon') }}</el-divider>
      <el-form inline size="small">
        <el-form-item :label="t('ext.ins.insutypeLabel')">
          <el-select v-model="recon.insutype" style="width: 180px">
            <el-option v-for="c in ['310', '390']" :key="c" :value="c" :label="t(`ext.ins.insutype.${c}`)" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('ext.ins.period')">
          <el-date-picker v-model="recon.begndate" value-format="YYYY-MM-DD" style="width: 130px" />
          <span class="sep">~</span>
          <el-date-picker v-model="recon.enddate" value-format="YYYY-MM-DD" style="width: 130px" />
        </el-form-item>
        <el-form-item :label="t('ext.ins.medfee')"><el-input-number v-model="recon.medfeeSumamt" :precision="2" :controls="false" style="width: 100px" /></el-form-item>
        <el-form-item :label="t('ext.ins.fund')"><el-input-number v-model="recon.fundPaySumamt" :precision="2" :controls="false" style="width: 100px" /></el-form-item>
        <el-form-item :label="t('ext.ins.acct')"><el-input-number v-model="recon.acctPay" :precision="2" :controls="false" style="width: 100px" /></el-form-item>
        <el-form-item :label="t('ext.ins.count')"><el-input-number v-model="recon.count" :precision="0" :controls="false" style="width: 70px" /></el-form-item>
        <el-form-item><el-button :loading="busy" @click="reconcile">{{ t('ext.ins.runRecon') }}</el-button></el-form-item>
      </el-form>
    </el-tab-pane>

    <el-tab-pane name="persons" :label="t('ext.ins.persons')">
      <div class="bar">
        <span class="note">{{ t('ext.ins.fictional') }}</span>
        <el-button type="primary" size="small" @click="newPerson">{{ t('common.add') }}</el-button>
      </div>
      <el-table :data="persons" size="small" border>
        <el-table-column prop="psnName" :label="t('ext.ins.name')" width="90" />
        <el-table-column prop="certno" :label="t('ext.ins.certno')" width="180" />
        <el-table-column prop="psnNo" :label="t('ext.ins.psnNo')" width="180" />
        <el-table-column :label="t('ext.ins.insutypeLabel')" min-width="150"><template #default="{ row }">{{ t(`ext.ins.insutype.${row.insutype}`) }}</template></el-table-column>
        <el-table-column :label="t('ext.ins.psnTypeLabel')" width="90"><template #default="{ row }">{{ t(`ext.ins.psnType.${row.psnType}`) }}</template></el-table-column>
        <el-table-column prop="acctBalc" :label="t('ext.ins.balance')" width="100" align="right" />
        <el-table-column :label="t('ext.ins.accumulated')" width="150" align="right">
          <template #default="{ row }">{{ row.accDedc }} / {{ row.accPool }}</template>
        </el-table-column>
        <el-table-column :label="t('common.status')" width="80">
          <template #default="{ row }"><el-tag :type="row.insuStas === '1' ? 'success' : 'danger'" size="small">{{ t(`ext.ins.stas.${row.insuStas}`) }}</el-tag></template>
        </el-table-column>
        <el-table-column prop="remark" :label="t('ext.remark')" min-width="160" show-overflow-tooltip />
        <el-table-column :label="t('common.actions')" width="190" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="useForDrill(row)">{{ t('ext.ins.useForDrill') }}</el-button>
            <el-button link type="primary" @click="editPerson(row)">{{ t('common.edit') }}</el-button>
            <el-button link type="warning" @click="resetPerson(row)">{{ t('ext.ins.reset') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-tab-pane>

    <el-tab-pane name="catalog" :label="t('ext.ins.catalog')">
      <div class="bar">
        <el-input v-model="cq.keyword" size="small" clearable :placeholder="t('ext.ins.catalogSearch')" style="width: 240px" @change="cq.page = 1; loadCatalog()" />
        <el-button size="small" type="primary" @click="sync">{{ t('ext.ins.sync') }}</el-button>
      </div>
      <el-table :data="catalog" size="small" border>
        <el-table-column prop="medListCodg" :label="t('ext.ins.listCode')" width="160" />
        <el-table-column prop="name" :label="t('ext.ins.listName')" min-width="200" />
        <el-table-column :label="t('ext.ins.level')" width="90"><template #default="{ row }">{{ t(`ext.ins.lv.${row.chrgitmLv}`) }}</template></el-table-column>
        <el-table-column prop="selfpayProp" :label="t('ext.ins.selfpayProp')" width="110" align="right" />
        <el-table-column prop="pricUplmtAmt" :label="t('ext.ins.priceLimit')" width="110" align="right" />
        <el-table-column :label="t('common.actions')" width="80">
          <template #default="{ row }"><el-button link type="primary" @click="editCatalog(row)">{{ t('common.edit') }}</el-button></template>
        </el-table-column>
      </el-table>
      <el-pagination v-model:current-page="cq.page" :page-size="cq.size" :total="ctotal" layout="total, prev, pager, next" class="pager" @current-change="loadCatalog" />
    </el-tab-pane>

    <el-tab-pane name="settles" :label="t('ext.ins.settles')">
      <div class="bar"><span /><el-button size="small" @click="loadSettles">{{ t('ext.refresh') }}</el-button></div>
      <el-table :data="settles" size="small" border>
        <el-table-column :label="t('ext.time')" width="160"><template #default="{ row }">{{ dateTime(row.setlTime) }}</template></el-table-column>
        <el-table-column prop="setlId" :label="t('ext.ins.setlId')" width="200" />
        <el-table-column prop="psnNo" :label="t('ext.ins.psnNo')" width="180" />
        <el-table-column prop="medfeeSumamt" :label="t('ext.ins.medfee')" width="100" align="right" />
        <el-table-column prop="fundPaySumamt" :label="t('ext.ins.fund')" width="100" align="right" />
        <el-table-column prop="acctPay" :label="t('ext.ins.acct')" width="100" align="right" />
        <el-table-column prop="psnCashPay" :label="t('ext.ins.cash')" width="100" align="right" />
        <el-table-column :label="t('common.status')" width="100"><template #default="{ row }">{{ t(`ext.ins.refd.${row.refdSetlFlag}`) }}</template></el-table-column>
        <el-table-column prop="origSetlId" :label="t('ext.ins.origSetlId')" min-width="200" />
      </el-table>
    </el-tab-pane>
  </el-tabs>

  <el-dialog v-model="dlg" :title="editing.id ? t('common.edit') : t('common.add')" width="520px">
    <el-alert type="warning" :closable="false" :title="t('ext.ins.fictional')" class="hint" />
    <el-form label-width="120px" size="small">
      <el-form-item :label="t('ext.ins.name')" required><el-input v-model="editing.psnName" maxlength="50" /></el-form-item>
      <el-form-item :label="t('ext.ins.certno')" required><el-input v-model="editing.certno" maxlength="18" /></el-form-item>
      <el-form-item :label="t('ext.ins.gender')">
        <el-radio-group v-model="editing.gend"><el-radio value="1">{{ t('ext.ins.male') }}</el-radio><el-radio value="2">{{ t('ext.ins.female') }}</el-radio></el-radio-group>
      </el-form-item>
      <el-form-item :label="t('ext.ins.birthday')"><el-date-picker v-model="editing.brdy" value-format="YYYY-MM-DD" /></el-form-item>
      <el-form-item :label="t('ext.ins.insutypeLabel')">
        <el-select v-model="editing.insutype"><el-option v-for="c in ['310', '390']" :key="c" :value="c" :label="t(`ext.ins.insutype.${c}`)" /></el-select>
      </el-form-item>
      <el-form-item :label="t('ext.ins.psnTypeLabel')">
        <el-select v-model="editing.psnType"><el-option v-for="c in ['11', '21', '1501', '1502']" :key="c" :value="c" :label="t(`ext.ins.psnType.${c}`)" /></el-select>
      </el-form-item>
      <el-form-item :label="t('ext.ins.employer')"><el-input v-model="editing.empName" maxlength="200" /></el-form-item>
      <el-form-item :label="t('ext.ins.balance')"><el-input-number v-model="editing.acctBalc" :min="0" :precision="2" :controls="false" /></el-form-item>
      <el-form-item :label="t('common.status')">
        <el-radio-group v-model="editing.insuStas"><el-radio value="1">{{ t('ext.ins.stas.1') }}</el-radio><el-radio value="2">{{ t('ext.ins.stas.2') }}</el-radio></el-radio-group>
      </el-form-item>
      <el-form-item :label="t('ext.remark')"><el-input v-model="editing.remark" maxlength="200" /></el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="dlg = false">{{ t('common.cancel') }}</el-button>
      <el-button type="primary" @click="savePerson">{{ t('common.save') }}</el-button>
    </template>
  </el-dialog>

  <el-dialog v-model="cdlg" :title="citem?.name" width="440px">
    <el-form v-if="citem" label-width="120px" size="small">
      <el-form-item :label="t('ext.ins.level')">
        <el-select v-model="citem.chrgitmLv"><el-option v-for="c in ['01', '02', '03']" :key="c" :value="c" :label="t(`ext.ins.lv.${c}`)" /></el-select>
      </el-form-item>
      <el-form-item :label="t('ext.ins.selfpayProp')"><el-input-number v-model="citem.selfpayProp" :min="0" :max="1" :step="0.05" :precision="4" /></el-form-item>
      <el-form-item :label="t('ext.ins.priceLimit')"><el-input-number v-model="citem.pricUplmtAmt" :min="0" :precision="4" :controls="false" /></el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="cdlg = false">{{ t('common.cancel') }}</el-button>
      <el-button type="primary" @click="saveCatalog">{{ t('common.save') }}</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.ins { min-height: 480px; }
.hint { margin-bottom: 12px; }
.lines { display: flex; flex-direction: column; gap: 6px; }
.line { display: flex; gap: 8px; align-items: center; }
.bar { display: flex; justify-content: space-between; align-items: center; margin-bottom: 8px; }
.note { color: var(--el-color-warning-dark-2); font-size: 12px; }
.pager { margin-top: 12px; justify-content: flex-end; }
.sep { margin: 0 6px; }
.split { margin-top: 12px; }
</style>
