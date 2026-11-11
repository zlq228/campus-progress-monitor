import { ref, onMounted, onUnmounted } from 'vue'
import { api, type Dashboard, type Platform } from './api'

export const dashboard = ref<Dashboard>({ monitoringCount: 0, historyCount: 0, offerCount: 0, unreadCount: 0, attentionPlatformCount: 0 })
export const platforms = ref<Platform[]>([])
export const connectionError = ref('')
export const notice = ref('')
export async function refreshSummary() {
  try {
    const [d, p] = await Promise.all([api<Dashboard>('/dashboard'), api<{ items: Platform[] }>('/platforms')])
    dashboard.value = d; platforms.value = p.items; connectionError.value = ''
  } catch (e) { connectionError.value = e instanceof Error ? e.message : '无法连接本机服务' }
}
export function usePolling(action: () => void | Promise<void>, interval = 15000) {
  let timer: ReturnType<typeof setInterval> | undefined
  const visible = () => { if (!document.hidden) void action() }
  onMounted(() => { void action(); timer = setInterval(visible, interval); document.addEventListener('visibilitychange', visible) })
  onUnmounted(() => { clearInterval(timer); document.removeEventListener('visibilitychange', visible) })
}
export function errorText(e: unknown) { return e instanceof Error ? e.message : '操作失败，请稍后重试' }
