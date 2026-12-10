<script setup lang="ts">
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

const router = useRouter()
const auth = useAuthStore()

const authed = computed(() => !!auth.token)
const ctaText = computed(() => (authed.value ? '进入工作台' : '开始模拟面试'))

function start() {
  router.push(authed.value ? '/dashboard' : '/login')
}
</script>

<template>
  <div class="landing">
    <!-- 顶部导航 -->
    <header class="topnav">
      <div class="topnav-inner">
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

        <nav class="nav-links" aria-label="产品导航">
          <a href="#features">产品能力</a>
          <a href="#flow">使用流程</a>
          <a href="#report">评分报告</a>
        </nav>

        <div class="nav-actions">
          <el-button v-if="!authed" text @click="router.push('/login')">登录</el-button>
          <el-button v-else text @click="router.push('/dashboard')">进入工作台</el-button>
          <el-button v-if="!authed" type="primary" @click="router.push('/register')">免费注册</el-button>
        </div>
      </div>
    </header>

    <main>
      <!-- Hero -->
      <section class="hero">
        <div class="hero-inner">
          <div class="hero-copy">
            <span class="eyebrow"><i class="pulse-dot" />AI 模拟面试 · 全流程练习</span>
            <h1>
              把下一场面试<br />
              <span class="gradient-text">提前练一遍</span>
            </h1>
            <p class="lead">
              从自我介绍、八股追问到手撕算法，按真实技术面的节奏完整走一遍。
              实时评分与复盘报告，让你在真正上场前就知道差在哪里。
            </p>
            <div class="hero-cta">
              <el-button type="primary" size="large" @click="start">{{ ctaText }}</el-button>
              <a class="ghost-btn" href="#features">看看能练什么 <span aria-hidden="true">→</span></a>
            </div>
            <ul class="chips">
              <li>多轮追问</li>
              <li>手撕算法判题</li>
              <li>四维评分报告</li>
              <li>个性化学习计划</li>
            </ul>
          </div>

          <!-- 产品界面示意 -->
          <div class="hero-visual" aria-hidden="true">
            <div class="mock-window">
              <div class="mock-bar">
                <span class="win-dot red" /><span class="win-dot yellow" /><span class="win-dot green" />
                <span class="mock-url">cs-interview / interview #42</span>
                <span class="mock-live"><i />面试中</span>
              </div>
              <div class="mock-body">
                <div class="mock-chat">
                  <div class="mock-stage">
                    <span class="on">开场</span>
                    <span>八股</span>
                    <span>追问</span>
                    <span>手撕</span>
                  </div>
                  <div class="mock-msg ai">
                    <span class="mock-avatar">AI</span>
                    <p>先做个自我介绍吧，重点聊聊你最近的项目。</p>
                  </div>
                  <div class="mock-msg me">
                    <p>我最近在做一个微服务架构的面试平台……</p>
                  </div>
                  <div class="mock-msg ai">
                    <span class="mock-avatar">AI</span>
                    <p>你提到用 Redis 做缓存，缓存穿透是怎么处理的？</p>
                  </div>
                  <div class="mock-typing"><i /><i /><i /><span>正在追问</span></div>
                </div>
                <div class="mock-code">
                  <div class="mock-code-head">
                    <span>Two Sum</span>
                    <span class="lang">Java</span>
                  </div>
                  <pre><code><span class="c-key">class</span> <span class="c-cls">Solution</span> {
  <span class="c-key">public int</span>[] twoSum(<span class="c-key">int</span>[] nums, <span class="c-key">int</span> target) {
    Map&lt;Integer, Integer&gt; seen = <span class="c-key">new</span> HashMap&lt;&gt;();
    <span class="c-key">for</span> (<span class="c-key">int</span> i = 0; i &lt; nums.length; i++) {
      <span class="c-cmt">// 查找 target - nums[i]</span>
    }
    <span class="c-key">return new int</span>[0];
  }
}</code></pre>
                  <div class="mock-judge">
                    <span class="ac">AC</span>
                    <span>12 / 12 用例</span>
                    <span>36ms</span>
                  </div>
                </div>
              </div>
            </div>
          </div>
        </div>
      </section>

      <!-- 产品能力 -->
      <section id="features" class="section">
        <div class="section-head">
          <span class="eyebrow">产品能力</span>
          <h2>像真的一轮技术面</h2>
          <p>从开场对话到手撕算法，再到终评报告，完整走完一场技术面试。</p>
        </div>

        <div class="feature-grid">
          <article class="feature">
            <div class="feature-visual chat-visual">
              <div class="mini-msg ai">自我介绍可以再聚焦一个项目吗？</div>
              <div class="mini-msg me">好的，我讲一下网关限流的设计…</div>
              <div class="mini-msg ai follow">限流具体用的什么算法？为什么选它？</div>
            </div>
            <h3>多轮追问面试</h3>
            <p>自我介绍 → 八股 → 追问 → 手撕 → 收尾，按阶段推进，追问基于你的回答自然展开。</p>
          </article>

          <article class="feature">
            <div class="feature-visual code-visual">
              <div class="mini-code-head"><span>反转链表</span><span>Java</span></div>
              <div class="mini-code-line"><span class="c-key">while</span> (cur != <span class="c-key">null</span>) {</div>
              <div class="mini-code-line">&nbsp;&nbsp;next = cur.next;</div>
              <div class="mini-code-line">&nbsp;&nbsp;cur.next = prev;</div>
              <div class="mini-code-line">&nbsp;&nbsp;prev = cur; cur = next;</div>
              <div class="mini-code-line">}</div>
              <div class="mini-judge">AC · 8 / 8 用例</div>
            </div>
            <h3>手撕 + 沙箱判题</h3>
            <p>内置代码编辑器与运行时判题，AC / WA / TLE 即时反馈，贴近真实笔试现场。</p>
          </article>

          <article class="feature" id="report">
            <div class="feature-visual report-visual">
              <div class="mini-score"><b>8.6</b><span>综合得分</span></div>
              <div class="mini-bars">
                <div><span>正确性</span><i style="--v: 86%" /></div>
                <div><span>深度</span><i style="--v: 74%" /></div>
                <div><span>表达</span><i style="--v: 90%" /></div>
                <div><span>工程</span><i style="--v: 80%" /></div>
              </div>
            </div>
            <h3>可解释的评分报告</h3>
            <p>逐题得分、维度拆解与薄弱点标签，练完立刻知道差在哪，并给出下一步练习建议。</p>
          </article>
        </div>

        <div class="cap-strip">
          <div class="cap">
            <span class="cap-icon" aria-hidden="true">
              <svg viewBox="0 0 24 24" width="17" height="17" fill="none">
                <path
                  d="M6 3h8l4 4v14H6V3z"
                  stroke="currentColor"
                  stroke-width="1.8"
                  stroke-linejoin="round"
                />
                <path d="M14 3v4h4M9 12h6M9 16h6" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
              </svg>
            </span>
            <div>
              <b>简历驱动</b>
              <span>解析技能与项目亮点，围绕你的经历生成面试问题。</span>
            </div>
          </div>
          <div class="cap">
            <span class="cap-icon" aria-hidden="true">
              <svg viewBox="0 0 24 24" width="17" height="17" fill="none">
                <rect x="3" y="5" width="18" height="16" rx="2.5" stroke="currentColor" stroke-width="1.8" />
                <path d="M3 10h18M8 3v4M16 3v4M8 14h3M8 17h6" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
              </svg>
            </span>
            <div>
              <b>学习计划</b>
              <span>根据薄弱点生成周计划，每天知道该练什么。</span>
            </div>
          </div>
          <div class="cap">
            <span class="cap-icon" aria-hidden="true">
              <svg viewBox="0 0 24 24" width="17" height="17" fill="none">
                <circle cx="8.5" cy="14.5" r="4.5" stroke="currentColor" stroke-width="1.8" />
                <path d="M12 11l8-8M17 3h3v3" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
              </svg>
            </span>
            <div>
              <b>模型自由配置</b>
              <span>支持自定义 OpenAI 兼容服务商与模型，按需接入。</span>
            </div>
          </div>
        </div>
      </section>

      <!-- 使用流程 -->
      <section id="flow" class="section flow">
        <div class="section-head">
          <span class="eyebrow">使用流程</span>
          <h2>四步，开始练习</h2>
          <p>浏览器打开即用，上传简历后一分钟进入模拟面试。</p>
        </div>

        <ol class="steps">
          <li>
            <span class="step-no">01</span>
            <b>上传简历</b>
            <p>解析技术栈与项目亮点，生成你的面试画像。</p>
          </li>
          <li>
            <span class="step-no">02</span>
            <b>选择面试</b>
            <p>设置岗位、难度与题目数量，也可直接进入专项练习。</p>
          </li>
          <li>
            <span class="step-no">03</span>
            <b>对话 + 手撕</b>
            <p>文字作答，AI 实时追问；算法环节在线编码并自动判题。</p>
          </li>
          <li>
            <span class="step-no">04</span>
            <b>查看报告</b>
            <p>逐题复盘与能力评分，生成下一步学习计划。</p>
          </li>
        </ol>
      </section>

      <!-- 底部 CTA -->
      <section class="cta">
        <div class="cta-inner">
          <h2>下一场面试，有备而来</h2>
          <p>把简历变成一场真实的模拟面试，练到心里有底再上场。</p>
          <el-button type="primary" size="large" @click="start">{{ ctaText }}</el-button>
        </div>
      </section>
    </main>

    <footer class="footer">
      <div class="footer-inner">
        <span class="footer-brand">CS Interview</span>
        <span class="footer-note">AI 驱动的模拟面试与学习平台</span>
        <div class="footer-links">
          <router-link v-if="!authed" to="/login">登录</router-link>
          <router-link v-if="!authed" to="/register">注册</router-link>
          <router-link v-else to="/dashboard">工作台</router-link>
        </div>
      </div>
    </footer>
  </div>
</template>

<style scoped>
.landing {
  position: relative;
  z-index: 1;
  min-height: 100vh;
  display: flex;
  flex-direction: column;
}

/* ---------- 顶部导航 ---------- */
.topnav {
  position: sticky;
  top: 0;
  z-index: 50;
  background: rgba(246, 248, 246, 0.82);
  backdrop-filter: blur(14px);
  -webkit-backdrop-filter: blur(14px);
  border-bottom: 1px solid var(--ci-border);
}
.topnav-inner {
  max-width: 1160px;
  margin: 0 auto;
  padding: 0 28px;
  height: 64px;
  display: flex;
  align-items: center;
  gap: 28px;
}
.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  cursor: pointer;
  white-space: nowrap;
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
.nav-links {
  display: flex;
  align-items: center;
  gap: 26px;
  flex: 1;
}
.nav-links a {
  font-size: 14px;
  color: var(--ci-text-2);
  text-decoration: none;
  transition: color 0.18s ease;
}
.nav-links a:hover {
  color: var(--ci-primary-strong);
}
.nav-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

/* ---------- Hero ---------- */
.hero {
  padding: clamp(52px, 7vw, 88px) 28px clamp(56px, 7vw, 84px);
}
.hero-inner {
  max-width: 1160px;
  margin: 0 auto;
  display: grid;
  grid-template-columns: 1.02fr 0.98fr;
  gap: clamp(36px, 5vw, 68px);
  align-items: center;
}
.eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 6px 12px;
  border-radius: 999px;
  font-size: 12.5px;
  font-weight: 600;
  letter-spacing: 0.02em;
  color: var(--ci-primary-strong);
  background: rgba(255, 255, 255, 0.75);
  border: 1px solid rgba(0, 168, 112, 0.22);
}
.pulse-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--ci-primary);
  box-shadow: 0 0 0 4px rgba(0, 168, 112, 0.14);
}
.hero h1 {
  margin: 20px 0 18px;
  font-size: clamp(38px, 4.6vw, 58px);
  font-weight: 800;
  line-height: 1.14;
  letter-spacing: -0.03em;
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
.lead {
  max-width: 520px;
  margin: 0 0 30px;
  font-size: 15.5px;
  line-height: 1.9;
  color: var(--ci-text-2);
}
.hero-cta {
  display: flex;
  align-items: center;
  gap: 20px;
  flex-wrap: wrap;
}
.hero-cta :deep(.el-button) {
  height: 46px;
  padding: 0 26px;
  font-size: 15px;
}
.ghost-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 14px;
  color: var(--ci-text-2);
  text-decoration: none;
  transition: color 0.18s ease;
}
.ghost-btn:hover {
  color: var(--ci-primary-strong);
}
.chips {
  margin: 30px 0 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}
.chips li {
  padding: 5px 12px;
  border-radius: 999px;
  font-size: 12.5px;
  color: var(--ci-text-2);
  background: rgba(255, 255, 255, 0.72);
  border: 1px solid var(--ci-border);
}

/* ---------- Hero 界面示意 ---------- */
.hero-visual {
  position: relative;
}
.hero-visual::before {
  content: '';
  position: absolute;
  top: -36px;
  right: -24px;
  width: 220px;
  height: 220px;
  border-radius: 50%;
  background: radial-gradient(circle, rgba(43, 217, 138, 0.3), transparent 68%);
  filter: blur(36px);
  pointer-events: none;
}
.mock-window {
  position: relative;
  background: #fff;
  border: 1px solid var(--ci-border);
  border-radius: 16px;
  box-shadow: var(--ci-shadow-lg);
  overflow: hidden;
}
.mock-bar {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 10px 14px;
  background: #fbfcfb;
  border-bottom: 1px solid var(--ci-border);
}
.win-dot {
  width: 9px;
  height: 9px;
  border-radius: 50%;
}
.win-dot.red {
  background: #f87171;
}
.win-dot.yellow {
  background: #fbbf24;
}
.win-dot.green {
  background: #34d399;
}
.mock-url {
  flex: 1;
  margin-left: 10px;
  font-size: 11.5px;
  color: var(--ci-text-3);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.mock-live {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 9px;
  border-radius: 999px;
  font-size: 11px;
  color: var(--ci-primary-strong);
  background: var(--ci-primary-soft);
}
.mock-live i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--ci-primary);
  animation: pulse 1.6s ease-in-out infinite;
}
@keyframes pulse {
  50% {
    opacity: 0.35;
  }
}
.mock-body {
  display: grid;
  grid-template-columns: 1.05fr 1fr;
}
.mock-chat {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 14px;
  border-right: 1px solid var(--ci-border);
  min-width: 0;
}
.mock-stage {
  display: flex;
  gap: 4px;
  margin-bottom: 2px;
}
.mock-stage span {
  padding: 3px 8px;
  border-radius: 999px;
  font-size: 10px;
  color: var(--ci-text-3);
  background: var(--ci-surface-2);
  white-space: nowrap;
}
.mock-stage .on {
  color: var(--ci-primary-strong);
  background: var(--ci-primary-soft);
  font-weight: 600;
}
.mock-msg {
  display: flex;
  gap: 8px;
  align-items: flex-start;
}
.mock-msg p {
  margin: 0;
  padding: 7px 10px;
  border-radius: 4px 10px 10px 10px;
  background: var(--ci-surface-2);
  font-size: 11.5px;
  line-height: 1.65;
  color: var(--ci-text-2);
}
.mock-msg.me {
  justify-content: flex-end;
}
.mock-msg.me p {
  border-radius: 10px 4px 10px 10px;
  background: var(--ci-primary-soft);
  color: #0c3b28;
}
.mock-avatar {
  flex: 0 0 22px;
  height: 22px;
  display: grid;
  place-items: center;
  border-radius: 7px;
  background: var(--ci-gradient);
  color: #fff;
  font-size: 9px;
  font-weight: 700;
}
.mock-typing {
  display: flex;
  align-items: center;
  gap: 4px;
  padding-left: 30px;
  font-size: 10.5px;
  color: var(--ci-text-3);
}
.mock-typing i {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: #b9c3bd;
  animation: bounce 1.2s ease-in-out infinite;
}
.mock-typing i:nth-child(2) {
  animation-delay: 0.15s;
}
.mock-typing i:nth-child(3) {
  animation-delay: 0.3s;
}
.mock-typing span {
  margin-left: 4px;
}
@keyframes bounce {
  50% {
    transform: translateY(-3px);
    opacity: 0.5;
  }
}
.mock-code {
  display: flex;
  flex-direction: column;
  min-width: 0;
  padding: 14px;
  background: #0e1b15;
  color: #d6e7dd;
}
.mock-code-head {
  display: flex;
  justify-content: space-between;
  margin-bottom: 8px;
  font-size: 11px;
  color: #8fa89b;
}
.mock-code-head .lang {
  color: #2bd98a;
}
.mock-code pre {
  margin: 0;
  overflow: hidden;
  font-family: 'JetBrains Mono', Consolas, 'Courier New', monospace;
  font-size: 10.5px;
  line-height: 1.7;
  white-space: pre;
}
.c-key {
  color: #7dd3fc;
}
.c-cls {
  color: #fde68a;
}
.c-cmt {
  color: #64748b;
  font-style: italic;
}
.mock-judge {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: auto;
  padding-top: 10px;
  font-size: 10.5px;
  color: #a7bfb2;
}
.mock-judge .ac {
  padding: 2px 7px;
  border-radius: 5px;
  background: #2bd98a;
  color: #0b1f16;
  font-weight: 700;
}

/* ---------- 区块通用 ---------- */
.section {
  max-width: 1160px;
  margin: 0 auto;
  padding: 26px 28px;
  scroll-margin-top: 84px;
}
.section-head {
  max-width: 640px;
  margin: 0 auto 38px;
  text-align: center;
}
.section-head h2 {
  margin: 14px 0 10px;
  font-size: clamp(26px, 3vw, 34px);
  font-weight: 800;
  letter-spacing: -0.02em;
  color: var(--ci-text);
}
.section-head p {
  margin: 0;
  font-size: 14.5px;
  line-height: 1.8;
  color: var(--ci-text-3);
}

/* ---------- 能力卡片 ---------- */
.feature-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 20px;
}
.feature {
  display: flex;
  flex-direction: column;
  padding: 18px 20px 22px;
  border-radius: 16px;
  background: rgba(255, 255, 255, 0.86);
  border: 1px solid var(--ci-border);
  box-shadow: var(--ci-shadow);
  scroll-margin-top: 84px;
}
.feature h3 {
  margin: 18px 0 8px;
  font-size: 16.5px;
  color: var(--ci-text);
}
.feature p {
  margin: 0;
  font-size: 13.5px;
  line-height: 1.8;
  color: var(--ci-text-3);
}
.feature-visual {
  height: 150px;
  padding: 12px;
  border-radius: 12px;
  background: var(--ci-bg-soft);
  border: 1px solid var(--ci-border);
  overflow: hidden;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.chat-visual {
  justify-content: center;
}
.mini-msg {
  max-width: 92%;
  padding: 6px 9px;
  border-radius: 4px 9px 9px 9px;
  background: #fff;
  border: 1px solid var(--ci-border);
  font-size: 11.5px;
  line-height: 1.55;
  color: var(--ci-text-2);
}
.mini-msg.me {
  align-self: flex-end;
  border-radius: 9px 4px 9px 9px;
  background: var(--ci-primary-soft);
  border-color: rgba(0, 168, 112, 0.2);
}
.mini-msg.follow {
  border-color: rgba(0, 168, 112, 0.35);
}
.code-visual {
  background: #0e1b15;
  border-color: #12271d;
  font-family: 'JetBrains Mono', Consolas, 'Courier New', monospace;
}
.mini-code-head {
  display: flex;
  justify-content: space-between;
  margin-bottom: 2px;
  font-size: 10.5px;
  color: #8fa89b;
}
.mini-code-line {
  font-size: 10.5px;
  line-height: 1.55;
  color: #c6d8ce;
  white-space: nowrap;
}
.mini-code-line .c-key {
  color: #7dd3fc;
}
.mini-judge {
  align-self: flex-start;
  margin-top: auto;
  padding: 3px 9px;
  border-radius: 999px;
  font-size: 10.5px;
  color: #6ee7b7;
  background: rgba(43, 217, 138, 0.14);
  border: 1px solid rgba(43, 217, 138, 0.35);
}
.report-visual {
  display: grid;
  grid-template-columns: 76px 1fr;
  gap: 14px;
  align-items: center;
}
.mini-score {
  width: 76px;
  height: 76px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  border-radius: 12px;
  background: #fff;
  border: 1px solid var(--ci-border);
}
.mini-score b {
  font-size: 25px;
  color: var(--ci-primary-strong);
  line-height: 1.15;
}
.mini-score span {
  font-size: 9.5px;
  color: var(--ci-text-3);
}
.mini-bars {
  display: flex;
  flex-direction: column;
  gap: 9px;
}
.mini-bars div {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 10px;
  color: var(--ci-text-3);
}
.mini-bars span {
  flex: 0 0 34px;
}
.mini-bars i {
  position: relative;
  flex: 1;
  height: 6px;
  border-radius: 999px;
  background: #e4e9e5;
  overflow: hidden;
}
.mini-bars i::after {
  content: '';
  position: absolute;
  inset: 0 auto 0 0;
  width: var(--v);
  border-radius: 999px;
  background: var(--ci-gradient);
}

/* ---------- 附加能力 ---------- */
.cap-strip {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 16px;
  margin-top: 20px;
}
.cap {
  display: flex;
  gap: 12px;
  align-items: flex-start;
  padding: 16px 18px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.7);
  border: 1px solid var(--ci-border);
}
.cap-icon {
  flex: 0 0 34px;
  height: 34px;
  display: grid;
  place-items: center;
  border-radius: 10px;
  background: var(--ci-primary-soft);
  color: var(--ci-primary-strong);
}
.cap b {
  display: block;
  margin-bottom: 3px;
  font-size: 13.5px;
  color: var(--ci-text);
}
.cap span:not(.cap-icon) {
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--ci-text-3);
}

/* ---------- 使用流程 ---------- */
.flow {
  padding-bottom: 54px;
}
.steps {
  margin: 0;
  padding: 0;
  list-style: none;
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 16px;
}
.steps li {
  padding: 22px 20px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.82);
  border: 1px solid var(--ci-border);
}
.step-no {
  display: inline-block;
  padding: 3px 10px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 700;
  color: var(--ci-primary-strong);
  background: var(--ci-primary-soft);
}
.steps b {
  display: block;
  margin: 12px 0 6px;
  font-size: 15px;
  color: var(--ci-text);
}
.steps p {
  margin: 0;
  font-size: 12.5px;
  line-height: 1.8;
  color: var(--ci-text-3);
}

/* ---------- 底部 CTA ---------- */
.cta {
  padding: 24px 28px 72px;
}
.cta-inner {
  max-width: 1160px;
  margin: 0 auto;
  padding: clamp(38px, 5vw, 60px) 28px;
  text-align: center;
  border-radius: 22px;
  border: 1px solid rgba(0, 168, 112, 0.2);
  background: linear-gradient(
    135deg,
    rgba(43, 217, 138, 0.13),
    rgba(0, 168, 112, 0.05) 46%,
    rgba(217, 119, 6, 0.09)
  );
}
.cta-inner h2 {
  margin: 0 0 12px;
  font-size: clamp(24px, 3vw, 32px);
  font-weight: 800;
  letter-spacing: -0.02em;
  color: var(--ci-text);
}
.cta-inner p {
  margin: 0 0 26px;
  font-size: 14.5px;
  color: var(--ci-text-2);
}
.cta-inner :deep(.el-button) {
  height: 46px;
  padding: 0 28px;
  font-size: 15px;
}

/* ---------- 页脚 ---------- */
.footer {
  margin-top: auto;
  padding: 20px 28px;
  background: rgba(255, 255, 255, 0.6);
  border-top: 1px solid var(--ci-border);
}
.footer-inner {
  max-width: 1160px;
  margin: 0 auto;
  display: flex;
  align-items: center;
  gap: 14px;
  font-size: 12.5px;
  color: var(--ci-text-3);
}
.footer-brand {
  font-size: 13px;
  font-weight: 700;
  color: var(--ci-text);
}
.footer-note {
  flex: 1;
}
.footer-links {
  display: flex;
  gap: 16px;
}
.footer-links a {
  color: var(--ci-text-2);
  text-decoration: none;
}
.footer-links a:hover {
  color: var(--ci-primary-strong);
}

/* ---------- 响应式 ---------- */
@media (max-width: 960px) {
  .nav-links {
    display: none;
  }
  .hero-inner {
    grid-template-columns: 1fr;
  }
  .hero-visual {
    max-width: 640px;
  }
  .feature-grid {
    grid-template-columns: 1fr;
  }
  .cap-strip {
    grid-template-columns: 1fr;
  }
  .steps {
    grid-template-columns: repeat(2, 1fr);
  }
}
@media (max-width: 620px) {
  .topnav-inner {
    padding: 0 18px;
  }
  .hero {
    padding-left: 18px;
    padding-right: 18px;
  }
  .section {
    padding-left: 18px;
    padding-right: 18px;
  }
  .cta {
    padding-left: 18px;
    padding-right: 18px;
  }
  .steps {
    grid-template-columns: 1fr;
  }
  .mock-code {
    display: none;
  }
  .footer-inner {
    flex-direction: column;
    align-items: flex-start;
    gap: 8px;
  }
}
</style>
