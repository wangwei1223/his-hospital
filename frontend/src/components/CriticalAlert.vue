<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
import { ElMessage, ElNotification } from 'element-plus'
import { criticalApi } from '@/api'
import type { CriticalVO } from '@/api/types'
import { useAuthStore } from '@/stores/auth'
import { useFormat } from '@/composables/useFormat'
import { useLocaleName } from '@/composables/useLocaleName'

/**
 * 危急值提醒（EXM-04）：有 exam:critical 权限的用户每 30 秒拉取一次「我的危急值」。
 * 开单医生须填写处置措施确认；病区护士确认已知晓；超时未处理的推给科主任并标红。出现新条目时自动弹窗。
 */
const { t, locale } = useI18n()
const router = useRouter()
const auth = useAuthStore()
const { dateTime } = useFormat()
const { ln } = useLocaleName()

const items = ref<CriticalVO[]>([])
const visible = ref(false)
const measures = reactive<Record<string, string>>({})
const busy = ref('')
const seen = new Set<string>()
let timer: number | undefined

const enabled = computed(() => auth.has('exam:critical'))
const urgent = computed(() => items.value.some((x) => x.overdue || x.role === 'DIRECTOR'))

async function poll() {
  if (!enabled.value) return
  try {
    const list = await criticalApi.mine()
    const fresh = list.filter((x) => !seen.has(x.id + (x.overdue ? ':o' : '')))
    list.forEach((x) => seen.add(x.id + (x.overdue ? ':o' : '')))
    items.value = list
    if (fresh.length && !visible.value) {
      visible.value = true
      ElNotification({ title: t('crit.newTitle'), message: t('crit.newMsg', { n: fresh.length }), type: 'error', duration: 8000 })
    }
    if (!list.length) visible.value = false
  } catch { /* 下次再拉 */ }
}

const itemsText = (x: CriticalVO) => (locale.value === 'en-US' && x.itemsEn ? x.itemsEn : x.items)
const where = (x: CriticalVO) => x.visitType === 'IPD'
  ? [x.wardName ? ln({ name: x.wardName, nameEn: x.wardNameEn ?? undefined }) : '', x.bedNo ? t('ipd.bedNoFmt', { no: x.bedNo }) : '', x.admissionNo].filter(Boolean).join(' · ')
  : [x.deptName ? ln({ name: x.deptName, nameEn: x.deptNameEn ?? undefined }) : '', t('crit.opd')].filter(Boolean).join(' · ')

async function handle(x: CriticalVO) {
  const m = measures[x.id]?.trim()
  if (!m) { ElMessage.warning(t('crit.measureRequired')); return }
  busy.value = x.id
  try {
    await criticalApi.handle(x.id, m)
    ElMessage.success(t('crit.handled'))
    delete measures[x.id]
    await poll()
  } finally { busy.value = '' }
}
async function read(x: CriticalVO) {
  busy.value = x.id
  try {
    await criticalApi.read(x.id)
    ElMessage.success(t('crit.readOk'))
    await poll()
  } finally { busy.value = '' }
}
function goList() { visible.value = false; router.push('/exam/critical') }

onMounted(() => { poll(); timer = window.setInterval(poll, 30000) })
onUnmounted(() => { if (timer) window.clearInterval(timer) })
</script>

<template>
  <template v-if="enabled">
    <el-badge :value="items.length" :hidden="!items.length" :type="urgent ? 'danger' : 'warning'" class="crit-bell">
      <el-button :type="items.length ? 'danger' : 'default'" :plain="!urgent" size="small" circle icon="Bell" data-test="critical-bell"
                 :title="t('crit.title')" @click="items.length ? (visible = true) : goList()" />
    </el-badge>
    <el-dialog v-model="visible" :title="t('crit.dialogTitle', { n: items.length })" width="760px" append-to-body class="crit-dlg" data-test="critical-dialog">
      <div v-for="x in items" :key="x.id" class="crit" :class="{ red: x.overdue || x.role === 'DIRECTOR' }" :data-test="`critical-${x.reqNo}`">
        <div class="head">
          <el-tag size="small" effect="dark" :type="x.role === 'DIRECTOR' ? 'danger' : x.role === 'NURSE' ? 'warning' : 'primary'">{{ t(`enums.criticalRole.${x.role}`) }}</el-tag>
          <b class="name">{{ x.patientName }}</b>
          <span class="hint">{{ where(x) }}</span>
          <span class="grow" />
          <span :class="x.overdue ? 'over' : 'hint'">{{ x.overdue ? t('crit.overdueN', { n: x.waitMinutes }) : t('crit.waitN', { n: x.waitMinutes }) }}</span>
        </div>
        <div class="items">{{ itemsText(x) }}</div>
        <div class="hint">{{ t('crit.reqNo') }} {{ x.reqNo }} · {{ t('crit.doctor') }} {{ x.doctorName }} · {{ t('crit.reportedAt') }} {{ dateTime(x.reportedAt).slice(5, 16) }}
          <template v-if="x.nurseReadName"> · {{ t('crit.nurseRead', { name: x.nurseReadName }) }}</template></div>
        <div class="act">
          <template v-if="x.role === 'NURSE'">
            <span class="hint">{{ t('crit.nurseHint') }}</span><span class="grow" />
            <el-button type="warning" size="small" :loading="busy === x.id" data-test="critical-read" @click="read(x)">{{ t('crit.read') }}</el-button>
          </template>
          <template v-else>
            <el-input v-model="measures[x.id]" size="small" maxlength="500" :placeholder="t('crit.measurePh')" data-test="critical-measure" />
            <el-button type="danger" size="small" :loading="busy === x.id" data-test="critical-handle" @click="handle(x)">{{ t('crit.handle') }}</el-button>
          </template>
        </div>
      </div>
      <template #footer>
        <el-button v-if="auth.has('exam:critical')" link type="primary" @click="goList">{{ t('crit.viewAll') }}</el-button>
        <el-button @click="visible = false">{{ t('crit.later') }}</el-button>
      </template>
    </el-dialog>
  </template>
</template>

<style scoped>
.crit-bell { margin-right: 4px; }
.crit { border: 1px solid var(--el-color-warning-light-5); border-left: 4px solid var(--el-color-warning); border-radius: 6px; padding: 10px; margin-bottom: 10px; }
.crit.red { border-color: var(--el-color-danger-light-5); border-left-color: var(--el-color-danger); background: var(--el-color-danger-light-9); }
.head, .act { display: flex; gap: 8px; align-items: center; }
.act { margin-top: 8px; }
.grow { flex: 1; }
.name { font-size: 15px; }
.items { margin: 6px 0; font-size: 15px; font-weight: 600; color: var(--el-color-danger); }
.over { color: var(--el-color-danger); font-weight: 600; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; }
</style>
