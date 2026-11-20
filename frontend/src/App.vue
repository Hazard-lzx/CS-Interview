<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()

const active = computed(() => {
  if (route.path.startsWith('/practice')) return '/practice'
  if (route.path.startsWith('/interviews')) return '/interviews'
  return route.path
})

const showChrome = computed(() => route.path !== '/login')

const menus = [
  { path: '/', label: '工作台', icon: 'home' },
  { path: '/interviews', label: '模拟面试', icon: 'mic' },
  { path: '/practice', label: '刷题', icon: 'code' },
  { path: '/study', label: '学习中心', icon: 'book' },
  { path: '/resume', label: '我的简历', icon: 'doc' },
  { path: '/profile', label: '个人中心', icon: 'user' },
]

function onLogout() {
  auth.logout()
  router.push('/login')
}
</script>

<template>
  <div class="shell">
    <!-- 环境光背景 -->
    <div class="ambient" aria-hidden="true">
      <div class="glow glow-a" />
      <div class="glow glow-b" />
      <div class="grid-overlay" />
    </div>

    <template v-if="showChrome">
      <!-- 左侧边栏 -->
      <aside class="sidebar">
        <div class="brand" @click="router.push('/')">
          <span class="logo-mark" aria-hidden="true">
            <svg viewBox="0 0 24 24" width="18" height="18" fill="none">
              <path
                d="M8 6L2 12l6 6M16 6l6 6-6 6M13.5 4l-3 16"
                stroke="currentColor"
                stroke-width="2"
                stroke-linecap="round"
                stroke-linejoin="round"
              />
            </svg>
          </span>
          <span class="wordmark">CS&nbsp;Interview</span>
        </div>

        <nav class="nav" aria-label="主导航">
          <RouterLink
            v-for="m in menus"
            :key="m.path"
            :to="m.path"
            class="nav-item"
            :class="{ active: active === m.path }"
          >
            <svg class="nav-icon" viewBox="0 0 24 24" width="18" height="18" fill="none" aria-hidden="true">
              <template v-if="m.icon === 'home'">
                <path
                  d="M3 10.5L12 3l9 7.5M5 9.5V21h5v-6h4v6h5V9.5"
                  stroke="currentColor"
                  stroke-width="1.8"
                  stroke-linecap="round"
                  stroke-linejoin="round"
                />
              </template>
              <template v-else-if="m.icon === 'mic'">
                <rect x="9" y="3" width="6" height="11" rx="3" stroke="currentColor" stroke-width="1.8" />
                <path
                  d="M5 11a7 7 0 0 0 14 0M12 18v3"
                  stroke="currentColor"
                  stroke-width="1.8"
                  stroke-linecap="round"
                />
              </template>
              <template v-else-if="m.icon === 'code'">
                <path
                  d="M8 7l-5 5 5 5M16 7l5 5-5 5"
                  stroke="currentColor"
                  stroke-width="1.8"
                  stroke-linecap="round"
                  stroke-linejoin="round"
                />
              </template>
              <template v-else-if="m.icon === 'book'">
                <path
                  d="M4 5a2 2 0 0 1 2-2h13v16H6a2 2 0 0 0-2 2V5z"
                  stroke="currentColor"
                  stroke-width="1.8"
                  stroke-linecap="round"
                  stroke-linejoin="round"
                />
                <path d="M4 19a2 2 0 0 1 2-2h13" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
              </template>
              <template v-else-if="m.icon === 'doc'">
                <path
                  d="M6 3h8l4 4v14H6V3z"
                  stroke="currentColor"
                  stroke-width="1.8"
                  stroke-linecap="round"
                  stroke-linejoin="round"
                />
                <path d="M14 3v4h4M9 12h6M9 16h6" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
              </template>
              <template v-else>
                <circle cx="12" cy="8" r="4" stroke="currentColor" stroke-width="1.8" />
                <path d="M4 21c1.5-3.5 4.5-5 8-5s6.5 1.5 8 5" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
              </template>
            </svg>
            <span class="label">{{ m.label }}</span>
          </RouterLink>
        </nav>

        <div class="sidebar-foot">
          <div v-if="auth.username" class="user-chip">
            <span class="avatar-dot">{{ auth.username.slice(0, 1).toUpperCase() }}</span>
            <span class="username">{{ auth.username }}</span>
            <button class="logout" title="退出登录" @click="onLogout">
              <svg viewBox="0 0 24 24" width="16" height="16" fill="none" aria-hidden="true">
                <path
                  d="M15 4h3a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-3M10 8l-4 4 4 4M6 12h10"
                  stroke="currentColor"
                  stroke-width="1.8"
                  stroke-linecap="round"
                  stroke-linejoin="round"
                />
              </svg>
            </button>
          </div>
        </div>
      </aside>
    </template>

    <main class="main" :class="{ 'with-sidebar': showChrome }">
      <router-view />
    </main>
  </div>
</template>

<style scoped>
.shell {
  position: relative;
  min-height: 100vh;
  display: flex;
  align-items: stretch;
}

/* ---------- 环境光背景 ---------- */
.ambient {
  position: fixed;
  inset: 0;
  z-index: 0;
  overflow: hidden;
  pointer-events: none;
}
.glow {
  position: absolute;
  border-radius: 50%;
  filter: blur(110px);
  opacity: 0.55;
}
.glow-a {
  width: 640px;
  height: 640px;
  top: -300px;
  left: -160px;
  background: radial-gradient(circle, rgba(43, 217, 138, 0.22), transparent 65%);
}
.glow-b {
  width: 560px;
  height: 560px;
  bottom: -260px;
  right: -140px;
  background: radial-gradient(circle, rgba(255, 200, 95, 0.16), transparent 65%);
}
.grid-overlay {
  position: absolute;
  inset: 0;
  background-image: radial-gradient(rgba(29, 42, 36, 0.06) 1px, transparent 1px);
  background-size: 26px 26px;
  mask-image: radial-gradient(ellipse 90% 70% at 50% 0%, #000 20%, transparent 75%);
}

/* ---------- 侧边栏 ---------- */
.sidebar {
  position: sticky;
  top: 0;
  height: 100vh;
  flex-shrink: 0;
  z-index: 100;
  display: flex;
  flex-direction: column;
  width: 216px;
  padding: 18px 14px;
  background: rgba(255, 255, 255, 0.86);
  backdrop-filter: blur(14px);
  -webkit-backdrop-filter: blur(14px);
  border-right: 1px solid var(--ci-border);
  box-sizing: border-box;
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 4px 8px 18px;
  cursor: pointer;
  white-space: nowrap;
  transition: opacity 0.2s ease;
}
.brand:hover {
  opacity: 0.85;
}
.logo-mark {
  display: grid;
  place-items: center;
  width: 32px;
  height: 32px;
  border-radius: 9px;
  background: var(--ci-gradient);
  color: #fff;
  box-shadow: 0 4px 12px rgba(0, 168, 112, 0.35);
  flex-shrink: 0;
}
.wordmark {
  font-size: 16px;
  font-weight: 700;
  letter-spacing: -0.01em;
  color: var(--ci-text);
}

/* ---------- 导航 ---------- */
.nav {
  display: flex;
  flex-direction: column;
  gap: 4px;
  flex: 1;
}
.nav-item {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 12px;
  border-radius: 11px;
  font-size: 14px;
  font-weight: 500;
  color: var(--ci-text-2);
  text-decoration: none;
  transition: all 0.18s ease;
}
.nav-icon {
  flex-shrink: 0;
  opacity: 0.75;
}
.nav-item:hover {
  color: var(--ci-text);
  background: rgba(29, 42, 36, 0.05);
}
.nav-item.active {
  color: var(--ci-primary-strong);
  background: var(--ci-primary-soft);
  font-weight: 600;
}
.nav-item.active .nav-icon {
  opacity: 1;
}

/* ---------- 底部用户区 ---------- */
.sidebar-foot {
  padding-top: 12px;
  border-top: 1px solid var(--ci-border);
}
.user-chip {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 6px 8px;
  border-radius: 12px;
  background: var(--ci-bg-soft);
}
.avatar-dot {
  display: grid;
  place-items: center;
  width: 30px;
  height: 30px;
  border-radius: 50%;
  background: linear-gradient(135deg, #2bd98a, #00a870);
  color: #fff;
  font-size: 13px;
  font-weight: 700;
  flex-shrink: 0;
}
.username {
  flex: 1;
  font-size: 13px;
  font-weight: 600;
  color: var(--ci-text-2);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.logout {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border: none;
  border-radius: 8px;
  background: transparent;
  color: var(--ci-text-3);
  cursor: pointer;
  transition: all 0.2s ease;
  flex-shrink: 0;
}
.logout:hover {
  background: rgba(229, 72, 77, 0.09);
  color: var(--ci-danger);
}

/* ---------- 主区 ---------- */
.main {
  position: relative;
  z-index: 1;
  flex: 1;
  min-width: 0;
  padding: 0;
}

@media (max-width: 960px) {
  .sidebar {
    width: 64px;
    padding: 14px 10px;
  }
  .wordmark,
  .label {
    display: none;
  }
  .brand {
    justify-content: center;
    padding-left: 0;
    padding-right: 0;
  }
  .nav-item {
    justify-content: center;
    padding: 11px 0;
  }
  .username {
    display: none;
  }
  .user-chip {
    justify-content: center;
    padding: 6px 4px;
  }
}
</style>
