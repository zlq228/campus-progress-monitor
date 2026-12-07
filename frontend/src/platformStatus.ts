import type { Platform } from './api'

export function platformNeedsAttention(platform: Platform) {
  return platform.availability === 'AVAILABLE' && (platform.authState === 'LOGIN_REQUIRED' || ['ERROR', 'PARTIAL'].includes(platform.checkHealth))
}

export function platformStatus(platform: Platform): string {
  if (platform.availability !== 'AVAILABLE') return '尚未接入'
  if (platform.activeLoginSessionId && platform.activeCheckRunId) return '正在验证登录并读取进度'
  if (platform.activeCheckRunId) return '正在读取投递进度'
  if (platform.activeLoginSessionId) return '等待完成登录验证'
  if (platform.lastErrorCode === 'VERIFICATION_REQUIRED') return '官网需要人工验证，自动检查已暂停'
  if (platform.authState === 'LOGIN_REQUIRED') return '需要重新登录'
  if (platform.checkHealth === 'ERROR') return platform.authState === 'VALID' ? '已登录，但投递读取失败' : '投递读取失败，登录状态待验证'
  if (platform.checkHealth === 'PARTIAL') return '已登录，部分投递未能读取'
  return platform.authState === 'VALID' ? '登录可用' : '首次使用，请登录'
}
