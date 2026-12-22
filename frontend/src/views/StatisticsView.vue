<script setup lang="ts">
import { ArrowLeft, BarChart3, CalendarDays, Clock3, Sparkles, Ticket, Users } from 'lucide-vue-next'
import { BarChart, LineChart } from 'echarts/charts'
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components'
import { init, use } from 'echarts/core'
import type { EChartsType } from 'echarts/core'
import { CanvasRenderer } from 'echarts/renderers'
import { computed, onMounted, onUnmounted, ref, shallowRef, watch } from 'vue'
import { apiRequest } from '../lib/api'
import { useRealtime } from '../lib/realtime'
import { businessDate, useDemoClock, useNow } from '../lib/time'
import { categoryLabel } from '../lib/types'
import type { Category } from '../lib/types'

use([BarChart, LineChart, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer])

interface Report {
  date: string
  seatedGuests: number
  seatedParties: number
  averageWaitMinutes: number | null
  cancelled: number
  noShows: number
  hourly: { hour: number; issuedParties: number; seatedGuests: number }[]
  categories: { category: Category; seatedGuests: number; seatedParties: number;
    averageWaitMinutes: number | null; cancelled: number; noShows: number }[]
}

const now = useNow()
const demoMode = useDemoClock()
const today = computed(() => businessDate(now.value))
const date = ref('')
const report = shallowRef<Report | null>(null)
const traffic = ref<HTMLElement>()
const waiting = ref<HTMLElement>()
const question = ref('')
const answer = ref('')
const loadError = ref('')
const aiError = ref('')
const asking = ref(false)
let questionVersion = 0
let loadVersion = 0
let trafficChart: EChartsType | undefined
let waitChart: EChartsType | undefined
let observer: ResizeObserver | undefined
const colors = ['#ad5137', '#427764', '#8d7862']
const axis = { color: '#6d6559', fontSize: 11 }
const grid = { left: 12, right: 12, top: 30, bottom: 18, containLabel: true }

async function refresh() {
  const version = ++loadVersion
  const url = date.value ? `/api/staff/statistics?date=${date.value}` : '/api/staff/statistics'
  try {
    const next = await apiRequest<Report>(url)
    if (version === loadVersion) {
      report.value = next
      loadError.value = ''
    }
  } catch (error) {
    if (version === loadVersion) loadError.value = error instanceof Error ? error.message : '暂时无法读取经营记录。'
  }
}

const { refreshNow } = useRealtime(refresh)
watch(date, () => {
  questionVersion++
  asking.value = false
  answer.value = ''
  aiError.value = ''
  void refreshNow()
})

function draw(reportValue: Report) {
  trafficChart?.setOption({
    animation: false, color: colors, grid, tooltip: { trigger: 'axis' },
    legend: { textStyle: axis, top: 0 },
    xAxis: { type: 'category', boundaryGap: false, axisLabel: { ...axis, interval: 3 },
      data: reportValue.hourly.map(item => `${String(item.hour).padStart(2, '0')}:00`) },
    yAxis: { type: 'value', minInterval: 1, axisLabel: axis, splitLine: { lineStyle: { color: '#ede6dc' } } },
    series: [
      { type: 'line', name: '取号组数', smooth: true, data: reportValue.hourly.map(item => item.issuedParties) },
      { type: 'line', name: '接待人数', smooth: true, data: reportValue.hourly.map(item => item.seatedGuests) },
    ],
  })
  waitChart?.setOption({
    animation: false, color: [colors[1]], grid: { ...grid, top: 8 }, tooltip: { trigger: 'axis' },
    xAxis: { type: 'category', data: reportValue.categories.map(item => item.category + ' 类'), axisLabel: axis },
    yAxis: { type: 'value', axisLabel: { ...axis, formatter: '{value} 分' }, minInterval: 1,
      splitLine: { lineStyle: { color: '#ede6dc' } } },
    series: [{ type: 'bar', name: '平均候位（分钟）', data: reportValue.categories.map(item => item.averageWaitMinutes),
      barMaxWidth: 34, itemStyle: { borderRadius: [5, 5, 0, 0] } }],
  })
}

onMounted(() => {
  if (traffic.value) trafficChart = init(traffic.value)
  if (waiting.value) waitChart = init(waiting.value)
  observer = new ResizeObserver(() => { trafficChart?.resize(); waitChart?.resize() })
  if (traffic.value) observer.observe(traffic.value)
  if (waiting.value) observer.observe(waiting.value)
  if (report.value) draw(report.value)
})
watch(report, value => { if (value) draw(value) })
onUnmounted(() => {
  observer?.disconnect()
  trafficChart?.dispose()
  waitChart?.dispose()
  questionVersion++
})

async function ask() {
  const text = question.value.trim()
  const current = report.value
  if (!text || !current || asking.value) return
  const version = ++questionVersion
  asking.value = true
  aiError.value = ''
  answer.value = ''
  try {
    const result = await apiRequest<{ answer: string }>('/api/staff/statistics/analysis', 'POST', {
      date: current.date, question: text,
    })
    if (version === questionVersion) answer.value = result.answer
  } catch (error) {
    if (version === questionVersion) aiError.value = error instanceof Error ? error.message : '暂时无法生成分析。'
  } finally {
    if (version === questionVersion) asking.value = false
  }
}
</script>

<template>
  <main class="statistics">
    <header class="report-top">
      <RouterLink class="report-back" to="/"><ArrowLeft :size="18" />迎宾工作台</RouterLink>
      <span v-if="demoMode" class="report-demo">模拟数据</span>
    </header>

    <div class="report-title">
      <div><h1>经营统计</h1><p>看当天的候位、接待和弃号情况。</p></div>
      <label class="report-date">
        <CalendarDays :size="17" />
        <input type="date" aria-label="统计日期" :value="date || report?.date || today" :max="today"
          @change="date = ($event.target as HTMLInputElement).value" />
        <button v-if="date" class="tf-link" type="button" @click="date = ''">今天</button>
      </label>
    </div>

    <p v-if="loadError" class="tf-alert" role="alert">{{ loadError }} <button class="tf-link" @click="refreshNow">重试</button></p>

    <div class="report-stats" aria-label="接待汇总">
      <article><Users :size="20" /><span>接待人数</span><strong>{{ report?.seatedGuests ?? '—' }} <small>人</small></strong></article>
      <article><Ticket :size="20" /><span>接待组数</span><strong>{{ report?.seatedParties ?? '—' }} <small>组</small></strong></article>
      <article><Clock3 :size="20" /><span>平均候位</span><strong>{{ report?.averageWaitMinutes ?? '—' }} <small>分钟</small></strong></article>
      <article><BarChart3 :size="20" /><span>取消 / 过号</span><strong>{{ report?.cancelled ?? '—' }} / {{ report?.noShows ?? '—' }}</strong></article>
    </div>

    <div class="report-charts">
      <section class="report-card">
        <h2>分时客流</h2>
        <div ref="traffic" class="report-chart" aria-label="各小时取号组数与实际接待人数"></div>
        <details v-if="report" class="report-details">
          <summary>查看分时数据</summary>
          <table><thead><tr><th>时段</th><th>取号组数</th><th>接待人数</th></tr></thead>
            <tbody><tr v-for="item in report.hourly.filter(hour => hour.issuedParties || hour.seatedGuests)" :key="item.hour">
              <td>{{ String(item.hour).padStart(2, '0') }}:00</td><td>{{ item.issuedParties }}</td><td>{{ item.seatedGuests }}</td>
            </tr></tbody>
          </table>
        </details>
      </section>
      <section class="report-card">
        <h2>各类平均候位</h2>
        <div ref="waiting" class="report-chart" aria-label="各桌型平均候位分钟数"></div>
        <p class="report-caption">候位从取号计到实际入座。</p>
      </section>
    </div>

    <div class="report-bottom">
      <section class="report-card">
        <h2>按桌型查看</h2>
        <div class="report-table"><table>
          <thead><tr><th>桌型</th><th>接待</th><th>候位</th><th>取消</th><th>过号</th></tr></thead>
          <tbody><tr v-for="row in report?.categories" :key="row.category">
            <td><strong>{{ row.category }}</strong> {{ categoryLabel[row.category] }}</td>
            <td>{{ row.seatedGuests }} 人</td>
            <td>{{ row.averageWaitMinutes === null ? '—' : row.averageWaitMinutes + ' 分' }}</td>
            <td>{{ row.cancelled }}</td><td>{{ row.noShows }}</td>
          </tr></tbody>
        </table></div>
        <p class="report-caption">取消按取号日期归计，换号单独处理。过号按保留期结束日期归计。</p>
      </section>
      <section class="report-card report-ai">
        <h2><Sparkles :size="19" />AI 经营分析</h2>
        <form @submit.prevent="ask">
          <label class="tf-field">针对当天汇总数据提问
            <textarea v-model="question" class="tf-input" rows="3" maxlength="400"
              placeholder="哪类顾客等得最久？当天接待了多少人？" />
          </label>
          <button class="tf-button tf-primary" type="submit" :disabled="asking || !report || !question.trim()">
            {{ asking ? '正在分析…' : '生成分析' }}
          </button>
        </form>
        <p v-if="aiError" class="tf-alert" role="alert">{{ aiError }}</p>
        <p v-if="answer" class="report-answer" role="status">{{ answer }}</p>
      </section>
    </div>
  </main>
</template>

<style scoped>
.statistics { max-width: 1240px; min-height: 100vh; margin: 0 auto; padding: 26px clamp(16px, 4vw, 54px) 48px; }
.report-top, .report-title, .report-date, .report-back { display: flex; align-items: center; gap: 10px; }
.report-top, .report-title { justify-content: space-between; }
.report-back { font-size: 14px; font-weight: 750; color: var(--accent-dark); }
.report-demo { border-radius: 20px; padding: 5px 12px; font-size: 12px; background: #fbebd5; color: #794f1c; font-weight: 750; }
.report-title { margin: 25px 0 18px; }
.report-title h1 { margin: 0; font-size: clamp(32px, 4vw, 53px); font-weight: 780; line-height: 1.13; letter-spacing: -.04em; }
.report-title p, .report-caption { color: var(--muted); font-size: 13px; margin: 6px 0 0; }
.report-date { background: var(--paper); padding: 8px 12px; border: 1px solid var(--line); border-radius: 10px; }
.report-date input { min-width: 120px; }
.report-date button { white-space: nowrap; font-size: 12px; }
.report-stats, .report-charts, .report-bottom { display: grid; gap: 14px; margin: 14px 0; }
.report-stats { grid-template-columns: repeat(4, minmax(0, 1fr)); }
.report-charts { grid-template-columns: 1.6fr 1fr; }
.report-bottom { grid-template-columns: 1fr 1fr; }
.report-stats article, .report-card {
  min-width: 0; border: 1px solid var(--line); border-radius: 16px; background: var(--paper); padding: 16px 18px;
}
.report-stats article { display: grid; grid-template-columns: 20px 1fr; align-items: center; gap: 8px; color: var(--muted); font-size: 13px; }
.report-stats svg, .report-ai h2 svg { color: var(--accent); }
.report-stats strong { grid-column: 1 / -1; color: var(--ink); font-size: clamp(24px, 3vw, 36px); font-variant-numeric: tabular-nums; }
.report-stats small { font-size: 12px; color: var(--muted); font-weight: 550; }
.report-card h2 { margin: 0 0 14px; font-size: 18px; font-weight: 760; }
.report-chart { width: 100%; height: 210px; }
.report-details { color: var(--muted); font-size: 12px; }
.report-details summary { cursor: pointer; }
.report-table { overflow-x: auto; }
.report-card table { border-collapse: collapse; width: 100%; text-align: right; font-variant-numeric: tabular-nums; font-size: 12px; }
.report-card th, .report-card td { padding: 7px 4px; border-bottom: 1px solid var(--line); white-space: nowrap; }
.report-card th:first-child, .report-card td:first-child { text-align: left; }
.report-card th { color: var(--muted); }
.report-ai h2 { display: flex; gap: 8px; align-items: center; }
.report-ai form { display: grid; gap: 8px; }
.report-ai textarea { resize: vertical; }
.report-ai button { justify-self: start; }
.report-answer { border-left: 3px solid #bd795b; background: #faf2e9; border-radius: 0 7px 7px 0; padding: 10px 12px; font-size: 13px; line-height: 1.65; white-space: pre-wrap; }
@media(max-width: 700px) {
  .report-charts, .report-bottom { grid-template-columns: 1fr; }
  .report-stats { grid-template-columns: 1fr 1fr; }
  .report-title { align-items: flex-start; flex-direction: column; }
}
</style>
