import axios, { type AxiosRequestConfig } from 'axios'
import { ElMessage } from 'element-plus'
import { currentLocale, i18n } from '@/i18n'

export const TOKEN_KEY = 'his.token'

export interface ApiResult<T> { code: number; message: string; data: T }
export interface Page<T> { total: number; page: number; size: number; records: T[] }

const instance = axios.create({ baseURL: '/api', timeout: 30000 })

// 会话超时按"用户无操作"计算：最近 10 秒内没有键盘/鼠标/触摸操作时发出的请求（页面定时刷新等）标记为后台请求，
// 服务端不为其续期，否则开着自动刷新的页面（医生站、分诊台、药房）会一直保持登录。叫号大屏无人操作，用 setKioskMode 豁免。
const IDLE_MS = 10_000
let lastInput = Date.now()
let kiosk = false
if (typeof window !== 'undefined') {
  const mark = () => { lastInput = Date.now() }
  for (const ev of ['pointerdown', 'keydown', 'wheel', 'touchstart']) window.addEventListener(ev, mark, { capture: true, passive: true })
}
export function setKioskMode(on: boolean) { kiosk = on }

instance.interceptors.request.use((config) => {
  const token = sessionStorage.getItem(TOKEN_KEY)
  if (token) config.headers.Authorization = `Bearer ${token}`
  config.headers['Accept-Language'] = currentLocale()
  if (!kiosk && Date.now() - lastInput > IDLE_MS) config.headers['X-HIS-Background'] = '1'
  return config
})

let onUnauthorized: (() => void) | null = null
export function setUnauthorizedHandler(fn: () => void) { onUnauthorized = fn }

// 页面往往同时发出多个请求，会话失效时只提示一次；之后任一请求成功（如重新登录）再恢复提示
let sessionExpiredNotified = false

instance.interceptors.response.use(
  (res) => { sessionExpiredNotified = false; return res },
  (err) => {
    const status = err.response?.status
    const msg: string | undefined = err.response?.data?.message
    if (status === 401 && !err.config?.url?.includes('/auth/login')) {
      if (!sessionExpiredNotified) {
        sessionExpiredNotified = true
        ElMessage.error(i18n.global.t('error.session'))
      }
      onUnauthorized?.()
    } else if (!err.config?.silent) {
      ElMessage.error(msg || i18n.global.t('error.network'))
    }
    return Promise.reject(err)
  },
)

type Config = AxiosRequestConfig & { silent?: boolean }

/** 发起请求并解包 data。业务错误已统一弹出提示，调用方只需处理成功分支。 */
async function request<T>(config: Config): Promise<T> {
  const res = await instance.request<ApiResult<T>>(config)
  return res.data.data
}

/** 下载文件（如导入模板）。出错时响应体是 Blob，需要自己解析出提示文字。 */
async function download(url: string, params?: object): Promise<void> {
  try {
    const res = await instance.request<Blob>({ method: 'get', url, params, responseType: 'blob', silent: true } as Config)
    const cd = String(res.headers['content-disposition'] ?? '')
    const star = /filename\*=UTF-8''([^;]+)/i.exec(cd)
    const plain = /filename="?([^";]+)"?/i.exec(cd)
    const name = star ? decodeURIComponent(star[1]!) : plain ? plain[1]! : 'download'
    const href = URL.createObjectURL(res.data)
    const a = document.createElement('a')
    a.href = href
    a.download = name
    a.click()
    setTimeout(() => URL.revokeObjectURL(href), 1000)
  } catch (e) {
    const data = (e as { response?: { data?: Blob } }).response?.data
    let msg: string | undefined
    if (data instanceof Blob) {
      try { msg = JSON.parse(await data.text()).message } catch { /* 非 JSON */ }
    }
    ElMessage.error(msg || i18n.global.t('error.network'))
    throw e
  }
}

/** 上传文件（multipart），默认超时放宽到 5 分钟（批量导入校验可能较慢）。 */
function upload<T>(url: string, file: File, cfg?: Config): Promise<T> {
  const form = new FormData()
  form.append('file', file)
  return request<T>({ timeout: 300000, ...cfg, method: 'post', url, data: form })
}

export const http = {
  download,
  upload,
  get: <T>(url: string, params?: object, cfg?: Config) => request<T>({ ...cfg, method: 'get', url, params }),
  post: <T>(url: string, data?: object, cfg?: Config) => request<T>({ ...cfg, method: 'post', url, data }),
  put: <T>(url: string, data?: object, cfg?: Config) => request<T>({ ...cfg, method: 'put', url, data }),
  del: <T>(url: string, cfg?: Config) => request<T>({ ...cfg, method: 'delete', url }),
}
