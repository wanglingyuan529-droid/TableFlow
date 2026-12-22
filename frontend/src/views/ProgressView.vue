<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { useRoute } from 'vue-router'
import { Bell, Ticket, UsersRound } from 'lucide-vue-next'
import { ApiError, getScreen, getTicketProgress } from '../lib/api'
import { useRealtime } from '../lib/realtime'
import { formatDuration, useNow } from '../lib/time'
import { categories, categoryLabel, ticketStatusLabel, type Screen } from '../lib/types'

const route = useRoute()
const now = useNow()
const progress = shallowRef<Awaited<ReturnType<typeof getTicketProgress>>>()
const screen = shallowRef<Screen>()
const error = ref('')
const params = computed(() => new URLSearchParams(route.hash.slice(1)))
const ticketId = computed(() => params.value.get('ticket'))
const key = computed(() => params.value.get('key'))
const personal = computed(() => route.hash.length > 1)
const visibleCalls = computed(() => screen.value?.calls.filter(call => Date.parse(call.holdUntil) > now.value) ?? [])

const { status, refreshNow } = useRealtime(load)
watch(() => route.hash, () => {
  progress.value = undefined
  screen.value = undefined
  void refreshNow()
})

async function load() {
  const hash = route.hash
  try {
    if (personal.value) {
      if (!ticketId.value || !key.value) throw new ApiError(404, 'INVALID_LINK', '')
      const value = await getTicketProgress(ticketId.value, key.value)
      if (route.hash === hash) progress.value = value
    } else {
      const value = await getScreen()
      if (route.hash === hash) screen.value = value
    }
    if (route.hash === hash) error.value = ''
  } catch (failure) {
    if (route.hash !== hash) return
    if (failure instanceof ApiError && failure.status === 404) {
      progress.value = undefined
      error.value = '这个查号链接已失效，请重新扫码或联系迎宾台。'
    } else {
      error.value = '暂时无法更新，连接恢复后会重新读取。'
    }
  }
}

function remaining(iso: string) {
  return formatDuration((Date.parse(iso) - now.value) / 1000)
}
</script>

<template>
  <main class="progress-page">
    <header><span class="mark"><Ticket :size="21" /></span><strong>开桌 <small>TableFlow</small></strong>
      <span class="connection">{{ status === 'live' && !error ? '实时更新' : '正在连接' }}</span>
    </header>
    <h1>{{ personal ? '我的候位进度' : '餐厅候位进度' }}</h1>
    <p v-if="error" role="status" class="tf-alert">{{ error }} <button type="button" class="tf-link" @click="refreshNow">重试</button></p>
    <section v-if="personal && progress" class="pass" aria-live="polite">
      <p class="label">{{ ticketStatusLabel[progress.status] }} · {{ progress.category }} 类</p>
      <strong class="number">{{ progress.number }}</strong>
      <template v-if="progress.status === 'WAITING'">
        <h2>前方还有 {{ progress.aheadCount }} 组</h2>
        <p>同类顾客的候位顺序会在这里实时更新。</p>
      </template>
      <template v-else-if="progress.status === 'CALLED'">
        <h2><Bell :size="19" />请前往迎宾台</h2>
        <p>已保留 {{ progress.tableCodes.join(' + ') }} 桌<span v-if="progress.holdUntil"> · 剩余 {{ remaining(progress.holdUntil) }}</span></p>
      </template>
      <p v-else-if="progress.status === 'DINING'">已入座 {{ progress.tableCodes.join(' + ') }} 桌</p>
    </section>
    <section v-else-if="!personal && screen" class="pass" aria-live="polite">
      <h2><Bell :size="19" />正在叫号</h2>
      <p v-if="!visibleCalls.length">暂无叫号</p>
      <ul v-else class="calls"><li v-for="call in visibleCalls" :key="call.callId"><strong>{{ call.number }}</strong>
        <span>{{ call.tableCodes?.join(' + ') || call.tableCode }} 桌</span></li></ul>
      <h2><UsersRound :size="19" />各类候位组数</h2>
      <dl class="counts"><template v-for="category in categories" :key="category">
        <dt>{{ category }} 类 · {{ categoryLabel[category] }}</dt><dd>{{ screen.waitingCounts[category] }} 组</dd>
      </template></dl>
    </section>
    <p v-else-if="!error" role="status">正在读取候位进度…</p>
    <RouterLink class="tf-button tf-primary entry" to="/customer">{{ personal ? '前往自助取号' : '取号 / 查看本机号码' }}</RouterLink>
    <p v-if="!personal" class="hint">前台代取的号码可扫小票专属二维码查看。</p>
  </main>
</template>

<style scoped>
.progress-page { max-width: 480px; min-height: 100svh; margin: auto; padding: 24px 18px; }
.progress-page header, h2 { display: flex; align-items: center; gap: 8px; }
.progress-page header strong { font-size: 18px; }
.mark { display: grid; place-items: center; width: 36px; height: 36px; border-radius: 10px; background: var(--accent-dark); color: #fff; }
.connection { margin-left: auto; font-size: .76rem; color: var(--muted); }
small, .hint, .pass p { color: var(--muted); font-size: .83rem; }
h1 { margin: 20px 0 12px; font-size: 1.75rem; font-weight: 750; }
h2 { font-weight: 700; margin: 6px 0; }
.pass { padding: 18px; border: 1px solid var(--line); border-radius: 16px; background: var(--paper); }
.pass .label { font-weight: 700; }
.number { display: block; font-size: clamp(3rem, 14vw, 4.5rem); line-height: 1.15; color: var(--accent-dark); letter-spacing: .01em; }
.counts { display: grid; grid-template-columns: 1fr auto; gap: .45rem; margin: .8rem 0 0; font-size: .9rem; }
.calls { padding: 0 0 .6rem; }
.calls li { display: flex; justify-content: space-between; padding: .35rem 0; border-bottom: 1px solid var(--line); }
.entry { display: flex; margin: 14px 0 6px; }
</style>
