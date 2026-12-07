<script setup lang="ts">
import { ref } from 'vue'
import { api, time, names, type LoginSession, type CheckRun } from '../api'
import { platforms, refreshSummary, usePolling, errorText, notice } from '../shared'
import { platformNeedsAttention, platformStatus } from '../platformStatus'
import { checkStatusLabel } from '../allPlatformChecks'
const busy = ref(''), login = ref<LoginSession | null>(null), task = ref<CheckRun | null>(null), error = ref('')
const activeLogin = () => login.value && ['OPENING', 'WAITING_USER', 'VERIFYING'].includes(login.value.status)
async function update() {
  await refreshSummary()
  try {
    if (activeLogin()) {
      login.value = await api<LoginSession>('/login-sessions/' + login.value!.id)
      if (login.value.status === 'SUCCEEDED' && login.value.checkRunId) task.value = await api<CheckRun>('/check-runs/' + login.value.checkRunId)
    } else if (!login.value) {
      const existing = platforms.value.find(p => p.activeLoginSessionId)
      if (existing) login.value = await api<LoginSession>('/login-sessions/' + existing.activeLoginSessionId)
    }
    const check = task.value && ['QUEUED', 'RUNNING'].includes(task.value.status) ? task.value.id : platforms.value.find(p => p.activeCheckRunId)?.activeCheckRunId
    if (check) task.value = await api<CheckRun>('/check-runs/' + check)
  } catch (e) { error.value = errorText(e) }
}
async function action(platform: string, kind: 'checks' | 'login-sessions') {
  busy.value = platform; error.value = ''
  try {
    if (kind === 'login-sessions') login.value = await api<LoginSession>('/platforms/' + platform + '/' + kind, 'POST')
    else { const accepted = await api<{ checkRunId: string }>('/platforms/' + platform + '/checks', 'POST'); task.value = await api<CheckRun>('/check-runs/' + accepted.checkRunId) }
    await refreshSummary()
  } catch (e) { error.value = errorText(e) } finally { busy.value = '' }
}
async function loginAction(kind: 'verify' | 'cancel') {
  if (!login.value) return
  busy.value = login.value.platformId; error.value = ''
  try { login.value = await api<LoginSession>('/login-sessions/' + login.value.id + '/' + kind, 'POST'); if (kind === 'cancel') notice.value = '本次登录已取消，已有浏览器登录信息保留。' }
  catch (e) { error.value = errorText(e) } finally { busy.value = '' }
}
usePolling(update, 2000)
</script>

<template>
  <section><div class="page-heading"><div><h1>平台管理</h1><p>连接你的招聘账号，集中查看进度。登录信息仅保存在本机。</p></div></div>
    <div v-if="error" class="banner danger" role="alert">{{ error }}</div>
    <div v-if="login" class="login-panel panel" aria-live="polite"><div><span class="small muted">{{ names[login.platformId] }}登录</span><h2>{{ login.status === 'SUCCEEDED' ? '登录已恢复' : login.status === 'CANCELLED' ? '本次登录已取消' : login.status === 'EXPIRED' ? '登录已超时' : '在官网窗口完成登录' }}</h2><p>{{ login.message }}</p></div><div class="actions"><button :disabled="!['WAITING_USER', 'EXPIRED'].includes(login.status) || !!busy" @click="loginAction('verify')">{{ login.status === 'VERIFYING' ? '正在验证' : login.status === 'EXPIRED' ? '继续验证' : '我已登录' }}</button><button v-if="activeLogin()" class="secondary" :disabled="!!busy" @click="loginAction('cancel')">取消本次登录</button><button v-else class="text-button" @click="login = null">收起</button></div></div>
    <div v-if="task" class="banner" role="status">最近检查：{{ checkStatusLabel(task) }}<span v-if="task.status === 'SUCCEEDED'">，官网返回 {{ task.observedCount }} 条，产生 {{ task.changedCount }} 条新变化。</span><span v-if="task.message">{{ task.message }}</span></div>
    <div class="platform-list panel"><article v-for="p in platforms" :key="p.id" class="platform-row"><div class="platform-title"><span :class="['platform-avatar', p.id]" aria-hidden="true">{{ p.displayName.slice(0, 1) }}</span><div><h2>{{ p.displayName }}</h2><span class="small muted">{{ p.availability === 'AVAILABLE' ? '已接入 · 每小时检查' : '尚未接入' }}</span></div></div><div class="platform-state"><strong :class="{ 'warning-text': platformNeedsAttention(p) }">{{ platformStatus(p) }}</strong><span v-if="platformNeedsAttention(p) && p.lastErrorMessage" class="subline warning-text">{{ p.lastErrorMessage }}</span><span class="subline muted">最后成功：{{ time(p.lastSuccessAt) }}</span><span v-if="p.nextCheckAt" class="small muted">下次计划：{{ time(p.nextCheckAt) }}</span></div><div class="actions"><button class="secondary" :disabled="p.availability !== 'AVAILABLE' || !!busy || !!p.activeCheckRunId || !!p.activeLoginSessionId" @click="action(p.id, 'login-sessions')">{{ p.lastErrorCode === 'VERIFICATION_REQUIRED' ? '打开官网验证' : p.authState === 'VALID' ? '重新登录' : '连接平台' }}</button><button :disabled="p.availability !== 'AVAILABLE' || !!busy || !!p.activeCheckRunId || !!p.activeLoginSessionId" @click="action(p.id, 'checks')">立即检查</button></div></article></div>
    <p class="footnote">验证码与密码直接在官网输入。专用浏览器保存会话，不能延长官网规定的登录期限。检查失败不会清空投递进度。</p>
  </section>
</template>
