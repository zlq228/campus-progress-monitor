<script setup lang="ts">
import { ref, watch, onUnmounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api, time, officialPages, type PageResult, type ChangeEvent } from '../api'
import { refreshSummary, usePolling, errorText } from '../shared'
const route = useRoute(), router = useRouter()
const result = ref<PageResult<ChangeEvent>>({ items: [], page: 1, pageSize: 20, total: 0 }), error = ref(''), loaded = ref(false)
let serial = 0, cutoff = new Date().toISOString()
async function load() {
  const generation = ++serial
  try { const started = new Date().toISOString(); const data = await api<PageResult<ChangeEvent>>('/events?' + new URLSearchParams({ page: String(route.query.page ?? 1), unreadOnly: String(route.query.unreadOnly ?? false), ...(route.query.applicationId ? { applicationId: String(route.query.applicationId) } : {}) })); if (generation === serial) { result.value = data; cutoff = started; loaded.value = true; error.value = '' } }
  catch (e) { if (generation === serial) error.value = errorText(e) }
}
async function read(id?: string) { try { if (id) await api('/events/' + id + '/read', 'PUT'); else await api('/events/read-all', 'POST', { cutoff }); await Promise.all([load(), refreshSummary()]) } catch (e) { error.value = errorText(e) } }
watch(() => route.fullPath, load)
usePolling(load)
onUnmounted(() => { ++serial })
</script>
<template><section><div class="page-heading"><div><h1>变化通知</h1><p>新进展与检查异常都保存在这里。投递停止监控后，未读结果也不会消失。</p></div><button class="secondary" @click="read()">将已加载前的通知全部标为已读</button></div><div class="toolbar"><label class="check-label"><input type="checkbox" :checked="route.query.unreadOnly === 'true'" @change="router.replace({ query: { ...route.query, page: undefined, unreadOnly: ($event.target as HTMLInputElement).checked ? 'true' : undefined } })" />只看未读</label><button class="text-button" @click="load">刷新</button></div><div v-if="error" class="banner danger" role="alert">{{ error }}</div><div v-if="!loaded && !error" class="empty">正在加载通知…</div><div v-else-if="!result.items.length" class="empty panel"><h2>暂无{{ route.query.unreadOnly ? '未读' : '变化' }}通知</h2><p>第一次检查只建立基线，之后官网发生变化才会出现在这里。</p></div><div v-else class="panel event-list"><article v-for="e in result.items" :key="e.id" :class="['event-row', { unread: !e.readAt }]"><div class="event-main"><div class="event-meta"><span>{{ e.type === 'PLATFORM_ATTENTION' ? '检查需要处理' : e.type === 'APPLICATION_FAILED' ? '未通过' : e.type === 'APPLICATION_ENDED' ? '流程已结束' : e.type === 'OFFER_CHANGED' ? 'Offer 变化' : '投递变化' }}</span><time :datetime="e.occurredAt">{{ time(e.occurredAt) }}</time><span v-if="!e.readAt" class="new-dot">未读</span></div><h2>{{ e.title }}</h2><p>{{ e.summary }}</p><span class="small muted">桌面提醒：{{ ({ PENDING: '待发送', SENDING: '发送中', SENT: '系统已接受', RETRY: '等待重试', FAILED: '未发送成功，网页记录仍保留', DISABLED: '已关闭' } as Record<string, string>)[e.deliveryStatus] }}</span></div><div class="actions"><a v-if="e.applicationId && officialPages[e.platformId]" :href="officialPages[e.platformId]" target="_blank" rel="noopener noreferrer">前往官网</a><RouterLink v-else-if="!e.applicationId" to="/platforms">处理平台</RouterLink><button v-if="!e.readAt" class="secondary" @click="read(e.id)">标为已读</button></div></article></div><div v-if="result.total" class="pagination"><span>共 {{ result.total }} 条 · 第 {{ result.page }} 页</span><button class="secondary" :disabled="result.page <= 1" @click="router.replace({ query: { ...route.query, page: result.page - 1 } })">上一页</button><button class="secondary" :disabled="result.page * 20 >= result.total" @click="router.replace({ query: { ...route.query, page: result.page + 1 } })">下一页</button></div></section></template>
