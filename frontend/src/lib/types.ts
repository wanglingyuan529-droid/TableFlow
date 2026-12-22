export const categories = ['A', 'B', 'C', 'D'] as const
export type Category = typeof categories[number]
export type TableStatus = 'AVAILABLE' | 'RESERVED' | 'OCCUPIED' | 'CLEANING' | 'DISABLED'
export type TicketStatus = 'WAITING' | 'CALLED' | 'DINING' | 'COMPLETED' | 'CANCELLED' | 'NO_SHOW'
export type Feature = 'WINDOW' | 'QUIET' | 'NEAR_ENTRANCE' | 'AWAY_FROM_ENTRANCE' | 'CHILD_CHAIR' | 'STROLLER_SPACE'

export interface DiningTable {
  code: string
  category: Category
  capacity: number
  area: string
  x: number
  y: number
  windowSide: boolean
  quiet: boolean
  nearEntrance: boolean
  childChair: boolean
  strollerSpace: boolean
  status: TableStatus
}

export interface TicketInput {
  partySize: number
  required: Feature[]
  preferred: Feature[]
  note: string
}

export interface ChangeInput extends TicketInput {
  confirmCategoryChange?: boolean
}

export interface TicketView extends TicketInput {
  id: string
  number: string
  businessDate: string
  category: Category
  status: TicketStatus
  createdAt: string
  calledAt: string | null
  holdUntil: string | null
  seatedAt: string | null
  departedAt: string | null
  tableCode: string | null
  tableCodes: string[]
  replacedBy: string | null
  aheadCount: number
}

export interface IssuedTicket {
  ticket: TicketView
  accessToken: string
}

export interface Board {
  tables: DiningTable[]
  tickets: TicketView[]
  recentNoShows: TicketView[]
  linkedTables: LinkedTables[]
  mergeGroups: MergeGroup[]
  serverTime: string
}

export interface CallView {
  callId: number
  number: string
  businessDate: string
  tableCode: string
  tableCodes: string[]
  calledAt: string
  holdUntil: string
}

export interface Screen {
  calls: CallView[]
  waitingCounts: Record<Category, number>
  serverTime: string
}

export interface TableOption {
  table: DiningTable
  eligible: boolean
  reasons: string[]
  firstEligibleNumber: string | null
  firstEligibleDate: string | null
  matchedPreferences: Feature[]
  unmetPreferences: Feature[]
}

export interface TableOptions {
  recommended: TableOption[]
  tables: TableOption[]
}

export interface LinkedTables {
  first: string
  second: string
}

export interface MergeGroup {
  id: string
  ticketId: string
  status: TableStatus
  tableCodes: string[]
}

export interface AppConfig {
  customerUrl: string | null
}

export const tableStatusLabel: Record<TableStatus, string> = {
  AVAILABLE: '空闲',
  RESERVED: '已保留',
  OCCUPIED: '用餐中',
  CLEANING: '待清台',
  DISABLED: '暂停使用',
}

export const ticketStatusLabel: Record<TicketStatus, string> = {
  WAITING: '候位中',
  CALLED: '已叫号',
  DINING: '用餐中',
  COMPLETED: '已完成',
  CANCELLED: '已取消',
  NO_SHOW: '已过号',
}

export const featureLabel: Record<Feature, string> = {
  WINDOW: '靠窗',
  QUIET: '安静',
  NEAR_ENTRANCE: '靠近入口',
  AWAY_FROM_ENTRANCE: '远离入口',
  CHILD_CHAIR: '儿童椅',
  STROLLER_SPACE: '婴儿车空间',
}

export const categoryLabel: Record<Category, string> = {
  A: '1–2 人',
  B: '3–4 人',
  C: '5–6 人',
  D: '7–10 人',
}

export function emptyTicketInput(): TicketInput {
  return { partySize: 2, required: [], preferred: [], note: '' }
}

export function ticketInput(ticket: TicketView): TicketInput {
  return {
    partySize: ticket.partySize,
    required: [...ticket.required],
    preferred: [...ticket.preferred],
    note: ticket.note,
  }
}
