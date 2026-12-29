<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute, useRouter } from 'vue-router'
import { caseApi, emrApi } from '@/api'
import type { CaseMineRow, EmrReminder } from '@/api/types'
import { useAuthStore } from '@/stores/auth'
import { useLocaleName } from '@/composables/useLocaleName'
import { TL_TAG, useTimeLimit } from '@/emr/timeLimit'

/**
 * 病历书写时限提醒（EMR-06）：有 emr:write 权限的医生每 5 分钟拉取一次「我主管患者」超时未完成、即将到期的病历，
 * 页头显示数量（有超时的标红），点开列出明细，点一项打开该患者的病历书写。没有提醒时不显示。
 * 同时列出本人负责的终末质控整改（EMR-09），点一项打开关联的文书或病案首页。
 */
const { t, locale } = useI18n()
const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const { ln } = useLocaleName()
const tl = useTimeLimit()

const items = ref<EmrReminder[]>([])
const fixes = ref<CaseMineRow[]>([])
const visible = ref(false)
let timer: number | undefined
let last = 0

const enabled = computed(() => auth.has('emr:write'))
const overdue = computed(() => items.value.filter((x) => x.item.state === 'OVERDUE').length)
const count = computed(() => items.value.length + fixes.value.length)

async function poll(force = false) {
  if (!enabled.value || (!force && Date.now() - last < 60_000)) return
  last = Date.now()
  try { [items.value, fixes.value] = await Promise.all([emrApi.myReminders(), caseApi.mine()]) } catch { /* 下次再拉 */ }
}
function open(x: EmrReminder) {
  visible.value = false
  router.push({ path: '/emr/editor', query: { patientId: x.patientId, admissionId: x.admissionId, from: 'ipd', ...(x.item.docId ? { docId: x.item.docId } : {}) } })
}
function openFix(x: CaseMineRow) {
  visible.value = false
  if (x.category === 'FRONT_PAGE' && !x.documentId) router.push(`/emr/front-page/${x.admissionId}`)
  else router.push({ path: '/emr/editor', query: { patientId: x.patientId, admissionId: x.admissionId, from: 'ipd', ...(x.documentId ? { docId: x.documentId } : {}) } })
}
const where = (x: EmrReminder) => [x.wardName ? ln({ name: x.wardName, nameEn: x.wardNameEn ?? undefined }) : '', x.bedNo ? t('ipd.bedNoFmt', { no: x.bedNo }) : '']
  .filter(Boolean).join(' ')

// 换页面时顺便刷新（至少间隔 1 分钟），书写提交后回到住院医生站能看到最新数量
watch(() => route.fullPath, () => poll())
onMounted(() => { poll(true); timer = window.setInterval(() => poll(true), 300_000) })
onUnmounted(() => { if (timer) window.clearInterval(timer) })
</script>

<template>
  <el-popover v-if="enabled && count" v-model:visible="visible" trigger="click" placement="bottom-end" :width="480">
    <template #reference>
      <el-badge :value="count" :type="overdue || fixes.length ? 'danger' : 'warning'" class="due-badge">
        <el-button :type="overdue || fixes.length ? 'danger' : 'warning'" plain size="small" circle icon="Clock" data-test="emr-due" :title="t('emr.tl.reminderTitle')" />
      </el-badge>
    </template>
    <template v-if="fixes.length">
      <div class="due-head">{{ t('fqc.mineTitle', { n: fixes.length }) }}</div>
      <div class="due-list fix-list" data-test="emr-fix-list">
        <div v-for="x in fixes" :key="x.defectId" class="due" :data-test="`emr-fix-${x.itemCode}`" @click="openFix(x)">
          <div class="due-l1"><el-tag type="danger" size="small">{{ t('fqc.fix.PENDING') }}</el-tag>
            <b>{{ x.patientName }}</b> <span class="muted">{{ x.admissionNo }}</span></div>
          <div>{{ locale === 'en-US' && x.contentEn ? x.contentEn : x.content }}</div>
          <div v-if="x.docTitle || x.note" class="muted">{{ [x.docTitle, x.note].filter(Boolean).join(' · ') }}</div>
          <div v-if="x.verifyComment" class="muted">{{ t('fqc.verifyComment', { c: x.verifyComment }) }}</div>
        </div>
      </div>
    </template>
    <div v-if="items.length" class="due-head">{{ t('emr.tl.reminderTitle') }}
      <span class="muted">{{ t('emr.tl.reminderSummary', { o: overdue, s: items.length - overdue }) }}</span></div>
    <div v-if="items.length" class="due-list" data-test="emr-due-list">
      <div v-for="(x, k) in items" :key="k" class="due" @click="open(x)">
        <div class="due-l1"><el-tag :type="TL_TAG[x.item.state]" size="small" :effect="x.item.state === 'OVERDUE' ? 'dark' : 'light'">{{ tl.stateLabel(x.item.state) }}</el-tag>
          <b>{{ x.patientName }}</b> <span class="muted">{{ where(x) }}</span></div>
        <div>{{ tl.ruleName(x.item) }}</div>
        <div class="muted">{{ tl.detail(x.item) }}</div>
      </div>
    </div>
  </el-popover>
</template>

<style scoped>
.due-badge { margin-right: 12px; }
.fix-list { max-height: 240px; margin-bottom: 10px; }
.due-head { font-weight: 600; display: flex; justify-content: space-between; margin-bottom: 8px; }
.due-list { max-height: 420px; overflow: auto; display: flex; flex-direction: column; gap: 6px; }
.due { padding: 6px 8px; border-radius: 4px; background: var(--el-fill-color-lighter); cursor: pointer; line-height: 1.6; }
.due:hover { background: var(--el-fill-color); }
.due-l1 { display: flex; gap: 6px; align-items: center; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; font-weight: normal; }
</style>
