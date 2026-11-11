import { createApp, nextTick } from 'vue'
import { createRouter, createWebHashHistory } from 'vue-router'
import App from './App.vue'
import ApplicationsView from './views/ApplicationsView.vue'
import PlatformsView from './views/PlatformsView.vue'
import EventsView from './views/EventsView.vue'
import './style.css'

const router = createRouter({ history: createWebHashHistory(), routes: [
  { path: '/', redirect: '/applications' },
  { path: '/applications', component: ApplicationsView },
  { path: '/history', redirect: '/applications' },
  { path: '/events', component: EventsView },
  { path: '/platforms', component: PlatformsView },
  { path: '/applications/:id', redirect: '/applications' },
  { path: '/:pathMatch(.*)*', redirect: '/applications' },
] })
router.afterEach((to, from) => {
  if (to.path === from.path) return
  void nextTick(() => {
    const heading = document.querySelector<HTMLElement>('main h1')
    if (heading) { heading.tabIndex = -1; heading.focus({ preventScroll: true }); document.title = heading.textContent + ' · 秋招进度' }
  })
})
createApp(App).use(router).mount('#app')
