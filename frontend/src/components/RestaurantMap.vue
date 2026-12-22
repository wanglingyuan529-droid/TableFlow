<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, type CSSProperties } from 'vue'
import type { DiningTable, LinkedTables, TableStatus } from '../lib/types'

const props = defineProps<{
  tables: DiningTable[]
  selected: string | null
  recommended: string[]
  linkedTables?: LinkedTables[]
  dropTargets?: string[] | null
  mergeSelection?: string[] | null
  busy?: boolean
}>()

const emit = defineEmits<{ select: [code: string], place: [code: string] }>()

const planWidth = 900
const planHeight = 540
const host = ref<HTMLElement | null>(null)
const availableWidth = ref(planWidth)
const availableHeight = ref(planHeight)
const hovered = ref<string | null>(null)
let observer: ResizeObserver | undefined

const scale = computed(() => Math.min(
  availableWidth.value / planWidth,
  availableHeight.value / planHeight,
))
const stageConfig = computed(() => ({
  width: Math.floor(planWidth * scale.value),
  height: Math.floor(planHeight * scale.value),
  scaleX: scale.value,
  scaleY: scale.value,
}))
const planeStyle = computed(() => ({
  width: stageConfig.value.width + 'px',
  height: stageConfig.value.height + 'px',
  '--map-scale': scale.value,
}))

onMounted(() => {
  if (!host.value) return
  observer = new ResizeObserver(([entry]) => {
    if (!entry) return
    availableWidth.value = Math.max(entry.contentRect.width, 1)
    availableHeight.value = Math.max(entry.contentRect.height, 1)
  })
  observer.observe(host.value)
})
onUnmounted(() => observer?.disconnect())

const status = {
  AVAILABLE: { label: '空闲', ink: '#296249', fill: '#f7fbf3', stroke: '#86ad8e', seat: '#c4d5bc', edge: '#a5ba9f' },
  RESERVED: { label: '已保留', ink: '#6c4c87', fill: '#f4edf9', stroke: '#ac92bd', seat: '#d9c8e5', edge: '#b9a5c6' },
  OCCUPIED: { label: '用餐中', ink: '#9d4235', fill: '#fae9e3', stroke: '#ce8b7b', seat: '#ebc0b1', edge: '#d39f8f' },
  CLEANING: { label: '待清台', ink: '#8c5e12', fill: '#fbf3dc', stroke: '#c5a157', seat: '#e9d19b', edge: '#c9af74' },
  DISABLED: { label: '暂停', ink: '#686b68', fill: '#f0efec', stroke: '#a8aaa4', seat: '#dedfda', edge: '#babeaf' },
} satisfies Record<TableStatus, { label: string; ink: string; fill: string; stroke: string; seat: string; edge: string }>

const paneWindows = [
  [44, 164], [171, 289], [296, 414], [421, 539], [546, 664], [671, 850],
]
const floorPlanks = Array.from({ length: 24 }, (_, index) => 34 + 21 * index)
const venueLabels = [
  { text: '落地窗', x: 20, y: 34, width: 850, align: 'center' },
  { text: '用 餐 大 厅', x: 58, y: 142 },
  { text: '家 庭 区', x: 561, y: 151 },
  { text: '包 间', x: 760, y: 153, width: 97, align: 'center' },
  { text: '入 口 区', x: 79, y: 409 },
  { text: '主 通 道', x: 457, y: 319 },
  { text: '迎宾台', x: 599, y: 463, width: 147, align: 'center' },
  { text: '入口', x: 454, y: 518, width: 94, align: 'center' },
]
const plants = [
  { x: 42, y: 139, radius: 12 }, { x: 861, y: 101, radius: 13 },
  { x: 43, y: 392, radius: 12 }, { x: 843, y: 312, radius: 14 },
  { x: 576, y: 483, radius: 16 }, { x: 793, y: 478, radius: 15 },
]
const leafPositions = [
  { x: 0, y: -7, rotation: 4 }, { x: 6, y: -2, rotation: 68 },
  { x: 4, y: 6, rotation: 146 }, { x: -4, y: 5, rotation: 232 },
  { x: -6, y: -3, rotation: 303 },
]

function furniture(table: DiningTable) {
  if (table.capacity === 2) return { width: 75, height: 45, radius: 10 }
  if (table.capacity === 4) return { width: 83, height: 55, radius: 13 }
  if (table.capacity === 6) return { width: 113, height: 61, radius: 17 }
  return { width: 102, height: 75, radius: 27 }
}

function chairs(table: DiningTable) {
  const { width, height, radius } = furniture(table)
  if (table.capacity === 2) return [
    { x: 0, y: -height / 2 - 6, rotation: 0 },
    { x: 0, y: height / 2 + 6, rotation: 180 },
  ]
  const chairRow = table.capacity === 4 ? [-20, 20] : [-width / 3, 0, width / 3]
  const rows = chairRow.flatMap(x => [
    { x, y: -height / 2 - 6, rotation: 0 },
    { x, y: height / 2 + 6, rotation: 180 },
  ])
  if (table.capacity < 10) return rows
  const sideOffset = Math.min(15, radius)
  return [...rows,
    { x: -width / 2 - 6, y: -sideOffset, rotation: 270 },
    { x: -width / 2 - 6, y: sideOffset, rotation: 270 },
    { x: width / 2 + 6, y: -sideOffset, rotation: 90 },
    { x: width / 2 + 6, y: sideOffset, rotation: 90 },
  ]
}

const furnitureLayout = computed(() => props.tables.map(table => ({
  ...table,
  ...furniture(table),
  chairs: chairs(table),
  tone: status[table.status],
  rank: props.recommended.indexOf(table.code),
})))

function tableButtonStyle(table: typeof furnitureLayout.value[number]): CSSProperties {
  return {
    left: table.x / planWidth * 100 + '%',
    top: table.y / planHeight * 100 + '%',
    width: table.width / planWidth * 100 + '%',
    height: table.height / planHeight * 100 + '%',
    color: table.tone.ink,
  }
}

const connectors = computed(() => props.linkedTables?.flatMap(group => {
  const left = furnitureLayout.value.find(table => table.code === group.first)
  const right = furnitureLayout.value.find(table => table.code === group.second)
  if (!left || !right) return []
  return [{ key: group.first + group.second, points: [left.x, left.y, right.x, right.y] }]
}) ?? [])

function allowDrop(event: DragEvent, code: string) {
  if (!props.dropTargets?.includes(code) || !event.dataTransfer) return
  event.preventDefault()
  event.dataTransfer.dropEffect = 'move'
}

function place(event: DragEvent, code: string) {
  if (!props.dropTargets?.includes(code)) return
  event.preventDefault()
  emit('place', code)
}
</script>

<template>
  <div ref="host" class="restaurant-map">
    <div class="plan-plane" :style="planeStyle">
      <div class="plan-art" aria-hidden="true">
        <v-stage :config="stageConfig">
          <v-layer :config="{ listening: false }">
            <v-rect :config="{ x: 17, y: 17, width: 866, height: 503, cornerRadius: 22, fill: '#dbccbb', opacity: 0.42 }" />
            <v-rect :config="{ x: 20, y: 14, width: 860, height: 496, cornerRadius: 16, fill: '#f3e9dc', stroke: '#a28b77', strokeWidth: 3 }" />
            <v-rect :config="{ x: 33, y: 42, width: 834, height: 91, cornerRadius: 12, fill: '#edf0e5' }" />
            <v-rect :config="{ x: 37, y: 151, width: 459, height: 236, cornerRadius: 15, fill: '#fbf5eb' }" />
            <v-rect :config="{ x: 545, y: 171, width: 133, height: 231, cornerRadius: 15, fill: '#f5eadb' }" />
            <v-rect :config="{ x: 70, y: 420, width: 303, height: 75, cornerRadius: 13, fill: '#f8efe4' }" />
            <v-line
              v-for="row in floorPlanks"
              :key="row"
              :config="{ points: [24, row, 876, row], stroke: '#baa58d', strokeWidth: 1, opacity: 0.18 }"
            />
            <v-line :config="{ points: [30, 397, 447, 397, 492, 415, 492, 490], stroke: '#c5af96', strokeWidth: 1, dash: [5, 6] }" />
            <v-line :config="{ points: [508, 145, 508, 388], stroke: '#d1bba2', strokeWidth: 1, dash: [4, 7] }" />
            <v-line
              v-for="([start = 0, end = 0], i) in paneWindows"
              :key="start"
              :config="{ points: [start, 22, end, 22], stroke: i % 2 === 0 ? '#9aafa1' : '#afc0b1', lineCap: 'round', strokeWidth: 10 }"
            />
            <v-line :config="{ points: [45, 21, 849, 21], stroke: '#e7f0e4', strokeWidth: 1 }" />
            <v-rect :config="{ x: 710, y: 143, width: 158, height: 144, cornerRadius: 13, fill: '#e9dbc9', opacity: 0.85 }" />
            <v-line :config="{ points: [709, 264, 709, 145, 869, 145, 869, 287, 744, 287], stroke: '#aa9078', lineCap: 'round', lineJoin: 'round', strokeWidth: 4 }" />
            <v-line :config="{ points: [710, 262, 736, 287], stroke: '#aa9078', lineCap: 'round', strokeWidth: 1.5 }" />
            <v-rect :config="{ x: 600, y: 446, width: 145, height: 42, cornerRadius: 12, fill: '#cfad8c', stroke: '#a88364', strokeWidth: 1.2 }" />
            <v-rect :config="{ x: 614, y: 453, width: 18, height: 12, cornerRadius: 2, fill: '#715d4e', opacity: 0.85 }" />
            <v-rect :config="{ x: 715, y: 454, width: 17, height: 12, cornerRadius: 2, fill: '#f3e9dc', opacity: 0.92 }" />
            <v-rect :config="{ x: 444, y: 496, width: 115, height: 23, cornerRadius: 7, fill: '#e9dcca' }" />
            <v-line :config="{ points: [442, 511, 442, 489, 474, 489], stroke: '#a28b77', strokeWidth: 2.4, lineCap: 'round', lineJoin: 'round' }" />
            <v-line :config="{ points: [559, 511, 559, 489, 527, 489], stroke: '#a28b77', strokeWidth: 2.4, lineCap: 'round', lineJoin: 'round' }" />
            <v-arrow :config="{ points: [501, 504, 501, 476], stroke: '#a57554', fill: '#a57554', strokeWidth: 1.6, pointerLength: 6, pointerWidth: 6 }" />
            <v-text
              v-for="label in venueLabels"
              :key="label.text"
              :config="{ ...label, fontSize: 13, fontStyle: '600', fill: '#7f634e', fontFamily: 'Microsoft YaHei, Arial, sans-serif' }"
            />
            <v-group v-for="plant in plants" :key="plant.x" :config="{ x: plant.x, y: plant.y }">
              <v-circle :config="{ y: 3, radius: plant.radius, fill: '#a48c76', opacity: 0.25 }" />
              <v-circle :config="{ radius: plant.radius, fill: '#d2b497', stroke: '#a18970', strokeWidth: 1 }" />
              <v-ellipse
                v-for="(leaf, index) in leafPositions"
                :key="index"
                :config="{ ...leaf, radiusX: 4, radiusY: 6, fill: index % 2 === 0 ? '#769071' : '#91a883' }"
              />
            </v-group>
          </v-layer>
          <v-layer :config="{ listening: false }">
            <v-line v-for="connector in connectors" :key="connector.key" :config="{
              points: connector.points, stroke: '#ae543a', strokeWidth: 12, lineCap: 'round',
            }" />
            <v-group v-for="table in furnitureLayout" :key="table.code" :config="{ x: table.x, y: table.y }">
              <v-rect
                v-if="table.rank >= 0 || table.code === selected || table.code === hovered || dropTargets?.includes(table.code)"
                :config="{
                  x: -table.width / 2 - 6, y: -table.height / 2 - 6,
                  width: table.width + 12, height: table.height + 12, cornerRadius: table.radius + 4,
                  fill: table.rank >= 0 ? '#f8e3ce' : '#fff6ec',
                  stroke: dropTargets?.includes(table.code) ? '#25704b' : table.code === selected ? '#a74527' : '#c9794f',
                  strokeWidth: table.code === selected || dropTargets?.includes(table.code) ? 3.5 : 2.2,
                  dash: table.rank > 0 && table.code !== selected ? [5, 4] : [],
                }"
              />
              <v-group v-for="(chair, index) in table.chairs" :key="index" :config="chair">
                <v-rect :config="{ x: -10, y: -8, width: 20, height: 17, cornerRadius: [6, 6, 4, 4], fill: table.tone.seat, stroke: table.tone.edge, strokeWidth: 1 }" />
                <v-line :config="{ points: [-6, -4, 6, -4], stroke: table.tone.edge, strokeWidth: 1, lineCap: 'round' }" />
              </v-group>
              <v-rect
                :config="{
                  x: -table.width / 2, y: -table.height / 2 + 3, width: table.width, height: table.height,
                  cornerRadius: table.radius, fill: '#897362', opacity: 0.17,
                }"
              />
              <v-rect
                :config="{
                  x: -table.width / 2, y: -table.height / 2, width: table.width, height: table.height,
                  cornerRadius: table.radius, fill: table.tone.fill, stroke: table.tone.stroke, strokeWidth: 1.7,
                }"
              />
              <v-line :config="{ points: [-table.width / 2 + 10, table.height / 2 - 4, table.width / 2 - 10, table.height / 2 - 4], stroke: table.tone.edge, strokeWidth: 1, opacity: 0.28, lineCap: 'round' }" />
            </v-group>
          </v-layer>
        </v-stage>
      </div>

      <button
        v-for="table in furnitureLayout"
        :key="table.code"
        class="plan-table"
        :class="{ 'plan-table--drop': dropTargets?.includes(table.code), 'plan-table--merge': mergeSelection?.includes(table.code) }"
        :style="tableButtonStyle(table)"
        type="button"
        :aria-label="table.code + '，' + (table.status === 'OCCUPIED' ? '' : table.capacity + '人桌，') + table.tone.label"
        :aria-pressed="mergeSelection ? mergeSelection.includes(table.code) : table.code === selected"
        :disabled="!!mergeSelection && (table.status !== 'AVAILABLE' || busy)"
        @pointerenter="hovered = table.code"
        @pointerleave="hovered = null"
        @dragover="allowDrop($event, table.code)"
        @drop="place($event, table.code)"
        @click="emit('select', table.code)"
      >
        <strong>{{ table.code }}</strong>
        <span class="plan-table__status">{{ table.status === 'OCCUPIED' ? '用餐中' : table.capacity + '人 · ' + table.tone.label }}</span>
        <span v-if="mergeSelection && table.status === 'AVAILABLE'" class="plan-table__check" aria-hidden="true">
          {{ mergeSelection.includes(table.code) ? '✓' : '' }}
        </span>
        <span
          v-if="table.rank >= 0"
          class="plan-table__rank"
          :class="{ 'plan-table__rank--first': table.rank === 0 }"
        >{{ table.rank === 0 ? '首选' : '备选' }}</span>
      </button>
    </div>
  </div>
</template>

<style scoped>
.plan-table--merge { outline: 2px solid #a74527; outline-offset: 3px; }
.plan-table__check { position: absolute; top: -5px; right: -5px; width: 14px; height: 14px; display: grid; place-items: center; border: 1px solid #a74527; border-radius: 3px; background: #fff9ee; color: #883820; font-size: 10px; line-height: 1; }
.plan-table--merge .plan-table__check { background: #a74527; color: white; }
.restaurant-map {
  display: grid;
  place-items: center;
  inline-size: 100%;
  block-size: 100%;
  min-inline-size: 0;
  min-block-size: 0;
  overflow: hidden;
}

.plan-plane {
  position: relative;
  isolation: isolate;
  flex: none;
}

.plan-art {
  position: absolute;
  inset: 0;
  pointer-events: none;
}

.plan-table {
  position: absolute;
  transform: translate(-50%, -50%);
  display: flex;
  align-items: center;
  justify-content: center;
  flex-direction: column;
  gap: calc(3px * var(--map-scale));
  min-width: 0;
  min-height: 0;
  padding: 0;
  border: 0;
  border-radius: calc(12px * var(--map-scale));
  background: transparent;
  outline-offset: 3px;
  cursor: pointer;
  line-height: 1.03;
  white-space: nowrap;
}

.plan-table > strong {
  font: 750 max(10px, calc(18px * var(--map-scale))) / 1 'Instrument Sans', 'Segoe UI', sans-serif;
  font-variant-numeric: tabular-nums;
  letter-spacing: 0.015em;
}

.plan-table__status {
  font-size: max(7px, calc(10px * var(--map-scale)));
  font-weight: 650;
}

.plan-table__rank {
  position: absolute;
  top: -0.9em;
  right: -0.45em;
  padding: 0.26em 0.41em;
  border: 1px solid #c28561;
  border-radius: 0.42em;
  background: #fff6eb;
  color: #964622;
  font-size: max(8px, calc(11px * var(--map-scale)));
  font-weight: 700;
  line-height: 1;
}

.plan-table__rank--first {
  border-color: #ac4c2c;
  background: #ac4c2c;
  color: #fffaf5;
}
.plan-table--drop {
  box-shadow: 0 0 0 2px #25704b;
}
</style>
