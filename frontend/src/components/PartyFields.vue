<script setup lang="ts">
import { ChevronDown, Minus, Plus } from 'lucide-vue-next'
import { categoryLabel, featureLabel } from '../lib/types'
import type { Category, Feature, TicketInput } from '../lib/types'

const form = defineModel<TicketInput>({ required: true })
const props = defineProps<{ compact?: boolean; category?: Category }>()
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
      <div class="party-size__text">
        <div class="party-size__heading">
          <span class="party-label">用餐人数</span>
          <span v-if="props.category" class="party-class">{{ props.category }} 类 · {{ categoryLabel[props.category] }}</span>
        </div>
        <small>含同行儿童</small>
      </div>
      <div class="party-counter" role="group" aria-label="用餐人数">
        <button class="tf-icon-button" type="button" aria-label="减少一人" :disabled="form.partySize <= 1" @click="setSize(form.partySize - 1)"><Minus :size="17" /></button>
        <output aria-live="polite">{{ form.partySize }}</output>
        <button class="tf-icon-button" type="button" aria-label="增加一人" :disabled="form.partySize >= 10" @click="setSize(form.partySize + 1)"><Plus :size="17" /></button>
      </div>
    </div>

    <details class="party-details">
      <summary><span>位置偏好和备注</span><small>选填</small><ChevronDown :size="16" /></summary>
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
.party-size__heading { display: flex; align-items: center; flex-wrap: wrap; gap: .45rem; }
.party-label, .party-needs legend { display: block; color: var(--ink); font-weight: 700; font-size: .92rem; }
.party-class { display: inline-flex; align-items: center; padding: .16rem .5rem; border-radius: 999px; background: var(--accent-soft); color: var(--accent-dark); font-size: .7rem; font-weight: 700; line-height: 1.4; white-space: nowrap; }
.party-size small { display: block; color: var(--muted); margin-top: .18rem; }
.party-counter { display: inline-flex; align-items: center; gap: .1rem; padding: .2rem; border: 1px solid var(--line); border-radius: .9rem; background: var(--paper); }
.party-counter .tf-icon-button { width: 36px; min-height: 36px; padding: 0; border-color: transparent; border-radius: .65rem; background: transparent; }
.party-counter .tf-icon-button:hover:not(:disabled) { background: #f0ebe1; }
.party-counter output { min-width: 2.2ch; text-align: center; font-size: 1.4rem; font-weight: 800; font-variant-numeric: tabular-nums; line-height: 1; }
.party-needs { padding: 0; margin: .65rem 0 0; border: 0; }
.party-needs legend small, .party-help { color: var(--muted); font-size: .73rem; font-weight: 450; }
.party-help { display: block; margin-top: .4rem; }
.party-selection { display: flex; flex-wrap: wrap; gap: .5rem; margin-top: .5rem; }
.party-chip { display: inline-flex; align-items: center; gap: .4rem; color: var(--muted); border-radius: .65rem; border: 1px solid var(--line); padding: .48rem .65rem; font-size: .85rem; background: var(--paper); cursor: pointer; transition: background-color .15s ease, border-color .15s ease, color .15s ease; }
.party-chip:hover { border-color: #d8b7a3; background: #fdf6ee; color: var(--ink); }
.party-chip.selected { color: var(--accent-dark); background: var(--accent-soft); border-color: #d8a58f; }
.party-details { border-top: 1px solid var(--line); margin-top: .15rem; padding-top: .7rem; }
.party-details summary { display: flex; align-items: center; gap: .4rem; padding-block: .15rem; color: var(--ink); font-size: .88rem; font-weight: 650; cursor: pointer; list-style: none; }
.party-details summary::-webkit-details-marker { display: none; }
.party-details summary small { margin-left: auto; color: var(--muted); font-size: .76rem; font-weight: 450; }
.party-details summary svg { flex: none; color: var(--muted); transition: transform .16s ease; }
.party-details summary:hover { color: var(--accent-dark); }
.party-details[open] summary svg { transform: rotate(180deg); }
.party-note { margin-top: .6rem; }
.party-note textarea { resize: vertical; }
</style>
