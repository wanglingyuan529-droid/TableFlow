<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import {
  Armchair, ArrowDownRight, ArrowRight, BellRing, Check, ChevronRight,
  CirclePause, Clock3, ClipboardList, LayoutGrid, List, Monitor, Plus, RotateCw, Smartphone,
  Soup, Sparkles, Unlink2, UsersRound, Utensils, X,
} from 'lucide-vue-next'
import RestaurantMap from '../components/RestaurantMap.vue'
import TicketQr from '../components/TicketQr.vue'
import PartyFields from '../components/PartyFields.vue'
import RequirementsAssistant from '../components/RequirementsAssistant.vue'
import {
  ApiError, getBoard, getStaffTicket, getTableOptions, staffChange, staffDirectSeat,
  staffIssue, staffMergeAndCall, staffRequeue, staffSplitAllTables, staffSplitTables, staffTableAction, staffTicketAction,
} from '../lib/api'
import { useRealtime } from '../lib/realtime'
import { businessDate, formatDuration, formatTime, useDemoClock, useNow } from '../lib/time'
import {
  categories, categoryLabel, emptyTicketInput, featureLabel, tableStatusLabel,
  ticketInput, ticketStatusLabel,
} from '../lib/types'
import type { Board, Category, DiningTable, Feature, TableOptions, TableStatus, TicketInput, TicketView } from '../lib/types'

type TicketAction = 'call' | 'seat' | 'recall' | 'depart'
type TableAction = 'clean' | 'enable' | 'disable'
type DialogMode = 'issue' | 'direct' | 'edit' | 'cancel'
type QueueTab = 'waiting' | 'called' | 'noShow'
type PlacementAction = 'seat' | 'move'
type SplitAction = 'partial' | 'all'

const statusCards = [
  { status: 'AVAILABLE', icon: Armchair },
  { status: 'RESERVED', icon: BellRing },
  { status: 'OCCUPIED', icon: Utensils },
  { status: 'CLEANING', icon: Sparkles },
  { status: 'DISABLED', icon: CirclePause },
] as const satisfies readonly { status: TableStatus; icon: object }[]

const board = ref<Board | null>(null)
const loadError = ref('')
const options = ref<TableOptions | null>(null)
const optionsError = ref('')
const selectedId = ref<string | null>(null)
const selectedCode = ref<string | null>(null)
const archivedTicket = ref<TicketView | null>(null)
const category = ref<Category | 'ALL'>('ALL')
const queueTab = ref<QueueTab>('waiting')
const mapMode = ref<'map' | 'list'>('map')
const feedback = ref<{ text: string; error: boolean } | null>(null)
const actionPending = ref(false)
const draggingTicket = ref(false)
const movingTicket = ref(false)
const mergeMode = ref(false)
const mergeCodes = ref<string[]>([])
let optionsRequest = 0

const storeNow = useNow()
const demoMode = useDemoClock()
const day = computed(() => businessDate(storeNow.value))
const dateLabel = computed(() => new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai', month: 'long', day: 'numeric', weekday: 'long',
}).format(storeNow.value))

const tables = computed(() => board.value?.tables ?? [])
const mergeCapacity = computed(() => tables.value.reduce((sum, table) =>
  mergeCodes.value.includes(table.code) ? sum + table.capacity : sum, 0))
const tickets = computed(() => board.value?.tickets ?? [])
const waiting = computed(() => tickets.value.filter(ticket => ticket.status === 'WAITING'))
const called = computed(() => tickets.value.filter(ticket => ticket.status === 'CALLED'))
const noShows = computed(() => board.value?.recentNoShows ?? [])
const counts = computed(() => Object.fromEntries(statusCards.map(({ status }) =>
  [status, tables.value.filter(table => table.status === status).length])) as Record<TableStatus, number>)
const totalSeats = computed(() => tables.value.reduce((sum, table) => sum + table.capacity, 0))
const selectedTable = computed(() => tables.value.find(table => table.code === selectedCode.value))
const tableOwner = computed(() => selectedCode.value ? ownerOf(selectedCode.value) : undefined)
const selectedTicket = computed(() => tickets.value.find(ticket => ticket.id === selectedId.value)
  ?? noShows.value.find(ticket => ticket.id === selectedId.value)
  ?? (archivedTicket.value?.id === selectedId.value ? archivedTicket.value : null))
const selectedMergeGroup = computed(() => board.value?.mergeGroups.find(group =>
  selectedTable.value && group.tableCodes.includes(selectedTable.value.code)))
const canPartiallySplit = computed(() => selectedMergeGroup.value?.status === 'OCCUPIED' &&
  selectedMergeGroup.value.ticketId === selectedTicket.value?.id)
const canSplitAll = computed(() => canPartiallySplit.value || selectedMergeGroup.value?.status === 'CLEANING')
const selectedOption = computed(() => options.value?.tables.find(option => option.table.code === selectedCode.value))
const recommendations = computed(() => options.value?.recommended ?? [])
const recommendedCodes = computed(() => recommendations.value.map(option => option.table.code))
const dropTargets = computed(() => draggingTicket.value
  ? options.value?.tables.filter(option => option.eligible).map(option => option.table.code) ?? []
  : null)
const linksOnMap = computed(() => {
  const links = board.value?.linkedTables ?? []
  const [first, ...others] = mergeCodes.value
  return first ? [...links, ...others.map(second => ({ first, second }))] : links
})
const mergeTicket = computed(() => waiting.value.find(ticket => ticket.id === selectedId.value))
const canMerge = computed(() => mergeCodes.value.length >= 2 && !!mergeTicket.value &&
  mergeCapacity.value >= mergeTicket.value.partySize)
const visibleTickets = computed(() => {
  if (queueTab.value === 'called') return called.value
  if (queueTab.value === 'noShow') return noShows.value
  return waiting.value.filter(ticket => category.value === 'ALL' || ticket.category === category.value)
})
const aheadOfQueue = computed(() => waiting.value.find(ticket =>
  category.value === 'ALL' || ticket.category === category.value))
const secondsLeft = computed(() => selectedTicket.value?.holdUntil
  ? Math.max(0, Math.ceil((Date.parse(selectedTicket.value.holdUntil) - storeNow.value) / 1000))
  : 0)
const countdown = computed(() =>
  String(Math.floor(secondsLeft.value / 60)).padStart(2, '0') + ':' +
  String(secondsLeft.value % 60).padStart(2, '0'))
const diningTime = computed(() => selectedTicket.value?.seatedAt
  ? formatDuration(Math.max(0, Math.floor((storeNow.value - Date.parse(selectedTicket.value.seatedAt)) / 1000)))
  : '')

function errorText(error: unknown) {
  return error instanceof Error ? error.message : '操作未完成，请重试。'
}

async function refreshOptions(id: string) {
  const request = ++optionsRequest
  optionsError.value = ''
  try {
    const next = await getTableOptions(id)
    if (request === optionsRequest && selectedId.value === id) options.value = next
  } catch (error) {
    if (request === optionsRequest && selectedId.value === id) {
      options.value = null
      optionsError.value = errorText(error)
    }
  }
}

async function refresh() {
  try {
    const next = await getBoard()
    const previous = selectedTicket.value
    board.value = next
    if (mergeMode.value) {
      const available = new Set(next.tables.filter(table => table.status === 'AVAILABLE').map(table => table.code))
      const selection = mergeCodes.value.filter(code => available.has(code))
      if (selection.length !== mergeCodes.value.length) {
        mergeCodes.value = selection
        feedback.value = { text: '部分餐桌的状态已变化，已从合桌选择中移除。', error: true }
      }
    }
    loadError.value = ''
    const id = selectedId.value
    if (!id) return
    let current = next.tickets.find(ticket => ticket.id === id)
      ?? next.recentNoShows?.find(ticket => ticket.id === id)
    if (!current) {
      current = await getStaffTicket(id)
      if (selectedId.value !== id) return
      archivedTicket.value = current
    }
    if (current.status === 'DINING') {
      if (movingTicket.value && previous?.tableCode !== current.tableCode) cancelMove()
      if (!movingTicket.value && !current.tableCodes.includes(selectedCode.value ?? '')) {
        selectedCode.value = current.tableCode
      }
    }
    if (current.status === 'WAITING' || (current.status === 'DINING' && movingTicket.value)) await refreshOptions(id)
    else {
      if (previous?.status !== current.status && current.tableCode) selectedCode.value = current.tableCode
      ++optionsRequest
      options.value = null
      optionsError.value = ''
      movingTicket.value = false
    }
  } catch (error) {
    loadError.value = errorText(error)
  }
}

const { status: connection, refreshNow } = useRealtime(refresh)

const connectionLabel = computed(() => ({ connecting: '正在连接', live: '实时连接', offline: '连接已断' })[connection.value])

function clearTicket() {
  selectedId.value = null
  archivedTicket.value = null
  options.value = null
  optionsError.value = ''
  movingTicket.value = false
  ++optionsRequest
}

function chooseTicket(ticket: TicketView) {
  clearTicket()
  selectedId.value = ticket.id
  archivedTicket.value = ticket
  selectedCode.value = ticket.status === 'CALLED' || ticket.status === 'DINING' ? ticket.tableCode : null
  if (ticket.status === 'WAITING') void refreshOptions(ticket.id)
}

function ownerOf(code: string) {
  return tickets.value.find(ticket => (ticket.tableCodes?.includes(code) || ticket.tableCode === code) &&
    (ticket.status === 'CALLED' || ticket.status === 'DINING'))
}

function chooseTable(code: string) {
  if (mergeMode.value) {
    if (actionPending.value || !tables.value.some(table => table.code === code && table.status === 'AVAILABLE')) return
    mergeCodes.value = mergeCodes.value.includes(code)
      ? mergeCodes.value.filter(selected => selected !== code)
      : [...mergeCodes.value, code]
    return
  }
  const owner = ownerOf(code)
  if (selectedTicket.value?.status === 'WAITING' || movingTicket.value) {
    selectedCode.value = code
    return
  }
  if (owner && owner.id !== selectedId.value) chooseTicket(owner)
  else if (!owner) clearTicket()
  selectedCode.value = code
}

function tableLabel(ticket: TicketView) {
  return ticket.tableCodes?.length ? ticket.tableCodes.join(' + ') : ticket.tableCode
}

function startDrag(event: DragEvent, ticket: TicketView) {
  if (mergeMode.value || ticket.status !== 'WAITING' || actionPending.value || !event.dataTransfer) {
    event.preventDefault()
    return
  }
  if (selectedId.value !== ticket.id) chooseTicket(ticket)
  draggingTicket.value = true
  event.dataTransfer.effectAllowed = 'move'
  event.dataTransfer.setData('text/plain', ticket.number)
}

function dropOnTable(code: string) {
  if (!draggingTicket.value || !dropTargets.value?.includes(code)) return
  draggingTicket.value = false
  selectedCode.value = code
  void openPlacement('seat', code)
}

function allowListDrop(event: DragEvent, code: string) {
  if (!dropTargets.value?.includes(code) || !event.dataTransfer) return
  event.preventDefault()
  event.dataTransfer.dropEffect = 'move'
}

function startMove() {
  const ticket = selectedTicket.value
  if (ticket?.status !== 'DINING') return
  movingTicket.value = true
  selectedCode.value = null
  void refreshOptions(ticket.id)
}

function cancelMove() {
  movingTicket.value = false
  options.value = null
  optionsError.value = ''
  ++optionsRequest
  selectedCode.value = selectedTicket.value?.tableCode ?? null
}

function label(ticket: TicketView) {
  return ticket.businessDate === day.value ? ticket.number : ticket.number + ' · ' + ticket.businessDate.slice(5)
}

function waitTime(ticket: TicketView) {
  return '已等 ' + formatDuration(Math.max(0, Math.floor((storeNow.value - Date.parse(ticket.createdAt)) / 1000)))
}

function tableFeatures(table: DiningTable): Feature[] {
  const result: Feature[] = []
  if (table.windowSide) result.push('WINDOW')
  if (table.quiet) result.push('QUIET')
  if (table.nearEntrance) result.push('NEAR_ENTRANCE')
  if (table.strollerSpace) result.push('STROLLER_SPACE')
  if (table.childChair) result.push('CHILD_CHAIR')
  return result
}

const placementDialog = ref<HTMLDialogElement | null>(null)
const ticketQrDialog = ref<HTMLDialogElement | null>(null)
const qrTicket = ref<TicketView | null>(null)

function startMerge() {
  cancelMove()
  if (selectedTicket.value?.status !== 'WAITING') clearTicket()
  selectedCode.value = null
  queueTab.value = 'waiting'
  feedback.value = null
  mergeMode.value = true
}

function stopMerge() {
  mergeMode.value = false
  mergeCodes.value = []
}

function selectMergeTicket(event: Event) {
  const id = (event.target as HTMLSelectElement).value
  const ticket = waiting.value.find(entry => entry.id === id)
  if (ticket) chooseTicket(ticket)
  else clearTicket()
}

async function confirmMerge() {
  if (!canMerge.value || !mergeTicket.value || actionPending.value) return
  actionPending.value = true
  try {
    const result = await staffMergeAndCall(mergeTicket.value.id, mergeCodes.value)
    stopMerge()
    chooseTicket(result)
    queueTab.value = 'called'
    feedback.value = { text: result.number + ' 已合桌并叫号。', error: false }
  } catch (error) {
    feedback.value = { text: errorText(error), error: true }
  } finally {
    actionPending.value = false
    void refreshNow()
  }
}

const splitDialog = ref<HTMLDialogElement | null>(null)
const splitRequest = ref<{ id: string; action: SplitAction } | null>(null)
const splitCodes = ref<string[]>([])
const splitError = ref('')
const splitGroup = computed(() => board.value?.mergeGroups.find(group => group.id === splitRequest.value?.id))
const splitTitle = computed(() => splitRequest.value?.action === 'partial' ? '单独拆桌' : '一键拆桌')
const splitGroupReady = computed(() => splitGroup.value?.status === 'OCCUPIED' ||
  (splitRequest.value?.action === 'all' && splitGroup.value?.status === 'CLEANING'))
const remainingSplitTables = computed(() => (splitGroup.value?.tableCodes.length ?? 0) - splitCodes.value.length)
const canConfirmSplit = computed(() => splitGroupReady.value && (splitRequest.value?.action === 'all' ||
  (splitCodes.value.length > 0 && remainingSplitTables.value > 0 &&
    splitCodes.value.every(code => splitGroup.value?.tableCodes.includes(code)))))

watch(splitGroup, group => {
  if (!group || splitRequest.value?.action !== 'partial' || actionPending.value) return
  const selection = splitCodes.value.filter(code => group.tableCodes.includes(code))
  if (selection.length === splitCodes.value.length) return
  splitCodes.value = selection
  splitError.value = '部分勾选的桌位已移出，请重新核对。'
})

async function openSplit(action: SplitAction) {
  const group = selectedMergeGroup.value
  if (!group || actionPending.value || (action === 'partial' ? !canPartiallySplit.value : !canSplitAll.value)) return
  splitRequest.value = { id: group.id, action }
  splitCodes.value = []
  splitError.value = ''
  await nextTick()
  splitDialog.value?.showModal()
}

async function confirmSplit() {
  const request = splitRequest.value
  if (!request || actionPending.value || !canConfirmSplit.value) return
  actionPending.value = true
  splitError.value = ''
  try {
    if (request.action === 'partial') {
      const codes = [...splitCodes.value]
      const result = await staffSplitTables(request.id, codes)
      chooseTicket(result)
      feedback.value = { text: `${codes.join('、')} 桌已释放，${result.number} 号继续用餐。`, error: false }
    } else {
      await staffSplitAllTables(request.id)
      feedback.value = { text: '合桌组已清台，剩余桌位全部恢复空闲。', error: false }
    }
    splitDialog.value?.close()
  } catch (error) {
    splitError.value = errorText(error)
  } finally {
    actionPending.value = false
    void refreshNow()
  }
}

async function showTicketQr(ticket: TicketView) {
  qrTicket.value = ticket
  await nextTick()
  ticketQrDialog.value?.showModal()
}
const placement = ref<{ action: PlacementAction; id: string; number: string; code?: string; target: string } | null>(null)
const placementError = ref('')
const placementTitle: Record<PlacementAction, string> = {
  seat: '确认直接入座',
  move: '确认换桌',
}

async function openPlacement(action: PlacementAction, code?: string) {
  const ticket = selectedTicket.value
  if (!ticket || actionPending.value || !code) return
  placement.value = {
    action, id: ticket.id, number: ticket.number, code,
    target: code,
  }
  placementError.value = ''
  await nextTick()
  placementDialog.value?.showModal()
}

async function confirmPlacement() {
  const request = placement.value
  if (!request || actionPending.value) return
  actionPending.value = true
  placementError.value = ''
  try {
    const result = await staffTicketAction(request.id, request.action, request.code)
    chooseTicket(result)
    const text = request.action === 'move' ? '已换桌，原桌待清台。' : '已入座。'
    feedback.value = { text: result.number + ' ' + text, error: false }
    placementDialog.value?.close()
  } catch (error) {
    placementError.value = errorText(error)
  } finally {
    actionPending.value = false
    void refreshNow()
  }
}

const dialog = ref<HTMLDialogElement | null>(null)
const dialogMode = ref<DialogMode>('issue')
const draft = ref<TicketInput>(emptyTicketInput())
const dialogError = ref('')
const dialogTicket = ref<TicketView | null>(null)
const dialogCode = ref<string | null>(null)
const dialogTitle = computed(() => ({
  issue: '手动取号',
  direct: '登记并入座',
  edit: '修改用餐需求',
  cancel: '取消排队',
})[dialogMode.value])

async function openDialog(mode: DialogMode, recognized?: TicketInput) {
  dialogMode.value = mode
  dialogError.value = ''
  const current = selectedTicket.value
  dialogTicket.value = current
  dialogCode.value = selectedCode.value
  draft.value = recognized ?? (mode === 'edit' && current ? ticketInput(current) : emptyTicketInput())
  if (mode === 'direct' && selectedTable.value) {
    draft.value.partySize = selectedTable.value.capacity
  }
  await nextTick()
  if (dialog.value && !dialog.value.open) dialog.value.showModal()
}

function dismissDialog() {
  if (!actionPending.value) dialog.value?.close()
}

function existingCategory(size: number): Category {
  if (size <= 2) return 'A'
  if (size <= 4) return 'B'
  return size <= 6 ? 'C' : 'D'
}

const changingCategory = computed(() => dialogMode.value === 'edit' &&
  !!dialogTicket.value && existingCategory(draft.value.partySize) !== dialogTicket.value.category)
const dialogActionText = computed(() => {
  if (actionPending.value) return '提交中…'
  if (dialogMode.value === 'edit') return changingCategory.value ? '确认换号' : '保存需求'
  if (dialogMode.value === 'direct') return '确认入座'
  if (dialogMode.value === 'cancel') return '确认取消'
  return '生成号码'
})
const dialogSubtitle = computed(() => {
  if (dialogMode.value === 'issue') return '填写到店人数与需求，生成候位号码'
  if (dialogMode.value === 'edit' && dialogTicket.value) return label(dialogTicket.value) + ' 号'
  if (dialogMode.value === 'direct') return (dialogCode.value ?? '') + ' 桌 · 登记入座人数'
  if (dialogMode.value === 'cancel' && dialogTicket.value) return label(dialogTicket.value) + ' 号'
  return ''
})
const dialogHint = computed(() => {
  if (dialogMode.value === 'issue') return `将生成 ${existingCategory(draft.value.partySize)} 类号码，排入该类队尾`
  if (dialogMode.value === 'direct') return '确认后开始计算用餐时长'
  if (dialogMode.value === 'edit') return changingCategory.value ? '' : '保存后保留原排队顺位'
  return ''
})

async function submitDialog() {
  if (actionPending.value) return
  actionPending.value = true
  dialogError.value = ''
  const ticket = dialogTicket.value
  try {
    if (dialogMode.value === 'cancel' && ticket) {
      archivedTicket.value = await staffTicketAction(ticket.id, 'cancel')
      feedback.value = { text: ticket.number + ' 已取消排队。', error: false }
      if (selectedId.value === ticket.id) clearTicket()
    } else if (dialogMode.value === 'edit' && ticket) {
      const issued = await staffChange(ticket.id, {
        ...draft.value, confirmCategoryChange: changingCategory.value,
      })
      chooseTicket(issued.ticket)
      feedback.value = {
        text: issued.ticket.id === ticket.id ? '用餐需求已保存。' : '已换号为 ' + issued.ticket.number + '，进入新队列末尾。',
        error: false,
      }
    } else if (dialogMode.value === 'direct' && dialogCode.value) {
      const issued = await staffDirectSeat(draft.value, dialogCode.value)
      chooseTicket(issued.ticket)
      feedback.value = { text: issued.ticket.number + ' 已入座 ' + dialogCode.value + ' 桌。', error: false }
    } else {
      const issued = await staffIssue(draft.value)
      queueTab.value = 'waiting'
      category.value = 'ALL'
      chooseTicket(issued.ticket)
      feedback.value = { text: '已为到店顾客取号 ' + issued.ticket.number + '。', error: false }
    }
    dialog.value?.close()
    void refreshNow()
  } catch (error) {
    dialogError.value = errorText(error)
    if (error instanceof ApiError && error.status === 409) void refreshNow()
  } finally {
    actionPending.value = false
  }
}

async function ticketAction(action: TicketAction) {
  const ticket = selectedTicket.value
  const table = selectedTable.value
  if (!ticket || actionPending.value) return
  if ((action === 'call' || action === 'seat') && ticket.status === 'WAITING' &&
      (!selectedOption.value?.eligible || !table)) return
  if ((action === 'recall' || action === 'seat') && ticket.status === 'CALLED' && secondsLeft.value === 0) return
  actionPending.value = true
  feedback.value = null
  try {
    const result = await staffTicketAction(ticket.id, action, action === 'call' ||
      (action === 'seat' && ticket.status === 'WAITING') ? table?.code : undefined)
    if (selectedId.value === ticket.id) {
      archivedTicket.value = result
      if (result.tableCode) selectedCode.value = result.tableCode
      if (result.status !== 'WAITING') {
        options.value = null
        ++optionsRequest
      }
    }
    const descriptions: Record<TicketAction, string> = {
      call: ' 已叫号。', recall: ' 已再次叫号。', seat: ' 已确认入座。',
      depart: ' 已登记离店，餐桌等待清台。',
    }
    feedback.value = { text: result.number + descriptions[action], error: false }
  } catch (error) {
    feedback.value = { text: errorText(error), error: true }
  } finally {
    actionPending.value = false
    void refreshNow()
  }
}

async function tableAction(action: TableAction) {
  const table = selectedTable.value
  if (!table || actionPending.value) return
  actionPending.value = true
  feedback.value = null
  try {
    await staffTableAction(table.code, action)
    const descriptions = { clean: ' 已完成清台。', enable: ' 已启用。', disable: ' 已暂停使用。' }
    feedback.value = { text: table.code + ' 桌' + descriptions[action], error: false }
  } catch (error) {
    feedback.value = { text: errorText(error), error: true }
  } finally {
    actionPending.value = false
    void refreshNow()
  }
}

async function requeue() {
  const ticket = selectedTicket.value
  if (!ticket || actionPending.value) return
  actionPending.value = true
  try {
    const issued = await staffRequeue(ticket.id)
    queueTab.value = 'waiting'
    category.value = 'ALL'
    chooseTicket(issued.ticket)
    feedback.value = { text: '已重新取号 ' + issued.ticket.number + '。', error: false }
  } catch (error) {
    feedback.value = { text: errorText(error), error: true }
  } finally {
    actionPending.value = false
    void refreshNow()
  }
}
</script>

<template>
  <div class="workbench">
    <header class="bench-top">
      <div class="bench-top__inner">
        <RouterLink class="bench-brand" to="/" aria-label="开桌迎宾工作台">
          <span class="bench-brand__mark"><Soup :size="24" :stroke-width="1.7" /></span>
          <span class="bench-brand__type"><strong>开桌</strong><small>TableFlow</small></span>
        </RouterLink>
        <nav class="bench-nav" aria-label="产品页面">
          <RouterLink to="/" class="bench-nav__current" aria-current="page"><LayoutGrid :size="16" />工作台</RouterLink>
          <RouterLink to="/customer" target="_blank"><Smartphone :size="16" />顾客取号</RouterLink>
          <RouterLink to="/screen" target="_blank"><Monitor :size="16" />叫号大屏</RouterLink>
          <RouterLink to="/statistics">经营统计</RouterLink>
          <RouterLink to="/demo">演示控制</RouterLink>
        </nav>
        <div class="bench-connection" :data-connection="connection" role="status">
          <span></span>{{ connectionLabel }}
        </div>
      </div>
    </header>

    <main class="bench-main">
      <div class="bench-title">
        <div>
          <div class="bench-date"><Clock3 :size="14" />{{ dateLabel }}<strong v-if="demoMode"> · 课堂演示</strong></div>
          <h1>迎宾工作台</h1>
        </div>
        <button class="tf-button tf-primary bench-issue" type="button" :disabled="!board || actionPending" @click="openDialog('issue')">
          <Plus :size="18" /> 手动取号
        </button>
      </div>

      <p v-if="loadError" class="bench-banner" role="alert">
        {{ loadError }}
        <button class="tf-button tf-secondary" type="button" @click="refreshNow"><RotateCw :size="14" />重新连接</button>
      </p>

      <div class="bench-stats" aria-label="餐桌状态汇总">
        <div v-for="card in statusCards" :key="card.status" class="bench-stat" :data-tone="card.status">
          <div class="bench-stat__icon"><component :is="card.icon" :size="18" :stroke-width="1.8" /></div>
          <div>
            <span>{{ tableStatusLabel[card.status] }}</span>
            <strong>{{ board ? counts[card.status] : '—' }} <small>桌</small></strong>
          </div>
        </div>
      </div>

      <div class="bench-grid">
        <section class="bench-panel queue-panel" aria-labelledby="queue-title">
          <header class="bench-panel__head queue-head">
            <div><h2 id="queue-title">到店队列</h2><p>{{ waiting.length }} 组候位 · {{ called.length }} 组已叫号</p></div>
            <span class="bench-panel__icon"><ClipboardList :size="17" /></span>
          </header>

          <div class="queue-tabs" aria-label="队列状态">
            <button type="button" :aria-pressed="queueTab === 'waiting'" @click="queueTab = 'waiting'">候位</button>
            <button type="button" :aria-pressed="queueTab === 'called'" @click="queueTab = 'called'">已叫号</button>
            <button type="button" :aria-pressed="queueTab === 'noShow'" @click="queueTab = 'noShow'">过号{{ noShows.length ? ' · ' + noShows.length : '' }}</button>
          </div>
          <div v-if="queueTab === 'waiting'" class="queue-filters" aria-label="按桌型筛选">
            <button type="button" :aria-pressed="category === 'ALL'" @click="category = 'ALL'">全部</button>
            <button
              v-for="code in categories"
              :key="code"
              type="button"
              :aria-pressed="category === code"
              :aria-label="code + ' 类 ' + categoryLabel[code]"
              :title="categoryLabel[code]"
              @click="category = code"
            >{{ code }}</button>
          </div>

          <div v-if="visibleTickets.length" class="queue-list">
            <button
              v-for="ticket in visibleTickets"
              :key="ticket.id"
              type="button"
              class="queue-card"
              :aria-pressed="selectedId === ticket.id"
              :draggable="ticket.status === 'WAITING' && !actionPending"
              @click="chooseTicket(ticket)"
              @dragstart="startDrag($event, ticket)"
              @dragend="draggingTicket = false"
            >
              <div class="queue-card__icon"><UsersRound :size="17" /></div>
              <div class="queue-card__body">
                <div class="queue-card__title">
                  <strong>{{ label(ticket) }}</strong>
                  <span v-if="queueTab === 'waiting' && ticket.id === aheadOfQueue?.id">队首</span>
                </div>
                <div class="queue-card__meta">
                  {{ ticket.partySize }} 位
                  <template v-if="queueTab === 'waiting'"> · {{ waitTime(ticket) }}</template>
                  <template v-else-if="ticket.tableCode"> · {{ tableLabel(ticket) }} 桌</template>
                </div>
              </div>
              <ChevronRight :size="15" />
            </button>
          </div>
          <div v-else class="bench-empty queue-empty">
            <div class="bench-empty__icon"><UsersRound :size="24" :stroke-width="1.5" /></div>
            <strong>{{ !board ? '正在读取队列' : queueTab === 'waiting' ? '暂无候位顾客' : queueTab === 'called' ? '暂无已叫号码' : '暂无可恢复的过号' }}</strong>
            <p v-if="board && queueTab === 'waiting'">取号后，新号码会自动显示在这里。</p>
          </div>
        </section>

        <section class="bench-panel map-panel" aria-labelledby="map-title">
          <header class="bench-panel__head map-head">
            <div>
              <h2 id="map-title">餐厅平面图</h2>
              <p v-if="mergeMode">点选任意两张或更多空桌，可再次点击取消选择。</p>
              <p v-else-if="draggingTicket">拖到绿色边框的餐桌，然后确认入座</p>
              <p v-else-if="movingTicket">选择一张符合条件的空桌</p>
              <p v-else-if="board">一层 · {{ tables.length }} 张餐桌 · {{ totalSeats }} 个座位</p>
            </div>
            <div class="bench-map-toggle" role="group" aria-label="餐桌视图">
              <button type="button" class="map-merge-button" aria-label="合桌分配" :aria-pressed="mergeMode"
                :disabled="!board || actionPending" @click="mergeMode ? stopMerge() : startMerge()">合桌</button>
              <button type="button" :aria-pressed="mapMode === 'map'" aria-label="平面图" title="平面图" @click="mapMode = 'map'"><LayoutGrid :size="16" /></button>
              <button type="button" :aria-pressed="mapMode === 'list'" aria-label="桌位列表" title="桌位列表" @click="mapMode = 'list'"><List :size="17" /></button>
            </div>
          </header>

          <div v-if="mergeMode" class="bench-merge-toolbar" aria-label="合桌选择">
            <div>
              <strong aria-live="polite">已选 {{ mergeCodes.length }} 桌 · 总座位数 {{ mergeCapacity }} 人</strong>
              <p>{{ mergeCodes.length ? mergeCodes.join('、') : '请点选空闲餐桌' }}</p>
            </div>
            <label class="tf-field">
              <span>候位号码</span>
              <select class="tf-input" :value="mergeTicket?.id ?? ''" :disabled="actionPending" @change="selectMergeTicket">
                <option value="">选择候位顾客</option>
                <option v-for="ticket in waiting" :key="ticket.id" :value="ticket.id">{{ label(ticket) }} · {{ ticket.partySize }} 人</option>
              </select>
            </label>
            <button type="button" class="tf-button tf-primary" :disabled="!canMerge || actionPending" @click="confirmMerge">确认合桌</button>
            <p v-if="mergeTicket && mergeCodes.length >= 2 && mergeCapacity < mergeTicket.partySize" class="merge-shortage">
              还需 {{ mergeTicket.partySize - mergeCapacity }} 个座位。
            </p>
          </div>
          <div v-if="board" class="map-panel__content">
            <RestaurantMap
              v-if="mapMode === 'map'"
              :tables="tables"
              :selected="mergeMode ? null : selectedCode"
              :recommended="mergeMode ? [] : recommendedCodes"
              :merge-selection="mergeMode ? mergeCodes : null"
              :busy="actionPending"
              :linked-tables="linksOnMap"
              :drop-targets="dropTargets"
              @select="chooseTable"
              @place="dropOnTable"
            />
            <div v-else class="table-list">
              <button
                v-for="table in tables" :key="table.code"
                type="button" :data-tone="table.status" :aria-pressed="mergeMode ? mergeCodes.includes(table.code) : selectedCode === table.code"
                :disabled="mergeMode && (table.status !== 'AVAILABLE' || actionPending)"
                :class="{ 'list-drop-target': dropTargets?.includes(table.code) }"
                @click="chooseTable(table.code)"
                @dragover="allowListDrop($event, table.code)"
                @drop="dropOnTable(table.code)"
              >
                <span class="table-dot"></span><strong>{{ table.code }}</strong>
                <span>{{ table.status === 'OCCUPIED' ? '用餐中' : table.capacity + ' 人 · ' + tableStatusLabel[table.status] }}</span>
                <small v-if="mergeMode && mergeCodes.includes(table.code)">已选</small>
                <small v-else-if="!mergeMode && recommendedCodes.includes(table.code)">{{ recommendedCodes[0] === table.code ? '首选' : '备选' }}</small>
              </button>
            </div>
          </div>
          <div v-else class="bench-empty map-panel__content"><RotateCw :size="24" /><strong>正在读取餐桌</strong></div>

          <footer class="map-legend" aria-label="餐桌状态图例">
            <span v-for="card in statusCards" :key="card.status" :data-tone="card.status"><i></i>{{ tableStatusLabel[card.status] }}</span>
          </footer>
        </section>

        <aside class="bench-panel operations-panel" aria-labelledby="operations-title">
          <header class="bench-panel__head operations-head">
            <div><h2 id="operations-title">接待操作</h2><p>号码与餐桌详情</p></div>
            <button
              v-if="selectedTicket || selectedTable" class="bench-panel__icon operations-clear"
              type="button" aria-label="清除当前选择" title="清除当前选择"
              @click="clearTicket(); selectedCode = null"
            ><X :size="17" /></button>
            <span v-else class="bench-panel__icon"><Armchair :size="18" /></span>
          </header>

          <div class="operations-content">
            <div v-if="feedback" class="operations-feedback" :class="{ 'operations-feedback--error': feedback.error }" :role="feedback.error ? 'alert' : 'status'">
              <Check v-if="!feedback.error" :size="16" />
              <span>{{ feedback.text }}</span>
              <button type="button" aria-label="关闭操作提示" @click="feedback = null"><X :size="14" /></button>
            </div>

            <div v-if="!selectedTicket && !selectedTable" class="bench-empty operations-empty">
              <div class="bench-empty__icon"><Armchair :size="26" :stroke-width="1.45" /></div>
              <strong>选择号码或餐桌</strong>
              <p>在队列选中一组顾客，然后在平面图上为他们安排位置。</p>
            </div>

            <div v-if="selectedTicket" class="operations-ticket">
              <div class="operations-ticket__head">
                <div>
                  <strong>{{ label(selectedTicket) }}</strong>
                  <p>{{ formatTime(selectedTicket.createdAt) }} 取号 · {{ selectedTicket.partySize }} 位</p>
                </div>
                <span class="ticket-state" :data-state="selectedTicket.status">{{ ticketStatusLabel[selectedTicket.status] }}</span>
              </div>
              <div v-if="selectedTicket.preferred.length || selectedTicket.note" class="operations-needs">
                <div v-if="selectedTicket.preferred.length" class="need-row"><span>偏好</span><p>{{ selectedTicket.preferred.map(feature => featureLabel[feature]).join('、') }}</p></div>
                <div v-if="selectedTicket.note" class="need-row"><span>备注</span><p>{{ selectedTicket.note }}</p></div>
              </div>
              <div v-if="selectedTicket.status === 'CALLED'" class="operation-countdown">
                <Clock3 :size="16" /><span>桌位保留</span><strong>{{ countdown }}</strong>
              </div>
              <div v-if="selectedTicket.tableCodes?.length > 1" class="operation-countdown">
                <Armchair :size="15" /><span>合桌</span><strong>{{ tableLabel(selectedTicket) }}</strong>
              </div>
              <div v-if="selectedTicket.status === 'DINING'" class="operation-countdown">
                <Utensils :size="16" /><span>已用餐</span><strong>{{ diningTime }}</strong>
              </div>
            </div>

            <div v-if="selectedTable" class="operations-table">
              <div class="operations-table__head">
                <div><strong>{{ selectedTable.code }} 桌</strong><p>{{ selectedTable.capacity }} 人桌 · {{ selectedTable.area }}</p></div>
                <span class="table-state" :data-tone="selectedTable.status"><i></i>{{ tableStatusLabel[selectedTable.status] }}</span>
              </div>
              <div class="operations-table__attributes">
                <span v-for="feature in tableFeatures(selectedTable)" :key="feature">{{ featureLabel[feature] }}</span>
              </div>
              <p v-for="reason in selectedOption?.reasons ?? []" :key="reason" class="operations-message operations-message--blocker">{{ reason }}</p>
              <p v-if="selectedOption?.unmetPreferences.length" class="operations-message">
                未满足偏好 · {{ selectedOption.unmetPreferences.map(feature => featureLabel[feature]).join('、') }}
              </p>
              <button v-if="tableOwner && tableOwner.id !== selectedId" class="tf-button tf-link operations-table__owner" type="button" @click="chooseTicket(tableOwner)">
                查看 {{ label(tableOwner) }} 号
              </button>
            </div>

            <RequirementsAssistant v-if="selectedTicket?.status === 'WAITING'" :key="selectedTicket.id"
              :ticket="selectedTicket" @review="openDialog('edit', $event)" />

            <div v-if="selectedTicket?.status === 'WAITING' || movingTicket" class="recommendations">
              <div class="recommendations__head"><h3>{{ movingTicket ? '换桌建议' : '可选桌位' }}</h3><Sparkles :size="15" /></div>
              <p v-if="optionsError" class="operations-message" role="alert">{{ optionsError }}</p>
              <p v-else-if="!options" class="operations-message">正在匹配桌位…</p>
              <p v-else-if="!recommendations.length" class="operations-message">暂时没有合适的单桌。可点击桌位查看原因，或使用平面图上方的合桌入口。</p>
              <button
                v-for="(option, index) in recommendations" :key="option.table.code"
                type="button" class="recommendation"
                :aria-pressed="selectedCode === option.table.code"
                @click="chooseTable(option.table.code)"
              >
                <div><strong>{{ option.table.code }}</strong><span>{{ index === 0 ? '首选' : '备选' }}</span></div>
                <small>
                  {{ option.table.capacity }} 人桌 · {{ option.table.area }}
                  <template v-if="option.matchedPreferences.length"> · {{ option.matchedPreferences.map(feature => featureLabel[feature]).join('、') }}</template>
                </small>
                <ArrowDownRight :size="15" />
              </button>
            </div>

          </div>

          <div v-if="mergeMode" class="operations-actions"><p class="operations-message">确认合桌会给所选顾客叫号。用餐中可单独拆桌，整组清台后可一键拆桌。</p></div>
          <div v-else-if="selectedTicket || selectedTable" class="operations-actions">
            <template v-if="selectedTicket?.status === 'WAITING'">
              <button class="tf-button tf-primary" type="button" :disabled="actionPending || !selectedOption?.eligible" @click="ticketAction('call')">
                <BellRing :size="17" />叫号
              </button>
              <button class="tf-button tf-secondary" type="button" :disabled="actionPending || !selectedOption?.eligible" @click="ticketAction('seat')">
                <ArrowRight :size="17" />直接入座
              </button>
              <div class="operations-actions__quiet">
                <button class="tf-button tf-link" type="button" :disabled="actionPending" @click="openDialog('edit')">修改需求</button>
                <button class="tf-button tf-link" type="button" @click="showTicketQr(selectedTicket)">查号小票</button>
                <button class="tf-button tf-link" type="button" :disabled="actionPending" @click="openDialog('cancel')">取消候位</button>
              </div>
            </template>
            <template v-else-if="selectedTicket?.status === 'CALLED'">
              <button class="tf-button tf-primary" type="button" :disabled="actionPending || secondsLeft === 0" @click="ticketAction('seat')">
                <Check :size="17" />确认入座
              </button>
              <div class="operations-actions__quiet">
                <button class="tf-button tf-link" type="button" :disabled="actionPending || secondsLeft === 0" @click="ticketAction('recall')">再次叫号</button>
                <button class="tf-button tf-link" type="button" @click="showTicketQr(selectedTicket)">查号小票</button>
                <button class="tf-button tf-link" type="button" :disabled="actionPending" @click="openDialog('cancel')">取消叫号</button>
              </div>
            </template>
            <template v-else-if="selectedTicket?.status === 'DINING'">
              <template v-if="movingTicket">
                <button class="tf-button tf-primary" type="button" :disabled="actionPending || !selectedOption?.eligible"
                  @click="openPlacement('move', selectedCode ?? undefined)">确认换桌</button>
                <button class="tf-button tf-secondary" type="button" :disabled="actionPending" @click="cancelMove">退出换桌</button>
              </template>
              <template v-else>
                <button class="tf-button tf-primary" type="button" :disabled="actionPending" @click="ticketAction('depart')">
                  <ArrowRight :size="17" />登记离店
                </button>
                <button class="tf-button tf-secondary" type="button" :disabled="actionPending" @click="startMove">更换餐桌</button>
              </template>
            </template>
            <button v-else-if="selectedTicket?.status === 'NO_SHOW'" class="tf-button tf-primary" type="button" :disabled="actionPending || !!selectedTicket.replacedBy" @click="requeue">
              <RotateCw :size="17" />重新取号
            </button>

            <div v-if="!movingTicket && canSplitAll" class="operations-actions__split">
              <button v-if="canPartiallySplit" class="tf-button tf-secondary" type="button" :disabled="actionPending" @click="openSplit('partial')">
                <Unlink2 :size="16" />单独拆桌
              </button>
              <button class="tf-button tf-secondary" type="button" :disabled="actionPending" @click="openSplit('all')">
                <Sparkles :size="16" />一键拆桌
              </button>
            </div>
            <button v-else-if="!movingTicket && selectedTable?.status === 'CLEANING'" class="tf-button" :class="selectedTicket?.status === 'WAITING' ? 'tf-secondary' : 'tf-primary'" type="button" :disabled="actionPending" @click="tableAction('clean')">
              <Sparkles :size="17" />完成清台
            </button>
            <button v-else-if="!movingTicket && selectedTable?.status === 'DISABLED'" class="tf-button tf-secondary" type="button" :disabled="actionPending" @click="tableAction('enable')">
              <Check :size="17" />启用餐桌
            </button>
            <template v-else-if="!movingTicket && selectedTable?.status === 'AVAILABLE' && selectedTicket?.status !== 'WAITING'">
              <button class="tf-button tf-primary" type="button" :disabled="actionPending" @click="openDialog('direct')"><ArrowRight :size="17" />登记并入座</button>
              <button class="tf-button tf-link" type="button" :disabled="actionPending" @click="tableAction('disable')">暂停使用</button>
            </template>
          </div>
        </aside>
      </div>
    </main>

    <dialog ref="dialog" class="tf-modal bench-dialog" aria-labelledby="bench-dialog-title" @cancel="actionPending && $event.preventDefault()">
      <header>
        <div>
          <h2 id="bench-dialog-title">{{ dialogTitle }}</h2>
          <p v-if="dialogSubtitle">{{ dialogSubtitle }}</p>
        </div>
        <button type="button" class="tf-icon-button" aria-label="关闭" :disabled="actionPending" @click="dismissDialog"><X :size="20" /></button>
      </header>
      <form @submit.prevent="submitDialog">
        <p v-if="dialogMode === 'cancel' && dialogTicket" class="bench-dialog__warning">确认取消 {{ dialogTicket.number }}？{{ dialogTicket.status === 'CALLED' ? '已保留的餐桌将立即释放。' : '该号码将移出候位队列。' }}</p>
        <PartyFields v-else v-model="draft" compact :category="existingCategory(draft.partySize)" />
        <p v-if="changingCategory" class="bench-dialog__warning" role="status">人数将变更为 {{ existingCategory(draft.partySize) }} 类，确认后旧号取消，并在新队列末尾取号。</p>
        <p v-if="dialogError" class="tf-alert" role="alert">{{ dialogError }}</p>
        <footer>
          <p v-if="dialogHint" class="bench-dialog__hint">{{ dialogHint }}</p>
          <div class="bench-dialog__actions">
            <button type="button" class="tf-button tf-secondary" :disabled="actionPending" @click="dismissDialog">返回</button>
            <button type="submit" class="tf-button" :class="dialogMode === 'cancel' ? 'tf-danger' : 'tf-primary'" :disabled="actionPending">{{ dialogActionText }}</button>
          </div>
        </footer>
      </form>
    </dialog>
    <dialog ref="placementDialog" class="tf-modal bench-dialog" aria-labelledby="placement-dialog-title"
      @cancel="actionPending && $event.preventDefault()">
      <header>
        <h2 id="placement-dialog-title">{{ placement && placementTitle[placement.action] }}</h2>
        <button type="button" class="tf-icon-button" aria-label="关闭" :disabled="actionPending" @click="placementDialog?.close()"><X :size="20" /></button>
      </header>
      <form v-if="placement" @submit.prevent="confirmPlacement">
        <p class="bench-dialog__warning">{{ placement.number }} 号 · {{ placement.target }} 桌</p>
        <p v-if="placement.action === 'move'">原桌将进入待清台，已用餐时间继续累计。</p>
        <p v-if="placementError" class="tf-alert" role="alert">{{ placementError }}</p>
        <footer>
          <button type="button" class="tf-button tf-secondary" :disabled="actionPending" @click="placementDialog?.close()">返回</button>
          <button type="submit" class="tf-button tf-primary" :disabled="actionPending">
            {{ actionPending ? '提交中…' : placementTitle[placement.action] }}
          </button>
        </footer>
      </form>
    </dialog>
    <dialog ref="splitDialog" class="tf-modal bench-dialog" aria-labelledby="split-dialog-title"
      @cancel="actionPending && $event.preventDefault()" @close="splitRequest = null">
      <header>
        <h2 id="split-dialog-title">{{ splitTitle }}</h2>
        <button type="button" class="tf-icon-button" aria-label="关闭" :disabled="actionPending" @click="splitDialog?.close()"><X :size="20" /></button>
      </header>
      <form v-if="splitRequest" @submit.prevent="confirmSplit">
        <p v-if="!splitGroupReady || !splitGroup" class="tf-alert" role="status">这组合桌的状态已变化，请返回后重新查看桌况。</p>
        <fieldset v-else-if="splitRequest.action === 'partial'" class="split-options" :disabled="actionPending">
          <legend>选择已空出的餐桌</legend>
          <div class="split-options__tables">
            <label v-for="code in splitGroup.tableCodes" :key="code">
              <input v-model="splitCodes" type="checkbox" :value="code" @change="splitError = ''" />
              <span>{{ code }} 桌</span>
            </label>
          </div>
          <p class="split-options__count" aria-live="polite">已选 {{ splitCodes.length }} 桌 · 保留 {{ remainingSplitTables }} 桌</p>
          <p v-if="remainingSplitTables === 0" class="bench-dialog__warning">请保留至少一张用餐桌。</p>
          <p v-else-if="remainingSplitTables === 1" class="bench-dialog__warning">剩余餐桌将继续用餐，合桌标记会自动解除。</p>
        </fieldset>
        <p v-else class="bench-dialog__warning">
          {{ splitGroup.status === 'OCCUPIED' ? '请确认该组顾客已离席，且桌位已清理。' : '请确认原合桌已清理。' }}
          {{ splitGroup.tableCodes.join('、') }} 桌将恢复空闲。
        </p>
        <p v-if="splitError" class="tf-alert" role="alert">{{ splitError }}</p>
        <footer>
          <button type="button" class="tf-button tf-secondary" :disabled="actionPending" @click="splitDialog?.close()">返回</button>
          <button type="submit" class="tf-button" :class="splitRequest.action === 'all' ? 'tf-danger' : 'tf-primary'" :disabled="actionPending || !canConfirmSplit">
            {{ actionPending ? '提交中…' : `确认${splitTitle}` }}
          </button>
        </footer>
      </form>
    </dialog>
    <dialog ref="ticketQrDialog" class="tf-modal bench-dialog" aria-labelledby="qr-ticket-title" @close="qrTicket = null">
      <header><h2 id="qr-ticket-title">{{ qrTicket?.number }} 号 · 查号小票</h2>
        <button type="button" class="tf-icon-button" aria-label="关闭" @click="ticketQrDialog?.close()"><X :size="20" /></button>
      </header>
      <TicketQr v-if="qrTicket" class="bench-ticket-qr" :ticket-id="qrTicket.id" />
    </dialog>
  </div>
</template>

<style scoped src="./workbench.css"></style>
