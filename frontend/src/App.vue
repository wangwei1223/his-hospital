<script setup lang="ts">
import { computed, watchEffect } from 'vue'
import { useI18n } from 'vue-i18n'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import en from 'element-plus/es/locale/lang/en'
import dayjs from 'dayjs'
import 'dayjs/locale/zh-cn'

const { locale, t } = useI18n()
const elLocale = computed(() => (locale.value === 'en-US' ? en : zhCn))
watchEffect(() => {
  dayjs.locale(locale.value === 'en-US' ? 'en' : 'zh-cn')
  document.title = t('app.name')
})
</script>

<template>
  <el-config-provider :locale="elLocale" size="default">
    <router-view />
  </el-config-provider>
</template>
