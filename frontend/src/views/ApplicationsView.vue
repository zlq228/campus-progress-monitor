<script setup lang="ts">
import { computed, ref, watch, nextTick, onMounted, onUnmounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api, time, names, stages, officialPages, type PageResult, type Application } from '../api'
import { dashboard, platforms, usePolling, errorText } from '../shared'
import { allChecks, allChecksBusy, allChecksFinished, allChecksSucceeded, checkAllPlatforms, checkStatusLabels } from '../allPlatformChecks'
const route = useRoute(), router = useRouter()
const result = ref<{ items: Application[]; total: number }>({ items: [], total: 0 })
const loading = ref(false), loaded = ref(false), error = ref(''), moreError = ref('')
const loadingMore = ref(false), visibleLimit = ref(20), expanded = ref(new Set<string>())
const sentinel = ref<HTMLElement | null>(null)
const hasMore = computed(() => result.value.items.length < result.value.total)
const q = ref(String(route.query.q ?? ''))
const criteria = computed(() => JSON.stringify([route.path, ...['q', 'platformId', 'stage', 'unreadOnly'].map(k => route.query[k] ?? '')]))
let serial = 0, controller: AbortController | undefined, debounce: ReturnType<typeof setTimeout> | undefined
let observer: IntersectionObserver | undefined, disposed = false
let pendingRefresh = false

// Always refresh the loaded prefix before extending it. This avoids skipped rows when
// newly changed records move to the top between offset-based requests.
async function fetchRows(limit: number, signal: AbortSignal) {
  const size = Math.min(limit, 100), items: Application[] = [], seen = new Set<string>()
  let total: number | undefined
  for (let page = 1; ; page++) {
    const params = new URLSearchParams({ monitoringStatus: 'MONITORING', page: String(page), pageSize: String(size) })
    for (const key of ['q', 'platformId', 'stage', 'unreadOnly']) if (route.query[key]) params.set(key, String(route.query[key]))
    const response = await api<PageResult<Application>>('/applications?' + params, 'GET', undefined, signal)
    if (total !== undefined && response.total !== total) throw new Error('记录正在更新，请重试加载。')
    total = response.total
    for (const row of response.items) {
      if (seen.has(row.id)) throw new Error('记录顺序已更新，请重试加载。')
      seen.add(row.id); items.push(row)
    }
    if (items.length >= Math.min(limit, total)) return { items: items.slice(0, limit), total }
    if (!response.items.length) throw new Error('未能读到后续记录，请重试加载。')
  }
}
async function load(mode: 'refresh' | 'more' | 'reset' = 'refresh') {
  if (disposed) return
  if (mode !== 'reset' && (loading.value || loadingMore.value)) {
    if (mode === 'refresh') pendingRefresh = true
    return
  }
  pendingRefresh = false
  if (mode === 'more' && (!hasMore.value || moreError.value)) return
  const generation = ++serial, target = mode === 'more' ? visibleLimit.value + 20 : visibleLimit.value
  controller?.abort(); const request = new AbortController(); controller = request
  const timer = setTimeout(() => request.abort(), 10000)
  if (mode === 'more') loadingMore.value = true
  else loading.value = true
  try {
    const response = await fetchRows(target, request.signal)
    if (generation === serial) {
      result.value = response; visibleLimit.value = target; loaded.value = true
      error.value = ''; moreError.value = ''
      const present = new Set(response.items.map(row => row.id))
      expanded.value = new Set([...expanded.value].filter(id => present.has(id)))
    }
  } catch (e) {
    if (generation === serial) {
      if (mode === 'more') moreError.value = errorText(e)
      else error.value = errorText(e)
    }
  } finally {
    clearTimeout(timer)
    if (generation === serial) {
      loading.value = false; loadingMore.value = false
      await nextTick()
      if (pendingRefresh) void load()
      else maybeLoadMore()
    }
  }
}
function maybeLoadMore() {
  if (disposed || !sentinel.value || !hasMore.value || loading.value || loadingMore.value || moreError.value || error.value) return
  const bounds = sentinel.value.getBoundingClientRect()
  if (bounds.top <= window.innerHeight + 240 && bounds.bottom >= 0) void load('more')
}
function retryMore() { moreError.value = ''; void load('more') }
function toggle(id: string) { const next = new Set(expanded.value); if (!next.delete(id)) next.add(id); expanded.value = next }
function filter(key: string, value: string) { void router.replace({ path: route.path, query: { ...route.query, [key]: value || undefined, page: undefined } }) }
function search() { clearTimeout(debounce); debounce = setTimeout(() => filter('q', q.value), 300) }
function check(p: string) { return platforms.value.find(x => x.id === p) }
watch(criteria, () => {
  q.value = String(route.query.q ?? ''); result.value = { items: [], total: 0 }; loaded.value = false
  visibleLimit.value = 20; expanded.value = new Set(); error.value = ''; moreError.value = ''
  loading.value = false; loadingMore.value = false; void load('reset')
})
watch(sentinel, (element, previous) => { if (previous) observer?.unobserve(previous); if (element) observer?.observe(element) }, { flush: 'post' })
watch(() => allChecks.revision, () => { void load() })
onMounted(() => {
  observer = new IntersectionObserver(maybeLoadMore, { rootMargin: '240px 0px' })
  if (sentinel.value) observer.observe(sentinel.value)
})
usePolling(() => load())
onUnmounted(() => { disposed = true; ++serial; controller?.abort(); observer?.disconnect(); clearTimeout(debounce) })
</script>

<template>
  <section>
    <div class="page-heading"><div><h1>监控中的投递</h1><p>各个平台的最新进度，放在一起看。</p></div><div class="heading-actions"><button :disabled="allChecksBusy" @click="checkAllPlatforms"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true"><path d="M20 7v5h-5M4 17v-5h5"/><path d="M6.1 7a7 7 0 0 1 11.6-1.4L20 8M4 16l2.3 2.4A7 7 0 0 0 17.9 17"/></svg>{{ allChecksBusy ? '正在检查所有平台' : '检查所有平台' }}</button><RouterLink class="button secondary" to="/platforms">管理平台</RouterLink></div></div>
    <div class="summary-line"><span class="summary-current"><span class="summary-dot"></span>正在跟进 <strong>{{ dashboard.monitoringCount }}</strong></span><span>已获 Offer <strong>{{ dashboard.offerCount }}</strong></span><RouterLink to="/events">未读变化 <strong>{{ dashboard.unreadCount }}</strong></RouterLink></div>
    <div v-if="allChecks.visible" class="all-checks-panel panel">
      <div class="all-checks-heading"><strong role="status" aria-live="polite">{{ allChecksBusy ? `正在检查官网，已完成 ${allChecksFinished}/${allChecks.items.length} 个平台` : allChecks.items.length ? `检查结束，${allChecksSucceeded}/${allChecks.items.length} 个平台更新成功` : '未能开始检查' }}</strong><button v-if="!allChecksBusy" class="text-button" @click="allChecks.visible = false">收起检查结果</button></div>
      <p v-if="allChecks.error" class="warning-text" role="alert">{{ allChecks.error }}</p>
      <p v-if="allChecks.pollError" class="warning-text" role="alert">{{ allChecks.pollError }}</p>
      <ul v-if="allChecks.items.length" class="all-checks-results"><li v-for="item in allChecks.items" :key="item.platformId" :class="{ 'check-needs-attention': ['PARTIAL', 'LOGIN_REQUIRED', 'FAILED', 'INTERRUPTED', 'NOT_STARTED'].includes(item.status) }"><span>{{ item.name }}</span><span>{{ checkStatusLabels[item.status] ?? item.status }}<template v-if="item.status === 'SUCCEEDED'">，{{ item.changedCount ? `${item.changedCount} 条变化` : '暂无新变化' }}</template></span><small v-if="item.message">{{ item.message }}</small></li></ul>
      <RouterLink v-if="allChecks.items.some(item => ['LOGIN_REQUIRED', 'NOT_STARTED'].includes(item.status))" class="all-checks-help" to="/platforms">前往平台管理处理</RouterLink>
    </div>
    <div class="toolbar">
      <label class="search-label"><svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true"><circle cx="10.5" cy="10.5" r="6.5"/><path d="m16 16 4.5 4.5"/></svg><span class="sr-only">搜索公司或岗位</span><input v-model="q" type="search" placeholder="搜索公司或岗位" maxlength="100" @input="search" /></label>
      <label><span class="sr-only">平台</span><select :value="route.query.platformId ?? ''" @change="filter('platformId', ($event.target as HTMLSelectElement).value)"><option value="">全部平台</option><option v-for="(name, id) in names" :key="id" :value="id">{{ name }}</option></select></label>
      <label><span class="sr-only">阶段</span><select :value="route.query.stage ?? ''" @change="filter('stage', ($event.target as HTMLSelectElement).value)"><option value="">全部阶段</option><option v-for="(name, id) in stages" :key="id" :value="id">{{ name }}</option></select></label>
      <label class="check-label"><input type="checkbox" :checked="route.query.unreadOnly === 'true'" @change="filter('unreadOnly', ($event.target as HTMLInputElement).checked ? 'true' : '')" />仅看未读</label>
      <button class="refresh-button" :disabled="loading" @click="load()"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true"><path d="M20 7v5h-5M4 17v-5h5"/><path d="M6.1 7a7 7 0 0 1 11.6-1.4L20 8M4 16l2.3 2.4A7 7 0 0 0 17.9 17"/></svg>刷新看板</button>
    </div>
    <div v-if="error" class="banner danger" role="alert">{{ error }}<button class="text-button" @click="load()">重试</button></div>
    <div v-if="!loaded && loading" class="empty">正在读取本机记录…</div>
    <div v-else-if="loaded && !result.items.length" class="empty panel"><h2>暂无符合条件的投递</h2><p>连接招聘平台后，正在进行的投递会显示在这里。已设置筛选时，也可以先清除筛选。</p><RouterLink class="button" to="/platforms">查看平台状态</RouterLink><button v-if="Object.keys(route.query).length" class="text-button" @click="router.replace({ path: route.path })">清除筛选</button></div>
    <div v-else-if="loaded" class="panel application-list">
      <table class="application-table">
        <caption class="sr-only">监控中的投递记录</caption>
        <colgroup><col class="company-column" /><col class="position-column" /><col class="status-column" /><col class="read-column" /><col class="link-column" /></colgroup>
        <thead><tr><th scope="col">公司</th><th scope="col">岗位</th><th scope="col">最新状态</th><th scope="col">状态读取时间</th><th scope="col">官网链接</th></tr></thead>
        <tbody>
          <template v-for="a in result.items" :key="a.id">
            <tr :class="['application-card', { 'is-expanded': expanded.has(a.id) }]">
              <td data-label="公司" class="company-cell">
                <button class="application-toggle" :aria-expanded="expanded.has(a.id)" :aria-controls="'extra-' + a.id" :aria-label="(expanded.has(a.id) ? '收起' : '展开') + (a.company ?? names[a.platformId]) + '投递详情'" @click="toggle(a.id)">
                  <span :class="['company-avatar', a.platformId]" aria-hidden="true">{{ (a.company ?? names[a.platformId] ?? '企').slice(0, 1) }}</span><span class="company-name"><strong>{{ a.company ?? names[a.platformId] }}</strong>
                  <span class="disclosure-toggle">{{ expanded.has(a.id) ? '收起' : '展开' }}<svg class="disclosure-chevron" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true"><path d="m6 9 6 6 6-6" /></svg></span></span>
                </button>
              </td>
              <td data-label="岗位" class="application-position">{{ a.position ?? '官网未提供岗位名称' }}</td>
              <td data-label="最新状态" class="application-progress">
                <span :class="['status-tag', a.recruitmentStatus === 'FAILED' ? 'failed' : a.recruitmentStatus === 'OFFERED' ? 'offered' : '']">{{ a.rawStatus }}</span>
                <span v-if="a.unreadCount" class="new-dot">{{ a.unreadCount }} 条未读</span>
                <span v-if="a.verificationState !== 'CURRENT'" class="subline warning-text">{{ a.verificationState === 'MISSING' ? '本次未找到，保留上次状态' : '已读取，阶段暂未归类' }}</span>
              </td>
              <td data-label="状态读取时间" class="application-read-time"><time :datetime="a.lastObservedAt" :title="a.lastObservedAt">{{ time(a.lastObservedAt) }}</time></td>
              <td data-label="官网链接" class="application-link-cell">
                <a v-if="officialPages[a.platformId]" class="official-link" :href="officialPages[a.platformId]" target="_blank" rel="noopener noreferrer">前往官网<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true"><path d="M14 3h7v7M21 3 10 14M10 3H4a1 1 0 0 0-1 1v16a1 1 0 0 0 1 1h16a1 1 0 0 0 1-1v-6" /></svg></a>
                <span v-else class="muted">暂无官网入口</span>
              </td>
            </tr>
            <tr v-show="expanded.has(a.id)" :id="'extra-' + a.id" class="application-extra-row">
              <td colspan="5"><div class="application-extra">
                <dl class="application-facts">
                  <div><dt>招聘批次</dt><dd>{{ a.recruitmentBatch || '官网未提供' }}</dd></div>
                  <div><dt>最近进度变化</dt><dd :title="a.lastChangedAt ?? ''">{{ a.lastChangedAt ? time(a.lastChangedAt) : '尚无新变化' }}</dd></div>
                  <div><dt>检查情况</dt><dd><span v-if="check(a.platformId)?.authState === 'LOGIN_REQUIRED'" class="warning-text">需要重新登录</span><span v-else-if="['ERROR', 'PARTIAL'].includes(check(a.platformId)?.checkHealth ?? '')" class="warning-text">最近检查异常</span><span v-else>上次已读取</span></dd></div>
                </dl>
                <p v-if="a.verificationState !== 'CURRENT'" class="small warning-text">{{ a.verificationState === 'MISSING' ? '保留上次读取的进度，记录缺失不代表未通过。' : '已成功读取官网原始状态；当前阶段尚未归类，不影响继续监控。' }}</p>
                <RouterLink v-if="a.unreadCount" class="application-notice-link" :to="{ path: '/events', query: { applicationId: a.id, unreadOnly: 'true' } }">查看 {{ a.unreadCount }} 条未读通知</RouterLink>
              </div></td>
            </tr>
          </template>
        </tbody>
      </table>
    </div>
    <div v-if="loaded && result.total" ref="sentinel" class="list-loading" role="status" aria-live="polite">
      <template v-if="moreError"><span>{{ moreError }}</span><button class="text-button" @click="retryMore">重试加载</button></template>
      <span v-else-if="loadingMore">正在加载更多投递…</span>
      <span v-else-if="hasMore">继续下拉查看更多投递</span>
      <span v-else>共 {{ result.total }} 条，已全部显示</span>
    </div>
  </section>
</template>
