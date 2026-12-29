<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { ElMessageBox } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import { useEmgStore } from '@/stores/emg'
import { useLocaleName } from '@/composables/useLocaleName'
import { orgApi } from '@/api'
import type { Institution } from '@/api/types'
import LangSwitch from '@/components/LangSwitch.vue'
import AgentDialog from '@/components/AgentDialog.vue'
import CriticalAlert from '@/components/CriticalAlert.vue'
import EmrDueAlert from '@/components/EmrDueAlert.vue'
import NurseDueAlert from '@/components/NurseDueAlert.vue'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const { t } = useI18n()
const { ln } = useLocaleName()
const collapsed = ref(false)
const inst = ref<Institution | null>(null)
const agentDlg = ref<InstanceType<typeof AgentDialog>>()
const emg = useEmgStore()
onMounted(async () => { inst.value = await orgApi.institution() })

// 应急服务器只显示"应急业务"菜单；主系统不显示它（权限仍保留在角色上，随快照同步到应急服务器）
const menus = computed(() => (auth.me?.menus ?? []).filter((m) => (emg.emergency ? m.code === 'emg:local' : m.code !== 'emg:local')))
const title = computed(() => (route.meta.title ? t(route.meta.title) : ''))

async function logout() {
  await ElMessageBox.confirm(t('layout.logoutConfirm'), t('common.confirmTitle'), { type: 'warning' })
  await auth.logout()
  router.push('/login')
}
</script>

<template>
  <el-container class="shell">
    <el-aside :width="collapsed ? '64px' : '220px'" class="aside">
      <div class="brand">
        <el-icon size="22"><FirstAidKit /></el-icon>
        <span v-if="!collapsed">{{ inst ? ln(inst) : t('app.shortName') }}</span>
      </div>
      <el-menu :default-active="route.path" router :collapse="collapsed" background-color="transparent"
               text-color="#c9d3e3" active-text-color="#ffffff" class="menu">
        <el-menu-item v-if="!emg.emergency" index="/home">
          <el-icon><HomeFilled /></el-icon>
          <template #title>{{ t('layout.home') }}</template>
        </el-menu-item>
        <el-sub-menu v-for="m in menus" :key="m.code" :index="m.code">
          <template #title>
            <el-icon><component :is="m.icon || 'Menu'" /></el-icon>
            <span>{{ ln(m) }}</span>
          </template>
          <el-menu-item v-for="c in m.children" :key="c.code" :index="c.path!">{{ ln(c) }}</el-menu-item>
        </el-sub-menu>
      </el-menu>
    </el-aside>
    <el-container>
      <el-header class="header">
        <el-icon class="toggle" @click="collapsed = !collapsed"><Fold v-if="!collapsed" /><Expand v-else /></el-icon>
        <span class="title">{{ title }}</span>
        <span class="spacer" />
        <EmrDueAlert />
        <NurseDueAlert />
        <CriticalAlert />
        <LangSwitch />
        <el-dropdown trigger="click">
          <span class="user"><el-icon><UserFilled /></el-icon>{{ auth.me?.displayName }}</span>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item @click="router.push('/change-password')">{{ t('layout.changePassword') }}</el-dropdown-item>
              <el-dropdown-item data-test="menu-mfa" @click="router.push('/mfa')">{{ t('mfa.title') }}</el-dropdown-item>
              <el-dropdown-item @click="agentDlg?.open()">{{ t('agent.title') }}</el-dropdown-item>
              <el-dropdown-item divided @click="logout">{{ t('layout.logout') }}</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </el-header>
      <div v-if="emg.emergency" class="emg-banner">
        <el-icon><WarningFilled /></el-icon>{{ t('emg.banner', { code: emg.serverCode ?? '' }) }}
      </div>
      <el-main class="main"><router-view /></el-main>
      <AgentDialog ref="agentDlg" />
    </el-container>
  </el-container>
</template>

<style scoped>
.shell { height: 100%; }
.aside { background: var(--his-sidebar); transition: width 0.2s; overflow-x: hidden; }
.brand { height: 56px; display: flex; align-items: center; gap: 8px; padding: 0 20px; color: #fff; font-weight: 600; white-space: nowrap; }
.menu { border-right: none; }
.menu :deep(.el-menu-item.is-active) { background: rgba(255, 255, 255, 0.12); }
.header { height: 56px; display: flex; align-items: center; gap: 16px; background: #fff; border-bottom: 1px solid #e6e8eb; }
.toggle { cursor: pointer; font-size: 18px; }
.title { font-size: 16px; font-weight: 600; }
.spacer { flex: 1; }
.user { display: inline-flex; align-items: center; gap: 4px; cursor: pointer; outline: none; }
.main { padding: 0; }
.emg-banner { display: flex; align-items: center; gap: 6px; padding: 6px 16px; background: #fdf0e6; color: #a8530c; font-size: 13px; border-bottom: 1px solid #f3d3b5; }
</style>
