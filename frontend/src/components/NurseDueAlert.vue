<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute, useRouter } from 'vue-router'
import { assessApi, ipdApi } from '@/api'
import type { AssessWardRow } from '@/api/types'
import { useAuthStore } from '@/stores/auth'

/**
 * 护理评估到期提醒：有 ipd:assess 权限的护士每 5 分钟拉取当前病区（护士站最近选的病区，没有则取数据范围内第一个）
 * 已超时、即将到期的评估，页头显示数量（有超时的标红），点开按患者列出，点一项打开护理评估页该患者的详情。
 */
const { t } = useI18n()
const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const rows = ref<AssessWardRow[]>([])
const visible = ref(false)
let timer: number | undefined
let last = 0
let wardId = ''

const enabled = computed(() => auth.has('ipd:assess'))
const todo = computed(() => rows.value.filter((r) => r.overdue + r.due > 0))
const overdue = computed(() => todo.value.reduce((s, r) => s + r.overdue, 0))
const count = computed(() => todo.value.reduce((s, r) => s + r.overdue + r.due, 0))

async function ward() {
  const saved = localStorage.getItem('his.ipd.ward') ?? ''
  if (saved && saved === wardId) return wardId
  const all = await ipdApi.wards()
  const scope = auth.me?.scopeDeptIds ?? []
  const list = scope.length ? all.filter((w) => scope.includes(w.id!)) : all
  wardId = list.find((w) => w.id === saved)?.id ?? list[0]?.id ?? ''
  return wardId
}
async function poll(force = false) {
  if (!enabled.value || (!force && Date.now() - last < 60_000)) return
  last = Date.now()
  try {
    const w = await ward()
    rows.value = w ? await assessApi.ward(w) : []
  } catch { /* 下次再拉 */ }
}
function open(r: AssessWardRow) {
  visible.value = false
  router.push({ path: '/ipd/assess', query: { admissionId: r.admission.id, t: Date.now() } })
}
const items = (r: AssessWardRow) => r.scales.filter((s) => s.state === 'OVERDUE' || s.state === 'DUE')

watch(() => route.fullPath, () => poll())
onMounted(() => { poll(true); timer = window.setInterval(() => poll(true), 300_000) })
onUnmounted(() => { if (timer) window.clearInterval(timer) })
</script>

<template>
  <el-popover v-if="enabled && count" v-model:visible="visible" trigger="click" placement="bottom-end" :width="420">
    <template #reference>
      <el-badge :value="count" :type="overdue ? 'danger' : 'warning'" class="due-badge">
        <el-button :type="overdue ? 'danger' : 'warning'" plain size="small" circle icon="Memo" data-test="nas-due" :title="t('nas.due.title')" />
      </el-badge>
    </template>
    <div class="due-head">{{ t('nas.due.title') }} <span class="muted">{{ t('nas.ward.summary', { o: overdue, d: count - overdue }) }}</span></div>
    <div class="due-list" data-test="nas-due-list">
      <div v-for="r in todo" :key="r.admission.id" class="due" :data-test="`nas-due-${r.admission.admissionNo}`" @click="open(r)">
        <div class="due-l1"><b>{{ r.admission.bedNo ? t('ipd.bedNoFmt', { no: r.admission.bedNo }) : '' }}</b> <b>{{ r.admission.patientName }}</b>
          <span class="muted">{{ r.admission.admissionNo }}</span></div>
        <div class="tags">
          <el-tag v-for="s in items(r)" :key="s.scaleCode" size="small" :type="s.state === 'OVERDUE' ? 'danger' : 'warning'" :effect="s.state === 'OVERDUE' ? 'dark' : 'light'">
            {{ t(`nas.scale.${s.scaleCode}`) }} · {{ t(`nas.state.${s.state}`) }}</el-tag>
        </div>
      </div>
    </div>
  </el-popover>
</template>

<style scoped>
.due-badge { margin-right: 12px; }
.due-head { font-weight: 600; display: flex; justify-content: space-between; margin-bottom: 8px; }
.due-list { max-height: 420px; overflow: auto; display: flex; flex-direction: column; gap: 6px; }
.due { padding: 6px 8px; border-radius: 4px; background: var(--el-fill-color-lighter); cursor: pointer; line-height: 1.6; }
.due:hover { background: var(--el-fill-color); }
.due-l1 { display: flex; gap: 6px; align-items: center; }
.tags { display: flex; flex-wrap: wrap; gap: 4px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; font-weight: normal; }
</style>
