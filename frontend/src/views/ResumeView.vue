<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { resumeApi } from '@/api'
import { ensureAiReady } from '@/utils/aiReady'
import type { ResumeParsedContent, ResumeVO } from '@/types'

const router = useRouter()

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
/** 60s 兜底计时器：必须与轮询一起清理，避免旧计时器停掉新一轮轮询 */
let pollEndTimer: number | null = null
/** 页面是否已卸载 */
let disposed = false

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
  if (disposed) return
  const parsing = list.value.some((r) => r.parseStatus === 0)
  if (parsing && pollTimer == null) {
    // 新一轮轮询开始前清掉上一轮可能残留的兜底计时器
    if (pollEndTimer != null) {
      window.clearTimeout(pollEndTimer)
      pollEndTimer = null
    }
    pollTimer = window.setInterval(async () => {
      if (disposed) {
        stopPoll()
        return
      }
      try {
        const data = await resumeApi.list()
        if (disposed) return
        list.value = data
        if (!list.value.some((r) => r.parseStatus === 0)) stopPoll()
      } catch {
        stopPoll()
      }
    }, 2000)
    // 兜底：60s 后强制停止轮询
    pollEndTimer = window.setTimeout(() => {
      pollEndTimer = null
      if (disposed) return
      if (list.value.some((r) => r.parseStatus === 0)) {
        ElMessage.warning('解析耗时较长，请稍后刷新页面查看结果')
      }
      stopPoll()
    }, 60000)
  }
}

function stopPoll() {
  if (pollTimer != null) {
    window.clearInterval(pollTimer)
    pollTimer = null
  }
  if (pollEndTimer != null) {
    window.clearTimeout(pollEndTimer)
    pollEndTimer = null
  }
}

async function pickFile() {
  // 先检查 Key，避免用户选完文件后才被打断
  if (!(await ensureAiReady('解析简历'))) return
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
    const uploaded = await resumeApi.upload(file)
    if (uploaded.parseStatus === 1) {
      // 后端按文件 MD5 去重：内容相同会直接复用已有简历，不会新增记录
      ElMessage.success('文件内容与现有简历一致，已复用该简历')
    } else if (uploaded.parseStatus === 2) {
      ElMessage.warning('该文件上次解析失败，已重新提交解析')
    } else {
      ElMessage.success('已上传，正在解析简历')
    }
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

const LEVELS = ['了解', '熟悉', '精通'] as const

interface EditableProject {
  name: string
  role: string
  stack: string[]
  highlights: string[]
  /** 仅用于技术栈输入框 */
  stackInput: string
}

const editVisible = ref(false)
const editSaving = ref(false)
const editResume = ref<ResumeVO | null>(null)
const editSkills = ref<{ name: string; level: string }[]>([])
const editProjects = ref<EditableProject[]>([])
const editEducation = reactive({ school: '', major: '', degree: '' })
const skillDraft = reactive({ name: '', level: '熟悉' })
/** 打开弹窗时的表单快照，用于判断是否有未保存修改 */
const editBaseline = ref('')

function editSnapshot(): string {
  return JSON.stringify({
    skills: editSkills.value,
    projects: editProjects.value,
    education: editEducation,
    skillDraft,
  })
}

/** 有实际改动时才拦截关闭（加完又删回原样不会误报） */
const editDirty = computed(() => editVisible.value && editSnapshot() !== editBaseline.value)

async function openEdit(row: ResumeVO) {
  try {
    const detail = await resumeApi.detail(row.resumeId)
    editResume.value = detail
    const parsed = parseContent(detail.parsedContent)
    editSkills.value = (parsed.skills || [])
      .filter((s) => s?.name)
      .map((s) => ({
        name: s.name,
        level: LEVELS.some((l) => l === s.level) ? s.level : '熟悉',
      }))
    editProjects.value = (parsed.projects || []).map((p) => ({
      name: p.name || '',
      role: p.role || '',
      stack: Array.isArray(p.stack) ? [...p.stack] : [],
      highlights: Array.isArray(p.highlights) ? [...p.highlights] : [],
      stackInput: '',
    }))
    editEducation.school = parsed.education?.school || ''
    editEducation.major = parsed.education?.major || ''
    editEducation.degree = parsed.education?.degree || ''
    skillDraft.name = ''
    skillDraft.level = '熟悉'
    editBaseline.value = editSnapshot()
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

function addSkill() {
  const name = skillDraft.name.trim()
  if (!name) {
    ElMessage.warning('请输入技能名')
    return
  }
  if (editSkills.value.some((s) => s.name.toLowerCase() === name.toLowerCase())) {
    ElMessage.warning('该技能已存在')
    return
  }
  if (editSkills.value.length >= 30) {
    ElMessage.warning('技能最多 30 项')
    return
  }
  editSkills.value.push({ name, level: skillDraft.level })
  skillDraft.name = ''
}

function removeSkill(index: number) {
  editSkills.value.splice(index, 1)
}

function addProject() {
  if (editProjects.value.length >= 10) {
    ElMessage.warning('项目最多 10 个')
    return
  }
  editProjects.value.push({ name: '', role: '', stack: [], highlights: [], stackInput: '' })
}

function removeProject(index: number) {
  editProjects.value.splice(index, 1)
}

function addStack(project: EditableProject) {
  const value = project.stackInput.trim()
  if (!value) return
  if (project.stack.some((s) => s.toLowerCase() === value.toLowerCase())) {
    project.stackInput = ''
    return
  }
  if (project.stack.length >= 10) {
    ElMessage.warning('单个项目技术栈最多 10 项')
    return
  }
  project.stack.push(value)
  project.stackInput = ''
}

function removeStack(project: EditableProject, index: number) {
  project.stack.splice(index, 1)
}

function addHighlight(project: EditableProject) {
  if (project.highlights.length >= 8) {
    ElMessage.warning('单个项目亮点最多 8 条')
    return
  }
  project.highlights.push('')
}

function removeHighlight(project: EditableProject, index: number) {
  project.highlights.splice(index, 1)
}

async function saveEdit() {
  if (!editResume.value) return
  const skills = editSkills.value
    .map((s) => ({ name: s.name.trim(), level: s.level }))
    .filter((s) => s.name)
  if (!skills.length) {
    ElMessage.error('至少填写一项技能')
    return
  }
  const projects = editProjects.value
    .map((p) => {
      const name = p.name.trim()
      const role = p.role.trim()
      const stack = p.stack.map((s) => s.trim()).filter(Boolean)
      const highlights = p.highlights.map((h) => h.trim()).filter(Boolean)
      const hasContent = !!name || !!role || stack.length > 0 || highlights.length > 0
      return { name: name || (hasContent ? '未命名项目' : ''), role, stack, highlights }
    })
    .filter((p) => p.name)
  const education = {
    school: editEducation.school.trim(),
    major: editEducation.major.trim(),
    degree: editEducation.degree.trim(),
  }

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

/** 关闭弹窗（X / ESC / 取消）统一走未保存确认 */
async function requestCloseEdit(done?: () => void) {
  const close = done ?? (() => {
    editVisible.value = false
  })
  // 保存中不允许关闭，避免请求成功前丢状态
  if (editSaving.value) return
  if (!editDirty.value) {
    close()
    return
  }
  try {
    await ElMessageBox.confirm('当前修改尚未保存，关闭后将丢失。', '放弃修改？', {
      type: 'warning',
      confirmButtonText: '放弃修改',
      cancelButtonText: '继续编辑',
    })
    close()
  } catch {
    /* 继续编辑 */
  }
}

// ---------- 重新解析 ----------

async function reparse(row: ResumeVO) {
  try {
    await ElMessageBox.confirm(
      '重新解析会覆盖当前解析结果和手动修正内容，确定继续？',
      '重新解析',
      { type: 'warning' },
    )
  } catch {
    return
  }
  if (!(await ensureAiReady('重新解析简历'))) return
  try {
    await resumeApi.reparse(row.resumeId)
    ElMessage.success('已提交重新解析，请稍候')
    await load()
  } catch {
    /* 拦截器已提示 */
  }
}

function fmt(t: string) {
  return t ? t.replace('T', ' ').slice(0, 16) : '-'
}

onMounted(load)
onUnmounted(() => {
  disposed = true
  stopPoll()
})
</script>

<template>
  <div class="page">
    <div class="page-hero">
      <div>
        <h1 class="page-title">简历管理</h1>
        <p class="page-desc">AI 简历解析 · 驱动组卷加权与项目深挖追问</p>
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
      <p>上传后由 AI 进行简历解析；生效简历会驱动组卷加权，并在项目深挖面中围绕简历亮点追问。解析完成后可修正结果。</p>
    </div>

    <div class="table-card">
      <el-table :data="list" v-loading="loading" data-testid="resume-table">
        <el-table-column label="文件名" prop="fileName" min-width="220">
          <template #default="{ row }">
            <span class="file-name">📄 {{ row.fileName }}</span>
          </template>
        </el-table-column>
        <el-table-column label="解析状态" width="140">
          <template #default="{ row }">
            <el-tooltip
              v-if="row.parseStatus === 2 && row.errorMsg"
              :content="row.errorMsg"
              placement="top"
            >
              <el-tag :type="(PARSE_STATUS[row.parseStatus]?.tag as any)" size="small" effect="plain" round>
                {{ PARSE_STATUS[row.parseStatus]?.label || row.parseStatus }}
              </el-tag>
            </el-tooltip>
            <el-tag v-else :type="(PARSE_STATUS[row.parseStatus]?.tag as any)" size="small" effect="plain" round>
              {{ PARSE_STATUS[row.parseStatus]?.label || row.parseStatus }}
            </el-tag>
            <el-button
              v-if="row.parseStatus === 2"
              link
              type="warning"
              size="small"
              @click="router.push('/profile')"
              >配置 Key</el-button
            >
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
        <el-table-column label="操作" width="260">
          <template #default="{ row }">
            <el-button
              size="small"
              link
              type="primary"
              :disabled="row.parseStatus !== 1"
              data-testid="edit-resume"
              @click="openEdit(row as ResumeVO)"
              >修正</el-button
            >
            <el-button
              size="small"
              link
              type="primary"
              :disabled="row.parseStatus === 0"
              @click="reparse(row as ResumeVO)"
              >重新解析</el-button
            >
            <el-button
              size="small"
              link
              type="primary"
              :disabled="row.isActive === 1"
              data-testid="activate-resume"
              @click="activate(row as ResumeVO)"
              >设为生效</el-button
            >
            <el-button size="small" link type="danger" @click="remove(row as ResumeVO)">删除</el-button>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty description="还没有上传简历，上传后 AI 将自动解析" :image-size="90" />
        </template>
      </el-table>
    </div>

    <el-dialog
      v-model="editVisible"
      :title="`修正解析结果 · ${editResume?.fileName || ''}`"
      width="800px"
      :close-on-click-modal="false"
      :before-close="requestCloseEdit"
    >
      <el-form class="edit-form" label-width="80px">
        <el-form-item label="技能标签">
          <div class="skill-editor" data-testid="edit-skills">
            <div class="skill-tags">
              <el-tag
                v-for="(s, i) in editSkills"
                :key="`${s.name}-${i}`"
                closable
                effect="light"
                @close="removeSkill(i)"
                >{{ s.name }} · {{ s.level }}</el-tag
              >
              <span v-if="!editSkills.length" class="empty-hint">还没有技能，请在下方添加</span>
            </div>
            <div class="skill-add">
              <el-input
                v-model="skillDraft.name"
                placeholder="技能名，如 Spring Boot"
                size="small"
                style="width: 240px"
                @keyup.enter="addSkill"
              />
              <el-select v-model="skillDraft.level" size="small" style="width: 100px">
                <el-option v-for="l in LEVELS" :key="l" :label="l" :value="l" />
              </el-select>
              <el-button size="small" @click="addSkill">添加</el-button>
            </div>
          </div>
        </el-form-item>

        <el-form-item label="项目经历">
          <div class="project-editor" data-testid="edit-projects">
            <div v-for="(p, pi) in editProjects" :key="pi" class="project-card">
              <div class="project-head">
                <el-input v-model="p.name" placeholder="项目名" size="small" />
                <el-input
                  v-model="p.role"
                  placeholder="担任角色"
                  size="small"
                  style="width: 180px"
                />
                <el-button link type="danger" @click="removeProject(pi)">删除项目</el-button>
              </div>

              <div class="field-row">
                <span class="field-label">技术栈</span>
                <div class="tag-row">
                  <el-tag
                    v-for="(s, si) in p.stack"
                    :key="`${s}-${si}`"
                    size="small"
                    closable
                    effect="plain"
                    @close="removeStack(p, si)"
                    >{{ s }}</el-tag
                  >
                  <el-input
                    v-model="p.stackInput"
                    placeholder="输入后回车添加"
                    size="small"
                    style="width: 180px"
                    @keyup.enter="addStack(p)"
                  />
                </div>
              </div>

              <div class="field-row">
                <span class="field-label">项目亮点</span>
                <div class="highlight-list">
                  <div v-for="(_, hi) in p.highlights" :key="hi" class="highlight-row">
                    <el-input
                      v-model="p.highlights[hi]"
                      type="textarea"
                      :autosize="{ minRows: 1, maxRows: 4 }"
                      size="small"
                      placeholder="简历原文亮点，可包含 / 等符号"
                    />
                    <el-button link type="danger" @click="removeHighlight(p, hi)">删除</el-button>
                  </div>
                  <el-button link type="primary" @click="addHighlight(p)">+ 添加亮点</el-button>
                </div>
              </div>
            </div>

            <div>
              <el-button @click="addProject">+ 添加项目</el-button>
            </div>
          </div>
        </el-form-item>

        <el-form-item label="教育背景">
          <div class="edu-row">
            <el-input v-model="editEducation.school" placeholder="学校" size="small" />
            <el-input v-model="editEducation.major" placeholder="专业" size="small" />
            <el-input v-model="editEducation.degree" placeholder="学历" size="small" />
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="requestCloseEdit()">取消</el-button>
        <el-button type="primary" :loading="editSaving" data-testid="save-edit" @click="saveEdit"
          >保存并生效</el-button
        >
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page {
  max-width: var(--ci-page-max);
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

/* ---------- 修正弹窗 ---------- */
.edit-form {
  max-height: 65vh;
  overflow-y: auto;
  padding-right: 6px;
}
.skill-editor,
.project-editor {
  width: 100%;
}
.skill-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 10px;
  min-height: 24px;
}
.skill-add {
  display: flex;
  gap: 8px;
}
.empty-hint {
  font-size: 12px;
  color: var(--ci-text-3);
}
.project-editor {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.project-card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 12px;
  border: 1px solid var(--ci-border);
  border-radius: var(--ci-radius-sm);
  background: var(--ci-bg-soft);
}
.project-head {
  display: flex;
  align-items: center;
  gap: 8px;
}
.field-row {
  display: flex;
  align-items: flex-start;
  gap: 10px;
}
.field-label {
  flex: 0 0 60px;
  padding-top: 6px;
  font-size: 12px;
  color: var(--ci-text-3);
}
.tag-row {
  flex: 1;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.highlight-list {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}
.highlight-row {
  display: flex;
  align-items: flex-start;
  gap: 8px;
}
.edu-row {
  display: flex;
  gap: 8px;
  width: 100%;
}
</style>
