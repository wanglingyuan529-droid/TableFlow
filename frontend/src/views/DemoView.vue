<script setup lang="ts">
import { computed, nextTick, ref } from 'vue'
import {
  ArrowLeft, BarChart3, Clock3, FastForward, FlaskConical, LayoutGrid, Monitor,
  Pause, Play, Plus, RotateCcw, Soup, UsersRound,
} from 'lucide-vue-next'
import { ApiError, newRequestKey } from '../lib/api'
import { advanceDemo, controlDemo, demoArrivals, demoStatus, resetDemo } from '../lib/demo'
import type { DemoScenario, DemoSpeed, DemoStatus } from '../lib/demo'
import { useRealtime } from '../lib/realtime'
import { useNow } from '../lib/time'

const view = ref<DemoStatus | null>(null)
const pending = ref(false)
const error = ref('')
const note = ref('')
const scenario = ref<DemoScenario>('classroom')
const speed = ref<DemoSpeed>(1)
const dialog = ref<HTMLDialogElement | null>(null)
const options = [1, 10, 60, 120] as const
const scenarios = {
  classroom: { title: '答辩主线', description: '下一组 C006。C01 空闲，靠窗且能容纳婴儿车的 C02 待清台。' },
  peak: { title: '晚餐高峰', description: '包间已有顾客，D002 八人组候位。可试用合桌，查看模拟历史与排队数据。' },
}
let lastAttempt: { operation: string; key: string } | undefined

const now = useNow()
const time = computed(() => new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai', hour: '2-digit', minute: '2-digit', second: '2-digit', hourCycle: 'h23',
}).format(now.value))
const active = computed(() => view.value?.scenario != null)
const sceneName = computed(() => view.value?.scenario ? scenarios[view.value.scenario].title : '等待载入')

function show(result: DemoStatus) {
  view.value = result
  speed.value = result.speed
}
async function read() {
  if (pending.value) return
  try {
    show(await demoStatus())
    error.value = ''
  } catch (failure) {
    error.value = failure instanceof Error ? failure.message : '无法读取演示状态。'
  }
}

const { refreshNow, status: connection } = useRealtime(read)

async function run(operation: string, action: (key: string) => Promise<DemoStatus>, confirmation: string) {
  if (pending.value) return
  pending.value = true
  error.value = ''
  note.value = ''
  if (lastAttempt?.operation !== operation) {
    lastAttempt = { operation, key: newRequestKey() }
  }
  try {
    show(await action(lastAttempt.key))
    lastAttempt = undefined
    note.value = confirmation
  } catch (failure) {
    if (!(failure instanceof ApiError) || failure.status > 0) lastAttempt = undefined
    error.value = failure instanceof Error ? failure.message : '操作未完成，请重试。'
  } finally {
    pending.value = false
  }
}

async function confirmReset() {
  const selected = scenario.value
  dialog.value?.close()
  await nextTick()
  await run('reset:' + selected, key => resetDemo(selected, key), '已载入' + scenarios[selected].title + '，模拟时钟暂停在 18:20。')
}

function changeSpeed(value: DemoSpeed) {
  const running = view.value?.running ?? false
  void run('control:' + running + ':' + value, key => controlDemo(running, value, key), '倍率已更新。')
}

function toggle() {
  const running = !view.value?.running
  void run('control:' + running + ':' + speed.value, key => controlDemo(running, speed.value, key), running ? '模拟营业已开始。' : '模拟时钟已暂停。')
}
</script>

<template>
  <div class="demo-view">
    <header class="demo-masthead">
      <RouterLink to="/" class="demo-brand"><Soup :size="20" /><strong>开桌</strong><span>TableFlow</span></RouterLink>
      <nav aria-label="演示导航">
        <RouterLink to="/"><LayoutGrid :size="17" />工作台</RouterLink>
        <RouterLink to="/statistics"><BarChart3 :size="17" />经营统计</RouterLink>
        <RouterLink to="/screen"><Monitor :size="17" />叫号大屏</RouterLink>
      </nav>
    </header>

    <main class="demo-main">
      <RouterLink to="/" class="demo-back"><ArrowLeft :size="16" />返回迎宾工作台</RouterLink>
      <div class="demo-title">
        <div class="demo-icon"><FlaskConical :size="25" /></div>
        <div>
          <h1>模拟营业</h1>
          <p>在独立演示库中回放候位、用餐和翻台。</p>
        </div>
        <span v-if="view?.enabled" class="demo-badge">演示数据</span>
      </div>
      <p v-if="error" class="tf-alert" role="alert">{{ error }}</p>
      <button v-if="error && !view" type="button" class="tf-button tf-secondary" @click="refreshNow">重新读取</button>
      <p v-if="note" class="demo-feedback" role="status">{{ note }}</p>

      <section v-if="!view && !error" class="demo-panel" aria-live="polite">正在读取模拟状态…</section>
      <section v-else-if="view && !view.enabled" class="demo-panel demo-disabled">
        <h2>当前为正常营业模式</h2>
        <p>切换到演示数据库后，载入答辩场景或模拟一段经营过程。</p>
      </section>

      <div v-if="view?.enabled" class="demo-grid">
        <section class="demo-panel">
          <div class="demo-panel-head"><Clock3 :size="20" /><h2>模拟时钟</h2></div>
          <div class="demo-clock">
            <div>
              <div class="demo-clock-value">{{ time }}</div>
              <p>{{ sceneName }} · {{ view.running ? '模拟进行中' : '已暂停' }}</p>
            </div>
            <span class="demo-indicator" :class="{ running: view.running }"></span>
          </div>
          <div class="demo-speed" aria-label="模拟倍率">
            <button v-for="value in options" :key="value" type="button" :aria-pressed="speed === value"
              :disabled="pending || !active" @click="changeSpeed(value)">×{{ value }}</button>
          </div>
          <div class="demo-actions">
            <button type="button" class="tf-button tf-primary" :disabled="pending || !active" @click="toggle">
              <Pause v-if="view.running" :size="17" /><Play v-else :size="17" />
              {{ view.running ? '暂停' : '开始模拟' }}
            </button>
            <button type="button" class="tf-button tf-secondary" :disabled="pending || !active || view.running"
              @click="run('advance:15', key => advanceDemo(15, key), '虚拟时间已推进 15 分钟。')"><FastForward :size="17" />推进 15 分钟</button>
          </div>
        </section>

        <section class="demo-panel">
          <div class="demo-panel-head"><UsersRound :size="20" /><h2>顾客到店</h2></div>
          <p class="demo-body">开始模拟后，每隔 4 分钟虚拟时间生成一组顾客。等待超过 38 分钟的模拟顾客会弃号。</p>
          <p class="demo-body">暂停时可手动补充顾客，再切到迎宾工作台练习叫号和分桌。</p>
          <div class="demo-actions">
            <button type="button" class="tf-button tf-secondary" :disabled="pending || !active"
              @click="run('arrivals:1', key => demoArrivals(1, key), '已生成 1 组候位顾客。')"><Plus :size="17" />生成 1 组</button>
            <button type="button" class="tf-button tf-secondary" :disabled="pending || !active"
              @click="run('arrivals:5', key => demoArrivals(5, key), '已生成 5 组候位顾客。')"><Plus :size="17" />生成 5 组</button>
          </div>
          <p v-if="connection === 'offline'" class="demo-body" role="status">连接暂时中断，恢复后会显示最新数据。</p>
        </section>

        <section class="demo-panel demo-scenarios">
          <div class="demo-panel-head"><RotateCcw :size="20" /><h2>场景与重置</h2></div>
          <fieldset>
            <legend class="tf-sr-only">选择演示场景</legend>
            <label v-for="(entry, key) in scenarios" :key="key" class="demo-scenario" :class="{ selected: scenario === key }">
              <input type="radio" v-model="scenario" :value="key" :disabled="pending" />
              <span><strong>{{ entry.title }}</strong><small>{{ entry.description }}</small></span>
            </label>
          </fieldset>
          <button type="button" class="tf-button tf-danger" :disabled="pending" @click="dialog?.showModal()">
            <RotateCcw :size="16" />载入{{ scenarios[scenario].title }}
          </button>
        </section>
      </div>
    </main>

    <dialog ref="dialog" class="tf-modal demo-dialog" aria-labelledby="demo-confirm-heading">
      <h2 id="demo-confirm-heading">载入{{ scenarios[scenario].title }}？</h2>
      <p>此操作会清空当前演示号码、桌况和模拟流转记录。</p>
      <div class="demo-actions">
        <form method="dialog"><button type="submit" class="tf-button tf-secondary">返回</button></form>
        <button type="button" class="tf-button tf-danger" @click="confirmReset">确认重置演示</button>
      </div>
    </dialog>
  </div>
</template>

<style scoped>
.demo-view { min-height: 100vh; color: var(--ink); background: var(--ground); }
.demo-masthead { min-height: 62px; padding: 0 max(20px, calc((100% - 1140px) / 2)); display: flex; gap: 36px; align-items: center; background: #262924; color: #faf6ee; }
.demo-brand, .demo-masthead nav, .demo-masthead nav a, .demo-back, .demo-title, .demo-panel-head { display: flex; align-items: center; gap: .65rem; }
.demo-brand svg { background: #ad5137; color: white; display: grid; padding: 6px; box-sizing: content-box; border-radius: 9px; }
.demo-brand span { color: #dcc7ae; font-size: .79rem; white-space: nowrap; }
.demo-masthead nav { align-self: stretch; gap: 1.3rem; }
.demo-masthead nav a { white-space: nowrap; font-size: .89rem; color: #eee4da; }
.demo-masthead nav a:hover { color: white; text-decoration: underline; }
.demo-main { width: min(100% - 2.5rem, 1140px); margin: 0 auto; padding: 28px 0 50px; }
.demo-back { width: fit-content; margin-bottom: 20px; color: var(--muted); font-size: .9rem; }
.demo-title { gap: .9rem; margin-bottom: 24px; }
.demo-title h1 { font-size: clamp(26px, 4vw, 37px); line-height: 1.15; font-weight: 740; }
.demo-title p { color: var(--muted); margin-top: 4px; font-size: .9rem; }
.demo-icon { background: #efddd0; padding: 12px; border-radius: 14px; color: var(--accent-dark); }
.demo-badge { margin-left: auto; border-radius: 100px; background: #f3e2cf; color: #86461e; padding: .48rem .75rem; white-space: nowrap; font-size: .78rem; font-weight: 740; }
.demo-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 16px; }
.demo-panel { min-width: 0; padding: 22px; border: 1px solid var(--line); border-radius: 17px; background: var(--paper); box-shadow: 0 3px 9px #2c1f1010; }
.demo-panel-head { color: var(--accent-dark); margin-bottom: 15px; }
.demo-panel h2, .demo-dialog h2 { font-size: 1.14rem; font-weight: 740; color: var(--ink); }
.demo-disabled p, .demo-body { color: var(--muted); margin: .6rem 0 1rem; font-size: .88rem; line-height: 1.65; }
.demo-clock { display: flex; justify-content: space-between; align-items: center; border: 1px solid var(--line); border-radius: 12px; padding: 14px 16px; background: #f7f1e8; }
.demo-clock-value { font-size: clamp(30px, 6vw, 43px); font-weight: 730; line-height: 1.1; font-variant-numeric: tabular-nums; }
.demo-clock p { margin-top: 5px; color: var(--muted); font-size: .81rem; }
.demo-indicator { width: 11px; height: 11px; border-radius: 50%; background: #ab7742; }
.demo-indicator.running { background: #508566; }
.demo-speed { display: flex; flex-wrap: wrap; gap: .5rem; margin-top: 12px; }
.demo-speed button { min-width: 53px; min-height: 38px; padding: 5px 9px; border: 1px solid var(--line); border-radius: 8px; font-weight: 720; }
.demo-speed button[aria-pressed="true"] { color: var(--accent-dark); border-color: #c68468; background: #faeee5; }
.demo-actions { display: flex; gap: 8px; flex-wrap: wrap; margin-top: 14px; }
.demo-scenarios { grid-column: 1 / -1; }
.demo-scenarios fieldset { display: grid; grid-template-columns: 1fr 1fr; gap: 10px; margin-bottom: 13px; }
.demo-scenario { display: flex; align-items: flex-start; gap: 9px; min-width: 0; border: 1px solid var(--line); border-radius: 11px; padding: 13px; cursor: pointer; }
.demo-scenario.selected { border-color: #cc8e74; background: #fcf4eb; }
.demo-scenario input { margin-top: 5px; accent-color: var(--accent-dark); }
.demo-scenario span { min-width: 0; display: grid; gap: 4px; }
.demo-scenario strong { font-size: .94rem; }
.demo-scenario small { color: var(--muted); line-height: 1.55; }
.demo-feedback, .demo-main .tf-alert { margin: 0 0 12px; }
.demo-feedback { border-radius: 8px; padding: .63rem .8rem; background: #e9f0e7; color: #315336; font-size: .86rem; }
.demo-dialog { width: min(410px, calc(100% - 24px)); padding: 22px; }
.demo-dialog p { margin-top: 10px; color: var(--muted); line-height: 1.6; }
.demo-dialog .demo-actions { justify-content: flex-end; }
@media (max-width: 690px) {
  .demo-masthead { gap: 14px; flex-wrap: wrap; padding: 10px 14px; }
  .demo-masthead nav { gap: 12px; flex-wrap: wrap; }
  .demo-grid, .demo-scenarios fieldset { grid-template-columns: 1fr; }
  .demo-main { width: calc(100% - 24px); }
  .demo-panel { padding: 16px; }
}
</style>
