<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { keyApi, userApi } from '@/api'
import type { ApiKeyVO, KeyUsageVO, UserVO } from '@/types'

/* ---------------- 用户信息 ---------------- */
const me = ref<UserVO | null>(null)
const editVisible = ref(false)
const editForm = reactive({ nickname: '', email: '' })

async function loadMe() {
  try {
    me.value = await userApi.me()
    editForm.nickname = me.value?.nickname || ''
    editForm.email = me.value?.email || ''
  } catch {
    /* 拦截器已提示 */
  }
}

function openEdit() {
  editForm.nickname = me.value?.nickname || ''
  editForm.email = me.value?.email || ''
  editVisible.value = true
}

async function saveMe() {
  try {
    me.value = await userApi.updateMe({ nickname: editForm.nickname, email: editForm.email })
    editVisible.value = false
    ElMessage.success('已保存')
  } catch {
    /* 拦截器已提示 */
  }
}

/* ---------------- BYOK Key 管理 ---------------- */
const PROVIDERS = [
  { value: 'deepseek', label: 'DeepSeek' },
  { value: 'bailian', label: '阿里云百炼' },
  { value: 'moonshot', label: 'Moonshot AI' },
  { value: 'zhipu', label: '智谱 GLM' },
  { value: 'openai', label: 'OpenAI' },
  { value: 'siliconflow', label: '硅基流动' },
  { value: 'custom', label: '自定义（OpenAI 兼容）' },
]
const keys = ref<ApiKeyVO[]>([])
const keysLoading = ref(false)
const keyDialog = ref(false)
const editingId = ref<number | null>(null)
const keySaving = ref(false)
const keyForm = reactive({
  provider: 'deepseek',
  label: '',
  apiKey: '',
  baseUrl: '',
  modelName: '',
  isDefault: false,
})

async function loadKeys() {
  keysLoading.value = true
  try {
    keys.value = await keyApi.list()
  } catch {
    /* 拦截器已提示 */
  } finally {
    keysLoading.value = false
  }
}

function openCreate() {
  editingId.value = null
  Object.assign(keyForm, { provider: 'deepseek', label: '', apiKey: '', baseUrl: '', modelName: '', isDefault: false })
  keyDialog.value = true
}

function openKeyEdit(row: ApiKeyVO) {
  editingId.value = row.id
  Object.assign(keyForm, {
    provider: row.provider,
    label: row.label || '',
    apiKey: '',
    baseUrl: row.baseUrl || '',
    modelName: row.modelName || '',
    isDefault: row.isDefault,
  })
  keyDialog.value = true
}

async function saveKey() {
  keySaving.value = true
  try {
    if (editingId.value == null) {
      await keyApi.create({
        provider: keyForm.provider,
        label: keyForm.label || undefined,
        apiKey: keyForm.apiKey,
        baseUrl: keyForm.baseUrl || undefined,
        modelName: keyForm.modelName || undefined,
        isDefault: keyForm.isDefault,
      })
      ElMessage.success('Key 已添加')
    } else {
      await keyApi.update(editingId.value, {
        label: keyForm.label || undefined,
        apiKey: keyForm.apiKey || undefined,
        baseUrl: keyForm.baseUrl || undefined,
        modelName: keyForm.modelName || undefined,
        isDefault: keyForm.isDefault,
      })
      ElMessage.success('Key 已更新')
    }
    keyDialog.value = false
    loadKeys()
  } catch {
    /* 拦截器已提示 */
  } finally {
    keySaving.value = false
  }
}

async function removeKey(row: ApiKeyVO) {
  await ElMessageBox.confirm(`确认删除 Key「${row.label || row.maskedKey}」？删除后无法恢复。`, '删除 Key')
  await keyApi.remove(row.id)
  ElMessage.success('已删除')
  loadKeys()
}

const testingId = ref<number | null>(null)
async function testKey(row: ApiKeyVO) {
  testingId.value = row.id
  try {
    const r = await keyApi.test(row.id)
    if (r.ok) {
      ElMessage.success(`连通成功，延迟 ${r.latencyMs}ms`)
    } else {
      ElMessage.error(`连通失败：${r.error || '未知原因'}`)
    }
    loadKeys()
  } catch {
    /* 拦截器已提示 */
  } finally {
    testingId.value = null
  }
}

/* ---------------- 用量统计 ---------------- */
const usage = ref<KeyUsageVO | null>(null)
const usageLoading = ref(false)

async function loadUsage() {
  usageLoading.value = true
  try {
    usage.value = await keyApi.usage(30)
  } catch {
    /* 拦截器已提示 */
  } finally {
    usageLoading.value = false
  }
}

function providerLabel(p: string) {
  return PROVIDERS.find((x) => x.value === p)?.label || p
}

function fmt(t: string | null) {
  return t ? t.replace('T', ' ').slice(0, 16) : '-'
}

onMounted(() => {
  loadMe()
  loadKeys()
  loadUsage()
})
</script>

<template>
  <div class="page">
    <!-- 页头 -->
    <div class="page-hero">
      <div>
        <h1 class="page-title">个人中心</h1>
        <p class="page-desc">账号资料 · BYOK 密钥管理 · 用量统计</p>
      </div>
    </div>

    <!-- 用户信息 -->
    <div class="card block">
      <div class="card-head">
        <b>个人信息</b>
        <el-button type="primary" data-testid="edit-me" @click="openEdit">编辑资料</el-button>
      </div>
      <el-descriptions v-if="me" :column="2" border>
        <el-descriptions-item label="用户名">{{ me.username }}</el-descriptions-item>
        <el-descriptions-item label="昵称">{{ me.nickname || '-' }}</el-descriptions-item>
        <el-descriptions-item label="邮箱">{{ me.email || '-' }}</el-descriptions-item>
        <el-descriptions-item label="角色">{{ me.role === 1 ? '管理员' : '学生' }}</el-descriptions-item>
        <el-descriptions-item label="注册时间">{{ fmt(me.createdAt) }}</el-descriptions-item>
      </el-descriptions>
    </div>

    <!-- BYOK Key 管理 -->
    <div class="card block">
      <div class="card-head">
        <b>API Key 管理（BYOK）</b>
        <el-button type="primary" size="default" data-testid="add-key" @click="openCreate">+ 添加 Key</el-button>
      </div>
      <div class="byok-note">
        <span class="note-icon">🔑</span>
        <div>
          <b>自带大模型 API Key（BYOK）</b>
          <p>面试 AI 与简答评分均通过你的 Key 调用；密钥 AES 加密存储，界面仅展示脱敏形式。设为默认的 Key 将在面试中使用。</p>
        </div>
      </div>
      <el-table :data="keys" v-loading="keysLoading" data-testid="key-table">
        <el-table-column label="标签" min-width="120">
          <template #default="{ row }">{{ row.label || '-' }}</template>
        </el-table-column>
        <el-table-column label="平台" width="140">
          <template #default="{ row }">{{ providerLabel(row.provider) }}</template>
        </el-table-column>
        <el-table-column label="密钥" prop="maskedKey" min-width="150">
          <template #default="{ row }">
            <code class="key-code">{{ row.maskedKey }}</code>
          </template>
        </el-table-column>
        <el-table-column label="模型" prop="modelName" min-width="140">
          <template #default="{ row }">{{ row.modelName || '-' }}</template>
        </el-table-column>
        <el-table-column label="默认" width="80">
          <template #default="{ row }">
            <el-tag v-if="row.isDefault" size="small" type="success" effect="dark" round>默认</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="row.status === 1 ? 'success' : 'danger'" size="small" effect="plain" round>
              {{ row.status === 1 ? '可用' : '失效' }}
            </el-tag>
            <div v-if="row.lastTestAt" class="test-at">测于 {{ fmt(row.lastTestAt) }}</div>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="200">
          <template #default="{ row }">
            <el-button size="small" type="primary" link :loading="testingId === row.id" @click="testKey(row)"
              >测试</el-button
            >
            <el-button size="small" link @click="openKeyEdit(row)">编辑</el-button>
            <el-button size="small" type="danger" link @click="removeKey(row)">删除</el-button>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty description="还没有添加 Key，添加后即可使用 AI 面试与评分" :image-size="80" />
        </template>
      </el-table>
    </div>

    <!-- 用量统计 -->
    <div class="card block">
      <div class="card-head"><b>近 30 天用量统计</b></div>
      <el-table v-if="usage?.byKey?.length" :data="usage.byKey" v-loading="usageLoading" class="usage-table">
        <el-table-column label="Key" min-width="140">
          <template #default="{ row }">{{ row.label || row.keyId }}</template>
        </el-table-column>
        <el-table-column label="平台" width="140">
          <template #default="{ row }">{{ providerLabel(row.provider) }}</template>
        </el-table-column>
        <el-table-column label="调用次数" prop="callCount" width="110" align="center" />
        <el-table-column label="输入 tokens" prop="tokenIn" width="120" align="center" />
        <el-table-column label="输出 tokens" prop="tokenOut" width="120" align="center" />
      </el-table>
      <el-empty v-else description="近 30 天暂无调用" :image-size="70" />
      <template v-if="usage?.daily?.length">
        <div class="sub-title">按日调用</div>
        <el-table :data="[...usage.daily].reverse().slice(0, 10)" size="small">
          <el-table-column label="日期" prop="statDate" width="130" />
          <el-table-column label="调用次数" prop="callCount" width="110" align="center" />
          <el-table-column label="输入 tokens" prop="tokenIn" width="120" align="center" />
          <el-table-column label="输出 tokens" prop="tokenOut" width="120" align="center" />
        </el-table>
      </template>
    </div>

    <!-- 编辑资料 -->
    <el-dialog v-model="editVisible" title="编辑资料" width="420px">
      <el-form label-width="70px">
        <el-form-item label="昵称">
          <el-input v-model="editForm.nickname" maxlength="32" />
        </el-form-item>
        <el-form-item label="邮箱">
          <el-input v-model="editForm.email" maxlength="64" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="editVisible = false">取消</el-button>
        <el-button type="primary" @click="saveMe">保存</el-button>
      </template>
    </el-dialog>

    <!-- 添加/编辑 Key -->
    <el-dialog v-model="keyDialog" :title="editingId == null ? '添加 API Key' : '编辑 API Key'" width="480px">
      <el-form label-width="90px">
        <el-form-item label="平台">
          <el-select v-model="keyForm.provider" style="width: 240px" :disabled="editingId != null">
            <el-option v-for="p in PROVIDERS" :key="p.value" :value="p.value" :label="p.label" />
          </el-select>
        </el-form-item>
        <el-form-item label="标签">
          <el-input v-model="keyForm.label" placeholder="如 我的 DeepSeek" maxlength="64" />
        </el-form-item>
        <el-form-item label="API Key">
          <el-input
            v-model="keyForm.apiKey"
            :placeholder="editingId == null ? 'sk-...' : '留空则不修改'"
            show-password
          />
        </el-form-item>
        <el-form-item label="Base URL">
          <el-input v-model="keyForm.baseUrl" placeholder="OpenAI 兼容地址，留空用平台预置；custom 必填" />
        </el-form-item>
        <el-form-item label="模型">
          <el-input v-model="keyForm.modelName" placeholder="留空用平台默认模型" />
        </el-form-item>
        <el-form-item label="设为默认">
          <el-switch v-model="keyForm.isDefault" />
          <span class="tip">面试与评分将默认使用该 Key</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="keyDialog = false">取消</el-button>
        <el-button type="primary" :loading="keySaving" data-testid="save-key" @click="saveKey">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page {
  max-width: 1060px;
  margin: 0 auto;
  padding: 36px 24px 48px;
}

/* ---------- 页头 ---------- */
.page-hero {
  margin-bottom: 24px;
}
.page-title {
  margin: 0 0 8px;
  font-size: 28px;
  font-weight: 800;
  letter-spacing: -0.02em;
  color: var(--ci-text);
}
.page-desc {
  margin: 0;
  font-size: 14px;
  color: var(--ci-text-3);
}

/* ---------- 卡片 ---------- */
.card {
  background: var(--ci-surface);
  border: 1px solid var(--ci-border);
  border-radius: var(--ci-radius);
  padding: 22px 24px;
}
.block {
  margin-bottom: 16px;
}
.card-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 16px;
}
.card-head b {
  font-size: 15px;
  color: var(--ci-text);
}

/* ---------- BYOK 说明 ---------- */
.byok-note {
  display: flex;
  gap: 14px;
  padding: 14px 16px;
  margin-bottom: 16px;
  border-radius: var(--ci-radius-sm);
  background: rgba(56, 189, 248, 0.06);
  border: 1px solid rgba(56, 189, 248, 0.18);
}
.note-icon {
  font-size: 20px;
  line-height: 1.4;
}
.byok-note b {
  display: block;
  font-size: 13.5px;
  color: var(--ci-text);
  margin-bottom: 4px;
}
.byok-note p {
  margin: 0;
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--ci-text-2);
}

.key-code {
  font-family: 'JetBrains Mono', 'Cascadia Code', Consolas, monospace;
  font-size: 12.5px;
  color: var(--ci-text-3);
  background: rgba(148, 163, 184, 0.08);
  padding: 2px 8px;
  border-radius: 6px;
}

.test-at {
  color: var(--ci-text-3);
  font-size: 11px;
  margin-top: 3px;
}
.tip {
  margin-left: 10px;
  color: var(--ci-text-3);
  font-size: 12px;
}
.sub-title {
  margin: 16px 0 10px;
  font-weight: 600;
  font-size: 14px;
  color: var(--ci-text);
}
</style>
