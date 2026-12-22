import type { AppConfig, Board, ChangeInput, DiningTable, IssuedTicket, Screen, TableOptions, TicketInput, TicketView } from './types'
import { syncServerClock } from './time'

export class ApiError extends Error {
  constructor(
    public status: number,
    public code: string,
    message: string,
    public details: Record<string, string> = {},
  ) {
    super(message)
    this.name = 'ApiError'
  }
}

export function newRequestKey() {
  const bytes = window.crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6] & 0x0f) | 0x40
  bytes[8] = (bytes[8] & 0x3f) | 0x80
  const hex = Array.from(bytes, byte => byte.toString(16).padStart(2, '0')).join('')
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`
}

type Method = 'GET' | 'POST' | 'PATCH'
export async function apiRequest<T>(path: string, method: Method = 'GET', body?: object, token?: string,
  requestKey?: string, cancel?: AbortSignal): Promise<T> {
  const headers = new Headers({ Accept: 'application/json' })
  if (body !== undefined) headers.set('Content-Type', 'application/json')
  if (token) headers.set('Authorization', `Bearer ${token}`)
  if (method !== 'GET') headers.set('Idempotency-Key', requestKey ?? newRequestKey())
  const started = Date.now()
  const paidAction = path === '/api/staff/statistics/analysis' || path === '/api/staff/ai/requirements'
  const timeout = paidAction ? 15_000 : 6_000
  const signal = () => cancel ? AbortSignal.any([AbortSignal.timeout(timeout), cancel]) : AbortSignal.timeout(timeout)

  let response: Response
  try {
    const options = {
      method, headers,
      body: body === undefined ? undefined : JSON.stringify(body),
    }
    try {
      response = await fetch(path, { ...options, signal: signal() })
    } catch (error) {
      if (method === 'GET' || !navigator.onLine || paidAction || cancel?.aborted) throw error
      // If the server committed before the response was lost, retry with the same key.
      response = await fetch(path, { ...options, signal: signal() })
    }
  } catch {
    throw new ApiError(0, 'NETWORK', '暂时无法连接服务，请检查网络后重试。')
  }

  const received = Date.now()
  const noContent = response.status === 204
  const data = noContent ? undefined : await response.json().catch(() => null)
  if (!response.ok || (!noContent && data === null)) {
    throw new ApiError(response.status, data?.code ?? 'HTTP_ERROR',
      data?.message ?? '服务暂时无法完成这项操作，请稍后重试。', data?.details)
  }
  const demoTime = response.headers.get('X-TableFlow-Time')
  const demoRate = response.headers.get('X-TableFlow-Clock-Rate')
  if (demoTime && demoRate !== null && Number.isFinite(Number(demoRate))) {
    syncServerClock(demoTime, started, received, false, Number(demoRate))
  } else if (typeof data?.serverTime === 'string') {
    syncServerClock(data.serverTime, started, received)
  } else {
    syncServerClock(response.headers.get('Date'), started, received, true)
  }
  return data as T
}

const request = apiRequest
const customerPath = (id: string) => `/api/tickets/${encodeURIComponent(id)}`
const staffPath = (id: string) => `/api/staff/tickets/${encodeURIComponent(id)}`
const mergeGroupPath = (id: string) => `/api/staff/merge-groups/${encodeURIComponent(id)}`

export const getBoard = () => request<Board>('/api/staff/board')
export const getScreen = () => request<Screen>('/api/screen')
export const getTracking = (id: string, accessToken?: string) => request<{ key: string }>(
  accessToken ? `/api/tickets/${encodeURIComponent(id)}/tracking` : `/api/staff/tickets/${encodeURIComponent(id)}/tracking`,
  'GET', undefined, accessToken,
)
export const getTicketProgress = (id: string, key: string) =>
  request<Pick<TicketView, 'number' | 'category' | 'status' | 'aheadCount' | 'tableCodes' | 'holdUntil'> & { serverTime: string }>(
    `/api/progress/${encodeURIComponent(id)}`, 'GET', undefined, key,
  )
export const getAppConfig = () => request<AppConfig>('/api/public-config')
export const getTicket = (id: string, token: string) => request<TicketView>(customerPath(id), 'GET', undefined, token)
export const getWaitEstimate = (id: string, token: string) =>
  request<{ minutesLow: number | null; minutesHigh: number | null; sampleCount: number }>(
    `${customerPath(id)}/estimate`, 'GET', undefined, token,
  )
export const getReplacement = (id: string, token: string) =>
  request<IssuedTicket>(`${customerPath(id)}/replacement`, 'GET', undefined, token)
export const issueTicket = (input: TicketInput, key?: string) => request<IssuedTicket>('/api/tickets', 'POST', input, undefined, key)
export const changeTicket = (id: string, token: string, input: ChangeInput, key?: string) =>
  request<IssuedTicket>(customerPath(id), 'PATCH', input, token, key)
export const cancelTicket = (id: string, token: string, key?: string) =>
  request<TicketView>(`${customerPath(id)}/cancel`, 'POST', undefined, token, key)

export const getStaffTicket = (id: string) => request<TicketView>(staffPath(id))
export const getTableOptions = (id: string) => request<TableOptions>(`${staffPath(id)}/table-options`)
export const staffIssue = (input: TicketInput) => request<IssuedTicket>('/api/staff/tickets', 'POST', input)
export const staffDirectSeat = (ticket: TicketInput, tableCode: string) =>
  request<IssuedTicket>('/api/staff/tickets/direct-seat', 'POST', { ticket, tableCode })
export const staffChange = (id: string, input: ChangeInput) => request<IssuedTicket>(staffPath(id), 'PATCH', input)
export const staffRequeue = (id: string) => request<IssuedTicket>(`${staffPath(id)}/requeue`, 'POST')
export const staffMergeAndCall = (id: string, tableCodes: string[]) =>
  request<TicketView>(`${staffPath(id)}/merge-call`, 'POST', { tableCodes })
export const staffSplitTables = (groupId: string, tableCodes: string[]) =>
  request<TicketView>(`${mergeGroupPath(groupId)}/split-tables`, 'POST', { tableCodes })
export const staffSplitAllTables = (groupId: string) =>
  request<void>(`${mergeGroupPath(groupId)}/split-all`, 'POST')
export const staffTicketAction = (id: string, action: 'call' | 'recall' | 'seat' | 'depart' | 'cancel' | 'move', tableCode?: string) =>
  request<TicketView>(`${staffPath(id)}/${action}`, 'POST', tableCode ? { tableCode } : undefined)
export const staffTableAction = (code: string, action: 'clean' | 'disable' | 'enable') =>
  request<DiningTable>(`/api/staff/tables/${encodeURIComponent(code)}/${action}`, 'POST')
