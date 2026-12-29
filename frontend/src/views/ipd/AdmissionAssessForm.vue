<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import type { Admission } from '@/api/types'
import { useFormat } from '@/composables/useFormat'
import DictChoice from '@/components/DictChoice.vue'

/** 入院护理评估单：入院方式、意识、生命体征、过敏、沟通、饮食睡眠排泄、皮肤、管路、心理、嗜好、宣教。extra 由父组件提供（reactive）。 */
const props = defineProps<{ extra: Record<string, unknown>; admission: Admission; disabled?: boolean }>()
const { t } = useI18n()
const { enumLabel } = useFormat()
const CONSCIOUSNESS = ['CLEAR', 'DROWSY', 'CONFUSED', 'STUPOR', 'COMA']
const e = props.extra as Record<string, any>

function validate() {
  if (!e.admitMode) return t('nas.form.admitModeRequired')
  if (!e.consciousness) return t('nas.form.consciousnessRequired')
  if ((e.bpSys == null) !== (e.bpDia == null)) return t('nas.form.bpPair')
  return ''
}
defineExpose({ validate })
</script>

<template>
  <el-form label-width="96px" size="small" :disabled="disabled" class="aform" data-test="adm-form">
    <el-form-item :label="t('nas.form.admitMode')" required>
      <DictChoice v-model="e.admitMode" type="NUR_ADMIT_MODE" test="af-mode" :disabled="disabled" />
    </el-form-item>
    <el-form-item :label="t('nas.form.consciousness')" required>
      <el-radio-group v-model="e.consciousness">
        <el-radio v-for="c in CONSCIOUSNESS" :key="c" :value="c" :data-test="`af-con-${c}`">{{ enumLabel('consciousness', c) }}</el-radio>
      </el-radio-group>
    </el-form-item>
    <el-form-item :label="t('nas.form.vitals')">
      <div class="vitals">
        <label>{{ t('nas.form.temperature') }}<el-input-number v-model="e.temperature" :min="34" :max="43" :step="0.1" :precision="1" :controls="false" data-test="af-t" /></label>
        <label>{{ t('nas.form.pulse') }}<el-input-number v-model="e.pulse" :min="20" :max="250" :controls="false" /></label>
        <label>{{ t('nas.form.respiration') }}<el-input-number v-model="e.respiration" :min="5" :max="80" :controls="false" /></label>
        <label>{{ t('nas.form.bp') }}<span class="bp"><el-input-number v-model="e.bpSys" :min="30" :max="300" :controls="false" />/<el-input-number v-model="e.bpDia" :min="20" :max="200" :controls="false" /></span></label>
        <label>{{ t('nas.form.height') }}<el-input-number v-model="e.height" :min="20" :max="250" :controls="false" /></label>
        <label>{{ t('nas.form.weight') }}<el-input-number v-model="e.weight" :min="0.5" :max="300" :step="0.1" :precision="1" :controls="false" /></label>
      </div>
    </el-form-item>
    <el-form-item :label="t('nas.form.allergy')">
      <el-tag v-if="admission.allergyStatus === 'HAS'" type="danger" effect="dark" size="small">{{ t('patient.allergy') }}</el-tag>
      <span v-else class="hint">{{ admission.allergyStatus === 'NONE' ? t('nas.form.allergyNone') : t('nas.form.allergyUnknown') }}</span>
      <el-input v-model="e.allergyNote" maxlength="200" class="note" :placeholder="t('nas.form.allergyNote')" />
    </el-form-item>
    <el-form-item :label="t('nas.form.communication')"><DictChoice v-model="e.communication" type="NUR_COMMUNICATION" multiple :disabled="disabled" /></el-form-item>
    <el-form-item :label="t('nas.form.appetite')"><DictChoice v-model="e.appetite" type="NUR_APPETITE" :disabled="disabled" /></el-form-item>
    <el-form-item :label="t('nas.form.sleep')"><DictChoice v-model="e.sleep" type="NUR_SLEEP" :disabled="disabled" /></el-form-item>
    <el-form-item :label="t('nas.form.urine')"><DictChoice v-model="e.urine" type="NUR_URINE" :disabled="disabled" /></el-form-item>
    <el-form-item :label="t('nas.form.stool')"><DictChoice v-model="e.stool" type="NUR_STOOL" :disabled="disabled" /></el-form-item>
    <el-form-item :label="t('nas.form.skin')">
      <DictChoice v-model="e.skin" type="NUR_SKIN" multiple test="af-skin" :disabled="disabled" />
      <el-input v-model="e.skinNote" maxlength="200" class="note" :placeholder="t('nas.form.skinNote')" />
    </el-form-item>
    <el-form-item :label="t('nas.form.tubes')"><DictChoice v-model="e.tubes" type="NUR_TUBE" multiple :disabled="disabled" /></el-form-item>
    <el-form-item :label="t('nas.form.mood')"><DictChoice v-model="e.mood" type="NUR_MOOD" :disabled="disabled" /></el-form-item>
    <el-form-item :label="t('nas.form.habits')"><DictChoice v-model="e.habits" type="NUR_HABIT" multiple :disabled="disabled" /></el-form-item>
    <el-form-item :label="t('nas.form.education')"><DictChoice v-model="e.education" type="NUR_EDU" multiple test="af-edu" :disabled="disabled" /></el-form-item>
    <el-form-item :label="t('nas.form.note')"><el-input v-model="e.note" type="textarea" :rows="2" maxlength="1000" data-test="af-note" /></el-form-item>
  </el-form>
</template>

<style scoped>
.aform :deep(.el-form-item) { margin-bottom: 8px; }
.vitals { display: flex; flex-wrap: wrap; gap: 6px 14px; }
.vitals label { display: inline-flex; align-items: center; gap: 4px; color: var(--el-text-color-regular); font-size: 12px; }
.vitals :deep(.el-input-number) { width: 64px; }
.bp { display: inline-flex; align-items: center; gap: 2px; }
.note { margin-top: 4px; }
.hint { color: var(--el-text-color-secondary); margin-right: 8px; }
</style>
