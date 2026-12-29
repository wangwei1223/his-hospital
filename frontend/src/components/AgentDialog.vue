<script setup lang="ts">
import { computed, onUnmounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { agent, agentStatus, agentUrl, DEFAULT_AGENT_URL, setAgentUrl, type AgentInfo, type AgentPrinter, type IdCard } from '@/agent'
import { useDictStore } from '@/stores/dict'
import { useLocaleName } from '@/composables/useLocaleName'
import { printDocument } from '@/print'
import { BIZ_FIELDS } from '@/print/fields'

/** 本机的本地助手：连接状态、打印机分配（按单据类型）、读卡与扫码测试。配置保存在本机的本地助手里，不同工作站各自设置。 */
const { t } = useI18n()
const dict = useDictStore()
const { ln } = useLocaleName()
const visible = ref(false)
const info = ref<AgentInfo | null>(null)
const checking = ref(false)
const url = ref(agentUrl())
const printers = ref<AgentPrinter[]>([])
const defaultPrinter = ref<string | null>(null)
const map = ref<Record<string, string>>({})
const saving = ref(false)
const card = ref<IdCard>()
const scanCode = ref('SIM-SCAN-0001')
const scans = ref<string[]>([])
let stopScan: (() => void) | undefined

const bizTypes = computed(() => dict.items.PRINT_BIZ_TYPE ?? [])

async function refresh() {
  checking.value = true
  try {
    info.value = await agentStatus(true)
    if (info.value) {
      const [p, c] = await Promise.all([agent.printers(), agent.getConfig()])
      printers.value = p
      defaultPrinter.value = c.defaultPrinter
      map.value = { ...c.printerMap }
      stopScan?.()
      stopScan = agent.onScan((code) => { scans.value = [code, ...scans.value].slice(0, 5) })
    }
  } finally { checking.value = false }
}
function open() {
  visible.value = true
  url.value = agentUrl()
  dict.load(['PRINT_BIZ_TYPE'])
  refresh()
}
function changeUrl() { setAgentUrl(url.value); refresh() }
async function save() {
  saving.value = true
  try {
    const printerMap = Object.fromEntries(Object.entries(map.value).filter(([, v]) => !!v))
    await agent.saveConfig({ defaultPrinter: defaultPrinter.value || null, printerMap })
    ElMessage.success(t('common.saved'))
  } finally { saving.value = false }
}
async function testPrint(bizType: string) {
  await save()
  const sample = BIZ_FIELDS[bizType]?.sample() ?? {}
  await printDocument(bizType, sample)
}
async function testCard() {
  try { card.value = await agent.readIdCard() } catch (e) { ElMessage.error(t('patient.cardReadFailed', { msg: (e as Error).message })) }
}
async function testScan() {
  try { await agent.simulateScan(scanCode.value) } catch (e) { ElMessage.error((e as Error).message) }
}
onUnmounted(() => stopScan?.())
defineExpose({ open })
</script>

<template>
  <el-dialog v-model="visible" :title="t('agent.title')" width="760px" @closed="stopScan?.()">
    <el-form label-width="130px" size="small">
      <el-form-item :label="t('agent.address')">
        <el-input v-model="url" :placeholder="DEFAULT_AGENT_URL" style="width: 260px" />
        <el-button style="margin-left: 8px" :loading="checking" @click="changeUrl">{{ t('agent.reconnect') }}</el-button>
      </el-form-item>
      <el-form-item :label="t('agent.status')">
        <el-tag v-if="info" type="success">{{ t('agent.online', { version: info.version }) }}</el-tag>
        <el-tag v-else type="info">{{ t('agent.offline') }}</el-tag>
      </el-form-item>
    </el-form>
    <el-alert v-if="!info" type="info" :closable="false" show-icon :title="t('agent.offlineHint')" />
    <template v-else>
      <el-descriptions :column="2" size="small" border>
        <el-descriptions-item :label="t('agent.browser')">{{ info.browser || t('agent.noBrowser') }}</el-descriptions-item>
        <el-descriptions-item :label="t('agent.cardReader')">{{ info.cardReader === 'SIM' ? t('agent.simReader') : info.cardReader || '-' }}</el-descriptions-item>
        <el-descriptions-item :label="t('agent.home')" :span="2"><span class="mono">{{ info.home }}</span></el-descriptions-item>
      </el-descriptions>

      <el-divider content-position="left">{{ t('agent.printers') }}</el-divider>
      <p class="tip">{{ t('agent.printersHint') }}</p>
      <el-form label-width="130px" size="small">
        <el-form-item :label="t('agent.defaultPrinter')">
          <el-select v-model="defaultPrinter" clearable :placeholder="t('agent.browserDialog')" style="width: 280px">
            <el-option v-for="p in printers" :key="p.name" :value="p.name" :label="p.virtual ? `${p.name}（${t('agent.virtual')}）` : p.name" />
          </el-select>
        </el-form-item>
      </el-form>
      <el-table :data="bizTypes" size="small" border max-height="300">
        <el-table-column :label="t('print.bizType')" width="200"><template #default="{ row }">{{ ln(row) }}</template></el-table-column>
        <el-table-column :label="t('agent.printer')">
          <template #default="{ row }">
            <el-select v-model="map[row.itemCode]" clearable :placeholder="defaultPrinter || t('agent.browserDialog')" size="small" style="width: 280px">
              <el-option v-for="p in printers" :key="p.name" :value="p.name" :label="p.virtual ? `${p.name}（${t('agent.virtual')}）` : p.name" />
            </el-select>
          </template>
        </el-table-column>
        <el-table-column :label="t('common.actions')" width="100">
          <template #default="{ row }">
            <el-button v-if="BIZ_FIELDS[row.itemCode]" link type="primary" @click="testPrint(row.itemCode)">{{ t('agent.testPrint') }}</el-button>
          </template>
        </el-table-column>
      </el-table>

      <el-divider content-position="left">{{ t('agent.devices') }}</el-divider>
      <el-form label-width="130px" size="small">
        <el-form-item :label="t('agent.idCard')">
          <el-button @click="testCard">{{ t('patient.readCard') }}</el-button>
          <span v-if="card" class="card">{{ card.name }} · {{ card.idNo.slice(0, 6) }}********{{ card.idNo.slice(-4) }}</span>
        </el-form-item>
        <el-form-item v-if="info.cardReader === 'SIM'" :label="t('agent.scan')">
          <el-input v-model="scanCode" style="width: 200px" />
          <el-button style="margin-left: 8px" @click="testScan">{{ t('agent.simulateScan') }}</el-button>
          <span class="card">{{ scans.join('，') }}</span>
        </el-form-item>
      </el-form>
    </template>
    <template #footer>
      <el-button @click="visible = false">{{ t('common.cancel') }}</el-button>
      <el-button type="primary" :disabled="!info" :loading="saving" @click="save">{{ t('common.save') }}</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.tip { color: var(--el-text-color-secondary); font-size: 12px; margin: 0 0 8px; }
.mono { font-family: ui-monospace, Menlo, monospace; font-size: 12px; }
.card { margin-left: 12px; color: var(--el-text-color-regular); }
</style>
