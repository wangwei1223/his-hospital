<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { integrityApi } from '@/api'
import type { AuditRetention, IntegrityCheckResult, IntegrityRun } from '@/api/types'
import { useFormat } from '@/composables/useFormat'

/** 完整性校验（审计管理员）：审计日志哈希链、关键单据封签、审计日志保存期限。 */
const { t } = useI18n()
const { dateTime } = useFormat()
const retention = ref<AuditRetention | null>(null)
const runs = ref<IntegrityRun[]>([])
const result = ref<IntegrityCheckResult | null>(null)
const busy = ref(false)

const tv = (prefix: string, v?: string | null) => (v ? t(prefix + v) : '')
const SEAL_TAG: Record<string, 'danger' | 'info' | 'warning'> = { TAMPERED: 'danger', MISSING: 'danger', UNSEALED: 'warning', VOID: 'warning' }

async function load() {
  ;[retention.value, runs.value] = await Promise.all([integrityApi.retention(), integrityApi.runs(30)])
}

async function check() {
  busy.value = true
  try {
    result.value = await integrityApi.check()
    ElMessage[result.value.ok ? 'success' : 'error'](t(result.value.ok ? 'integrity.allOk' : 'integrity.hasIssues'))
    runs.value = await integrityApi.runs(30)
  } finally {
    busy.value = false
  }
}

function summaryText(r: IntegrityRun) {
  const s = r.summary as Record<string, unknown>
  const parts: string[] = []
  if (r.kind === 'BASELINE') {
    for (const k of ['SETTLEMENT', 'EMR_DOC']) if (s[k] !== undefined) parts.push(`${t('integrity.biz.' + k)} ${t('integrity.baselineSealed', { n: s[k] })}`)
    return parts.join('；')
  }
  if (s.auditChecked !== undefined) parts.push(t('integrity.sumAudit', { n: s.auditChecked, b: s.auditBreaks }))
  for (const k of ['SETTLEMENT', 'EMR_DOC']) {
    const x = s[k] as { checked: number; tampered: number; unsealed: number } | undefined
    if (x) parts.push(t('integrity.sumSeal', { biz: t('integrity.biz.' + k), n: x.checked, bad: x.tampered, un: x.unsealed }))
  }
  return parts.join('；')
}

onMounted(load)
</script>

<template>
  <div class="page">
    <div class="card">
      <div class="toolbar">
        <h3 class="title">{{ t('integrity.title') }}</h3>
        <span class="grow" />
        <el-button type="primary" icon="Refresh" :loading="busy" data-test="integrity-check" @click="check">{{ t('integrity.checkNow') }}</el-button>
      </div>
      <p class="hint">{{ t('integrity.intro') }}</p>
      <el-descriptions v-if="retention" :column="3" border size="small" :title="t('integrity.retentionTitle')" data-test="retention">
        <el-descriptions-item :label="t('integrity.total')">{{ retention.total }}</el-descriptions-item>
        <el-descriptions-item :label="t('integrity.oldest')">{{ dateTime(retention.oldest) }}</el-descriptions-item>
        <el-descriptions-item :label="t('integrity.policy')">{{ t('integrity.policyText', { n: retention.retainMonths }) }}</el-descriptions-item>
        <el-descriptions-item :label="t('integrity.coverage')" :span="3">
          <el-tag :type="retention.covered ? 'success' : 'info'" size="small">{{ t(retention.covered ? 'integrity.covered' : 'integrity.accumulating', { n: retention.retainMonths }) }}</el-tag>
          <span class="hint inline">{{ t('integrity.noDelete') }}</span>
        </el-descriptions-item>
      </el-descriptions>
    </div>

    <div v-if="result" class="card" data-test="integrity-result">
      <div class="toolbar">
        <h3 class="title">{{ t('integrity.resultTitle') }}</h3>
        <el-tag :type="result.ok ? 'success' : 'danger'" data-test="integrity-ok" :data-ok="String(result.ok)">{{ t(result.ok ? 'integrity.allOk' : 'integrity.hasIssues') }}</el-tag>
        <span class="hint inline">{{ dateTime(result.finishedAt) }}</span>
      </div>
      <h4>{{ t('integrity.auditChain') }}</h4>
      <el-descriptions :column="4" border size="small">
        <el-descriptions-item :label="t('integrity.checked')">{{ result.audit.checked }}</el-descriptions-item>
        <el-descriptions-item :label="t('integrity.breaks')"><span :class="{ bad: result.audit.breakCount > 0 }">{{ result.audit.breakCount }}</span></el-descriptions-item>
        <el-descriptions-item :label="t('integrity.legacy')">{{ result.audit.legacy }}</el-descriptions-item>
        <el-descriptions-item :label="t('integrity.unchained')"><span :class="{ bad: result.audit.unchained > 0 }">{{ result.audit.unchained }}</span></el-descriptions-item>
        <el-descriptions-item :label="t('integrity.chainStart')" :span="2">{{ dateTime(result.audit.chainStartedAt) }}</el-descriptions-item>
        <el-descriptions-item :label="t('integrity.head')" :span="2"><span class="mono">#{{ result.audit.headSeq }}</span></el-descriptions-item>
      </el-descriptions>
      <el-alert v-if="result.rewind" type="error" :closable="false" show-icon class="gap"
                :title="t('integrity.rewind.' + result.rewind.reason, { seq: result.rewind.lastCheckedSeq })" />
      <el-table v-if="result.audit.breaks.length" :data="result.audit.breaks" size="small" class="gap" data-test="chain-breaks">
        <el-table-column :label="t('integrity.breakKind')" width="160"><template #default="{ row }"><el-tag type="danger" size="small">{{ tv('integrity.break.', row.kind) }}</el-tag></template></el-table-column>
        <el-table-column :label="t('integrity.seq')" prop="seq" width="100" class-name="mono" />
        <el-table-column :label="t('audit.time')" width="170"><template #default="{ row }">{{ dateTime(row.createdAt) }}</template></el-table-column>
        <el-table-column :label="t('audit.action')" prop="action" width="160" />
        <el-table-column :label="t('audit.user')" prop="username" />
      </el-table>

      <h4>{{ t('integrity.seals') }}</h4>
      <el-table :data="result.seals" size="small" border>
        <el-table-column :label="t('integrity.bizType')" width="140"><template #default="{ row }">{{ tv('integrity.biz.', row.bizType) }}</template></el-table-column>
        <el-table-column :label="t('integrity.checked')" prop="checked" width="100" align="right" />
        <el-table-column :label="t('integrity.sealOk')" prop="ok" width="100" align="right" />
        <el-table-column :label="t('integrity.tampered')" width="100" align="right"><template #default="{ row }"><span :class="{ bad: row.tampered > 0 }">{{ row.tampered }}</span></template></el-table-column>
        <el-table-column :label="t('integrity.unsealed')" width="100" align="right"><template #default="{ row }"><span :class="{ bad: row.unsealed > 0 }">{{ row.unsealed }}</span></template></el-table-column>
        <el-table-column />
      </el-table>
      <template v-for="r in result.seals" :key="r.bizType">
        <el-table v-if="r.issues.length" :data="r.issues" size="small" class="gap" :data-test="'seal-issues-' + r.bizType">
          <el-table-column :label="t('integrity.bizType')" width="120"><template #default="{ row }">{{ tv('integrity.biz.', row.bizType) }}</template></el-table-column>
          <el-table-column :label="t('integrity.docNo')" min-width="200"><template #default="{ row }">{{ row.label || row.bizId }}</template></el-table-column>
          <el-table-column :label="t('integrity.state')" width="160"><template #default="{ row }"><el-tag :type="SEAL_TAG[row.state] ?? 'info'" size="small">{{ tv('integrity.seal.', row.state) }}</el-tag></template></el-table-column>
          <el-table-column :label="t('integrity.sealedAtCol')" width="170"><template #default="{ row }">{{ dateTime(row.sealedAt) }}</template></el-table-column>
        </el-table>
      </template>
    </div>

    <div class="card">
      <h3 class="title">{{ t('integrity.runs') }}</h3>
      <el-table :data="runs" size="small" data-test="integrity-runs">
        <el-table-column :label="t('integrity.runTime')" width="170"><template #default="{ row }">{{ dateTime(row.startedAt) }}</template></el-table-column>
        <el-table-column :label="t('integrity.runKind')" width="120"><template #default="{ row }">{{ tv('integrity.kind.', row.kind) }}</template></el-table-column>
        <el-table-column :label="t('integrity.result')" width="100"><template #default="{ row }"><el-tag :type="row.ok ? 'success' : 'danger'" size="small">{{ t(row.ok ? 'integrity.ok' : 'integrity.bad') }}</el-tag></template></el-table-column>
        <el-table-column :label="t('integrity.operator')" prop="operatorName" width="110" />
        <el-table-column :label="t('integrity.summary')" min-width="300"><template #default="{ row }">{{ row.kind ? summaryText(row) : '' }}</template></el-table-column>
      </el-table>
    </div>
  </div>
</template>

<style scoped>
.page { display: flex; flex-direction: column; gap: 12px; }
.toolbar { display: flex; align-items: center; gap: 8px; }
.title { margin: 0; }
.grow { flex: 1; }
.gap { margin-top: 10px; }
.inline { margin-left: 8px; }
.bad { color: var(--el-color-danger); font-weight: 600; }
h4 { margin: 16px 0 8px; }
</style>
