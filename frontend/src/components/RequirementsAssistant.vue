<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { ArrowRight, ChevronDown, MessageSquareText, Sparkles } from 'lucide-vue-next'
import { identifyRequirements } from '../lib/aiRequirements'
import type { RequirementsDraft } from '../lib/aiRequirements'
import { featureLabel } from '../lib/types'
import type { TicketInput, TicketView } from '../lib/types'

const props = defineProps<{ ticket: TicketView }>()
const emit = defineEmits<{ review: [draft: TicketInput] }>()
const message = ref('')
const lastMessage = ref('')
const draft = ref<RequirementsDraft | null>(null)
const pending = ref(false)
const error = ref('')
const mayReview = computed(() => draft.value?.partySize != null && !draft.value.questions.length && !pending.value)
const source = computed(() => JSON.stringify({
  partySize: props.ticket.partySize,
  required: [...props.ticket.required].sort(),
  preferred: [...props.ticket.preferred].sort(),
  note: props.ticket.note,
}))
let activeRequest: AbortController | undefined

function invalidate() {
  activeRequest?.abort()
  activeRequest = undefined
  pending.value = false
}

watch(source, () => {
  invalidate()
  draft.value = null
  error.value = ''
})

onUnmounted(invalidate)

async function identify() {
  const utterance = message.value.trim()
  if (!utterance || pending.value) return

  const request = new AbortController()
  activeRequest = request
  pending.value = true
  error.value = ''
  const context = draft.value ?? props.ticket
  try {
    const result = await identifyRequirements(utterance, {
      partySize: context.partySize,
      required: context.required,
      preferred: context.preferred,
      note: context.note,
    }, draft.value?.questions ?? [], request.signal)
    if (activeRequest !== request) return
    draft.value = result
    lastMessage.value = utterance
    if (message.value.trim() === utterance) message.value = ''
  } catch (failure) {
    if (activeRequest !== request) return
    const description = failure instanceof Error ? failure.message : '暂时无法识别需求。'
    error.value = `${description} 可手动填写或重新识别。`
  } finally {
    if (activeRequest === request) {
      activeRequest = undefined
      pending.value = false
    }
  }
}

function review() {
  if (!mayReview.value || draft.value?.partySize == null) return
  emit('review', {
    partySize: draft.value.partySize,
    required: [],
    preferred: draft.value.preferred,
    note: draft.value.note,
  })
}
</script>

<template>
  <details class="requirements-assistant">
    <summary><Sparkles :size="14" aria-hidden="true" />AI 迎宾助手<ChevronDown class="assistant-chevron" :size="15" aria-hidden="true" /></summary>
    <div class="assistant-body">
      <label class="tf-field">
        <span>{{ draft?.questions.length ? '输入顾客的答复' : '输入顾客原话' }}</span>
        <textarea v-model="message" class="tf-input" maxlength="500" rows="3" placeholder="我们五位，推着婴儿车，最好靠窗。" />
      </label>
      <button v-if="ticket.note.trim() && !message" type="button" class="tf-link assistant-note" @click="message = ticket.note">
        <MessageSquareText :size="13" aria-hidden="true" />使用顾客备注
      </button>
      <button class="tf-button tf-secondary assistant-identify" type="button" :disabled="!message.trim() || pending" @click="identify">
        <Sparkles :size="14" aria-hidden="true" />{{ pending ? '正在识别…' : '识别需求' }}
      </button>
      <p v-if="pending" class="assistant-meta" role="status">正在请求 DeepSeek</p>
      <p v-if="error" class="tf-alert assistant-error" role="alert">{{ error }}</p>
      <div v-if="draft" class="assistant-preview" aria-live="polite">
        <p class="assistant-meta assistant-utterance">{{ lastMessage }}</p>
        <dl>
          <dt>人数</dt><dd>{{ draft.partySize == null ? '待确认' : `${draft.partySize} 人` }}</dd>
          <dt>偏好</dt><dd>{{ draft.preferred.map(feature => featureLabel[feature]).join('、') || '无' }}</dd>
          <dt>备注</dt><dd>{{ draft.note || '无' }}</dd>
        </dl>
        <ul v-if="draft.questions.length || draft.warnings.length" class="assistant-reminders">
          <li v-for="question in draft.questions" :key="question">{{ question }}</li>
          <li v-for="warning in draft.warnings" :key="warning">{{ warning }}</li>
        </ul>
        <button v-if="mayReview" class="tf-button tf-primary" type="button" @click="review">
          核对并修改需求<ArrowRight :size="14" aria-hidden="true" />
        </button>
      </div>
    </div>
  </details>
</template>

<style scoped>
.requirements-assistant { margin: 8px 0; border: 1px solid #e8dacb; border-radius: 9px; background: #fff9f2; color: #693d2c; }
.requirements-assistant summary { display: flex; align-items: center; gap: 6px; min-height: 34px; padding: 6px 9px; cursor: pointer; list-style: none; font-size: 12px; font-weight: 750; }
.requirements-assistant summary::-webkit-details-marker { display: none; }
.assistant-chevron { margin-left: auto; }
.requirements-assistant[open] .assistant-chevron { transform: rotate(180deg); }
.assistant-body { display: grid; gap: 7px; padding: 0 9px 9px; }
.assistant-body textarea { min-height: 58px; resize: vertical; }
.assistant-note { display: flex; align-items: center; gap: 4px; width: fit-content; font-size: 11px; }
.assistant-identify, .assistant-preview button { width: 100%; min-height: 32px; font-size: 12px; }
.assistant-meta { margin: 0; color: var(--muted); font-size: 11px; }
.assistant-error { margin: 0; padding: 5px 7px; font-size: 11px; }
.assistant-preview { border-top: 1px solid #eadccc; padding-top: 7px; }
.assistant-utterance { max-height: 4.4em; overflow: auto; overflow-wrap: anywhere; }
.assistant-preview dl { display: grid; grid-template-columns: max-content 1fr; gap: 4px 8px; margin: 7px 0; font-size: 11px; }
.assistant-preview dt { font-weight: 700; }
.assistant-preview dd { margin: 0; color: var(--ink); }
.assistant-reminders { padding-left: 16px; margin: 6px 0; color: var(--accent-dark); font-size: 11px; list-style: disc; overflow-wrap: anywhere; }
</style>
