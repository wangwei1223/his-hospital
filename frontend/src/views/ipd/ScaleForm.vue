<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import type { AssessForm, AssessScaleCode } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'
import DictChoice from '@/components/DictChoice.vue'
import { riskTag, TRIGGERS, useAssess } from './useAssess'

/**
 * 风险量表表单（Barthel / Braden / Morse / 疼痛）：逐条单选，实时显示总分、风险等级、复评间隔；
 * 规则要求的等级须选择或填写护理措施。form 由父组件提供（reactive），这里直接修改。
 */
const props = defineProps<{ code: AssessScaleCode; form: AssessForm; showTrigger?: boolean; showTime?: boolean; disabled?: boolean }>()
const { t } = useI18n()
const { ln } = useLocaleName()
const as = useAssess()

const def = computed(() => as.scale(props.code))
const answers = computed(() => props.form.answers ?? {})
const missing = computed(() => (def.value?.items ?? []).filter((it) => answers.value[it.code] == null))
const total = computed(() => (def.value?.items ?? []).reduce((s, it) => s + (answers.value[it.code] ?? 0), 0))
const level = computed(() => (missing.value.length ? undefined : as.levelFor(props.code, total.value)))
const extra = computed(() => props.form.extra ?? {})
const tool = computed(() => (extra.value.tool as string) || 'NRS')
const painScores = computed(() => (tool.value === 'FACES' ? [0, 2, 4, 6, 8, 10] : [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10]))
const needMeasure = computed(() => !!level.value?.measureRequired)
const triggers = computed(() => (props.form.trigger === 'ADMISSION' ? ['ADMISSION', ...TRIGGERS] : TRIGGERS))

function setAnswer(code: string, v: number) {
  props.form.answers = { ...(props.form.answers ?? {}), [code]: v }
}
function setExtra(k: string, v: unknown) {
  props.form.extra = { ...(props.form.extra ?? {}), [k]: v }
  if (k === 'tool' && v === 'FACES' && (answers.value.SCORE ?? 0) % 2) setAnswer('SCORE', (answers.value.SCORE ?? 0) + 1 > 10 ? 10 : (answers.value.SCORE ?? 0) + 1)
}

/** 校验：返回错误提示，空字符串表示通过。 */
function validate() {
  if (missing.value.length) return t('nas.incomplete', { scale: as.scaleName(props.code), n: missing.value.length })
  if (needMeasure.value && !(props.form.measures?.length) && !props.form.measureNote?.trim()) return `${as.scaleName(props.code)}：${t('nas.measureRequired')}`
  return ''
}
defineExpose({ validate, missing, level })
</script>

<template>
  <el-form v-if="def" label-width="150px" size="small" :disabled="disabled" class="sform" :data-test="`sf-${code}`">
    <el-row v-if="showTime || showTrigger" :gutter="8">
      <el-col v-if="showTime" :span="12"><el-form-item :label="t('nas.assessAt')" required>
        <el-date-picker v-model="form.assessAt" type="datetime" format="YYYY-MM-DD HH:mm" value-format="YYYY-MM-DDTHH:mm:ss" :clearable="false" />
      </el-form-item></el-col>
      <el-col v-if="showTrigger" :span="12"><el-form-item :label="t('nas.triggerLabel')">
        <el-select v-model="form.trigger" data-test="sf-trigger">
          <el-option v-for="x in triggers" :key="x" :value="x" :label="as.triggerLabel(x)" />
        </el-select>
      </el-form-item></el-col>
    </el-row>

    <template v-if="code === 'PAIN'">
      <el-form-item :label="t('nas.pain.tool')">
        <el-radio-group :model-value="tool" data-test="sf-pain-tool" @update:model-value="(v: unknown) => setExtra('tool', v)">
          <el-radio value="NRS">{{ t('nas.pain.NRS') }}</el-radio>
          <el-radio value="FACES">{{ t('nas.pain.FACES') }}</el-radio>
        </el-radio-group>
      </el-form-item>
      <el-form-item :label="t('nas.pain.score')" required>
        <el-radio-group :model-value="answers.SCORE" class="pain" @update:model-value="(v: unknown) => setAnswer('SCORE', Number(v))">
          <el-radio-button v-for="n in painScores" :key="n" :value="n" :data-test="`sf-PAIN-SCORE-${n}`" :class="`p${n >= 7 ? 3 : n >= 4 ? 2 : n >= 1 ? 1 : 0}`">
            {{ n }}<span v-if="tool === 'FACES'" class="face">{{ t(`nas.pain.face.${n}`) }}</span>
          </el-radio-button>
        </el-radio-group>
      </el-form-item>
      <el-form-item :label="t('nas.pain.location')">
        <el-input :model-value="(extra.location as string) ?? ''" maxlength="50" data-test="sf-pain-location" @update:model-value="(v: unknown) => setExtra('location', v)" />
      </el-form-item>
      <el-form-item :label="t('nas.pain.nature')">
        <DictChoice :model-value="(extra.nature as string[]) ?? []" type="NUR_PAIN_NATURE" multiple test="sf-pain-nature" :disabled="disabled"
                    @update:model-value="(v: unknown) => setExtra('nature', v)" />
      </el-form-item>
    </template>
    <template v-else>
      <el-form-item v-for="it in def.items" :key="it.code" :label="ln(it)" required :class="{ miss: answers[it.code] == null }">
        <el-radio-group :model-value="answers[it.code]" class="opts" @update:model-value="(v: unknown) => setAnswer(it.code, Number(v))">
          <el-radio v-for="o in it.options ?? []" :key="o.score" :value="o.score" :data-test="`sf-${code}-${it.code}-${o.score}`">
            {{ ln(o) }} <span class="pts">{{ o.score }}</span>
          </el-radio>
        </el-radio-group>
      </el-form-item>
    </template>

    <div class="result" data-test="sf-result">
      <span class="label">{{ t('nas.total') }}</span>
      <b class="total" data-test="sf-total">{{ missing.length ? '—' : total }}</b>
      <el-tag v-if="level" :type="riskTag(level.risk)" effect="dark" data-test="sf-level">{{ ln(level) }}</el-tag>
      <span v-if="missing.length" class="hint">{{ t('nas.missingN', { n: missing.length }) }}</span>
      <span v-else-if="level" class="hint">
        {{ level.reassessHours ? t('nas.reassessIn', { h: level.reassessHours }) : t('nas.noDue') }}
        <template v-if="code === 'BARTHEL'"> · {{ t(`nas.barthelHint.${level.code}`) }}</template>
      </span>
    </div>

    <template v-if="def.measureDict">
      <el-form-item :label="t('nas.measures')" :required="needMeasure" :class="{ need: needMeasure && !form.measures?.length && !form.measureNote?.trim() }">
        <DictChoice v-model="form.measures" :type="def.measureDict" multiple :test="`sf-m-${code}`" :disabled="disabled" />
      </el-form-item>
      <el-form-item :label="t('nas.measureNote')">
        <el-input v-model="form.measureNote" maxlength="500" :data-test="`sf-mnote-${code}`" />
      </el-form-item>
    </template>
  </el-form>
</template>

<style scoped>
.sform :deep(.el-form-item) { margin-bottom: 10px; }
.sform :deep(.el-form-item__label) { line-height: 1.4; align-items: center; }
.opts { display: flex; flex-wrap: wrap; }
.opts :deep(.el-radio) { margin-right: 18px; height: 26px; }
.pts { color: var(--el-text-color-secondary); font-size: 12px; margin-left: 2px; }
.pts::before { content: '('; } .pts::after { content: ')'; }
.miss :deep(.el-form-item__label) { color: var(--el-color-warning); }
.need :deep(.el-form-item__label) { color: var(--el-color-danger); }
.pain :deep(.el-radio-button__inner) { min-width: 36px; display: inline-flex; flex-direction: column; align-items: center; gap: 2px; }
.face { font-size: 11px; }
.pain .p3 :deep(.el-radio-button__original-radio:checked + .el-radio-button__inner) { background: var(--el-color-danger); border-color: var(--el-color-danger); box-shadow: none; }
.pain .p2 :deep(.el-radio-button__original-radio:checked + .el-radio-button__inner) { background: var(--el-color-warning); border-color: var(--el-color-warning); box-shadow: none; }
.result { display: flex; align-items: center; gap: 10px; padding: 8px 12px; margin: 4px 0 12px; background: var(--el-fill-color-light); border-radius: 6px; }
.result .label { color: var(--el-text-color-secondary); }
.total { font-size: 22px; min-width: 32px; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; }
</style>
