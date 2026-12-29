<script setup lang="ts">
import { ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { integrityApi } from '@/api'
import type { SealStatus } from '@/api/types'
import { useFormat } from '@/composables/useFormat'

/** 关键单据防篡改标记：已封签且校验一致 / 不一致 / 未封签 / 已撤封。 */
const props = defineProps<{ type: 'SETTLEMENT' | 'EMR_DOC'; id?: string | null; refreshKey?: unknown }>()
const { t } = useI18n()
const { dateTime } = useFormat()
const st = ref<SealStatus | null>(null)

const TAG: Record<string, 'success' | 'danger' | 'info' | 'warning'> = { OK: 'success', TAMPERED: 'danger', MISSING: 'danger', UNSEALED: 'info', VOID: 'info' }

async function load() {
  st.value = null
  if (!props.id) return
  try { st.value = await integrityApi.status(props.type, props.id) } catch { st.value = null }
}
watch(() => [props.id, props.refreshKey], load, { immediate: true })
</script>

<template>
  <el-tooltip v-if="st" :content="st.sealedAt ? t('integrity.sealedAt', { time: dateTime(st.sealedAt) }) : t('integrity.seal.' + st.state)" placement="bottom">
    <el-tag :type="TAG[st.state] ?? 'info'" effect="plain" size="small" data-test="seal-badge" :data-state="st.state">
      <el-icon v-if="st.state === 'OK'" style="vertical-align: -2px"><CircleCheck /></el-icon>
      <el-icon v-else-if="st.state === 'TAMPERED' || st.state === 'MISSING'" style="vertical-align: -2px"><WarningFilled /></el-icon>
      {{ t('integrity.seal.' + st.state) }}
    </el-tag>
  </el-tooltip>
</template>
