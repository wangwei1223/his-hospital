import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import 'element-plus/dist/index.css'
import * as Icons from '@element-plus/icons-vue'
import App from './App.vue'
import router from './router'
import { i18n } from './i18n'
import { vPerm } from './directives/perm'
import { setUnauthorizedHandler } from './api/http'
import { useAuthStore } from './stores/auth'
import './assets/main.css'

const app = createApp(App)
const pinia = createPinia()
app.use(pinia).use(router).use(i18n).use(ElementPlus)
for (const [name, comp] of Object.entries(Icons)) app.component(name, comp)
app.directive('perm', vPerm)

setUnauthorizedHandler(() => {
  useAuthStore(pinia).clear()
  if (router.currentRoute.value.path !== '/login') router.push('/login')
})

// 接口错误已在请求层统一提示；确认框点“取消”/关闭也不算异常。其余错误照常输出。
const ignorable = (err: unknown) =>
  err === 'cancel' || err === 'close' || (err as { isAxiosError?: boolean })?.isAxiosError === true
window.addEventListener('unhandledrejection', (e) => {
  if (ignorable(e.reason)) e.preventDefault()
})
app.config.errorHandler = (err, _instance, info) => {
  if (!ignorable(err)) console.error(err, info)
}

app.mount('#app')
