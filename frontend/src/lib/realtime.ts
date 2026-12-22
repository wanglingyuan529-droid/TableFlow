import { onMounted, onUnmounted, readonly, ref } from 'vue'
import { defineStore, storeToRefs } from 'pinia'

type Status = 'connecting' | 'live' | 'offline'

const useConnection = defineStore('connection', () => {
  const status = ref<Status>('connecting')
  const listeners = new Set<() => void>()
  let source: EventSource | undefined

  function notify() {
    for (const listener of listeners) listener()
  }

  function connect() {
    if (source) return
    status.value = navigator.onLine ? 'connecting' : 'offline'
    if (!navigator.onLine) return
    source = new EventSource('/api/events')
    source.onopen = () => {
      status.value = 'live'
      notify()
    }
    source.addEventListener('changed', notify)
    source.onerror = () => { status.value = 'offline' }
  }

  function offline() {
    status.value = 'offline'
    source?.close()
    source = undefined
  }

  function online() {
    connect()
    notify()
  }

  function subscribe(listener: () => void) {
    if (listeners.size === 0) {
      window.addEventListener('offline', offline)
      window.addEventListener('online', online)
    }
    listeners.add(listener)
    connect()
    return () => {
      listeners.delete(listener)
      if (listeners.size === 0) {
        source?.close()
        source = undefined
        window.removeEventListener('offline', offline)
        window.removeEventListener('online', online)
        status.value = 'connecting'
      }
    }
  }

  return { status, subscribe }
})

export function useRealtime(refresh: () => Promise<void> | void) {
  const connection = useConnection()
  let unsubscribe: (() => void) | undefined
  let active = true
  let queued = false
  let current: Promise<void> | undefined

  function refreshNow() {
    queued = true
    current ??= Promise.resolve().then(async () => {
      while (active && queued) {
        queued = false
        try {
          await refresh()
        } catch {
          // The view owns its error message and can keep its last snapshot.
        }
      }
    }).finally(() => { current = undefined })
    return current
  }

  onMounted(() => {
    unsubscribe = connection.subscribe(() => { void refreshNow() })
    void refreshNow()
  })
  onUnmounted(() => {
    active = false
    unsubscribe?.()
  })

  return { status: readonly(storeToRefs(connection).status), refreshNow }
}
