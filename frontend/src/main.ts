import { createApp } from 'vue'
import { createPinia } from 'pinia'
import { createRouter, createWebHistory } from 'vue-router'
import VueKonva from 'vue-konva'
import App from './App.vue'
import '@fontsource-variable/instrument-sans'
import './style.css'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', component: () => import('./views/WorkbenchView.vue'), meta: { title: '迎宾工作台' } },
    { path: '/customer', component: () => import('./views/CustomerView.vue'), meta: { title: '自助取号' } },
    { path: '/progress', component: () => import('./views/ProgressView.vue'), meta: { title: '候位进度' } },
    { path: '/screen', component: () => import('./views/ScreenView.vue'), meta: { title: '叫号大屏' } },
    { path: '/demo', component: () => import('./views/DemoView.vue'), meta: { title: '演示模式' } },
    { path: '/statistics', component: () => import('./views/StatisticsView.vue'), meta: { title: '经营统计' } },
  ],
})

router.afterEach(route => { document.title = `${route.meta.title ?? '开桌'} · TableFlow` })
createApp(App).use(createPinia()).use(router).use(VueKonva).mount('#app')
