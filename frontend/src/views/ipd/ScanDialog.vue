<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import { execApi } from '@/api'
import type { IpExec, PatientExecs } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import { EXEC_TAG, TYPE_TAG, errMsg, useExec } from './useExec'

/**
 * 扫码执行：先扫腕带（住院号二维码）确认患者，再扫瓶贴；瓶贴不属于该患者时拒绝并醒目提示。
 * 扫码枪按键盘输入工作，光标停在当前步骤的输入框里；也可手工输入后回车。
 */
const props = defineProps<{ initial?: string }>()
const emit = defineEmits<{ executed: [] }>()
const visible = defineModel<boolean>({ required: true })
const { t } = useI18n()
const { dictLabel, enumLabel, age } = useFormat()
const { content, usage, groupMark } = useExec()

const wristCode = ref('')
const labelCode = ref('')
const current = ref<PatientExecs | null>(null)
const result = ref<{ ok: boolean; text: string } | null>(null)
const busy = ref(false)
const wristInput = ref<{ focus: () => void }>()
const labelInput = ref<{ focus: () => void }>()

const pending = computed(() => current.value?.execs.filter((e) => e.status === 'PENDING') ?? [])

function focus() {
  nextTick(() => (current.value ? labelInput.value?.focus() : wristInput.value?.focus()))
}
watch(visible, (v) => {
  if (!v) return
  current.value = null; result.value = null; wristCode.value = ''; labelCode.value = ''
  if (props.initial) { wristCode.value = props.initial; scanWrist() } else focus()
})

async function scanWrist() {
  const code = wristCode.value.trim()
  if (!code) return
  busy.value = true
  try {
    current.value = await execApi.wristband(code)
    result.value = null
  } catch (e) {
    current.value = null
    result.value = { ok: false, text: errMsg(e) }
  } finally { busy.value = false; wristCode.value = ''; focus() }
}

async function scanLabel() {
  const code = labelCode.value.trim()
  if (!code || !current.value) return
  busy.value = true
  try {
    const done = await execApi.scan(current.value.admission.id, code)
    result.value = { ok: true, text: t('ipe.scanOk', { n: done.length, name: content(done[0]!) }) }
    const ids = new Set(done.map((e) => e.id))
    current.value.execs = current.value.execs.map((e) => (ids.has(e.id) ? done.find((d) => d.id === e.id)! : e))
    emit('executed')
  } catch (e) {
    result.value = { ok: false, text: errMsg(e) }
  } finally { busy.value = false; labelCode.value = ''; focus() }
}

/** 页面上的扫码（光标不在输入框时）转进来。 */
function feed(code: string) {
  if (current.value && !/^ZY/i.test(code)) { labelCode.value = code; scanLabel() } else { wristCode.value = code; scanWrist() }
}
defineExpose({ feed })
</script>

<template>
  <el-dialog v-model="visible" :title="t('ipe.scanTitle')" width="760px" top="6vh" data-test="scan-dialog" @opened="focus">
    <el-steps :active="current ? 1 : 0" finish-status="success" simple class="steps">
      <el-step :title="t('ipe.stepWrist')" />
      <el-step :title="t('ipe.stepLabel')" />
    </el-steps>
    <div class="row">
      <el-input ref="wristInput" v-model="wristCode" :placeholder="t('ipe.wristPh')" clearable data-test="scan-wrist" @keyup.enter="scanWrist">
        <template #prepend>{{ t('ipe.wristband') }}</template>
      </el-input>
      <el-input ref="labelInput" v-model="labelCode" :placeholder="t('ipe.labelPh')" :disabled="!current" clearable data-test="scan-label" @keyup.enter="scanLabel">
        <template #prepend>{{ t('ipe.label') }}</template>
      </el-input>
    </div>
    <el-alert v-if="result" :type="result.ok ? 'success' : 'error'" :title="result.text" show-icon :closable="false"
      :class="['result', { bad: !result.ok }]" data-test="scan-result" />
    <template v-if="current">
      <div class="patient" data-test="scan-patient">
        <b class="bno">{{ current.admission.bedNo }}</b> <b>{{ current.admission.patientName }}</b>
        <span class="hint">{{ dictLabel('GENDER', current.admission.genderCode) }} {{ age(current.admission.age) }} · {{ current.admission.admissionNo }}</span>
        <el-tag v-if="current.admission.allergyStatus === 'HAS'" type="danger" effect="dark" size="small">{{ t('patient.allergy') }}</el-tag>
        <span class="grow" />
        <span class="hint">{{ t('ipe.pendingN', { n: pending.length }) }}</span>
      </div>
      <el-table :data="current.execs" size="small" max-height="340" :row-class-name="({ row }: { row: IpExec }) => (row.status === 'DONE' ? 'done' : '')">
        <el-table-column :label="t('ipe.planAt')" width="70"><template #default="{ row }">{{ dayjs(row.planAt).format('HH:mm') }}</template></el-table-column>
        <el-table-column :label="t('ipe.type')" width="76">
          <template #default="{ row }"><el-tag :type="TYPE_TAG[row.execType as keyof typeof TYPE_TAG]" size="small">{{ enumLabel('execType', row.execType) }}</el-tag></template>
        </el-table-column>
        <el-table-column :label="t('ipo.content')" min-width="240">
          <template #default="{ row, $index }">
            <span class="gm">{{ groupMark(current!.execs, $index) }}</span>{{ content(row) }}
            <div class="hint">{{ usage(row) }}</div>
          </template>
        </el-table-column>
        <el-table-column :label="t('ipe.barcode')" width="120"><template #default="{ row }"><span class="mono">{{ row.barcode }}</span></template></el-table-column>
        <el-table-column :label="t('common.status')" width="90">
          <template #default="{ row }"><el-tag :type="EXEC_TAG[row.status as keyof typeof EXEC_TAG]" size="small">{{ enumLabel('execStatus', row.status) }}</el-tag></template>
        </el-table-column>
      </el-table>
    </template>
    <el-empty v-else :description="t('ipe.scanWristFirst')" :image-size="70" />
    <template #footer><el-button @click="visible = false">{{ t('common.close') }}</el-button></template>
  </el-dialog>
</template>

<style scoped>
.steps { margin-bottom: 12px; }
.row { display: grid; grid-template-columns: 1fr 1fr; gap: 10px; margin-bottom: 10px; }
.result { margin-bottom: 10px; }
.result.bad :deep(.el-alert__title) { font-size: 16px; font-weight: 700; }
.patient { display: flex; gap: 8px; align-items: center; margin: 6px 0; }
.bno { color: var(--el-color-primary); font-size: 16px; }
.grow { flex: 1; }
.gm { color: var(--el-color-primary); font-weight: 700; margin-right: 2px; }
.mono { font-family: ui-monospace, Menlo, monospace; }
:deep(.done) { color: var(--el-text-color-secondary); }
</style>
