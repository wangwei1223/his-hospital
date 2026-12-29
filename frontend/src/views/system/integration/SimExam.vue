<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import { simApi } from '@/api'
import type { SimExamOrder } from '@/api/types'
import { useFormat } from '@/composables/useFormat'

/**
 * LIS / PACS 模拟服务（EXM-02）：查看模拟端收到的申请；手动签收（检查完成）、出报告（正常 / 异常 / 危急）、拒收标本、撤销执行。
 * 自动签收、自动出报告的延时和异常比例在"概览"中设置。
 */
const props = defineProps<{ system: 'LIS' | 'PACS' }>()
const { t } = useI18n()
const { dateTime } = useFormat()
const rows = ref<SimExamOrder[]>([])
const loading = ref(false)
const busy = ref('')
const detail = ref<SimExamOrder>()
const show = ref(false)

async function load() {
  loading.value = true
  try { rows.value = await simApi.examOrders(props.system) } finally { loading.value = false }
}
const items = (o: SimExamOrder) => { try { return (JSON.parse(o.itemsJson) as { name: string }[]).map((i) => i.name).join('、') } catch { return '' } }

async function act(o: SimExamOrder, action: string, mode?: string) {
  let reason: string | undefined
  if (action === 'REJECT' || action === 'REVOKE') {
    const { value } = await ElMessageBox.prompt(t(`ext.exam.reasonPrompt.${action}`), t(`ext.exam.act.${action}`), {
      inputValidator: (v: string) => !!v?.trim() || t('common.required', { field: t('ext.exam.reason') }),
    })
    reason = value.trim()
  }
  busy.value = o.id
  try {
    const r = await simApi.examAct(o.id, { action, mode, reason })
    if (r.pushedStatus === r.status) ElMessage.success(t('ext.exam.pushed'))
    else ElMessage.warning(t('ext.exam.pushPending'))
    await load()
  } finally { busy.value = '' }
}
interface ReportJson { kind: string; reportNo: string; reporter?: string; verifier?: string; findings?: string; impression?: string; images?: number; revision: number; mode: string
  results?: { name: string; value: string; unit?: string; refRange?: string; flag?: string }[] }
const report = computed<ReportJson | null>(() => { try { return detail.value?.reportJson ? JSON.parse(detail.value.reportJson) : null } catch { return null } })
function open(o: SimExamOrder) { detail.value = o; show.value = true }

const TAG: Record<string, 'success' | 'warning' | 'info' | 'danger' | 'primary'> = {
  NEW: 'warning', RECEIVED: 'primary', REPORTED: 'success', REJECTED: 'danger', REVOKED: 'danger', CANCELLED: 'info',
}
let timer: number | undefined
onMounted(() => { load(); timer = window.setInterval(() => { if (!busy.value) load() }, 10_000) })
onBeforeUnmount(() => window.clearInterval(timer))
</script>

<template>
  <div>
    <el-alert type="info" :closable="false" show-icon class="hint" :title="t(`ext.exam.hint.${system}`)" />
    <div class="bar"><el-button icon="Refresh" size="small" @click="load">{{ t('ext.refresh') }}</el-button></div>
    <el-table v-loading="loading" :data="rows" size="small" border max-height="560" :data-test="`sim-${system}`">
      <el-table-column :label="t('ext.time')" width="150"><template #default="{ row }">{{ dateTime(row.createdAt) }}</template></el-table-column>
      <el-table-column :label="t('ext.exam.placerNo')" prop="placerNo" width="125" />
      <el-table-column :label="system === 'LIS' ? t('ext.exam.labNo') : t('ext.exam.accessionNo')" prop="fillerNo" width="125" />
      <el-table-column v-if="system === 'LIS'" :label="t('ext.exam.barcode')" prop="barcode" width="110" />
      <el-table-column :label="t('ext.exam.patient')" width="140">
        <template #default="{ row }">{{ row.patientName }} <span class="muted">{{ row.patientNo }}</span></template>
      </el-table-column>
      <el-table-column :label="t('ext.exam.items')" min-width="160" show-overflow-tooltip><template #default="{ row }">{{ items(row) }}</template></el-table-column>
      <el-table-column :label="t('common.status')" width="150">
        <template #default="{ row }">
          <el-tag size="small" :type="TAG[row.status]">{{ row.status ? t(`ext.exam.status.${row.status}`) : '' }}</el-tag>
          <div v-if="row.statusNote" class="muted">{{ row.statusNote }}</div>
          <div v-if="['RECEIVED', 'REPORTED', 'REJECTED', 'REVOKED'].includes(row.status) && row.pushedStatus !== row.status" class="warn">
            {{ t('ext.exam.notPushed', { n: row.pushAttempts }) }}
          </div>
          <div v-else-if="row.dueAt" class="muted">{{ t('ext.exam.dueAt', { time: dateTime(row.dueAt) }) }}</div>
        </template>
      </el-table-column>
      <el-table-column :label="t('common.actions')" width="330" fixed="right">
        <template #default="{ row }">
          <el-button v-if="row.status === 'NEW'" link type="primary" :loading="busy === row.id" data-test="sim-receive" @click="act(row, 'RECEIVE')">
            {{ t(`ext.exam.act.RECEIVE_${system}`) }}
          </el-button>
          <el-dropdown v-if="['NEW', 'RECEIVED', 'REPORTED'].includes(row.status)" trigger="click" @command="(m: string) => act(row, 'REPORT', m)">
            <el-button link type="primary" :loading="busy === row.id" data-test="sim-report">
              {{ row.status === 'REPORTED' ? t('ext.exam.act.CORRECT') : t('ext.exam.act.REPORT') }}<el-icon class="el-icon--right"><ArrowDown /></el-icon>
            </el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="NORMAL" data-test="mode-NORMAL">{{ t('ext.exam.mode.NORMAL') }}</el-dropdown-item>
                <el-dropdown-item command="ABNORMAL" data-test="mode-ABNORMAL">{{ t('ext.exam.mode.ABNORMAL') }}</el-dropdown-item>
                <el-dropdown-item command="CRITICAL" data-test="mode-CRITICAL">{{ t('ext.exam.mode.CRITICAL') }}</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
          <el-button v-if="system === 'LIS' && ['NEW', 'RECEIVED'].includes(row.status)" link type="warning" :loading="busy === row.id" data-test="sim-reject"
                     @click="act(row, 'REJECT')">{{ t('ext.exam.act.REJECT') }}</el-button>
          <el-button v-if="['RECEIVED', 'REPORTED'].includes(row.status)" link type="danger" :loading="busy === row.id" data-test="sim-revoke"
                     @click="act(row, 'REVOKE')">{{ t('ext.exam.act.REVOKE') }}</el-button>
          <el-button v-if="row.reportJson" link @click="open(row)">{{ t('ext.view') }}</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-dialog v-model="show" :title="detail?.placerNo" width="680px">
      <template v-if="detail && report">
        <el-descriptions :column="3" size="small" border>
          <el-descriptions-item :label="t('ext.exam.reportNo')">{{ report.reportNo }}</el-descriptions-item>
          <el-descriptions-item :label="t('ext.exam.modeLabel')">{{ t(`ext.exam.mode.${report.mode}`) }}</el-descriptions-item>
          <el-descriptions-item :label="t('ext.exam.revision')">{{ report.revision }}</el-descriptions-item>
        </el-descriptions>
        <el-table v-if="report.results" :data="report.results" size="small" border style="margin-top: 10px">
          <el-table-column prop="name" :label="t('ext.exam.items')" min-width="160" />
          <el-table-column prop="value" :label="t('ext.exam.value')" width="100" align="right" />
          <el-table-column prop="flag" :label="t('ext.exam.flag')" width="60" />
          <el-table-column prop="unit" :label="t('ext.einv.unit')" width="90" />
          <el-table-column prop="refRange" :label="t('ext.exam.refRange')" width="120" />
        </el-table>
        <template v-else>
          <p class="pre">{{ report.findings }}</p>
          <p class="pre"><b>{{ report.impression }}</b></p>
        </template>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.hint, .bar { margin-bottom: 10px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
.warn { color: var(--el-color-danger); font-size: 12px; }
.pre { white-space: pre-wrap; line-height: 1.7; }
</style>
