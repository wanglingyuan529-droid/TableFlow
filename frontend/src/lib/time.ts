import { computed, onMounted, onUnmounted, ref } from 'vue'

const anchor = ref({ browserTime: Date.now(), serverTime: Date.now(), rate: 1 })
const demo = ref(false)
const timeFormat = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai', hour: '2-digit', minute: '2-digit', hourCycle: 'h23',
})
const dateFormat = new Intl.DateTimeFormat('sv-SE', {
  timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit',
})
let lastSync = 0

export function syncServerClock(iso: string | null, started: number, received: number, coarse = false, rate?: number) {
  const value = iso ? Date.parse(iso) : NaN
  if (!Number.isFinite(value) || started < lastSync) return
  lastSync = started
  demo.value = rate !== undefined
  anchor.value = { browserTime: (started + received) / 2, serverTime: value + (coarse ? 500 : 0), rate: rate ?? 1 }
}

export function useDemoClock() {
  return computed(() => demo.value)
}

export function useNow() {
  const now = ref(Date.now())
  let timer: number | undefined
  onMounted(() => {
    timer = window.setInterval(() => { now.value = Date.now() }, 250)
  })
  onUnmounted(() => window.clearInterval(timer))
  return computed(() => {
    const { browserTime, serverTime, rate } = anchor.value
    return serverTime + (Math.max(now.value, browserTime) - browserTime) * rate
  })
}

export function businessDate(now: number) {
  return dateFormat.format(now)
}

export function formatTime(iso: string | null) {
  return iso ? timeFormat.format(new Date(iso)) : '—'
}

export function formatDuration(seconds: number) {
  const total = Math.max(0, Math.ceil(seconds))
  const mins = Math.floor(total / 60)
  return `${String(mins).padStart(2, '0')}:${String(total % 60).padStart(2, '0')}`
}
