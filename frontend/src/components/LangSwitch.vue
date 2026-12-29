<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { applyLocale, type AppLocale } from '@/i18n'
import { authApi } from '@/api'
import { useAuthStore } from '@/stores/auth'

const { t, locale } = useI18n()
const auth = useAuthStore()

function change(v: AppLocale) {
  applyLocale(v)
  if (auth.token) authApi.setLocale(v) // 记住用户偏好
}
</script>

<template>
  <el-dropdown trigger="click" @command="change">
    <span class="lang">
      <el-icon><ChatDotSquare /></el-icon>
      {{ locale === 'en-US' ? t('lang.en') : t('lang.zh') }}
    </span>
    <template #dropdown>
      <el-dropdown-menu>
        <el-dropdown-item command="zh-CN">中文</el-dropdown-item>
        <el-dropdown-item command="en-US">English</el-dropdown-item>
      </el-dropdown-menu>
    </template>
  </el-dropdown>
</template>

<style scoped>
.lang { display: inline-flex; align-items: center; gap: 4px; cursor: pointer; color: inherit; outline: none; }
</style>
