import { defineStore } from 'pinia'
import { reactive } from 'vue'
import { dictApi } from '@/api'
import type { DictItem } from '@/api/types'

/** 值域缓存：同一类型只请求一次。 */
export const useDictStore = defineStore('dict', () => {
  const items = reactive<Record<string, DictItem[]>>({})
  const pending = new Map<string, Promise<void>>()

  async function load(types: string[]) {
    const missing = types.filter((t) => !items[t] && !pending.has(t))
    if (missing.length) {
      const p = dictApi.batch(missing).then((r) => { Object.assign(items, r) })
      missing.forEach((t) => pending.set(t, p))
      try { await p } finally { missing.forEach((t) => pending.delete(t)) }
    }
    await Promise.all(types.map((t) => pending.get(t)).filter(Boolean))
  }

  function invalidate(type: string) { delete items[type] }

  return { items, load, invalidate }
})
