<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '@/stores/auth'
import { useEmgStore } from '@/stores/emg'
import { useLocaleName } from '@/composables/useLocaleName'
import { orgApi } from '@/api'
import type { Dept } from '@/api/types'

const { t } = useI18n()
const auth = useAuthStore()
const { ln } = useLocaleName()
const depts = ref<Dept[]>([])
const emg = useEmgStore()
// 应急服务器不提供科室接口（只同步了应急业务需要的数据）
onMounted(async () => { if (!emg.emergency) depts.value = await orgApi.depts({ activeOnly: false }) })
const scopeNames = computed(() =>
  depts.value.filter((d) => auth.me?.scopeDeptIds.includes(d.id!)).map((d) => ln(d)).join('、') || '—')
const shortcuts = computed(() => (auth.me?.menus ?? []).filter((m) => (emg.emergency ? m.code === 'emg:local' : m.code !== 'emg:local')).flatMap((m) => m.children))
</script>

<template>
  <div class="page">
    <div class="card">
      <h2 style="margin-top: 0">{{ t('home.welcome', { name: auth.me?.displayName }) }}</h2>
      <el-descriptions :column="1" border>
        <el-descriptions-item :label="t('home.roles')">
          <el-tag v-for="r in auth.me?.roleNames" :key="r.code" style="margin-right: 6px">{{ ln(r) }}</el-tag>
        </el-descriptions-item>
        <el-descriptions-item :label="t('home.scopes')">{{ scopeNames }}</el-descriptions-item>
      </el-descriptions>
      <h3>{{ t('home.quick') }}</h3>
      <div class="shortcuts">
        <router-link v-for="s in shortcuts" :key="s.code" :to="s.path!" class="shortcut">{{ ln(s) }}</router-link>
      </div>
    </div>
  </div>
</template>

<style scoped>
.shortcuts { display: flex; flex-wrap: wrap; gap: 12px; }
.shortcut { padding: 14px 20px; border: 1px solid #e3e7ee; border-radius: 6px; color: var(--his-primary); text-decoration: none; min-width: 120px; text-align: center; }
.shortcut:hover { background: #f0f5fc; }
</style>
