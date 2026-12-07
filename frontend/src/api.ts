export interface PageResult<T> { items: T[]; total: number; page: number; pageSize: number }
export interface Snapshot { rawStatus: string; recruitmentStatus: string; stage: string; round: string | null; arrangements: { startsAt?: string; location?: string; method?: string }[]; progressNodes?: { label: string; status: string; time?: string }[] }
export interface Application { id: string; platformId: string; company: string | null; position: string | null; rawStatus: string; recruitmentStatus: string; stage: string; monitoringStatus: string; verificationState: string; currentSnapshot: Snapshot; lastObservedAt: string; lastChangedAt: string | null; endedAt: string | null; unreadCount: number; detailUrl: string | null; recruitmentBatch: string | null }
export interface Platform { id: string; displayName: string; availability: string; enabled: boolean; authState: string; checkHealth: string; lastSuccessAt: string | null; nextCheckAt: string | null; activeCheckRunId: string | null; activeLoginSessionId: string | null; lastErrorCode: string | null; lastErrorMessage: string | null }
export interface CheckRun { id: string; status: string; attempt: number; observedCount: number; changedCount: number; message: string | null }
export interface LoginSession { id: string; platformId: string; status: string; message: string | null; checkRunId: string | null }
export interface ChangeEvent { id: string; platformId: string; applicationId: string | null; type: string; title: string; summary: string; before: Snapshot | null; after: Snapshot | null; occurredAt: string; readAt: string | null; deliveryStatus: string }
export interface Dashboard { monitoringCount: number; historyCount: number; offerCount: number; unreadCount: number; attentionPlatformCount: number }

export async function api<T>(path: string, method = 'GET', body?: unknown, signal?: AbortSignal): Promise<T> {
  const response = await fetch('/api/v1' + path, {
    method,
    headers: method === 'GET' ? {} : { 'Content-Type': 'application/json', 'X-Monitor-Request': '1' },
    body: method === 'GET' ? undefined : JSON.stringify(body ?? {}),
    signal: signal ?? AbortSignal.timeout(10000),
  })
  if (!response.ok) {
    const error = await response.json().catch(() => ({}))
    throw new Error(error.detail ?? `本机服务返回 ${response.status}，请稍后重试`)
  }
  return response.json() as Promise<T>
}
export function time(value: string | null | undefined): string {
  if (!value) return '尚无记录'
  return new Intl.DateTimeFormat('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hour12: false }).format(new Date(value))
}
export const names: Record<string, string> = { xiaohongshu: '小红书', alibaba: '阿里', kuaishou: '快手', huawei: '华为' }
export const stages: Record<string, string> = { SCREENING: '简历筛选', ASSESSMENT: '笔试 / 测评', INTERVIEW: '面试', OFFER: 'Offer', OTHER: '其他', UNKNOWN: '待核实' }
export const officialPages: Record<string, string> = {
  xiaohongshu: 'https://job.xiaohongshu.com/campus/record',
  alibaba: 'https://campus-talent.alibaba.com/personal/applications',
  kuaishou: 'https://campus.kuaishou.cn/recruit/campus/e/#/campus/my-apply',
  huawei: 'https://career.huawei.com/cn/personal-center?pageType=myApplication&recType=CR',
}
