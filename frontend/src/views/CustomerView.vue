<script setup lang="ts">
import { computed, ref, shallowRef } from 'vue'
import {
  ArrowLeft, ArrowRight, Check, ChevronRight, CircleHelp, Clock3, MapPin,
  RefreshCw, Ticket, Users, Utensils, Wifi, WifiOff,
} from 'lucide-vue-next'
import PartyFields from '../components/PartyFields.vue'
import TicketQr from '../components/TicketQr.vue'
import { ApiError, cancelTicket, changeTicket, getReplacement, getTicket, getWaitEstimate, issueTicket, newRequestKey } from '../lib/api'
import { useRealtime } from '../lib/realtime'
import { businessDate, formatDuration, formatTime, useDemoClock, useNow } from '../lib/time'
import {
  emptyTicketInput, ticketInput, ticketStatusLabel,
  type ChangeInput, type IssuedTicket, type TicketInput, type TicketStatus, type TicketView,
} from '../lib/types'

interface TicketIdentity {
  id: string
  token: string
}

const identityKey = 'tableflow.customer.ticket'
const identity = shallowRef<TicketIdentity | null>(restoreIdentity())
const current = shallowRef<TicketView | null>(null)
const draft = ref<TicketInput>(emptyTicketInput())
const editDraft = ref<TicketInput>(emptyTicketInput())
const editOpen = ref(false)
const cancelOpen = ref(false)
const categoryChange = shallowRef<TicketInput | null>(null)
const busy = ref(false)
const error = ref('')
const snapshotError = ref('')
const notice = ref('')
const now = useNow()
const demoMode = useDemoClock()
const estimate = shallowRef<Awaited<ReturnType<typeof getWaitEstimate>> | null>(null)

let refreshVersion = 0
let lastAttempt: { payload: string; key: string } | undefined

const terminal = new Set<TicketStatus>(['COMPLETED', 'CANCELLED', 'NO_SHOW'])
const statusTone: Record<TicketStatus, string> = {
  WAITING: 'waiting', CALLED: 'called', DINING: 'dining',
  COMPLETED: 'finished', CANCELLED: 'finished', NO_SHOW: 'finished',
}
const canCancel = computed(() => current.value?.status === 'WAITING' || current.value?.status === 'CALLED')
const remaining = computed(() => {
  const deadline = current.value?.holdUntil
  return deadline ? Math.max(0, Math.ceil((Date.parse(deadline) - now.value) / 1000)) : 0
})
const countdown = computed(() => formatDuration(remaining.value))

const { status: connection, refreshNow } = useRealtime(refreshTicket)
const connectionText = computed(() => {
  if (connection.value === 'offline' || snapshotError.value) return '正在重新连接'
  return connection.value === 'live' ? '实时更新' : '正在连接'
})

function restoreIdentity(): TicketIdentity | null {
  try {
    const raw = localStorage.getItem(identityKey)
    if (!raw) return null
    const data: unknown = JSON.parse(raw)
    if (typeof data === 'object' && data !== null && 'id' in data && 'token' in data
      && typeof data.id === 'string' && /^[\da-f]{8}(?:-[\da-f]{4}){3}-[\da-f]{12}$/i.test(data.id)
      && typeof data.token === 'string' && /^[\w-]{43}$/.test(data.token)) {
      return { id: data.id, token: data.token }
    }
  } catch {
    // 无痕模式等场景下，当前页面仍可持有凭证。
  }
  return null
}

function remember(next: TicketIdentity | null) {
  identity.value = next
  try {
    if (next) localStorage.setItem(identityKey, JSON.stringify(next))
    else localStorage.removeItem(identityKey)
  } catch {
    // 储存不可用时，继续显示当前内存中的号码。
  }
}

function applyTicket(ticket: TicketView) {
  if (current.value?.id !== ticket.id || ticket.status !== 'WAITING') estimate.value = null
  current.value = ticket
  if (editOpen.value && ticket.status !== 'WAITING') {
    editOpen.value = false
    categoryChange.value = null
    notice.value = '号码状态已更新，当前不能再编辑用餐需求。'
  }
  if (terminal.has(ticket.status) || ticket.status === 'DINING') cancelOpen.value = false
}

function applyIssued(result: IssuedTicket) {
  refreshVersion++
  remember({ id: result.ticket.id, token: result.accessToken })
  applyTicket(result.ticket)
  snapshotError.value = ''
}

function requestKey(action: string, input?: TicketInput) {
  const payload = JSON.stringify([action, identity.value?.id ?? null, input])
  if (lastAttempt?.payload !== payload) lastAttempt = { payload, key: newRequestKey() }
  return lastAttempt.key
}

function errorMessage(failure: unknown) {
  return failure instanceof ApiError ? failure.message : '连接中断，请检查网络后重试。'
}

async function refreshTicket() {
  const saved = identity.value
  if (!saved || busy.value) return
  const version = ++refreshVersion
  let foundOriginal = false
  try {
    const ticket = await getTicket(saved.id, saved.token)
    if (version !== refreshVersion) return
    foundOriginal = true
    snapshotError.value = ''
    if (ticket.replacedBy) {
      const replacement = await getReplacement(saved.id, saved.token)
      if (version !== refreshVersion) return
      applyIssued(replacement)
      closeEdit()
      cancelOpen.value = false
      lastAttempt = undefined
      notice.value = '号码已更新，下面是您的新号码。'
      return
    }
    applyTicket(ticket)
    if (ticket.status === 'WAITING') {
      void getWaitEstimate(saved.id, saved.token).then(next => {
        if (version === refreshVersion) estimate.value = next
      }).catch(() => { if (version === refreshVersion) estimate.value = null })
    }
  } catch (failure) {
    if (version !== refreshVersion) return
    if (!foundOriginal && failure instanceof ApiError && failure.status === 404) {
      remember(null)
      current.value = null
      snapshotError.value = ''
      notice.value = '此设备上保存的号码已失效，请重新取号。'
      return
    }
    snapshotError.value = '暂时无法更新号码，连接恢复后会自动重试。'
  }
}

function beginWrite() {
  refreshVersion++
  busy.value = true
  error.value = ''
  notice.value = ''
}

function finishWrite(success: boolean) {
  busy.value = false
  if (success) lastAttempt = undefined
  void refreshNow()
}

async function submitTicket() {
  if (busy.value) return
  beginWrite()
  let success = false
  try {
    const input = draft.value
    applyIssued(await issueTicket(input, requestKey('issue', input)))
    success = true
  } catch (failure) {
    error.value = errorMessage(failure)
  } finally {
    finishWrite(success)
  }
}

function openEdit() {
  if (current.value?.status !== 'WAITING') return
  editDraft.value = ticketInput(current.value)
  editOpen.value = true
  cancelOpen.value = false
  categoryChange.value = null
  error.value = ''
}

function closeEdit() {
  editOpen.value = false
  categoryChange.value = null
  error.value = ''
}

async function saveNeeds(confirmCategoryChange = false) {
  if (!identity.value || busy.value) return
  const saved = identity.value
  const next = confirmCategoryChange && categoryChange.value ? categoryChange.value : editDraft.value
  const input: ChangeInput = { ...next, confirmCategoryChange }
  beginWrite()
  let success = false
  try {
    const result = await changeTicket(saved.id, saved.token, input, requestKey('change', input))
    applyIssued(result)
    closeEdit()
    notice.value = result.ticket.id === saved.id ? '已更新用餐需求。' : '已重新取号，下面是您的新号码。'
    success = true
  } catch (failure) {
    if (failure instanceof ApiError && failure.code === 'CATEGORY_CHANGE_REQUIRED') {
      categoryChange.value = {
        ...input, required: [...input.required], preferred: [...input.preferred],
      }
    } else {
      error.value = errorMessage(failure)
    }
  } finally {
    finishWrite(success)
  }
}

async function confirmCancel() {
  if (!identity.value || busy.value) return
  const saved = identity.value
  beginWrite()
  let success = false
  try {
    applyTicket(await cancelTicket(saved.id, saved.token, requestKey('cancel')))
    cancelOpen.value = false
    success = true
  } catch (failure) {
    error.value = errorMessage(failure)
  } finally {
    finishWrite(success)
  }
}

function startOver() {
  if (current.value) draft.value = ticketInput(current.value)
  refreshVersion++
  remember(null)
  current.value = null
  estimate.value = null
  error.value = ''
  notice.value = ''
  lastAttempt = undefined
}
</script>

<template>
  <main class="customer-shell">
    <div class="customer-wrap">
      <header class="customer-top">
        <div class="customer-brand">
          <span class="customer-brand-mark"><Utensils :size="17" aria-hidden="true" /></span>
          <div>
            <strong>开桌</strong>
            <span>TableFlow</span>
          </div>
        </div>
        <button
          class="customer-signal"
          type="button"
          :title="connection === 'live' && !snapshotError ? '刷新号码' : '重新获取号码'"
          @click="refreshNow"
        >
          <WifiOff v-if="connection === 'offline' || snapshotError" :size="14" aria-hidden="true" />
          <Wifi v-else :size="14" aria-hidden="true" />
          {{ connectionText }}
        </button>
      </header>

      <p v-if="demoMode" class="customer-demo">课堂演示 · 模拟号码</p>
      <p v-if="notice" class="customer-notice" role="status"><Check :size="16" aria-hidden="true" />{{ notice }}</p>
      <p v-if="snapshotError" class="customer-warning" role="status">{{ snapshotError }}</p>

      <section v-if="!identity" class="customer-intake">
        <div class="customer-intro">
          <span class="customer-intro-icon"><Ticket :size="23" :stroke-width="1.65" aria-hidden="true" /></span>
          <div>
            <h1>排队取号</h1>
            <p>填写用餐人数，领取您的候位号码。</p>
          </div>
        </div>
        <form class="customer-form" @submit.prevent="submitTicket">
          <PartyFields v-model="draft" :compact="true" />
          <p v-if="error" class="customer-warning" role="alert">{{ error }}</p>
          <button class="tf-button tf-primary customer-submit" type="submit" :disabled="busy">
            {{ busy ? '正在取号…' : '确认取号' }} <ArrowRight :size="19" aria-hidden="true" />
          </button>
        </form>
      </section>

      <section v-else-if="!current" class="customer-loading" aria-live="polite">
        <Ticket :size="29" aria-hidden="true" />
        <h1>{{ snapshotError ? '暂时无法读取号码' : '正在读取您的号码' }}</h1>
        <button v-if="snapshotError" class="tf-button tf-secondary" type="button" @click="refreshNow">
          <RefreshCw :size="15" aria-hidden="true" /> 重新读取
        </button>
      </section>

      <template v-else>
        <article class="customer-pass" :class="statusTone[current.status]" aria-label="我的候位号码">
          <div class="customer-pass-top">
            <div class="customer-pass-meta">
              <span class="customer-pass-label"><Ticket :size="16" aria-hidden="true" /> 我的号码</span>
              <span class="customer-pass-status" role="status">{{ ticketStatusLabel[current.status] }}</span>
            </div>
            <h1 class="customer-pass-number">{{ current.number }}</h1>
            <p v-if="current.businessDate !== businessDate(now)" class="customer-pass-date">{{ current.businessDate }} 取号</p>
          </div>

          <div class="customer-pass-lower">
            <div v-if="current.status === 'CALLED'" class="customer-call">
              <div class="customer-call-heading" role="status">
                <MapPin :size="21" aria-hidden="true" />
                <div>
                  <h2>请前往迎宾台</h2>
                  <p>请出示号码，由迎宾员确认入座。</p>
                </div>
              </div>
              <div class="customer-call-time">
                <span v-if="current.tableCode">已保留 <strong>{{ current.tableCodes?.join(' + ') || current.tableCode }}</strong> 桌</span>
                <span class="customer-call-limit" role="timer">{{ remaining ? '剩余' : '保留期结束，正在确认' }} <strong v-if="remaining">{{ countdown }}</strong></span>
              </div>
            </div>
            <div v-else-if="current.status === 'WAITING'" class="customer-ahead" aria-live="polite">
              <div>
                <h2>前方还有</h2>
                <p>{{ current.aheadCount === 0 ? '请留意叫号提示。' : '前方组数按同类候位队列统计。' }}</p>
              </div>
              <div class="customer-ahead-count"><strong>{{ current.aheadCount }}</strong> 组</div>
            </div>
            <p v-if="current.status === 'WAITING' && estimate?.minutesLow != null" class="customer-estimate">
              预计等候 {{ estimate.minutesLow }}～{{ estimate.minutesHigh }} 分钟
              <small>按近 30 天同类桌位周转及当前候位估算</small>
            </p>
            <div v-else class="customer-completed">
              <span class="customer-completed-icon">
                <Check v-if="current.status === 'DINING' || current.status === 'COMPLETED'" :size="20" aria-hidden="true" />
                <Clock3 v-else :size="20" aria-hidden="true" />
              </span>
              <div>
                <h2 v-if="current.status === 'DINING' && current.tableCode">已入座 {{ current.tableCodes?.join(' + ') || current.tableCode }} 桌</h2>
                <h2 v-else>{{ ticketStatusLabel[current.status] }}</h2>
                <p v-if="current.status === 'DINING'">祝您用餐愉快。</p>
                <p v-else-if="current.status === 'COMPLETED'">感谢光临。</p>
                <p v-else>如需继续候位，请重新取号。</p>
              </div>
            </div>
            <div class="customer-pass-facts">
              <div>
                <Users :size="16" aria-hidden="true" />
                <span>{{ current.partySize }} 人 · {{ current.category }} 类</span>
              </div>
              <div>
                <Clock3 :size="16" aria-hidden="true" />
                <span>{{ formatTime(current.createdAt) }} 取号</span>
              </div>
            </div>
          </div>
        </article>

        <details v-if="identity && canCancel" class="customer-edit customer-qr">
          <summary>手机扫码查号</summary>
          <TicketQr :key="identity.id" :ticket-id="identity.id" :token="identity.token" />
        </details>

        <section v-if="editOpen" class="customer-edit" aria-labelledby="edit-customer-heading">
          <header class="customer-section-heading">
            <h2 id="edit-customer-heading">{{ categoryChange ? '将重新取号' : '修改用餐需求' }}</h2>
            <button class="tf-button tf-link" type="button" :disabled="busy" @click="closeEdit">关闭</button>
          </header>
          <form v-if="!categoryChange" class="customer-form" @submit.prevent="saveNeeds()">
            <PartyFields v-model="editDraft" :compact="true" />
            <p v-if="error" class="customer-warning" role="alert">{{ error }}</p>
            <button class="tf-button tf-primary customer-submit" :disabled="busy" type="submit">
              {{ busy ? '正在保存…' : '保存需求' }} <Check :size="18" aria-hidden="true" />
            </button>
          </form>
          <div v-else class="customer-confirm">
            <p>{{ current.partySize }} 人改为 {{ categoryChange.partySize }} 人会更换排队类别。确认后，{{ current.number }} 将取消，新号码从该类队尾开始排队。</p>
            <p v-if="error" class="customer-warning" role="alert">{{ error }}</p>
            <div class="customer-confirm-actions">
              <button class="tf-button tf-secondary" type="button" :disabled="busy" @click="categoryChange = null">
                <ArrowLeft :size="16" aria-hidden="true" /> 返回修改
              </button>
              <button class="tf-button tf-primary" type="button" :disabled="busy" @click="saveNeeds(true)">
                {{ busy ? '正在取号…' : '确认重新取号' }}
              </button>
            </div>
          </div>
        </section>

        <section v-else-if="cancelOpen" class="customer-edit" aria-labelledby="cancel-customer-heading">
          <header class="customer-section-heading"><h2 id="cancel-customer-heading">取消 {{ current.number }}？</h2></header>
          <div class="customer-confirm">
            <p>取消后将失去本次候位顺序。</p>
            <p v-if="error" class="customer-warning" role="alert">{{ error }}</p>
            <div class="customer-confirm-actions">
              <button class="tf-button tf-secondary" type="button" :disabled="busy" @click="cancelOpen = false; error = ''">继续候位</button>
              <button class="tf-button tf-danger" type="button" :disabled="busy" @click="confirmCancel">
                {{ busy ? '正在取消…' : '确认取消' }}
              </button>
            </div>
          </div>
        </section>

        <div v-else-if="canCancel" class="customer-actions">
          <button v-if="current.status === 'WAITING'" class="tf-button tf-secondary" type="button" @click="openEdit">
            修改用餐需求 <ChevronRight :size="17" aria-hidden="true" />
          </button>
          <button class="tf-button tf-link customer-cancel-button" type="button" @click="cancelOpen = true; error = ''">
            取消排队
          </button>
        </div>

        <div v-else-if="terminal.has(current.status)" class="customer-actions">
          <button class="tf-button tf-primary customer-submit" type="button" :disabled="busy" @click="startOver">
            重新取号 <ArrowRight :size="18" aria-hidden="true" />
          </button>
        </div>
      </template>

      <footer class="customer-footer">
        <CircleHelp :size="16" aria-hidden="true" /> 大团体或其他用餐需求，请联系迎宾台。
      </footer>
    </div>
  </main>
</template>

<style scoped>
.customer-qr { padding: 12px 17px; }
.customer-qr summary { color: var(--accent-dark); font-weight: 700; cursor: pointer; font-size: .86rem; }
.customer-qr[open] summary { margin-bottom: 10px; }
.customer-demo { margin: 0 0 10px; color: #75461c; font-size: 12px; font-weight: 700; }
.customer-estimate { margin: 10px 0 0; padding: 8px 0; font-weight: 700; font-size: 13px; }
.customer-estimate small { display: block; margin-top: 3px; color: var(--muted); font-weight: 450; }
.customer-shell {
  --ticket-paper: #fffdf9;
  --ticket-line: #e8dfd4;
  background:
    radial-gradient(ellipse at 50% -20%, #edd4c0 0, transparent 58%),
    #f6f1e9;
  min-height: 100svh;
  padding: 24px 18px 29px;
  color: var(--ink);
}

.customer-wrap { max-width: 420px; margin: 0 auto; }
.customer-top, .customer-brand, .customer-signal, .customer-pass-meta,
.customer-pass-label, .customer-intro, .customer-call-heading, .customer-call-time,
.customer-ahead, .customer-pass-facts, .customer-pass-facts > div,
.customer-completed, .customer-confirm-actions, .customer-section-heading {
  display: flex;
  align-items: center;
}
.customer-top { justify-content: space-between; gap: 8px; margin-bottom: 27px; }
.customer-brand { gap: 10px; }
.customer-brand-mark, .customer-intro-icon, .customer-completed-icon {
  display: grid;
  place-items: center;
  flex: 0 0 auto;
}
.customer-brand-mark {
  width: 36px;
  height: 36px;
  border-radius: 11px;
  background: #a7442f;
  color: #fff4e9;
  box-shadow: inset 0 1px 0 rgb(255 255 255 / 16%);
}
.customer-brand div { display: flex; align-items: baseline; gap: 7px; }
.customer-brand strong { font-size: 20px; letter-spacing: -0.06em; }
.customer-brand div span { color: #6a5145; font-size: 11px; font-weight: 700; }
.customer-signal {
  gap: 6px;
  min-height: 36px;
  padding: 4px 0 4px 10px;
  border: 0;
  background: transparent;
  color: #564c42;
  font-size: 12px;
  white-space: nowrap;
  cursor: pointer;
}
.customer-signal:hover { color: #963b27; }
.customer-intake, .customer-edit, .customer-loading {
  border: 1px solid var(--ticket-line);
  border-radius: 24px;
  background: var(--ticket-paper);
  box-shadow: 0 14px 36px rgb(71 48 32 / 7%);
}
.customer-intake { padding: 21px; }
.customer-intro { gap: 12px; margin-bottom: 21px; }
.customer-intro-icon {
  width: 47px;
  height: 47px;
  border-radius: 14px;
  background: #faede4;
  color: #963b27;
}
.customer-intro h1 { margin: 0 0 5px; font-size: 25px; line-height: 1.22; letter-spacing: -0.055em; }
.customer-intro p, .customer-ahead p, .customer-call p, .customer-completed p { margin: 0; color: #67554b; font-size: 13px; line-height: 1.55; }
.customer-form { display: grid; gap: 15px; }
.customer-submit { min-height: 48px; width: 100%; display: flex; justify-content: center; gap: 9px; }
.customer-loading { display: grid; place-items: center; gap: 13px; padding: 40px 16px; color: #963b27; }
.customer-loading h1 { margin: 0; font-size: 19px; color: var(--ink); }
.customer-notice, .customer-warning { margin: 0 0 12px; border-radius: 11px; padding: 10px 12px; font-size: 13px; line-height: 1.45; }
.customer-notice { display: flex; gap: 7px; align-items: center; background: #e7efe5; color: #2f5b43; }
.customer-notice svg { flex: 0 0 auto; }
.customer-warning { background: #fff0e4; color: #8a3e24; }
.customer-form .customer-warning { margin: 0; }
.customer-pass {
  border: 1px solid var(--ticket-line);
  border-radius: 24px;
  overflow: hidden;
  background: var(--ticket-paper);
  box-shadow: 0 14px 36px rgb(71 48 32 / 9%);
}
.customer-pass-top {
  position: relative;
  isolation: isolate;
  padding: 18px 20px 19px;
  overflow: hidden;
  background: #fbede3;
}
.customer-pass-top::before {
  content: '';
  position: absolute;
  z-index: -1;
  inset: 0;
  background: repeating-radial-gradient(circle at 92% 85%, transparent 0 15px, #8b432315 16px 17px, transparent 18px 29px);
  opacity: .85;
  mask-image: linear-gradient(to left, black, transparent 65%);
}
.customer-pass.called .customer-pass-top { background: #a3422f; color: #fff8f1; }
.customer-pass.called .customer-pass-top::before { background: repeating-radial-gradient(circle at 92% 85%, transparent 0 15px, #ffe4d129 16px 17px, transparent 18px 29px); }
.customer-pass.dining .customer-pass-top { background: #e9efe5; }
.customer-pass.finished .customer-pass-top { background: #f2ede8; }
.customer-pass-meta { justify-content: space-between; gap: 8px; }
.customer-pass-label { gap: 6px; font-size: 12px; font-weight: 700; }
.customer-pass-status {
  padding: 5px 9px;
  border-radius: 100px;
  background: #fff9f3;
  color: #78452f;
  font-size: 11px;
  font-weight: 750;
}
.called .customer-pass-status { color: #8b3222; }
.dining .customer-pass-status { color: #33563c; }
.customer-pass-number {
  position: relative;
  margin: 13px 0 3px;
  font-size: clamp(52px, 20vw, 88px);
  line-height: .96;
  font-weight: 750;
  letter-spacing: -.01em;
  overflow-wrap: anywhere;
  font-variant-numeric: tabular-nums;
}
.customer-pass-date { margin: 9px 0 0; opacity: .85; font-size: 12px; }
.customer-pass-lower { position: relative; padding: 14px 20px; border-top: 1px dashed #d7c6b7; }
.customer-pass-lower::before, .customer-pass-lower::after {
  content: '';
  position: absolute;
  width: 13px;
  height: 13px;
  top: -7px;
  border-radius: 50%;
  background: #f6f1e9;
  border: 1px solid var(--ticket-line);
}
.customer-pass-lower::before { left: -8px; }
.customer-pass-lower::after { right: -8px; }
.customer-ahead, .customer-call-time { justify-content: space-between; gap: 10px; }
.customer-ahead h2, .customer-call h2, .customer-completed h2 { margin: 0 0 4px; font-size: 17px; letter-spacing: -.035em; }
.customer-ahead-count { color: #8c3726; white-space: nowrap; font-size: 13px; font-weight: 700; }
.customer-ahead-count strong { font-size: 42px; line-height: 1; font-variant-numeric: tabular-nums; }
.customer-call-heading { gap: 9px; color: #963b27; }
.customer-call-time { flex-wrap: wrap; margin-top: 10px; padding: 9px 10px; border-radius: 8px; background: #fbeddf; color: #79402d; font-size: 12px; }
.customer-call-time strong { font-variant-numeric: tabular-nums; }
.customer-call-limit { margin-left: auto; }
.customer-call-limit strong { padding-left: 2px; font-size: 15px; }
.customer-completed { gap: 10px; }
.customer-completed-icon { width: 36px; height: 36px; border-radius: 11px; background: #e9efe5; color: #44604b; }
.customer-pass-facts { justify-content: space-between; flex-wrap: wrap; gap: 6px 12px; margin-top: 14px; padding-top: 11px; border-top: 1px solid #eae1d8; color: #67554b; font-size: 12px; }
.customer-pass-facts > div { gap: 6px; }
.customer-actions { display: grid; gap: 6px; margin-top: 14px; }
.customer-actions .tf-secondary { justify-content: space-between; min-height: 45px; padding-inline: 14px; background: #fffaf5; }
.customer-cancel-button { justify-self: center; min-height: 39px; }
.customer-edit { margin-top: 14px; padding: 14px 15px 16px; border-radius: 17px; }
.customer-section-heading { justify-content: space-between; gap: 9px; margin-bottom: 9px; }
.customer-section-heading h2 { font-size: 17px; margin: 0; }
.customer-section-heading button { min-height: 33px; }
.customer-confirm > p { font-size: 14px; line-height: 1.55; margin: 0 0 11px; color: #69554a; }
.customer-confirm-actions { flex-wrap: wrap; gap: 8px; }
.customer-confirm-actions > button { flex: 1 1 auto; }
.customer-footer { margin: 18px 0 0; display: flex; justify-content: center; align-items: center; gap: 7px; color: #66584e; font-size: 12px; }
.customer-footer svg { flex: 0 0 auto; }
@media (max-width: 375px) {
  .customer-shell { padding: 18px 14px 23px; }
  .customer-top { margin-bottom: 22px; }
  .customer-intake, .customer-pass-top, .customer-pass-lower { padding-left: 16px; padding-right: 16px; }
}
</style>
