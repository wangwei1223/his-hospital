<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import { ElMessage } from 'element-plus'
import { assessApi, nursingApi } from '@/api'
import type { Admission, AssessForm, AssessScaleCode, Assessment } from '@/api/types'
import { useDictStore } from '@/stores/dict'
import ScaleForm from './ScaleForm.vue'
import AdmissionAssessForm from './AdmissionAssessForm.vue'
import { ADMISSION_DICTS, MEASURE_DICTS, useAssess } from './useAssess'

/**
 * 护理评估录入 / 查看：
 * scale 单个风险量表（新增或修改）；admission 入院评估单（新增、修改或查看）；
 * initial 入院评估——评估单 + 尚未评估的风险量表分页填写，一起保存。新增入院评估单时带入最近一次生命体征。
 */
const emit = defineEmits<{ saved: [] }>()
const { t } = useI18n()
const as = useAssess()
const dict = useDictStore()

type Mode = 'scale' | 'admission' | 'initial'
const visible = ref(false)
const saving = ref(false)
const mode = ref<Mode>('scale')
const readonly = ref(false)
const admission = ref<Admission>()
const editing = ref<Assessment | null>(null)
const tabs = ref<AssessScaleCode[]>([])
const tab = ref<AssessScaleCode>('ADMISSION')
const forms = reactive<Record<string, AssessForm>>({})
const extra = reactive<Record<string, unknown>>({})
const assessAt = ref('')
const vitalsFrom = ref('')
const refs = reactive<Record<string, { validate: () => string; missing?: unknown[] } | null>>({})

const title = computed(() => {
  const name = admission.value?.patientName ?? ''
  if (mode.value === 'initial') return t('nas.initialTitle', { name })
  const code = mode.value === 'admission' ? 'ADMISSION' : (tabs.value[0] ?? 'ADMISSION')
  return `${as.fullName(code)} — ${name}`
})

function reset(o: Record<string, unknown>) { for (const k of Object.keys(o)) delete o[k] }

async function open(opts: { mode: Mode; admission: Admission; code?: AssessScaleCode; edit?: Assessment; readonly?: boolean; pending?: AssessScaleCode[] }) {
  await Promise.all([as.loadScales(), dict.load([...ADMISSION_DICTS, ...MEASURE_DICTS])])
  mode.value = opts.mode
  admission.value = opts.admission
  editing.value = opts.edit ?? null
  readonly.value = !!opts.readonly
  vitalsFrom.value = ''
  reset(forms); reset(extra); reset(refs)
  const now = dayjs().second(0).format('YYYY-MM-DDTHH:mm:ss')
  assessAt.value = opts.edit?.assessAt ?? now
  if (opts.mode === 'scale') tabs.value = [opts.code!]
  else if (opts.mode === 'admission') tabs.value = ['ADMISSION']
  else tabs.value = ['ADMISSION', ...(opts.pending ?? [])]
  for (const c of tabs.value) {
    if (c === 'ADMISSION') continue
    const e = opts.edit
    forms[c] = e ? { trigger: e.trigger, assessAt: e.assessAt, answers: { ...(e.answers ?? {}) }, extra: { ...(e.extra ?? {}) }, measures: [...e.measures], measureNote: e.measureNote ?? '' }
      : { trigger: opts.mode === 'initial' ? 'ADMISSION' : 'ROUTINE', assessAt: now, answers: {}, extra: c === 'PAIN' ? { tool: 'NRS' } : {}, measures: [], measureNote: '' }
  }
  if (tabs.value.includes('ADMISSION')) {
    if (opts.edit) Object.assign(extra, JSON.parse(JSON.stringify(opts.edit.extra ?? {})))
    else await prefillVitals(opts.admission.id)
  }
  tab.value = tabs.value[0] ?? 'ADMISSION'
  visible.value = true
}

/** 新增入院评估单时，带入最近 7 天内最近一次测得的体温、脉搏、呼吸、血压、身高、体重。 */
async function prefillVitals(admissionId: string) {
  Object.assign(extra, { consciousness: 'CLEAR', communication: ['1'] })
  try {
    const c = await nursingApi.chart(admissionId, dayjs().subtract(6, 'day').format('YYYY-MM-DD'), dayjs().format('YYYY-MM-DD'))
    const list = [...c.vitals].reverse()
    const pick = <K extends keyof (typeof list)[number]>(k: K) => list.find((v) => v[k] != null)?.[k]
    const fields = { temperature: pick('temperature'), pulse: pick('pulse'), respiration: pick('respiration'), bpSys: pick('bpSys'), bpDia: pick('bpDia'),
      height: pick('height'), weight: pick('weight') }
    for (const [k, v] of Object.entries(fields)) if (v != null) extra[k] = v
    if (list.length && Object.values(fields).some((v) => v != null)) vitalsFrom.value = as.time(list[0]!.measureAt)
  } catch { /* 没有体征就不带 */ }
}

const done = (c: AssessScaleCode) => c === 'ADMISSION' ? !!(extra.admitMode && extra.consciousness) : !(refs[c]?.missing as unknown[] | undefined)?.length && !!forms[c]

async function save() {
  for (const c of tabs.value) {
    const msg = refs[c]?.validate() ?? ''
    if (msg) { tab.value = c; ElMessage.warning(msg); return }
  }
  const body = (c: AssessScaleCode): AssessForm => ({ scaleCode: c, ...forms[c], assessAt: mode.value === 'initial' ? assessAt.value : forms[c]!.assessAt })
  saving.value = true
  try {
    const id = admission.value!.id
    if (mode.value === 'initial')
      await assessApi.createAdmission(id, { assessAt: assessAt.value, extra: { ...extra }, scales: tabs.value.filter((c) => c !== 'ADMISSION').map(body) })
    else if (mode.value === 'admission') {
      const f: AssessForm = { scaleCode: 'ADMISSION', assessAt: assessAt.value, extra: { ...extra } }
      if (editing.value) await assessApi.update(editing.value.id, f)
      else await assessApi.create(id, f)
    } else {
      const c = tabs.value[0]!
      if (editing.value) await assessApi.update(editing.value.id, body(c))
      else await assessApi.create(id, body(c))
    }
    ElMessage.success(t('common.saved'))
    visible.value = false
    emit('saved')
  } finally { saving.value = false }
}
defineExpose({ open })
</script>

<template>
  <el-dialog v-model="visible" :title="title" width="860px" top="5vh" destroy-on-close data-test="assess-dialog">
    <div v-if="mode !== 'scale'" class="head">
      <span class="lbl">{{ t('nas.assessAt') }}</span>
      <el-date-picker v-model="assessAt" type="datetime" format="YYYY-MM-DD HH:mm" value-format="YYYY-MM-DDTHH:mm:ss" :clearable="false" size="small"
                      :disabled="readonly" />
      <span v-if="mode === 'initial'" class="hint">{{ t('nas.initialHint') }}</span>
      <span v-if="vitalsFrom" class="hint" data-test="af-vitals-from">{{ t('nas.form.fromVitals', { t: vitalsFrom }) }}</span>
      <span v-if="readonly && editing" class="hint">{{ t('nas.nurse') }}：{{ editing.nurseName }}</span>
    </div>
    <el-tabs v-if="tabs.length > 1" v-model="tab" data-test="assess-tabs">
      <el-tab-pane v-for="c in tabs" :key="c" :name="c">
        <template #label>
          <span :data-test="`at-${c}`">{{ as.scaleName(c) }}
            <el-icon v-if="done(c)" class="ok"><CircleCheckFilled /></el-icon></span>
        </template>
      </el-tab-pane>
    </el-tabs>
    <div class="body">
      <template v-for="c in tabs" :key="c">
        <div v-show="tab === c">
          <AdmissionAssessForm v-if="c === 'ADMISSION' && admission" :ref="(el) => (refs[c] = el as never)" :extra="extra" :admission="admission" :disabled="readonly" />
          <ScaleForm v-else-if="forms[c]" :ref="(el) => (refs[c] = el as never)" :code="c" :form="forms[c]" :disabled="readonly"
                     :show-time="mode === 'scale'" :show-trigger="mode === 'scale'" />
        </div>
      </template>
    </div>
    <template #footer>
      <el-button @click="visible = false">{{ readonly ? t('common.close') : t('common.cancel') }}</el-button>
      <el-button v-if="!readonly" type="primary" :loading="saving" data-test="assess-save" @click="save">{{ t('common.save') }}</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.head { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; margin-bottom: 8px; }
.lbl { color: var(--el-text-color-regular); font-size: 13px; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; }
.body { max-height: 66vh; overflow: auto; padding-right: 6px; }
.ok { color: var(--el-color-success); vertical-align: -2px; }
</style>
