import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { emgApi } from '@/api'
import type { EmgMode } from '@/api/types'

/**
 * 运行模式（EMG-02）：同一套程序在应急服务器上以 EMERGENCY 模式运行，只开放应急挂号、收费、发药、上传。
 * 查询失败（旧版本后端）按主系统处理。
 */
export const useEmgStore = defineStore('emg', () => {
  const mode = ref<EmgMode>('MAIN')
  const serverCode = ref<string | null>(null)
  let loading: Promise<void> | null = null
  const emergency = computed(() => mode.value === 'EMERGENCY')

  function load(): Promise<void> {
    if (!loading) {
      loading = emgApi.mode()
        .then((r) => { mode.value = r.mode === 'EMERGENCY' ? 'EMERGENCY' : 'MAIN'; serverCode.value = r.serverCode })
        .catch(() => { mode.value = 'MAIN' })
    }
    return loading
  }
  return { mode, serverCode, emergency, load }
})
