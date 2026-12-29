import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { authApi } from '@/api'
import { TOKEN_KEY } from '@/api/http'
import type { LoginResult, Me } from '@/api/types'
import { applyLocale, currentLocale } from '@/i18n'

/** 登录状态。令牌存 sessionStorage：关闭浏览器即失效，降低公共终端风险。 */
export const useAuthStore = defineStore('auth', () => {
  const token = ref<string | null>(sessionStorage.getItem(TOKEN_KEY))
  const me = ref<Me | null>(null)
  const permissions = computed(() => new Set(me.value?.permissions ?? []))

  /** 第一步：账号口令。已启用双因素时返回 mfaRequired + mfaTicket，尚未登录成功。 */
  async function login(username: string, password: string) {
    const r = await authApi.login(username, password)
    if (!r.mfaRequired) await adopt(r)
    return r
  }

  /** 第二步：动态码或恢复码。 */
  async function loginMfa(ticket: string, code: string) {
    const r = await authApi.loginMfa(ticket, code)
    await adopt(r)
    return r
  }

  async function adopt(r: LoginResult) {
    token.value = r.token!
    sessionStorage.setItem(TOKEN_KEY, r.token!)
    await fetchMe()
    // 登录页选择的语言优先，并保存为该用户偏好
    authApi.setLocale(currentLocale())
  }

  async function fetchMe() {
    me.value = await authApi.me()
    return me.value
  }

  function clear() {
    token.value = null
    me.value = null
    sessionStorage.removeItem(TOKEN_KEY)
  }

  async function logout() {
    try { await authApi.logout() } finally { clear() }
  }

  /** 恢复会话时使用该用户保存的语言偏好（I18N-01）。 */
  function applyUserLocale() {
    if (me.value?.locale && me.value.locale !== currentLocale()) applyLocale(me.value.locale)
  }

  const has = (perm: string) => permissions.value.has(perm)
  /** 叫号屏专用账号：除叫号屏外没有其他权限，登录后直接进入叫号屏。 */
  const kioskOnly = computed(() => permissions.value.has('opd:screen') && [...permissions.value].every((p) => p === 'opd' || p === 'opd:screen'))

  return { token, me, permissions, login, loginMfa, fetchMe, logout, clear, has, applyUserLocale, kioskOnly }
})
