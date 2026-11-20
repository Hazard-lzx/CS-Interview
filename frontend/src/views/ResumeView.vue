<script setup lang="ts">
import { onMounted, onUnmounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { resumeApi } from '@/api'
import type { ResumeParsedContent, ResumeVO } from '@/types'

const PARSE_STATUS: Record<number, { label: string; tag: string }> = {
  0: { label: '解析中', tag: 'warning' },
  1: { label: '已解析', tag: 'success' },
  2: { label: '解析失败', tag: 'danger' },
}

const list = ref<ResumeVO[]>([])
const loading = ref(false)
const uploading = ref(false)
const fileInput = ref<HTMLInputElement | null>(null)

// 解析中状态轮询（2s × 30，与报告生成轮询风格一致）
let pollTimer: number | null = null

async function load() {
  loading.value = true
  try {
    list.value = await resumeApi.list()
    schedulePoll()
  } catch {
    /* 拦截器已提示 */
  } finally {
    loading.value = false
  }
}

function schedulePoll() {
  const parsing = list.value.some((r) => r.parseStatus === 0)
  if (parsing && pollTimer == null) {
    pollTimer = window.setInterval(async () => {
      try {
        list.value = await resumeApi.list()
        if (!list.value.some((r) => r.parseStatus === 0)) stopPoll()
      } catch {
        stopPoll()
      }
    }, 2000)
    // 兜底：60s 后强制停止轮询
    window.setTimeout(() => stopPoll(), 60000)
  }
}

function stopPoll() {
  if (pollTimer != null) {
    window.clearInterval(pollTimer)
    pollTimer = null
  }
}

function pickFile() {
  fileInput.value?.click()
}

async function onFileChange(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  const lower = file.name.toLowerCase()
  if (!lower.endsWith('.pdf') && !lower.endsWith('.docx')) {
    ElMessage.error('仅支持 PDF / DOCX 格式简历')
    return
  }
  if (file.size > 10 * 1024 * 1024) {
    ElMessage.error('文件大小不能超过 10MB')
    return
  }
  uploading.value = true
  try {
    await resumeApi.upload(file)
    ElMessage.success('已上传，正在解析简历')
    await load()
  } catch {
    /* 拦截器已提示 */
  } finally {
    uploading.value = false
  }
}

async function activate(row: ResumeVO) {
  try {
    await resumeApi.activate(row.resumeId)
    ElMessage.success('已设为当前生效简历')
    await load()
  } catch {
    /* 拦截器已提示 */
  }
}

async function remove(row: ResumeVO) {
  try {
    await ElMessageBox.confirm(`确定删除「${row.fileName}」？文件将一并清除`, '删除简历', {
      type: 'warning',
    })
  } catch {
    return
  }
  try {
    await resumeApi.remove(row.resumeId)
    ElMessage.success('已删除')
    await load()
  } catch {
    /* 拦截器已提示 */
  }
}

// ---------- 修正解析结果 ----------

const editVisible = ref(false)
const editSaving = ref(false)
const editResume = ref<ResumeVO | null>(null)
const editForm = reactive({ skills: '', projects: '', education: '' })

async function openEdit(row: ResumeVO) {
  try {
    const detail = await resumeApi.detail(row.resumeId)
    editResume.value = detail
    const parsed = parseContent(detail.parsedContent)
    editForm.skills = parsed.skills.map((s) => `${s.name}(${s.level})`).join('、')
    editForm.projects = parsed.projects
      .map((p) => `${p.name}｜${p.role}｜亮点: ${p.highlights.join(' / ')}`)
      .join('\n')
    editForm.education = [parsed.education?.school, parsed.education?.major, parsed.education?.degree]
      .filter(Boolean)
      .join(' · ')
    editVisible.value = true
  } catch {
    /* 拦截器已提示 */
  }
}

function parseContent(raw: string | null): ResumeParsedContent {
  const empty: ResumeParsedContent = { skills: [], projects: [], education: { school: '', major: '', degree: '' } }
  if (!raw) return empty
  try {
    return { ...empty, ...(JSON.parse(raw) as ResumeParsedContent) }
  } catch {
    return empty
  }
}

/** 技能名(掌握度) 逗号/顿号分隔；项目按行拆分，格式 项目名｜角色｜亮点: a / b */
async function saveEdit() {
  if (!editResume.value) return
  const skills = editForm.skills
    .split(/[、,，]/)
    .map((s) => s.trim())
    .filter(Boolean)
    .map((s) => {
      const m = s.match(/^(.+?)\s*[（(]\s*(了解|熟悉|精通)\s*[)）]\s*$/)
      return m ? { name: m[1].trim(), level: m[2] } : { name: s, level: '熟悉' }
    })
  if (!skills.length) {
    ElMessage.error('至少填写一项技能')
    return
  }
  const projects = editForm.projects
    .split('\n')
    .map((l) => l.trim())
    .filter(Boolean)
    .map((line) => {
      const [head, highlightPart] = line.split(/[:：]/, 2)
      const [name, role] = head.split(/[｜|]/).map((x) => x.trim())
      const highlights = (highlightPart || '')
        .split(/[/／]/)
        .map((h) => h.trim())
        .filter(Boolean)
      return { name: name || '未命名项目', role: role || '', stack: [] as string[], highlights }
    })
  const education = {} as ResumeParsedContent['education']
  const eduParts = editForm.education.split('·').map((x) => x.trim())
  if (eduParts[0]) education.school = eduParts[0]
  if (eduParts[1]) education.major = eduParts[1]
  if (eduParts[2]) education.degree = eduParts[2]

  editSaving.value = true
  try {
    await resumeApi.update(
      editResume.value.resumeId,
      JSON.stringify({ skills, projects, education }),
    )
    ElMessage.success('已修正，组卷与项目面将按新结果生效')
    editVisible.value = false
    await load()
  } catch {
    /* 拦截器已提示 */
  } finally {
    editSaving.value = false
  }
}

function fmt(t: string) {
  return t ? t.replace('T', ' ').slice(0, 16) : '-'
}

onMounted(load)
onUnmounted(stopPoll)
</script>

<template>
  <div class="page">
    <div class="page-hero">
      <div>
        <h1 class="page-title">我的简历</h1>
        <p class="page-desc">AI 解析技能与项目亮点 · 驱动组卷加权与项目深挖追问</p>
      </div>
      <div>
        <input
          ref="fileInput"
          type="file"
          accept=".pdf,.docx"
          style="display: none"
          data-testid="resume-file-input"
          @change="onFileChange"
        />
        <el-button type="primary" size="large" :loading="uploading" data-testid="upload-resume" @click="pickFile"
          >↑ 上传简历（PDF / DOCX ≤ 10MB）</el-button
        >
      </div>
    </div>

    <div class="note">
      <span class="note-icon">💡</span>
      <p>上传后由 AI 解析技能与项目亮点；生效简历会驱动组卷加权，并在项目深挖面中围绕简历亮点追问。解析完成后可修正结果。</p>
    </div>

    <div class="table-card">
      <el-table :data="list" v-loading="loading" data-testid="resume-table">
        <el-table-column label="文件名" prop="fileName" min-width="220">
          <template #default="{ row }">
            <span class="file-name">📄 {{ row.fileName }}</span>
          </template>
        </el-table-column>
        <el-table-column label="解析状态" width="110">
          <template #default="{ row }">
            <el-tag :type="(PARSE_STATUS[row.parseStatus]?.tag as any)" size="small" effect="plain" round>
              {{ PARSE_STATUS[row.parseStatus]?.label || row.parseStatus }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="生效" width="100">
          <template #default="{ row }">
            <el-tag v-if="row.isActive === 1" type="success" size="small" effect="dark" round>当前简历</el-tag>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="上传时间" width="160">
          <template #default="{ row }">
            <span class="time">{{ fmt(row.createdAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="200">
          <template #default="{ row }">
            <el-button
              size="small"
              link
              type="primary"
              :disabled="row.parseStatus !== 1"
              data-testid="edit-resume"
              @click="openEdit(row)"
              >修正</el-button
            >
            <el-button
              size="small"
              link
              type="primary"
              :disabled="row.isActive === 1"
              data-testid="activate-resume"
              @click="activate(row)"
              >设为生效</el-button
            >
            <el-button size="small" link type="danger" @click="remove(row)">删除</el-button>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty description="还没有上传简历，上传后 AI 将自动解析" :image-size="90" />
        </template>
      </el-table>
    </div>

    <el-dialog v-model="editVisible" :title="`修正解析结果 · ${editResume?.fileName || ''}`" width="640px">
      <el-form label-width="80px">
        <el-form-item label="技能标签">
          <el-input
            v-model="editForm.skills"
            type="textarea"
            :rows="2"
            placeholder="格式: 技能名(了解/熟悉/精通)，用顿号或逗号分隔，如: Spring Boot(熟悉)、Redis(精通)"
            data-testid="edit-skills"
          />
        </el-form-item>
        <el-form-item label="项目经历">
          <el-input
            v-model="editForm.projects"
            type="textarea"
            :rows="5"
            placeholder="每行一个项目，格式: 项目名｜担任角色｜亮点: 亮点1 / 亮点2"
            data-testid="edit-projects"
          />
        </el-form-item>
        <el-form-item label="教育背景">
          <el-input v-model="editForm.education" placeholder="学校 · 专业 · 学历" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="editVisible = false">取消</el-button>
        <el-button type="primary" :loading="editSaving" data-testid="save-edit" @click="saveEdit"
          >保存并生效</el-button
        >
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page {
  max-width: 1120px;
  margin: 0 auto;
  padding: 36px 24px 48px;
}

.page-hero {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  margin-bottom: 24px;
  flex-wrap: wrap;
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

.note {
  display: flex;
  gap: 12px;
  align-items: flex-start;
  padding: 13px 16px;
  margin-bottom: 18px;
  border-radius: var(--ci-radius-sm);
  background: rgba(56, 189, 248, 0.06);
  border: 1px solid rgba(56, 189, 248, 0.18);
}
.note-icon {
  font-size: 17px;
  line-height: 1.5;
}
.note p {
  margin: 0;
  font-size: 13px;
  line-height: 1.7;
  color: var(--ci-text-2);
}

.table-card {
  border-radius: var(--ci-radius);
  background: var(--ci-surface);
  border: 1px solid var(--ci-border);
  padding: 8px 20px 4px;
}
.file-name {
  color: var(--ci-text);
  font-weight: 500;
}
.time {
  font-size: 13px;
  color: var(--ci-text-3);
  font-variant-numeric: tabular-nums;
}
.muted {
  color: var(--ci-text-3);
}
</style>
