<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { extApi } from '@/api'
import type { ExtSettingVO, ExtSystemVO } from '@/api/types'
import { currentLocale } from '@/i18n'

/** 概览：各外部系统的接入模式、今日调用统计；模拟参数（延时、故障注入、业务参数）。 */
const { t } = useI18n()
const systems = ref<ExtSystemVO[]>([])
const settings = reactive<Record<string, ExtSettingVO[]>>({})
const form = reactive<Record<string, Record<string, string>>>({})
const saving = ref('')

async function load() {
  systems.value = await extApi.overview()
  for (const s of systems.value) {
    const list = await extApi.settings(s.code)
    settings[s.code] = list
    form[s.code] = Object.fromEntries(list.map((x) => [x.key, x.value]))
  }
}
const label = (s: ExtSettingVO) => (currentLocale() === 'en-US' ? s.labelEn : s.labelZh)
const enumValues = (s: ExtSettingVO) => s.type.substring(5).split(',')

async function save(code: string) {
  saving.value = code
  try {
    await extApi.saveSettings(code, form[code]!)
    ElMessage.success(t('common.saved'))
    await load()
  } finally { saving.value = '' }
}
function restoreDefaults(code: string) {
  for (const s of settings[code] ?? []) form[code]![s.key] = s.defaultValue
}
onMounted(load)
defineExpose({ load })
</script>

<template>
  <div>
    <el-alert type="info" :closable="false" show-icon class="hint" :title="t('ext.overviewHint')" />
    <el-row :gutter="16">
      <el-col v-for="s in systems" :key="s.code" :span="8">
        <el-card shadow="never" class="sys">
          <template #header>
            <div class="head">
              <b>{{ t(`ext.sys.${s.code}`) }}</b>
              <el-tag :type="s.mode === 'SIM' ? 'warning' : 'success'" size="small">{{ t(`ext.mode.${s.mode}`) }}</el-tag>
            </div>
          </template>
          <div class="stats">
            <div><div class="n">{{ s.todayTotal }}</div><div class="l">{{ t('ext.todayCalls') }}</div></div>
            <div><div class="n" :class="{ bad: Number(s.todayFailed) > 0 }">{{ s.todayFailed }}</div><div class="l">{{ t('ext.todayFailed') }}</div></div>
            <div><div class="n">{{ s.avgMs }}</div><div class="l">{{ t('ext.avgMs') }}</div></div>
          </div>
          <el-divider content-position="left">{{ t('ext.simSettings') }}</el-divider>
          <el-form v-if="form[s.code]" label-position="top" size="small">
            <el-form-item v-for="st in settings[s.code]" :key="st.key" :label="label(st)">
              <el-select v-if="st.type.startsWith('ENUM')" v-model="form[s.code]![st.key]" style="width: 100%">
                <el-option v-for="v in enumValues(st)" :key="v" :value="v" :label="v" />
              </el-select>
              <el-input v-else v-model="form[s.code]![st.key]" :placeholder="st.defaultValue" />
            </el-form-item>
            <el-button type="primary" :loading="saving === s.code" @click="save(s.code)">{{ t('common.save') }}</el-button>
            <el-button @click="restoreDefaults(s.code)">{{ t('ext.restoreDefaults') }}</el-button>
          </el-form>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<style scoped>
.hint { margin-bottom: 12px; }
.sys { margin-bottom: 16px; }
.head { display: flex; justify-content: space-between; align-items: center; }
.stats { display: flex; justify-content: space-around; text-align: center; }
.n { font-size: 24px; font-weight: 600; }
.n.bad { color: var(--el-color-danger); }
.l { color: var(--el-text-color-secondary); font-size: 12px; }
</style>
