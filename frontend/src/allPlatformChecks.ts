import { computed, reactive } from 'vue'
import { api, type CheckRun, type Platform } from './api'
import { errorText, refreshSummary } from './shared'

interface PlatformCheck {
  platformId: string
  name: string
  taskId?: string
  status: string
  message: string | null
  changedCount: number
  attempt: number
}
const activeStatuses = new Set(['SUBMITTING', 'QUEUED', 'RUNNING'])
export const allChecks = reactive({
  visible: false,
  submitting: false,
  items: [] as PlatformCheck[],
  error: '',
  pollError: '',
  revision: 0,
})
export const allChecksBusy = computed(() => allChecks.submitting || allChecks.items.some(item => activeStatuses.has(item.status)))
export const allChecksFinished = computed(() => allChecks.items.filter(item => !activeStatuses.has(item.status)).length)
export const allChecksSucceeded = computed(() => allChecks.items.filter(item => item.status === 'SUCCEEDED').length)
export const checkStatusLabels: Record<string, string> = {
  SUBMITTING: '正在提交', QUEUED: '等待检查', RUNNING: '正在读取官网', SUCCEEDED: '已更新',
  PARTIAL: '部分读取成功', LOGIN_REQUIRED: '需要重新登录', FAILED: '检查失败',
  INTERRUPTED: '检查已中断', NOT_STARTED: '未能开始检查',
}
export function checkStatusLabel(run: { status: string; attempt?: number }) {
  if (run.attempt && run.status === 'QUEUED') return '等待自动重试'
  if (run.attempt && run.status === 'RUNNING') return '正在重新读取官网'
  return checkStatusLabels[run.status] ?? run.status
}
let polling = false

export async function checkAllPlatforms() {
  if (allChecksBusy.value) return
  allChecks.visible = true; allChecks.submitting = true
  allChecks.error = ''; allChecks.pollError = ''; allChecks.items = []
  try {
    // Scope is independent of the list's current filters and includes platforms with no rows yet.
    const response = await api<{ items: Platform[] }>('/platforms')
    const targets = response.items.filter(platform => platform.enabled && platform.availability === 'AVAILABLE')
    allChecks.items = targets.map(platform => ({ platformId: platform.id, name: platform.displayName, status: 'SUBMITTING', message: null, changedCount: 0, attempt: 0 }))
    if (!targets.length) allChecks.error = '还没有可检查的平台，请先到平台管理连接平台。'
    await Promise.allSettled(allChecks.items.map(async item => {
      try {
        const accepted = await api<{ checkRunId: string; status: string }>('/platforms/' + item.platformId + '/checks', 'POST')
        item.taskId = accepted.checkRunId; item.status = accepted.status
      } catch (error) {
        // A timeout may occur after the server has accepted the task. Recover its active ID.
        try {
          const current = await api<{ items: Platform[] }>('/platforms')
          const active = current.items.find(platform => platform.id === item.platformId)?.activeCheckRunId
          if (active) { item.taskId = active; item.status = 'QUEUED'; return }
        } catch { /* Preserve the original submission error and keep other platforms running. */ }
        item.status = 'NOT_STARTED'; item.message = errorText(error)
      }
    }))
  } catch (error) { allChecks.error = errorText(error) }
  finally { allChecks.submitting = false; await refreshSummary(); await pollAllChecks() }
}

export async function pollAllChecks() {
  if (polling || allChecks.submitting) return
  const pending = allChecks.items.filter(item => item.taskId && activeStatuses.has(item.status))
  if (!pending.length) return
  polling = true
  let completed = false, unavailable = false
  try {
    await Promise.allSettled(pending.map(async item => {
      try {
        const run = await api<CheckRun>('/check-runs/' + item.taskId)
        item.status = run.status; item.message = run.message; item.changedCount = run.changedCount; item.attempt = run.attempt ?? 0
        if (!activeStatuses.has(run.status)) completed = true
      } catch { unavailable = true }
    }))
    allChecks.pollError = unavailable ? '暂时无法获取部分检查结果，恢复连接后会继续更新。' : ''
    if (completed) { allChecks.revision++; await refreshSummary() }
  } finally { polling = false }
}
