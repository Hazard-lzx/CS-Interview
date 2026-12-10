<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import { safeRedirect } from '@/router'

const router = useRouter()
const route = useRoute()
const auth = useAuthStore()
const form = reactive({ username: '', password: '' })
const loading = ref(false)

async function onSubmit() {
  if (!form.username || !form.password) {
    ElMessage.warning('请输入用户名和密码')
    return
  }
  loading.value = true
  try {
    await auth.login(form.username, form.password)
    ElMessage.success('登录成功')
    // 被踢出/未登录访问业务页时，登录后回到原页面
    router.replace(safeRedirect(route.query.redirect) || '/dashboard')
  } catch {
    /* 拦截器已提示 */
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="login-page">
    <button class="page-back" type="button" title="返回首页" @click="router.push('/')">
      ← 返回首页
    </button>

    <!-- 环境光 -->
    <div class="ambient" aria-hidden="true">
      <div class="glow glow-a" />
      <div class="glow glow-b" />
      <div class="grid-overlay" />
    </div>

    <!-- 左侧品牌区 -->
    <section class="hero">
      <div class="hero-brand">
        <span class="logo-mark" aria-hidden="true">
          <svg viewBox="0 0 24 24" width="26" height="26" fill="none">
            <path
              d="M8 6L2 12l6 6M16 6l6 6-6 6M13.5 4l-3 16"
              stroke="currentColor"
              stroke-width="2"
              stroke-linecap="round"
              stroke-linejoin="round"
            />
          </svg>
        </span>
        <span class="hero-wordmark">CS Interview</span>
      </div>

      <h1 class="hero-title">
        让每一次面试<br />
        <span class="gradient-text">都有备而来</span>
      </h1>
      <p class="hero-desc">
        AI 驱动的模拟面试与学习平台 —— 多轮对话面试官、真实沙箱判题、四维能力报告与个性化周计划，为你的下一场 offer 保驾护航。
      </p>

      <ul class="hero-features">
        <li>
          <span class="feat-icon">🧠</span>
          <div>
            <b>多轮深度追问</b>
            <span>八股 · 算法 · 项目 · HR 全场景覆盖</span>
          </div>
        </li>
        <li>
          <span class="feat-icon">⚡</span>
          <div>
            <b>真实沙箱判题</b>
            <span>AC / WA / TLE 实时反馈，贴近笔试现场</span>
          </div>
        </li>
        <li>
          <span class="feat-icon">📊</span>
          <div>
            <b>四维能力画像</b>
            <span>雷达图报告 + 掌握度追踪 + AI 周计划</span>
          </div>
        </li>
      </ul>
    </section>

    <!-- 右侧登录卡片 -->
    <section class="panel">
      <div class="login-card">
        <h2 class="title">欢迎回来</h2>
        <p class="subtitle">登录后开始你的模拟面试</p>
        <el-form label-position="top" @submit.prevent>
          <el-form-item label="用户名">
            <el-input
              v-model="form.username"
              placeholder="请输入用户名"
              size="large"
              data-testid="login-username"
              @keydown.enter="onSubmit"
            />
          </el-form-item>
          <el-form-item label="密码">
            <el-input
              v-model="form.password"
              type="password"
              show-password
              placeholder="请输入密码"
              size="large"
              data-testid="login-password"
              @keydown.enter="onSubmit"
            />
          </el-form-item>
          <el-button
            type="primary"
            size="large"
            class="login-btn"
            :loading="loading"
            data-testid="login-submit"
            @click="onSubmit"
            >登&nbsp;&nbsp;录</el-button
          >
        </el-form>
        <p class="footnote">
          还没有账号？
          <router-link class="link" to="/register">立即注册</router-link>
        </p>
      </div>
    </section>
  </div>
</template>

<style scoped>
.login-page {
  position: relative;
  display: grid;
  grid-template-columns: 1.1fr 1fr;
  min-height: 100vh;
  background: var(--ci-bg);
}

/* ---------- 左上返回 ---------- */
.page-back {
  position: absolute;
  top: 24px;
  left: 24px;
  z-index: 10;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 34px;
  padding: 0 14px;
  border: 1px solid var(--ci-border);
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.8);
  backdrop-filter: blur(8px);
  -webkit-backdrop-filter: blur(8px);
  color: var(--ci-text-2);
  font-size: 13px;
  cursor: pointer;
  transition: all 0.2s ease;
}
.page-back:hover {
  color: var(--ci-text);
  border-color: var(--ci-border-strong);
}

/* ---------- 环境光 ---------- */
.ambient {
  position: fixed;
  inset: 0;
  overflow: hidden;
  pointer-events: none;
}
.glow {
  position: absolute;
  border-radius: 50%;
  filter: blur(120px);
}
.glow-a {
  width: 720px;
  height: 720px;
  top: -300px;
  left: -200px;
  background: radial-gradient(circle, rgba(43, 217, 138, 0.25), transparent 65%);
}
.glow-b {
  width: 620px;
  height: 620px;
  bottom: -260px;
  right: -160px;
  background: radial-gradient(circle, rgba(255, 200, 95, 0.18), transparent 65%);
}
.grid-overlay {
  position: absolute;
  inset: 0;
  background-image: radial-gradient(rgba(29, 42, 36, 0.06) 1px, transparent 1px);
  background-size: 26px 26px;
  mask-image: radial-gradient(ellipse 80% 80% at 30% 40%, #000 20%, transparent 70%);
}

/* ---------- 左侧品牌区 ---------- */
.hero {
  position: relative;
  z-index: 1;
  display: flex;
  flex-direction: column;
  justify-content: center;
  padding: 64px clamp(48px, 7vw, 110px);
}
.hero-brand {
  display: flex;
  align-items: center;
  gap: 14px;
  margin-bottom: 56px;
}
.logo-mark {
  display: grid;
  place-items: center;
  width: 46px;
  height: 46px;
  border-radius: 13px;
  background: var(--ci-gradient);
  color: #fff;
  box-shadow: 0 6px 20px rgba(0, 168, 112, 0.35);
}
.hero-wordmark {
  font-size: 20px;
  font-weight: 700;
  letter-spacing: -0.01em;
  color: var(--ci-text);
}
.hero-title {
  margin: 0 0 20px;
  font-size: clamp(36px, 4.2vw, 52px);
  font-weight: 800;
  line-height: 1.18;
  letter-spacing: -0.02em;
  color: var(--ci-text);
}
.gradient-text {
  background: linear-gradient(120deg, #00a870, #16b98a, #d97706);
  background-size: 200% auto;
  -webkit-background-clip: text;
  background-clip: text;
  -webkit-text-fill-color: transparent;
  animation: shine 6s linear infinite;
}
@keyframes shine {
  to {
    background-position: 200% center;
  }
}
.hero-desc {
  margin: 0 0 44px;
  max-width: 480px;
  font-size: 15px;
  line-height: 1.9;
  color: var(--ci-text-2);
}
.hero-features {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 22px;
  max-width: 440px;
}
.hero-features li {
  display: flex;
  gap: 16px;
  align-items: flex-start;
}
.feat-icon {
  display: grid;
  place-items: center;
  flex: 0 0 42px;
  height: 42px;
  border-radius: 12px;
  font-size: 19px;
  background: var(--ci-primary-soft);
  border: 1px solid rgba(0, 168, 112, 0.18);
}
.hero-features b {
  display: block;
  font-size: 15px;
  color: var(--ci-text);
  margin-bottom: 3px;
}
.hero-features span:not(.feat-icon) {
  font-size: 13px;
  color: var(--ci-text-3);
}

/* ---------- 右侧登录区 ---------- */
.panel {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 48px 32px;
  background: rgba(255, 255, 255, 0.6);
  backdrop-filter: blur(6px);
  border-left: 1px solid var(--ci-border);
}
.login-card {
  width: 100%;
  max-width: 380px;
  padding: 40px 36px 32px;
  border-radius: 20px;
  background: #ffffff;
  border: 1px solid var(--ci-border);
  box-shadow: var(--ci-shadow-lg);
}
.title {
  margin: 0 0 6px;
  font-size: 24px;
  font-weight: 700;
  color: var(--ci-text);
}
.subtitle {
  margin: 0 0 28px;
  font-size: 14px;
  color: var(--ci-text-3);
}
.login-btn {
  width: 100%;
  margin-top: 6px;
  height: 44px;
  font-size: 15px;
  letter-spacing: 0.2em;
}
.footnote {
  margin: 24px 0 0;
  text-align: center;
  font-size: 13px;
  color: var(--ci-text-3);
}
.link {
  color: var(--ci-primary, #00a870);
  font-weight: 600;
  text-decoration: none;
}
.link:hover {
  text-decoration: underline;
}

@media (max-width: 900px) {
  .login-page {
    grid-template-columns: 1fr;
  }
  .hero {
    display: none;
  }
  .panel {
    border-left: none;
  }
}
</style>
