<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import dayjs from 'dayjs'
import { opdApi, orgApi } from '@/api'
import { setKioskMode } from '@/api/http'
import { useAuthStore } from '@/stores/auth'
import type { Dept, ScreenData } from '@/api/types'
import { useLocaleName } from '@/composables/useLocaleName'

/**
 * 叫号屏（OPD-04）：全屏，无菜单。显示科室从 ?depts=id,id 或本机设置读取。
 * 患者姓名只显示脱敏值；语音只念号码和诊室，不念姓名。
 */
const STORE_KEY = 'his.screen.depts'
const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
async function logout() {
  await auth.logout()
  router.push('/login')
}
const { t, locale } = useI18n()
const { ln } = useLocaleName()

const depts = ref<Dept[]>([])
const chosen = ref<string[]>([])
const data = ref<ScreenData>()
const now = ref(dayjs())
const offline = ref(false)
const settingsVisible = ref(false)
const draft = ref<string[]>([])
const voice = ref(false)
const flashId = ref<string>()
const seen = new Set<string>()
let first = true

const title = computed(() => {
  const names = chosen.value.map((id) => depts.value.find((d) => d.id === id)).filter(Boolean).map((d) => ln(d!))
  return names.length ? t('opd.screenTitle', { dept: names.join(' · ') }) : t('opd.screen')
})
const latest = computed(() => data.value?.calls[0])
const room = (x: { roomName?: string | null; roomNameEn?: string | null }) => (x.roomName ? ln({ name: x.roomName, nameEn: x.roomNameEn ?? undefined }) : '')
const named = (name: string, nameEn?: string | null) => ln({ name, nameEn: nameEn ?? undefined })

async function poll() {
  if (!chosen.value.length) return
  try {
    const d = await opdApi.screen(chosen.value)
    offline.value = false
    // 新叫号：从早到晚播报
    const fresh = d.calls.filter((c) => !seen.has(c.id)).reverse()
    fresh.forEach((c) => seen.add(c.id))
    if (!first && fresh.length) {
      flashId.value = fresh[fresh.length - 1]!.id
      if (voice.value) fresh.forEach((c) => speak(t('opd.speech', { no: c.queueNo, room: room(c) })))
    }
    first = false
    data.value = d
  } catch {
    offline.value = true
  }
}

function speak(text: string, times = 2) {
  if (!('speechSynthesis' in window)) return
  for (let i = 0; i < times; i++) {      // 每次叫号默认念两遍
    const u = new SpeechSynthesisUtterance(text)
    u.lang = locale.value === 'en-US' ? 'en-US' : 'zh-CN'
    u.rate = 0.9
    window.speechSynthesis.speak(u)
  }
}

function toggleVoice() {
  voice.value = !voice.value
  if (voice.value) speak(t('opd.voiceReady'), 1)   // 浏览器要求用户点击后才能出声，借这次点击"解锁"
  else window.speechSynthesis?.cancel()
}

function openSettings() { draft.value = [...chosen.value]; settingsVisible.value = true }
function applySettings() {
  chosen.value = [...draft.value]
  localStorage.setItem(STORE_KEY, chosen.value.join(','))
  settingsVisible.value = false
  seen.clear(); first = true; data.value = undefined
  if (route.query.depts) router.replace({ query: {} })
  poll()
}

let pollTimer: number | undefined
let clockTimer: number | undefined
onMounted(async () => {
  setKioskMode(true) // 叫号屏无人操作，轮询照常续期会话
  depts.value = (await orgApi.depts({})).filter((d) => d.outpatient === 1)
  const q = (route.query.depts as string | undefined) ?? localStorage.getItem(STORE_KEY) ?? ''
  chosen.value = q.split(',').filter((id) => depts.value.some((d) => d.id === id))
  // 语音需要本页上的一次点击才能出声，所以每次打开都要点"开启语音播报"
  if (!chosen.value.length) openSettings()
  else poll()
  pollTimer = window.setInterval(poll, 3000)
  clockTimer = window.setInterval(() => { now.value = dayjs() }, 1000)
})
onUnmounted(() => {
  setKioskMode(false)
  window.clearInterval(pollTimer)
  window.clearInterval(clockTimer)
  window.speechSynthesis?.cancel()
})
</script>

<template>
  <div class="screen">
    <header>
      <div class="title">{{ title }}</div>
      <div class="right">
        <span v-if="offline" class="offline">●</span>
        <span class="clock">{{ now.format('HH:mm:ss') }}</span>
        <span class="date">{{ now.format('YYYY-MM-DD') }}</span>
        <button class="tool" :class="{ on: voice }" @click="toggleVoice">{{ voice ? t('opd.voiceOff') : t('opd.voiceOn') }}</button>
        <button class="tool" @click="openSettings">{{ t('opd.screenSettings') }}</button>
        <button v-if="auth.kioskOnly" class="tool" @click="logout">{{ t('layout.logout') }}</button>
        <button v-else class="tool" @click="router.push('/home')">{{ t('opd.exitScreen') }}</button>
      </div>
    </header>

    <div v-if="!voice" class="voice-hint">{{ t('opd.voiceHint') }}</div>

    <section class="calling" :class="{ flash: latest && latest.id === flashId }" :key="latest?.id">
      <div class="label">{{ t('opd.nowCalling') }}</div>
      <div v-if="latest" class="text">
        {{ t('opd.pleaseGo', { no: latest.queueNo, name: latest.nameMasked, room: room(latest) }) }}
      </div>
      <div v-else class="text dim">{{ t('opd.noCalls') }}</div>
    </section>

    <main>
      <div class="boards">
        <div v-for="b in data?.boards ?? []" :key="b.scheduleId" class="board">
          <div class="room">{{ room(b) || named(b.deptName, b.deptNameEn) }}</div>
          <div class="doctor">{{ b.doctorName ? named(b.doctorName, b.doctorNameEn) : named(b.deptName, b.deptNameEn) }}</div>
          <div class="current">
            <template v-if="b.current"><span class="no">{{ b.current.queueNo }}</span><span class="name">{{ b.current.nameMasked }}</span></template>
            <span v-else class="dim">—</span>
          </div>
          <div class="next">
            <span class="lbl">{{ t('opd.nextUp') }}</span>
            <span v-for="n in b.next" :key="n.queueNo" class="item">{{ n.queueNo }} {{ n.nameMasked }}</span>
          </div>
          <div class="waiting">{{ t('opd.waitingN', { n: b.waiting }) }}</div>
        </div>
      </div>
      <aside>
        <div class="aside-title">{{ t('opd.callLog') }}</div>
        <div v-for="c in data?.calls ?? []" :key="c.id" class="call" :class="{ flash: c.id === flashId }">
          <span class="time">{{ c.calledAt.slice(11, 16) }}</span>
          <span class="no">{{ c.queueNo }}</span>
          <span class="name">{{ c.nameMasked }}</span>
          <span class="to">{{ room(c) }}</span>
        </div>
      </aside>
    </main>

    <el-dialog v-model="settingsVisible" :title="t('opd.screenSettings')" width="520px" :close-on-click-modal="!!chosen.length" :show-close="!!chosen.length">
      <div class="hint" style="margin-bottom: 10px">{{ t('opd.chooseDepts') }}</div>
      <el-checkbox-group v-model="draft">
        <el-checkbox v-for="d in depts" :key="d.id" :value="d.id!" :label="ln(d)" />
      </el-checkbox-group>
      <template #footer>
        <el-button type="primary" :disabled="!draft.length" @click="applySettings">{{ t('common.confirm') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.screen { position: fixed; inset: 0; background: #0b1f3a; color: #fff; display: flex; flex-direction: column; padding: 1.5vh 2vw; gap: 1.5vh; overflow: hidden; }
header { display: flex; justify-content: space-between; align-items: center; }
.title { font-size: 4vh; font-weight: 700; letter-spacing: 2px; }
.right { display: flex; align-items: center; gap: 1vw; }
.clock { font-size: 4vh; font-variant-numeric: tabular-nums; }
.date { font-size: 2vh; opacity: .7; }
.offline { color: #f56c6c; font-size: 2.4vh; }
.tool { background: transparent; border: 1px solid rgba(255,255,255,.25); color: rgba(255,255,255,.75); border-radius: 4px; padding: 4px 10px; cursor: pointer; font-size: 1.4vh; }
.tool.on { border-color: #67c23a; color: #67c23a; }
.voice-hint { text-align: right; font-size: 1.4vh; opacity: .6; margin-top: -1vh; }
.calling { background: linear-gradient(90deg, #1565c0, #0d47a1); border-radius: 8px; padding: 2vh 2vw; display: flex; align-items: center; gap: 2vw; }
.calling .label { font-size: 3vh; background: #ffd54f; color: #0b1f3a; padding: .6vh 1vw; border-radius: 4px; font-weight: 700; white-space: nowrap; }
.calling .text { font-size: 6vh; font-weight: 700; }
.dim { opacity: .45; }
main { flex: 1; display: flex; gap: 1.5vw; min-height: 0; }
.boards { flex: 3; display: grid; grid-template-columns: repeat(auto-fill, minmax(22vw, 1fr)); gap: 1.5vh 1vw; align-content: start; overflow: hidden; }
.board { background: rgba(255,255,255,.06); border: 1px solid rgba(255,255,255,.12); border-radius: 8px; padding: 1.5vh 1vw; }
.room { font-size: 3.2vh; font-weight: 700; color: #ffd54f; }
.doctor { font-size: 2.2vh; opacity: .85; margin-bottom: 1vh; }
.current { display: flex; align-items: baseline; gap: 1vw; min-height: 7vh; }
.current .no { font-size: 6vh; font-weight: 800; color: #4fc3f7; }
.current .name { font-size: 3.2vh; }
.next { font-size: 2vh; display: flex; flex-wrap: wrap; gap: .4vh 1vw; opacity: .9; }
.next .lbl { opacity: .6; }
.waiting { font-size: 1.8vh; opacity: .6; margin-top: .8vh; }
aside { flex: 1.2; background: rgba(255,255,255,.04); border-radius: 8px; padding: 1.5vh 1vw; overflow: hidden; }
.aside-title { font-size: 2.4vh; opacity: .7; margin-bottom: 1vh; }
.call { display: grid; grid-template-columns: 6vh 7vh 1fr auto; align-items: baseline; gap: .6vw; font-size: 2.6vh; padding: .8vh 0; border-bottom: 1px solid rgba(255,255,255,.08); }
.call .time { font-size: 1.8vh; opacity: .6; }
.call .no { font-weight: 700; color: #4fc3f7; }
.call .to { opacity: .85; }
.flash { animation: flash 1s ease-in-out 5; }
@keyframes flash { 50% { filter: brightness(1.6); } }
</style>
