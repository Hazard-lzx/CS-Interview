import { createRouter, createWebHistory } from 'vue-router'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/login', component: () => import('@/views/LoginView.vue') },
    { path: '/register', component: () => import('@/views/RegisterView.vue') },
    {
      path: '/',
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

// 登录守卫：/login、/register 公开，其余无 token 一律去 /login
router.beforeEach((to) => {
  const authed = !!localStorage.getItem('cs_token')
  const isPublic = to.path === '/login' || to.path === '/register'
  if (!isPublic && !authed) return '/login'
  if (isPublic && authed) return '/'
  return true
})

export default router
