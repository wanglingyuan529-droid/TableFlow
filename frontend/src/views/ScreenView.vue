<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { Bell, Maximize, QrCode, Ticket, Utensils } from 'lucide-vue-next'
import QRCode from 'qrcode'
import { getAppConfig, getScreen } from '../lib/api'
import { useRealtime } from '../lib/realtime'
import { businessDate, formatDuration, formatTime, useDemoClock, useNow } from '../lib/time'
import { categories, categoryLabel, type Screen } from '../lib/types'

const snapshot = shallowRef<Screen | null>(null)
const snapshotError = ref(false)
const customerUrl = ref<string | null>(null)
const qr = ref('')
const qrError = ref(false)
const now = useNow()
const demoMode = useDemoClock()
const voiceSupported = 'speechSynthesis' in window
const voiceEnabled = ref(false)
let seenCalls = new Set<string>()
let voiceGeneration = 0
let silenceSnapshot = true
const docSupportsFullscreen = Boolean(document.fullscreenEnabled)

const { status: connection, refreshNow } = useRealtime(loadSnapshot)
const calls = computed(() => snapshot.value?.calls.filter(call => Date.parse(call.holdUntil) > now.value) ?? [])
const clockTime = computed(() => new Date(now.value).toISOString())
const statusText = computed(() => {
  if (connection.value === 'offline' || snapshotError.value) return '正在重新连接'
  return connection.value === 'live' ? '实时更新' : '正在连接'
})

onMounted(loadCustomerUrl)
watch(connection, (status) => {
  if (status !== 'live') {
    voiceGeneration++
    silenceSnapshot = true
  }
  if (status === 'live' && !customerUrl.value) void loadCustomerUrl()
}, { flush: 'sync' })
watch(customerUrl, async (url, _, onCleanup) => {
  let discarded = false
  onCleanup(() => { discarded = true })
  qr.value = ''
  qrError.value = false
  if (!url) return
  try {
    const next = await QRCode.toDataURL(url, {
      width: 256, margin: 4, errorCorrectionLevel: 'M',
      color: { dark: '#292320', light: '#ffffff' },
    })
    if (!discarded) qr.value = next
  } catch {
    if (!discarded) qrError.value = true
  }
})

async function loadSnapshot() {
  const generation = voiceGeneration
  try {
    const next = await getScreen()
    const eligible = connection.value === 'live' && !silenceSnapshot && !snapshotError.value && snapshot.value !== null
      && generation === voiceGeneration
    if (voiceEnabled.value && eligible) {
      for (const call of [...next.calls].reverse()) {
        if (!seenCalls.has(callKey(call))) speakCall(call.number)
      }
    }
    seenCalls = new Set(next.calls.map(callKey))
    snapshot.value = next
    snapshotError.value = false
    if (connection.value === 'live' && generation === voiceGeneration) silenceSnapshot = false
  } catch {
    snapshotError.value = true
  }
}

function callKey(call: Screen['calls'][number]) {
  return `${call.businessDate}/${call.number}/${call.callId ?? call.calledAt}`
}

function speakCall(number: string) {
  const announcement = new SpeechSynthesisUtterance(`请 ${number.split('').join(' ')} 号顾客到迎宾台。`)
  announcement.lang = 'zh-CN'
  announcement.rate = .88
  window.speechSynthesis.speak(announcement)
}

function toggleVoice() {
  voiceEnabled.value = !voiceEnabled.value
  if (!voiceEnabled.value) {
    window.speechSynthesis.cancel()
    return
  }
  const confirmation = new SpeechSynthesisUtterance('语音叫号已开启。')
  confirmation.lang = 'zh-CN'
  window.speechSynthesis.speak(confirmation)
}

function fallbackProgressUrl() {
  const localAddress = ['localhost', '::1', '[::1]', '0.0.0.0']
  if (localAddress.includes(location.hostname) || /^127\./.test(location.hostname)) return null
  return new URL('/progress', location.origin).href
}

async function loadCustomerUrl() {
  try {
    const locationForPhone = (await getAppConfig()).customerUrl
    customerUrl.value = locationForPhone ? new URL('/progress', locationForPhone).href : fallbackProgressUrl()
  } catch {
    customerUrl.value = fallbackProgressUrl()
  }
}

async function enterFullscreen() {
  if (document.fullscreenElement) {
    await document.exitFullscreen().catch(() => undefined)
  } else {
    await document.documentElement.requestFullscreen().catch(() => undefined)
  }
}

function showClock(deadline: string) {
  return formatDuration((Date.parse(deadline) - now.value) / 1000)
}
</script>

<template>
  <main class="callboard">
    <header class="callboard-top">
      <div class="callboard-brand">
        <span class="callboard-logo"><Utensils :size="21" aria-hidden="true" /></span>
        <div><strong>开桌</strong> <span>TableFlow</span></div>
      </div>
      <div class="callboard-controls">
        <span v-if="demoMode" class="callboard-time">课堂演示</span>
        <span class="callboard-time"><span aria-hidden="true" class="callboard-connection-dot" :class="{ 'is-live': connection === 'live' && !snapshotError }"></span>{{ statusText }}</span>
        <button v-if="voiceSupported" class="callboard-voice" type="button" :aria-pressed="voiceEnabled" @click="toggleVoice">
          <Bell :size="15" />{{ voiceEnabled ? '语音已开启' : '开启语音' }}
        </button>
        <time :datetime="clockTime">{{ formatTime(clockTime) }}</time>
        <button v-if="docSupportsFullscreen" type="button" class="callboard-fullscreen" aria-label="切换全屏" title="切换全屏" @click="enterFullscreen">
          <Maximize :size="18" aria-hidden="true" />
        </button>
      </div>
    </header>

    <div class="callboard-grid">
      <section class="callboard-main" aria-labelledby="callboard-title">
        <header class="callboard-main-head">
          <div class="callboard-title-icon"><Bell :size="27" :stroke-width="1.7" aria-hidden="true" /></div>
          <div>
            <h1 id="callboard-title">正在叫号</h1>
            <p>请被叫到的顾客前往迎宾台。</p>
          </div>
          <button v-if="snapshotError" type="button" class="callboard-refresh" @click="refreshNow">重新读取</button>
        </header>

        <div v-if="calls.length" class="callboard-calls" :class="{ 'has-single': calls.length === 1, 'is-dense': calls.length > 6, 'is-full': calls.length > 12 }" aria-live="polite" aria-relevant="additions removals">
          <article
            v-for="(call, index) in calls"
            :key="call.businessDate + call.number"
            class="callboard-call"
            :class="{ 'is-latest': index === 0 }"
          >
            <div class="callboard-call-state">
              <span>{{ index === 0 ? '最新呼叫' : '请到迎宾台' }}</span>
              <span v-if="call.businessDate !== businessDate(now)">{{ call.businessDate.slice(5) }}</span>
            </div>
            <div class="callboard-number">{{ call.number }}</div>
            <div class="callboard-call-footer">
              <span>{{ call.tableCodes?.join(' + ') || call.tableCode }} 桌</span>
              <span aria-label="剩余保留时间">{{ showClock(call.holdUntil) }}</span>
            </div>
          </article>
        </div>

        <div v-else class="callboard-empty" aria-live="polite">
          <span class="callboard-empty-symbol"><Ticket :size="42" :stroke-width="1.25" aria-hidden="true" /></span>
          <h2>{{ snapshotError ? '叫号信息暂时不可用' : snapshot ? '暂无叫号' : '正在读取叫号信息' }}</h2>
          <p v-if="snapshot && !snapshotError">请留意屏幕上的号码。</p>
        </div>
      </section>

      <aside class="callboard-side">
        <section class="callboard-queue" aria-labelledby="callboard-queue-title">
          <header><h2 id="callboard-queue-title">正在候位</h2><span>组数</span></header>
          <div v-for="category in categories" :key="category" class="callboard-queue-row">
            <span class="callboard-category">{{ category }}</span>
            <span>{{ categoryLabel[category] }}</span>
            <strong>{{ snapshot?.waitingCounts[category] ?? '—' }}</strong>
          </div>
        </section>

        <section class="callboard-qr" aria-labelledby="callboard-qr-title">
          <div class="callboard-qr-visual">
            <img v-if="qr" :src="qr" alt="手机扫码查号二维码" width="160" height="160" />
            <QrCode v-else :size="47" :stroke-width="1.25" aria-hidden="true" />
          </div>
          <div>
            <h2 id="callboard-qr-title">手机扫码查号</h2>
            <p v-if="customerUrl && qr">查看候位和叫号，也可自助取号</p>
            <p v-else-if="qrError">可在手机浏览器中打开下方地址。</p>
            <p v-else>当前仅本机可访问；开启局域网访问后显示二维码。</p>
          </div>
          <a v-if="customerUrl" :href="customerUrl" target="_blank" rel="noopener">{{ customerUrl }}</a>
        </section>
      </aside>
    </div>
  </main>
</template>

<style scoped>
.callboard-voice { display: inline-flex; align-items: center; gap: 5px; padding: 4px 9px; border: 1px solid #805c49; border-radius: 7px; color: #f5dbc9; white-space: nowrap; font-size: 12px; }
.callboard-voice[aria-pressed='true'] { background: #543425; }
.callboard {
  --board-paper: #281f1b;
  --board-edge: #46362d;
  --board-muted: #c9b3a5;
  --board-clay: #edac89;
  min-height: 100svh;
  padding: clamp(17px, 2.3vw, 40px);
  display: flex;
  flex-direction: column;
  gap: clamp(16px, 2.3vw, 36px);
  color: #fff6eb;
  background: radial-gradient(ellipse at 33% -24%, #583b29, transparent 56%), #1b1715;
}
.callboard-top, .callboard-brand, .callboard-controls, .callboard-time, .callboard-main-head,
.callboard-call-state, .callboard-call-footer, .callboard-queue header {
  display: flex;
  align-items: center;
}
.callboard-top { justify-content: space-between; gap: 12px; }
.callboard-brand { gap: 12px; line-height: 1; }
.callboard-brand strong { font-size: clamp(23px, 3vw, 46px); letter-spacing: -.08em; }
.callboard-brand div span { margin-left: 5px; font-size: clamp(12px, 1.15vw, 18px); font-weight: 650; color: var(--board-muted); }
.callboard-logo, .callboard-title-icon, .callboard-empty-symbol { display: grid; place-items: center; flex: 0 0 auto; }
.callboard-logo { width: 42px; height: 42px; background: #c46f50; border-radius: 12px; color: #1c1513; }
.callboard-controls { gap: clamp(8px, 1.4vw, 26px); white-space: nowrap; color: var(--board-muted); }
.callboard-controls time { font-size: clamp(15px, 1.45vw, 25px); font-weight: 650; font-variant-numeric: tabular-nums; color: #fdf2e8; }
.callboard-time { gap: 7px; font-size: clamp(11px, .95vw, 16px); }
.callboard-connection-dot { width: 7px; height: 7px; border-radius: 50%; background: #e2af62; }
.callboard-connection-dot.is-live { background: #9dc79e; box-shadow: 0 0 10px #9dc7966b; }
.callboard-fullscreen, .callboard-refresh {
  display: grid; place-items: center; border: 1px solid var(--board-edge); border-radius: 8px; background: #ffffff09;
  color: var(--board-muted); cursor: pointer;
}
.callboard-fullscreen { width: 37px; height: 37px; }
.callboard-fullscreen:hover, .callboard-refresh:hover { color: #fff6ec; border-color: var(--board-clay); }
.callboard-refresh { margin-left: auto; padding: 8px 11px; }
.callboard-grid {
  flex: 1 1 auto;
  display: grid;
  grid-template-columns: minmax(0, 3fr) minmax(229px, 1fr);
  gap: clamp(14px, 2.05vw, 38px);
  min-height: 0;
}
.callboard-main, .callboard-queue, .callboard-qr {
  min-width: 0;
  border: 1px solid var(--board-edge);
  border-radius: clamp(15px, 1.65vw, 25px);
  background: var(--board-paper);
}
.callboard-main { padding: clamp(16px, 2.05vw, 34px); display: flex; flex-direction: column; min-height: min(61vh, 400px); }
.callboard-main-head { gap: clamp(10px, 1.2vw, 18px); margin-bottom: clamp(18px, 2.2vw, 36px); }
.callboard-title-icon { color: var(--board-clay); background: #513224; width: clamp(40px, 4.2vw, 64px); height: clamp(40px, 4.2vw, 64px); border-radius: 13px; }
.callboard-main h1, .callboard-main p { margin: 0; }
.callboard-main h1 { font-size: clamp(22px, 2.3vw, 42px); letter-spacing: -.065em; line-height: 1.08; }
.callboard-main-head p { margin-top: 6px; font-size: clamp(12px, 1.15vw, 20px); color: var(--board-muted); }
.callboard-calls { flex: 1; display: grid; align-content: start; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: clamp(7px, 1vw, 16px); }
.callboard-call {
  min-width: 0;
  border: 1px solid #735343;
  border-radius: clamp(10px, 1.15vw, 17px);
  padding: clamp(8px, 1.25vw, 21px);
  background: #382920;
  display: flex;
  flex-direction: column;
  gap: clamp(3px, .5vw, 10px);
}
.callboard-call.is-latest { color: #211813; background: #e8a582; border-color: #e8a582; }
.callboard-call-state, .callboard-call-footer { justify-content: space-between; gap: 4px; line-height: 1.1; color: #d7bcaa; font-size: clamp(11px, 1.15vw, 19px); }
.is-latest .callboard-call-state, .is-latest .callboard-call-footer { color: #422b21; }
.callboard-number {
  font-size: clamp(28px, 5.3vw, 99px);
  font-weight: 760;
  line-height: 1.05;
  letter-spacing: .01em;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}
.callboard-call-footer { margin-top: auto; font-variant-numeric: tabular-nums; }
.callboard-calls.has-single { align-content: stretch; grid-template-columns: 1fr; }
.has-single .callboard-call {
  min-height: 180px; justify-content: center; padding: clamp(18px, 3vw, 45px);
  background: radial-gradient(ellipse at 95% 0, #f8c5a5, transparent 70%), #e8a582;
}
.has-single .callboard-number { font-size: clamp(62px, 12vw, 205px); }
.has-single .callboard-call-footer { margin-top: 2px; }
.callboard-calls.is-dense { grid-template-columns: repeat(4, minmax(0, 1fr)); }
.callboard-calls.is-full { grid-template-columns: repeat(5, minmax(0, 1fr)); }
.is-dense .callboard-number { font-size: clamp(25px, 3.65vw, 65px); }
.is-dense .callboard-call { padding: clamp(5px, .7vw, 15px); }
.is-full .callboard-number { font-size: clamp(20px, 2.65vw, 52px); }
.is-full .callboard-call-state, .is-full .callboard-call-footer { font-size: clamp(10px, .8vw, 15px); }
.callboard-empty { display: grid; flex: 1; justify-items: center; align-content: center; min-height: 230px; padding: 20px; text-align: center; }
.callboard-empty-symbol { margin-bottom: 15px; color: var(--board-clay); border: 1px solid #78533e; background: #33261e; border-radius: 20px; height: 74px; width: 74px; }
.callboard-empty h2 { margin: 0 0 8px; font-size: clamp(25px, 3.3vw, 54px); letter-spacing: -.07em; }
.callboard-empty p { color: var(--board-muted); font-size: clamp(13px, 1.2vw, 19px); }
.callboard-side { display: grid; align-content: start; gap: clamp(14px, 1.75vw, 32px); }
.callboard-queue { padding: clamp(13px, 1.55vw, 25px); }
.callboard-queue header { justify-content: space-between; gap: 5px; margin-bottom: clamp(7px, 1vw, 14px); }
.callboard-queue header span { color: var(--board-muted); font-size: clamp(11px, .9vw, 15px); }
.callboard-queue h2, .callboard-qr h2 { margin: 0; letter-spacing: -.05em; font-size: clamp(18px, 1.55vw, 34px); }
.callboard-queue-row {
  display: grid; grid-template-columns: 1.5em minmax(0, 1fr) auto; align-items: center; gap: .55em;
  padding: clamp(4px, .55vw, 10px) 0;
  border-top: 1px solid var(--board-edge);
  font-size: clamp(14px, 1.2vw, 24px);
  color: var(--board-muted);
}
.callboard-category {
  width: 1.5em; height: 1.5em; display: grid; place-items: center;
  border-radius: 5px; background: #442d23; color: var(--board-clay); font-variant-numeric: tabular-nums; font-weight: 750;
}
.callboard-queue-row strong { color: #fff6eb; font-size: clamp(19px, 1.9vw, 35px); font-variant-numeric: tabular-nums; }
.callboard-qr {
  display: flex; flex-wrap: wrap; align-items: center; gap: clamp(10px, 1.05vw, 20px);
  padding: clamp(12px, 1.25vw, 22px);
}
.callboard-qr-visual { display: grid; flex: 0 0 auto; place-items: center; width: clamp(82px, 8.9vw, 160px); aspect-ratio: 1; border-radius: 10px; overflow: hidden; background: #fff; color: #754d3b; }
.callboard-qr-visual img { width: 100%; height: auto; display: block; }
.callboard-qr > div:nth-child(2) { min-width: 0; flex: 1 1 65px; }
.callboard-qr p { color: var(--board-muted); margin: 5px 0 3px; font-size: clamp(11px, .95vw, 15px); }
.callboard-qr a { flex-basis: 100%; color: var(--board-clay); font-size: clamp(10px, .85vw, 15px); overflow-wrap: anywhere; }
@media (max-width: 760px) {
  .callboard-grid { grid-template-columns: 1fr; }
  .callboard-side { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 420px) {
  .callboard-brand div span { display: none; }
  .callboard-side { grid-template-columns: 1fr; }
  .callboard-calls, .callboard-calls.is-dense { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>
