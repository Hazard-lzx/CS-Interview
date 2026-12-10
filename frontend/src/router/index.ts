import { createRouter, createWebHistory } from 'vue-router'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', component: () => import('@/views/LandingView.vue'), meta: { blank: true } },
    { path: '/welcome', redirect: '/' },
    { path: '/login', component: () => import('@/views/LoginView.vue'), meta: { blank: true } },
    { path: '/register', component: () => import('@/views/RegisterView.vue'), meta: { blank: true } },
    {
      path: '/dashboard',
      component: () => import('@/views/DashboardView.vue'),
    },
    {
      path: '/interviews',
      component: () => import('@/views/InterviewListView.vue'),
    },
    {
      path: '/study',
      component: () => import('@/views/StudyCenterView.vue'),
    },
    {
      path: '/resume',
      component: () => import('@/views/ResumeView.vue'),
    },
    {
      path: '/practice',
      component: () => import('@/views/QuestionBankView.vue'),
    },
    {
      path: '/records',
      component: () => import('@/views/QuizRecordsView.vue'),
    },
    {
      path: '/practice/:id',
      component: () => import('@/views/PracticeView.vue'),
      props: true,
    },
    {
      path: '/profile',
      component: () => import('@/views/ProfileView.vue'),
    },
    {
      path: '/interviews/:id',
      component: () => import('@/views/InterviewRoom.vue'),
      props: true,
    },
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
})

/** 仅接受站内路径，避免 redirect 被用于外链跳转或登录页循环 */
export function safeRedirect(raw: unknown): string | null {
  // 必须是站内路径：排除 //host 与 /\host 这类协议相对地址
  if (typeof raw !== 'string' || !/^\/(?![/\\])/.test(raw)) return null
  if (raw === '/login' || raw.startsWith('/login?') || raw === '/register' || raw.startsWith('/register?')) {
    return null
  }
  return raw
}

// 登录守卫：产品介绍、登录、注册公开；未登录访问业务页跳登录并记录原地址
const PUBLIC_PATHS = ['/', '/login', '/register']
router.beforeEach((to) => {
  const authed = !!localStorage.getItem('cs_token')
  const isPublic = PUBLIC_PATHS.includes(to.path)
  if (!isPublic && !authed) {
    return { path: '/login', query: { redirect: to.fullPath } }
  }
  if ((to.path === '/login' || to.path === '/register') && authed) {
    return safeRedirect(to.query.redirect) || '/dashboard'
  }
  return true
})

export default router
