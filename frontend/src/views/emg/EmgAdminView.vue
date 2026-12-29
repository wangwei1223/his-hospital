<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { emgApi, patientApi } from '@/api'
import type { EmgBatchDetail, EmgBatchRow, EmgLogRow, EmgPatientCheck, EmgRecon, EmgServerRow, Patient } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'
import { useFormat } from '@/composables/useFormat'
import { useAuthStore } from '@/stores/auth'
import { useDictStore } from '@/stores/dict'

/**
 * 应急回传与对账（主系统，EMG-03 / EMG-04）：
 * - 回传批次：逐个确认应急新建的患者（关联已有档案或新建档案），核对药房库存与价格差异，然后入账。
 *   入账时按批次先进先出补扣药房库存（EMG_DISPENSE），收入并入运营报表（来源"应急"）。
 * - 应急对账：应急服务器申报的收费员 × 支付方式汇总，与主系统收到、已入账的数据核对；列出应急单号缺号。
 */
const { t } = useI18n()
/** 拼接枚举键；值为空（表格列初始化时 row 为空对象）返回空串，避免缺键告警。 */
const tv = (prefix: string, v?: string | null) => (v ? t(prefix + v) : '')
const { ln } = useLocaleName()
const { date, dateTime, dictLabel } = useFormat()
const auth = useAuthStore()
const dict = useDictStore()
const canPost = computed(() => auth.has('emg:admin:post'))
const tab = ref<'batches' | 'recon' | 'logs'>('batches')
const money = (v: number | null | undefined) => Number(v ?? 0).toFixed(2)

const servers = ref<EmgServerRow[]>([])
const serverCode = ref('')
const status = ref('')
const batches = ref<EmgBatchRow[]>([])

async function loadServers() {
  servers.value = await emgApi.servers()
  if (!serverCode.value && servers.value.length) serverCode.value = servers.value[0]!.serverCode
}
async function loadBatches() { batches.value = await emgApi.batches({ serverCode: serverCode.value || undefined, status: status.value || undefined }) }

onMounted(async () => {
  dict.load(['GENDER'])
  await loadServers()
  await loadBatches()
})

// ---------------------------------------------------------------- 批次详情
const drawer = ref(false)
const detail = ref<EmgBatchDetail | null>(null)
const posting = ref(false)
async function open(b: EmgBatchRow) {
  detail.value = await emgApi.batch(b.id)
  drawer.value = true
}
async function reload() { if (detail.value) detail.value = await emgApi.batch(detail.value.batch.id) }
const blocked = computed(() => !!detail.value?.blockers.length)

async function resolve(p: EmgPatientCheck, action: 'LINK' | 'NEW' | 'RESET', patientId: string | null = null) {
  await emgApi.resolve(p.id, { action, patientId })
  ElMessage.success(t('common.operationDone'))
  await reload()
}

// 手工查找主系统档案（需要患者查询权限）
const canSearch = computed(() => auth.has('patient:list'))
const linkFor = ref<EmgPatientCheck | null>(null)
const linkKw = ref('')
const linkHits = ref<Patient[]>([])
function openLink(p: EmgPatientCheck) { linkFor.value = p; linkKw.value = p.name; linkHits.value = []; searchLink() }
async function searchLink() {
  if (!linkKw.value.trim()) return
  linkHits.value = (await patientApi.search({ keyword: linkKw.value.trim(), page: 1, size: 20 })).records
}
async function linkTo(id: string) {
  if (!linkFor.value) return
  await resolve(linkFor.value, 'LINK', id)
  linkFor.value = null
}

async function post() {
  if (!detail.value) return
  await ElMessageBox.confirm(t('emg.postConfirm', { batchNo: detail.value.batch.batchNo, n: detail.value.batch.pendingCount }), t('common.confirmTitle'), { type: 'warning' })
  posting.value = true
  try {
    const r = await emgApi.post(detail.value.batch.id)
    ElMessage.success(t('emg.posted', { n: r.posted, created: r.patientsCreated, lines: r.stockLines }))
    await reload()
    await Promise.all([loadBatches(), loadServers()])
  } finally { posting.value = false }
}

// ---------------------------------------------------------------- 对账 / 日志
const recon = ref<EmgRecon | null>(null)
async function loadRecon() { recon.value = serverCode.value ? await emgApi.recon(serverCode.value) : null }
const exporting = ref(false)
async function exportRecon() {
  exporting.value = true
  try { await emgApi.reconExport(serverCode.value) } finally { exporting.value = false }
}
const logs = ref<EmgLogRow[]>([])
async function loadLogs() { logs.value = await emgApi.logs(serverCode.value || undefined) }

function onTab(name: string | number) {
  if (name === 'batches') loadBatches()
  else if (name === 'recon') loadRecon()
  else loadLogs()
}
function onServer() { onTab(tab.value) }
const stateType = (s: string) => (s === 'RESOLVED' || s === 'AUTO' ? 'success' : 'warning')
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="servers" data-test="emg-servers">
        <el-empty v-if="!servers.length" :description="t('emg.noServers')" :image-size="60" />
        <div v-for="s in servers" :key="s.serverCode" class="srv" :class="{ on: s.serverCode === serverCode }" @click="serverCode = s.serverCode; onServer()">
          <div class="srv-code">{{ t('emg.serverLabel', { code: s.serverCode }) }}</div>
          <div class="muted">{{ t('emg.lastSnapshot', { at: dateTime(s.lastSnapshotAt) || '—' }) }}</div>
          <div class="muted">{{ t('emg.lastUpload', { at: dateTime(s.lastUploadAt) || '—' }) }}</div>
          <div>{{ t('emg.serverBills', { batches: s.batches, received: s.receivedBills }) }}
            <el-tag v-if="s.pendingBills" size="small" type="warning">{{ t('emg.pendingBills', { n: s.pendingBills }) }}</el-tag>
          </div>
        </div>
      </div>
    </div>
    <div class="card">
      <el-tabs v-model="tab" @tab-change="onTab">
        <el-tab-pane :label="t('emg.tabBatches')" name="batches">
          <el-form inline @submit.prevent="loadBatches">
            <el-form-item :label="t('emg.f.serverCode')">
              <el-select v-model="serverCode" clearable style="width: 120px" data-test="emg-adm-server">
                <el-option v-for="s in servers" :key="s.serverCode" :value="s.serverCode" :label="s.serverCode" />
              </el-select>
            </el-form-item>
            <el-form-item :label="t('common.status')">
              <el-select v-model="status" style="width: 120px">
                <el-option value="" :label="t('common.all')" />
                <el-option value="RECEIVED" :label="t('emg.batchStatus.RECEIVED')" />
                <el-option value="POSTED" :label="t('emg.batchStatus.POSTED')" />
              </el-select>
            </el-form-item>
            <el-form-item><el-button type="primary" native-type="submit">{{ t('common.search') }}</el-button></el-form-item>
          </el-form>
          <el-table :data="batches" size="small" max-height="520" data-test="emg-batches" @row-dblclick="open">
            <el-table-column prop="serverCode" :label="t('emg.f.serverCode')" width="80" />
            <el-table-column prop="batchNo" :label="t('emg.f.batchNo')" width="140" />
            <el-table-column prop="billCount" :label="t('emg.f.billCount')" width="70" />
            <el-table-column :label="t('emg.f.paidAmount')" width="100" align="right"><template #default="{ row }">{{ money(row.paidAmount) }}</template></el-table-column>
            <el-table-column :label="t('emg.f.refundAmount')" width="100" align="right"><template #default="{ row }">{{ money(row.refundAmount) }}</template></el-table-column>
            <el-table-column :label="t('common.status')" width="100">
              <template #default="{ row }">
                <el-tag size="small" :type="row.status === 'POSTED' ? 'success' : 'warning'">{{ tv('emg.batchStatus.', row.status) }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column :label="t('emg.f.pendingCount')" width="80"><template #default="{ row }">{{ row.pendingCount || '' }}</template></el-table-column>
            <el-table-column prop="uploaderName" :label="t('emg.f.uploader')" width="90" />
            <el-table-column :label="t('emg.f.receivedAt')" width="160"><template #default="{ row }">{{ dateTime(row.receivedAt) }}</template></el-table-column>
            <el-table-column :label="t('emg.f.postedAt')" width="160"><template #default="{ row }">{{ dateTime(row.postedAt) }} {{ row.postedByName }}</template></el-table-column>
            <el-table-column prop="message" :label="t('emg.f.note')" min-width="140" show-overflow-tooltip />
            <el-table-column :label="t('common.actions')" width="80" fixed="right">
              <template #default="{ row }"><el-button link type="primary" data-test="emg-batch-open" @click="open(row)">{{ t('common.detail') }}</el-button></template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane :label="t('emg.tabRecon')" name="recon">
          <el-form inline @submit.prevent="loadRecon">
            <el-form-item :label="t('emg.f.serverCode')">
              <el-select v-model="serverCode" style="width: 120px" data-test="emg-recon-server">
                <el-option v-for="s in servers" :key="s.serverCode" :value="s.serverCode" :label="s.serverCode" />
              </el-select>
            </el-form-item>
            <el-form-item>
              <el-button type="primary" native-type="submit" :disabled="!serverCode">{{ t('common.search') }}</el-button>
              <el-button :loading="exporting" :disabled="!recon" data-test="emg-recon-export" @click="exportRecon">{{ t('emg.export') }}</el-button>
            </el-form-item>
          </el-form>
          <template v-if="recon">
            <el-alert :type="recon.balanced ? 'success' : 'warning'" :closable="false" class="recon-head" data-test="emg-recon-head"
                      :title="t(recon.balanced ? 'emg.reconOk' : 'emg.reconDiff')">
              <div>{{ t('emg.reconLine', { issued: recon.issuedCount, received: recon.receivedCount, posted: recon.postedCount, pending: recon.pendingCount, gaps: recon.gapCount }) }}</div>
              <div class="muted">{{ t('emg.reconDeclared', { batchNo: recon.latestBatchNo ?? '—', at: dateTime(recon.declaredAt) || '—', min: recon.billMin ?? '—', max: recon.billMax ?? '—' }) }}</div>
            </el-alert>
            <el-table :data="recon.rows" size="small" data-test="emg-recon-rows">
              <el-table-column prop="cashierName" :label="t('emg.f.cashier')" width="100" />
              <el-table-column :label="t('emg.f.payMethod')" width="130"><template #default="{ row }">{{ tv('emg.pay.', row.payMethod) }}</template></el-table-column>
              <el-table-column :label="t('emg.f.declaredPaid')" min-width="120" align="right"><template #default="{ row }">{{ money(row.declaredPaid) }}（{{ row.declaredPaidCount }}）</template></el-table-column>
              <el-table-column :label="t('emg.f.receivedPaid')" min-width="120" align="right"><template #default="{ row }">{{ money(row.receivedPaid) }}（{{ row.receivedPaidCount }}）</template></el-table-column>
              <el-table-column :label="t('emg.f.postedPaid')" min-width="120" align="right"><template #default="{ row }">{{ money(row.postedPaid) }}（{{ row.postedPaidCount }}）</template></el-table-column>
              <el-table-column :label="t('emg.f.declaredRefund')" min-width="120" align="right"><template #default="{ row }">{{ money(row.declaredRefund) }}（{{ row.declaredRefundCount }}）</template></el-table-column>
              <el-table-column :label="t('emg.f.receivedRefund')" min-width="120" align="right"><template #default="{ row }">{{ money(row.receivedRefund) }}（{{ row.receivedRefundCount }}）</template></el-table-column>
              <el-table-column :label="t('emg.f.result')" width="80">
                <template #default="{ row }"><el-tag size="small" :type="row.match ? 'success' : 'danger'">{{ row.match ? t('emg.match') : t('emg.mismatch') }}</el-tag></template>
              </el-table-column>
            </el-table>
            <div v-if="recon.gapCount" class="gaps" data-test="emg-gaps">
              <b>{{ t('emg.gapTitle', { n: recon.gapCount }) }}</b>
              <el-tag v-for="g in recon.gaps" :key="g" size="small" type="danger" class="gap">{{ g }}</el-tag>
              <span v-if="recon.gaps.length < recon.gapCount" class="muted">{{ t('emg.gapMore') }}</span>
            </div>
          </template>
        </el-tab-pane>

        <el-tab-pane :label="t('emg.tabSyncLogs')" name="logs">
          <el-table :data="logs" size="small" max-height="520" data-test="emg-adm-logs">
            <el-table-column prop="serverCode" :label="t('emg.f.serverCode')" width="80" />
            <el-table-column :label="t('emg.f.logKind')" width="140"><template #default="{ row }">{{ tv('emg.logKind.', row.kind) }}</template></el-table-column>
            <el-table-column :label="t('emg.f.result')" width="70">
              <template #default="{ row }"><el-tag size="small" :type="row.ok ? 'success' : 'danger'">{{ row.ok ? t('emg.ok') : t('emg.fail') }}</el-tag></template>
            </el-table-column>
            <el-table-column :label="t('emg.f.time')" width="160"><template #default="{ row }">{{ dateTime(row.createdAt) }}</template></el-table-column>
            <el-table-column prop="counts" :label="t('emg.f.counts')" min-width="200" show-overflow-tooltip />
            <el-table-column prop="message" :label="t('emg.f.note')" min-width="160" show-overflow-tooltip />
            <el-table-column prop="clientIp" :label="t('emg.f.clientIp')" width="120" />
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </div>

    <el-drawer v-model="drawer" size="78%" :title="detail ? t('emg.batchTitle', { batchNo: detail.batch.batchNo, code: detail.batch.serverCode }) : ''" data-test="emg-batch-drawer">
      <template v-if="detail">
        <div class="post-bar">
          <el-tag :type="detail.batch.status === 'POSTED' ? 'success' : 'warning'">{{ tv('emg.batchStatus.', detail.batch.status) }}</el-tag>
          <span>{{ t('emg.batchLine', { n: detail.batch.billCount, paid: money(detail.batch.paidAmount), refund: money(detail.batch.refundAmount), pending: detail.batch.pendingCount }) }}</span>
          <span class="spacer" />
          <span v-for="b in detail.blockers" :key="b" class="warn">{{ tv('emg.blocker.', b) }}</span>
          <el-button v-if="canPost" type="primary" :disabled="blocked" :loading="posting" data-test="emg-post" @click="post">{{ t('emg.doPost') }}</el-button>
        </div>

        <h4>{{ t('emg.secPatients', { n: detail.patients.length }) }}</h4>
        <el-table :data="detail.patients" size="small" data-test="emg-patients">
          <el-table-column prop="name" :label="t('emg.f.name')" width="90" />
          <el-table-column :label="t('emg.f.gender')" width="60"><template #default="{ row }">{{ dictLabel('GENDER', row.genderCode) }}</template></el-table-column>
          <el-table-column :label="t('emg.f.birthDate')" width="105"><template #default="{ row }">{{ date(row.birthDate) }}</template></el-table-column>
          <el-table-column prop="idNoMasked" :label="t('emg.f.idNo')" width="170" />
          <el-table-column prop="phoneMasked" :label="t('emg.f.phone')" width="115" />
          <el-table-column prop="billCount" :label="t('emg.f.billCount')" width="60" />
          <el-table-column :label="t('emg.f.patientState')" min-width="200">
            <template #default="{ row }">
              <el-tag size="small" :type="stateType(row.state)">{{ tv('emg.pstate.', row.state) }}</el-tag>
              <span v-if="row.state === 'AUTO'" class="muted"> {{ row.mainPatientNo }}</span>
              <span v-else-if="row.resolveAction === 'LINK'" class="muted"> {{ t('emg.linkedTo', { no: row.resolvedPatientNo ?? '' }) }}</span>
              <span v-else-if="row.resolveAction === 'NEW'" class="muted"> {{ row.resolvedPatientNo ?? t('emg.willCreate') }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('emg.f.candidates')" min-width="260">
            <template #default="{ row }">
              <div v-for="c in row.candidates" :key="c.patientId" class="cand">
                <span>{{ c.patientNo }} {{ c.name }} {{ date(c.birthDate) }} {{ c.idNoMasked ?? '' }}</span>
                <el-tag size="small" type="info">{{ tv('emg.reason.', c.reason) }}</el-tag>
                <el-button v-if="canPost && detail.batch.status !== 'POSTED' && !row.locked" link type="primary" data-test="emg-link" @click="resolve(row, 'LINK', c.patientId)">{{ t('emg.link') }}</el-button>
              </div>
              <span v-if="!row.candidates.length && row.state === 'UNRESOLVED'" class="muted">{{ t('emg.noCandidates') }}</span>
            </template>
          </el-table-column>
          <el-table-column v-if="canPost && detail.batch.status !== 'POSTED'" :label="t('common.actions')" width="190" fixed="right">
            <template #default="{ row }">
              <span v-if="row.locked" class="muted">{{ t('emg.lockedPosted') }}</span>
              <template v-else-if="row.state !== 'AUTO'">
                <el-button v-if="row.resolveAction !== 'NEW'" link type="primary" data-test="emg-new" @click="resolve(row, 'NEW')">{{ t('emg.createNew') }}</el-button>
                <el-button v-if="canSearch" link type="primary" @click="openLink(row)">{{ t('emg.findLink') }}</el-button>
                <el-button v-if="row.resolveAction" link @click="resolve(row, 'RESET')">{{ t('emg.reset') }}</el-button>
              </template>
            </template>
          </el-table-column>
        </el-table>

        <template v-if="detail.shortages.length">
          <h4 class="warn">{{ t('emg.secShort', { n: detail.shortages.length }) }}</h4>
          <el-table :data="detail.shortages" size="small" data-test="emg-shortages">
            <el-table-column :label="t('emg.f.pharmacy')" width="140"><template #default="{ row }">{{ row.pharmacyName ? ln({ name: row.pharmacyName, nameEn: row.pharmacyNameEn }) : '' }}</template></el-table-column>
            <el-table-column prop="drugCode" :label="t('common.code')" width="110" />
            <el-table-column prop="drugName" :label="t('emg.f.item')" min-width="160" />
            <el-table-column prop="need" :label="t('emg.f.need')" width="90" />
            <el-table-column prop="available" :label="t('emg.f.available')" width="90" />
          </el-table>
          <div class="muted">{{ t('emg.shortNote') }}</div>
        </template>

        <template v-if="detail.priceDiffs.length">
          <h4>{{ t('emg.secPrice', { n: detail.priceDiffs.length }) }}</h4>
          <el-table :data="detail.priceDiffs" size="small" data-test="emg-pricediffs">
            <el-table-column prop="billNo" :label="t('emg.f.billNo')" width="130" />
            <el-table-column prop="itemCode" :label="t('common.code')" width="110" />
            <el-table-column prop="itemName" :label="t('emg.f.item')" min-width="160" />
            <el-table-column :label="t('emg.f.emgPrice')" width="100" align="right"><template #default="{ row }">{{ row.emgPrice }}</template></el-table-column>
            <el-table-column :label="t('emg.f.mainPrice')" width="100" align="right"><template #default="{ row }">{{ row.mainPrice ?? '—' }}</template></el-table-column>
          </el-table>
          <div class="muted">{{ t('emg.priceNote') }}</div>
        </template>

        <h4>{{ t('emg.secManifest') }}</h4>
        <el-table :data="detail.manifest" size="small">
          <el-table-column prop="cashierName" :label="t('emg.f.cashier')" width="110" />
          <el-table-column :label="t('emg.f.payMethod')" width="130"><template #default="{ row }">{{ tv('emg.pay.', row.payMethod) }}</template></el-table-column>
          <el-table-column prop="paidCount" :label="t('emg.f.paidCount')" width="80" />
          <el-table-column :label="t('emg.f.paidAmount')" width="110" align="right"><template #default="{ row }">{{ money(row.paidAmount) }}</template></el-table-column>
          <el-table-column prop="refundCount" :label="t('emg.f.refundCount')" width="80" />
          <el-table-column :label="t('emg.f.refundAmount')" width="110" align="right"><template #default="{ row }">{{ money(row.refundAmount) }}</template></el-table-column>
        </el-table>

        <h4>{{ t('emg.secBills', { n: detail.bills.length }) }}</h4>
        <el-table :data="detail.bills" size="small" data-test="emg-adm-bills">
          <el-table-column type="expand">
            <template #default="{ row }">
              <el-table :data="row.items" size="small" class="inner">
                <el-table-column :label="t('emg.f.kind')" width="70"><template #default="{ row: i }">{{ tv('emg.kind.', i.kind) }}</template></el-table-column>
                <el-table-column :label="t('emg.f.item')" min-width="160"><template #default="{ row: i }">{{ ln(i) }} <span class="muted">{{ i.spec }}</span></template></el-table-column>
                <el-table-column prop="price" :label="t('emg.f.price')" width="90" align="right" />
                <el-table-column :label="t('emg.f.qty')" width="90"><template #default="{ row: i }">{{ i.qty }} {{ i.unit }}</template></el-table-column>
                <el-table-column :label="t('emg.f.amount')" width="90" align="right"><template #default="{ row: i }">{{ money(i.amount) }}</template></el-table-column>
              </el-table>
            </template>
          </el-table-column>
          <el-table-column prop="billNo" :label="t('emg.f.billNo')" width="130" />
          <el-table-column prop="patientName" :label="t('emg.f.name')" width="90" />
          <el-table-column prop="visitNo" :label="t('emg.f.visitNo')" width="130" />
          <el-table-column :label="t('emg.f.amount')" width="90" align="right"><template #default="{ row }">{{ money(row.total) }}</template></el-table-column>
          <el-table-column :label="t('emg.f.payMethod')" width="130"><template #default="{ row }">{{ tv('emg.pay.', row.payMethod) }}</template></el-table-column>
          <el-table-column :label="t('common.status')" width="80"><template #default="{ row }">{{ tv('emg.billStatus.', row.status) }}</template></el-table-column>
          <el-table-column prop="cashierName" :label="t('emg.f.cashier')" width="90" />
          <el-table-column :label="t('emg.f.paidAt')" width="160"><template #default="{ row }">{{ dateTime(row.paidAt) }}</template></el-table-column>
          <el-table-column :label="t('emg.f.post')" width="90">
            <template #default="{ row }"><el-tag size="small" :type="row.postStatus === 'POSTED' ? 'success' : 'warning'">{{ tv('emg.postStatus.', row.postStatus) }}</el-tag></template>
          </el-table-column>
        </el-table>
      </template>
    </el-drawer>

    <el-dialog :model-value="!!linkFor" :title="t('emg.findLink')" width="720px" @close="linkFor = null">
      <el-form inline @submit.prevent="searchLink">
        <el-form-item><el-input v-model="linkKw" style="width: 260px" :placeholder="t('emg.linkHint')" data-test="emg-link-kw" /></el-form-item>
        <el-form-item><el-button type="primary" native-type="submit">{{ t('common.search') }}</el-button></el-form-item>
      </el-form>
      <el-table :data="linkHits" size="small" max-height="360">
        <el-table-column prop="patientNo" :label="t('emg.f.patientNo')" width="130" />
        <el-table-column prop="name" :label="t('emg.f.name')" width="90" />
        <el-table-column :label="t('emg.f.gender')" width="60"><template #default="{ row }">{{ dictLabel('GENDER', row.genderCode) }}</template></el-table-column>
        <el-table-column :label="t('emg.f.birthDate')" width="105"><template #default="{ row }">{{ date(row.birthDate) }}</template></el-table-column>
        <el-table-column prop="idNoMasked" :label="t('emg.f.idNo')" min-width="160" />
        <el-table-column width="80"><template #default="{ row }"><el-button link type="primary" @click="linkTo(row.id)">{{ t('emg.link') }}</el-button></template></el-table-column>
      </el-table>
    </el-dialog>
  </div>
</template>

<style scoped>
.card + .card { margin-top: 12px; }
.servers { display: flex; gap: 12px; flex-wrap: wrap; }
.srv { border: 1px solid #e4e7ed; border-radius: 6px; padding: 10px 14px; cursor: pointer; min-width: 220px; line-height: 1.7; }
.srv.on { border-color: var(--el-color-primary); background: #f4f8ff; }
.srv-code { font-weight: 600; }
.muted { color: #909399; font-size: 12px; }
.warn { color: #e6a23c; }
.recon-head { margin-bottom: 10px; }
.gaps { margin-top: 10px; display: flex; flex-wrap: wrap; gap: 6px; align-items: center; }
.post-bar { display: flex; align-items: center; gap: 12px; }
.spacer { flex: 1; }
.cand { display: flex; align-items: center; gap: 6px; }
.inner { margin: 0 0 0 40px; width: calc(100% - 40px); }
h4 { margin: 18px 0 8px; }
</style>
