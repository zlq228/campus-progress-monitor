<script setup lang="ts">
import { computed } from 'vue'
import { dashboard, platforms, connectionError, notice, refreshSummary, usePolling } from './shared'
import { time } from './api'
import { pollAllChecks } from './allPlatformChecks'
import { platformNeedsAttention, platformStatus } from './platformStatus'
usePolling(refreshSummary)
usePolling(pollAllChecks, 2000)
const attention = computed(() => platforms.value.filter(platformNeedsAttention))
const connectedCount = computed(() => platforms.value.filter(p => p.authState === 'VALID').length)
</script>

<template>
  <div class="shell">
    <aside class="site-sidebar">
      <RouterLink class="brand" to="/applications">
        <svg class="brand-mark" width="30" height="32" viewBox="0 0 30 32" fill="none" aria-hidden="true"><rect x="3" y="3" width="24" height="26" rx="6" stroke="currentColor" stroke-width="1.6"/><path d="M10 11h10M10 16h7M10 21h4" stroke="currentColor" stroke-width="1.6" stroke-linecap="round"/><circle cx="23" cy="24" r="6" fill="currentColor"/><path d="m20.5 24 1.6 1.5 3-3.2" stroke="white" stroke-width="1.4" stroke-linecap="round" stroke-linejoin="round"/></svg>
        <span>秋招进度<span class="brand-caption">我的求职工作台</span></span>
      </RouterLink>
      <nav aria-label="主导航">
        <RouterLink to="/applications"><svg viewBox="0 0 24 24" fill="none" aria-hidden="true"><rect x="4" y="4" width="16" height="16" rx="3"/><path d="M4 10h16M10 10v10"/></svg><span>监控中</span><span class="nav-number">{{ dashboard.monitoringCount }}</span></RouterLink>
        <RouterLink to="/events"><svg viewBox="0 0 24 24" fill="none" aria-hidden="true"><path d="M6 9a6 6 0 0 1 12 0v5l2 3H4l2-3V9ZM10 20h4"/></svg><span>通知</span><span v-if="dashboard.unreadCount" class="count">{{ dashboard.unreadCount }}</span></RouterLink>
        <RouterLink to="/platforms"><svg viewBox="0 0 24 24" fill="none" aria-hidden="true"><rect x="3" y="3" width="7" height="7" rx="1.5"/><rect x="14" y="3" width="7" height="7" rx="1.5"/><rect x="3" y="14" width="7" height="7" rx="1.5"/><rect x="14" y="14" width="7" height="7" rx="1.5"/></svg><span>平台管理</span><span v-if="attention.length" class="attention-dot" aria-label="有平台需要处理"></span></RouterLink>
      </nav>
      <div class="sidebar-note"><span class="local-indicator" :class="{ offline: connectionError }"></span><div><strong>{{ connectionError ? '本机服务连接中断' : '在这台电脑上运行' }}</strong><p>登录信息和投递记录保存在本机</p></div></div>
    </aside>
    <div class="workspace">
      <header class="workspace-bar"><span class="workspace-name">个人工作台</span><div class="workspace-status"><span class="connection-label"><span class="local-indicator" :class="{ offline: connectionError }"></span>{{ connectionError ? '连接中断' : `已连接 ${connectedCount} 个平台` }}</span><span class="check-interval">每小时自动检查</span></div></header>
      <main>
        <div v-if="connectionError" class="banner danger" role="alert">连接中断：{{ connectionError }}。已有内容是上次加载结果。<button class="text-button" @click="refreshSummary">重试</button></div>
        <div v-if="notice" class="banner" role="status">{{ notice }}<button class="text-button" aria-label="关闭提示" @click="notice = ''">关闭</button></div>
        <div v-for="p in attention" :key="p.id" class="banner warning"><span>{{ p.displayName }}：{{ platformStatus(p) }}。<template v-if="p.lastErrorMessage">{{ p.lastErrorMessage }}</template>最后成功：{{ time(p.lastSuccessAt) }}，已有进度保留。</span><RouterLink to="/platforms">处理</RouterLink></div>
        <RouterView />
      </main>
      <footer class="site-footer"><span>官网状态以最近读取为准</span><span>电脑休眠期间暂停检查</span></footer>
    </div>
  </div>
</template>
