<script setup lang="ts">
import { ChevronDown, Minus, Plus } from 'lucide-vue-next'
import { featureLabel } from '../lib/types'
import type { Feature, TicketInput } from '../lib/types'

const form = defineModel<TicketInput>({ required: true })
const props = defineProps<{ compact?: boolean }>()
const locations: Feature[] = ['WINDOW', 'QUIET', 'NEAR_ENTRANCE', 'AWAY_FROM_ENTRANCE']
const facilities: Feature[] = ['CHILD_CHAIR', 'STROLLER_SPACE']

function setSize(size: number) {
  form.value = { ...form.value, partySize: Math.min(10, Math.max(1, size)) }
}

function setChoice(feature: Feature) {
  const opposing: Partial<Record<Feature, Feature>> = {
    NEAR_ENTRANCE: 'AWAY_FROM_ENTRANCE', AWAY_FROM_ENTRANCE: 'NEAR_ENTRANCE',
  }
  const current = opposing[feature]
  const selected = form.value.preferred.includes(feature)
  const preferred = form.value.preferred.filter(value => value !== feature && (selected || value !== current))
  if (!selected) preferred.push(feature)
  form.value = { ...form.value, required: [], preferred }
}

function addNote(feature: Feature) {
  const text = featureLabel[feature]
  if (form.value.note.includes(text)) return
  const note = [form.value.note.trim(), '需要' + text].filter(Boolean).join('；')
  if ([...note].length <= 500) form.value = { ...form.value, note }
}
</script>

<template>
  <div class="party-fields" :class="{ 'party-compact': props.compact }">
    <div class="party-size">
      <div>
        <span class="party-label">用餐人数</span>
        <small>含同行儿童</small>
      </div>
      <div class="party-counter" role="group" aria-label="用餐人数">
        <button class="tf-icon-button" type="button" aria-label="减少一人" :disabled="form.partySize <= 1" @click="setSize(form.partySize - 1)"><Minus :size="17" /></button>
        <output aria-live="polite">{{ form.partySize }}</output>
        <button class="tf-icon-button" type="button" aria-label="增加一人" :disabled="form.partySize >= 10" @click="setSize(form.partySize + 1)"><Plus :size="17" /></button>
      </div>
    </div>

    <details class="party-details">
      <summary>位置偏好和备注 <ChevronDown :size="15" /></summary>
      <fieldset class="party-needs">
        <legend>位置偏好 <small>有合适空桌时优先安排</small></legend>
        <div class="party-selection">
          <button v-for="feature in locations" :key="feature" class="party-chip"
            :class="{ selected: form.preferred.includes(feature) }" :aria-pressed="form.preferred.includes(feature)"
            type="button" @click="setChoice(feature)">{{ featureLabel[feature] }}</button>
        </div>
      </fieldset>
      <label class="tf-field party-note">
        <span>备注（选填）</span>
        <textarea class="tf-input" :value="form.note" maxlength="500" rows="2" placeholder="例如需要儿童椅、推着婴儿车" @input="form = { ...form, note: ($event.target as HTMLTextAreaElement).value }" />
      </label>
      <div class="party-selection">
        <button v-for="feature in facilities" :key="feature" class="party-chip" type="button"
          @click="addNote(feature)">+ {{ featureLabel[feature] }}</button>
      </div>
      <small class="party-help">备注供领位员现场参考。</small>
    </details>
  </div>
</template>

<style scoped>
.party-fields { display: grid; gap: 1.1rem; }
.party-compact { gap: .82rem; }
.party-size { display: flex; justify-content: space-between; align-items: center; gap: .75rem; }
.party-label, .party-needs legend { display: block; color: var(--ink); font-weight: 700; font-size: .92rem; }
.party-size small { display: block; color: var(--muted); margin-top: .15rem; }
.party-counter { display: inline-flex; align-items: center; gap: .7rem; }
.party-counter output { min-width: 2ch; text-align: center; font-size: 1.4rem; font-weight: 800; font-variant-numeric: tabular-nums; }
.party-needs { padding: 0; margin: .65rem 0 0; border: 0; }
.party-needs legend small, .party-help { color: var(--muted); font-size: .73rem; font-weight: 450; }
.party-help { display: block; margin-top: .4rem; }
.party-selection { display: flex; flex-wrap: wrap; gap: .5rem; margin-top: .5rem; }
.party-chip { display: inline-flex; align-items: center; gap: .4rem; color: var(--muted); border-radius: .65rem; border: 1px solid var(--line); padding: .48rem .65rem; font-size: .85rem; cursor: pointer; }
.party-chip.selected { color: var(--accent-dark); background: var(--accent-soft); border-color: #d8a58f; }
.party-details { border-top: 1px solid var(--line); padding-top: .6rem; }
.party-details summary { display: flex; justify-content: space-between; align-items: center; color: var(--ink); font-size: .88rem; font-weight: 650; cursor: pointer; list-style: none; }
.party-details summary::-webkit-details-marker { display: none; }
.party-details[open] summary svg { transform: rotate(180deg); }
.party-note { margin-top: .6rem; }
.party-note textarea { resize: vertical; }
</style>
