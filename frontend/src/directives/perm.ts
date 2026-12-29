import type { Directive } from 'vue'
import { useAuthStore } from '@/stores/auth'

/** v-perm="'patient:edit'"：无权限时移除元素（后端仍会校验）。 */
export const vPerm: Directive<HTMLElement, string | string[]> = {
  mounted(el, binding) {
    const auth = useAuthStore()
    const need = Array.isArray(binding.value) ? binding.value : [binding.value]
    if (!need.some((p) => auth.has(p))) el.remove()
  },
}
