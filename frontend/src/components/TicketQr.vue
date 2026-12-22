<script setup lang="ts">
import { ref, watch } from 'vue'
import QRCode from 'qrcode'
import { getAppConfig, getTracking } from '../lib/api'

const props = defineProps<{ ticketId: string; token?: string }>()
const qr = ref('')
const url = ref('')
const error = ref('')

watch(() => [props.ticketId, props.token] as const, async ([id, token], _, onCleanup) => {
  let stale = false
  onCleanup(() => { stale = true })
  qr.value = ''
  url.value = ''
  error.value = ''
  try {
    const { customerUrl } = await getAppConfig()
    if (!customerUrl) {
      if (!stale) error.value = '手机扫码需要开启局域网访问。'
      return
    }
    const { key } = await getTracking(id, token)
    const target = new URL('/progress', customerUrl)
    target.hash = new URLSearchParams({ ticket: id, key }).toString()
    const image = await QRCode.toDataURL(target.href, { width: 240, margin: 4, errorCorrectionLevel: 'M' })
    if (!stale) {
      qr.value = image
      url.value = target.href
    }
  } catch {
    if (!stale) error.value = '暂时无法生成查号码，请稍后重新打开。'
  }
}, { immediate: true })
</script>

<template>
  <div class="ticket-qr">
    <template v-if="qr">
      <img :src="qr" width="148" height="148" alt="本号码的手机查号二维码" />
      <div><strong>手机扫码查号</strong><p>查看前方组数和叫号状态</p>
        <a :href="url" rel="noopener noreferrer" target="_blank" class="tf-link">打开进度页</a>
      </div>
    </template>
    <p v-else role="status">{{ error || '正在生成查号码…' }}</p>
  </div>
</template>

<style scoped>
.ticket-qr { display: flex; align-items: center; flex-wrap: wrap; gap: .8rem; color: var(--ink); }
.ticket-qr img { width: 148px; aspect-ratio: 1; border-radius: 8px; }
.ticket-qr p { color: var(--muted); font-size: .82rem; margin: .18rem 0; }
.ticket-qr a { display: inline-block; font-size: .84rem; margin-top: .35rem; }
</style>
