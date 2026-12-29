import { onMounted, onUnmounted } from 'vue'
import { agent, agentStatus } from './index'

/**
 * 扫码输入：
 * 1. USB 键盘式扫码枪（最常见）：字符间隔很短、以回车结束。光标不在输入框时由这里接收；
 *    光标在输入框时扫码枪直接把条码"打"进输入框，不做拦截。
 * 2. 本地助手推送的扫码事件（串口扫码枪、模拟扫码）。
 */
export function useScanner(onScan: (code: string) => void, opts: { minLength?: number; maxGapMs?: number } = {}) {
  const minLength = opts.minLength ?? 4
  const maxGap = opts.maxGapMs ?? 50
  let buf = ''
  let last = 0
  let stop: (() => void) | undefined
  let disposed = false

  const editing = (el: Element | null) =>
    !!el && (el instanceof HTMLInputElement || el instanceof HTMLTextAreaElement || (el as HTMLElement).isContentEditable)

  function onKey(e: KeyboardEvent) {
    if (editing(document.activeElement) || e.ctrlKey || e.metaKey || e.altKey) { buf = ''; return }
    const now = performance.now()
    if (now - last > maxGap) buf = ''
    last = now
    if (e.key === 'Enter') {
      if (buf.length >= minLength) { e.preventDefault(); onScan(buf) }
      buf = ''
    } else if (e.key.length === 1) {
      buf += e.key
    }
  }

  onMounted(async () => {
    window.addEventListener('keydown', onKey, true)
    const info = await agentStatus()
    if (!disposed && info?.capabilities.includes('scan')) stop = agent.onScan(onScan)
  })
  onUnmounted(() => {
    disposed = true
    window.removeEventListener('keydown', onKey, true)
    stop?.()
  })
}
