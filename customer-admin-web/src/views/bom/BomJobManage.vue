<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { UploadFilled, Download, View, Refresh, ChatDotRound } from '@element-plus/icons-vue'
import type { UploadFile } from 'element-plus'
import {
  listBomJobs,
  uploadBomFile,
  createBomJob,
  getBomResults,
  downloadReviewFile,
  downloadFinalFile,
  cancelBomJob,
  retryBomJob,
  getBomMapping,
  confirmBomMapping,
  type BomMappingInfo,
  type BomJob,
  type BomMatchResult,
  type CreateJobRequest,
} from '@/api/bom'

const router = useRouter()
const loading = ref(false)
const list = ref<BomJob[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(20)

// 创建任务
const createDialogVisible = ref(false)
const createForm = reactive<CreateJobRequest>({
  fileUuid: '',
  customerCode: '',
  projectNo: '',
  bomType: 'STANDARD',
  options: { dept: '2' },
})
const uploading = ref(false)
const creating = ref(false)
const uploadedFileName = ref('')

// 结果详情
const detailDialogVisible = ref(false)
const detailJob = ref<BomJob | null>(null)
const detailResults = ref<BomMatchResult[]>([])
const detailLoading = ref(false)
const detailTotal = ref(0)
const detailPage = ref(1)

const statusColorMap: Record<string, string> = {
  CREATED: 'info',
  PARSING: '',
  MAPPING: '',
  MAPPING_PENDING: 'warning',
  MATCHING_DET: '',
  MATCHING_PARAM: '',
  ADJUDICATING: '',
  ASSEMBLING: '',
  HISTORY_DET: '',
  CROSS_CHECK: '',
  RISK_GRADING: '',
  REVIEW_READY: 'warning',
  REVIEW_PROCESSING: '',
  COMPLETED: 'success',
  FAILED: 'danger',
  CANCELLED: 'info',
}

async function loadList() {
  loading.value = true
  try {
    const data = await listBomJobs(page.value, pageSize.value)
    list.value = data.records
    total.value = data.total
  } catch {
    // request.ts 已提示
  } finally {
    loading.value = false
  }
}

function handlePageChange(p: number) {
  page.value = p
  loadList()
}

/** 跳转到工作台新建 BOM 对话（平台化后任务通过智能体工作台创建） */
function goToWorkspace() {
  router.push({ name: 'Workspace' })
}

/** 跳转到工作台查看任务关联的对话 */
function viewConversation(row: BomJob) {
  if (row.sessionId) {
    router.push({ name: 'Workspace', query: { sessionId: row.sessionId } })
  } else {
    ElMessage.info('该任务没有关联的对话（旧任务）')
  }
}

function openCreate() {
  createForm.fileUuid = ''
  createForm.customerCode = ''
  createForm.projectNo = ''
  createForm.bomType = 'STANDARD'
  createForm.options = { dept: '2' }
  uploadedFileName.value = ''
  createDialogVisible.value = true
}

async function handleUpload(uploadFile: UploadFile) {
  if (!uploadFile.raw) return
  uploading.value = true
  try {
    const result = await uploadBomFile(uploadFile.raw)
    createForm.fileUuid = result.fileUuid
    uploadedFileName.value = uploadFile.name
    ElMessage.success('文件上传成功')
  } catch {
    // request.ts 已提示
  } finally {
    uploading.value = false
  }
}

async function handleCreate() {
  if (!createForm.fileUuid) {
    ElMessage.warning('请先上传 BOM 文件')
    return
  }
  if (!createForm.customerCode.trim()) {
    ElMessage.warning('请填写客户编码')
    return
  }
  creating.value = true
  try {
    await createBomJob(createForm)
    ElMessage.success('任务创建成功')
    createDialogVisible.value = false
    await loadList()
  } catch {
    // request.ts 已提示
  } finally {
    creating.value = false
  }
}

async function openDetail(row: BomJob) {
  detailJob.value = row
  detailPage.value = 1
  detailDialogVisible.value = true
  await loadResults()
}

async function loadResults() {
  if (!detailJob.value) return
  detailLoading.value = true
  try {
    const data = await getBomResults(detailJob.value.jobUuid, detailPage.value, 50)
    detailResults.value = data.records
    detailTotal.value = data.total
  } catch {
    // request.ts 已提示
  } finally {
    detailLoading.value = false
  }
}

function handleDetailPageChange(p: number) {
  detailPage.value = p
  loadResults()
}

async function handleDownloadReview(row: BomJob) {
  try {
    await downloadReviewFile(row.jobUuid)
  } catch {
    // download() 内部已处理
  }
}

async function handleDownloadFinal(row: BomJob) {
  try {
    await downloadFinalFile(row.jobUuid)
  } catch {
    // download() 内部已处理
  }
}

async function handleCancel(row: BomJob) {
  try {
    await ElMessageBox.confirm('确认取消该任务？', '提示', { type: 'warning' })
    await cancelBomJob(row.jobUuid)
    ElMessage.success('任务已取消')
    await loadList()
  } catch {
    // 用户取消或 API 错误
  }
}

const FAILED_STEP_LABELS: Record<string, string> = {
  PARSING: '文件解析',
  MATCHING_DET: '确定性匹配',
  MATCHING_PARAM: 'AI 增强',
  ASSEMBLING: '审核工作簿生成',
}

function failedStepLabel(step?: string): string {
  return (step && FAILED_STEP_LABELS[step]) || '未知步骤'
}

async function handleRetry(row: BomJob) {
  try {
    await retryBomJob(row.jobUuid)
    ElMessage.success(row.status === 'FAILED'
      ? `已恢复到【${failedStepLabel(row.failedStep)}】，请在智能体对话中回复"继续"`
      : '重试已提交')
    await loadList()
  } catch {
    // request.ts 已提示
  }
}

// ========== 列映射确认（MAPPING_PENDING） ==========
const mappingDialogVisible = ref(false)
const mappingLoading = ref(false)
const mappingSubmitting = ref(false)
const mappingJob = ref<BomJob | null>(null)
const mappingInfo = ref<BomMappingInfo | null>(null)
const mappingForm = reactive({
  headerRow: 0,
  dataStartRow: 1,
  saveProfile: false,
  autoConfirmNextTime: false,
})
/** 标准字段标签 → 所选客户列名（空字符串=不映射） */
const mappingDraft = ref<Record<string, string>>({})

/** 可选的客户列：优先取当前表头行对应候选的列，缺失时退化为已映射/未映射列的并集 */
const customerColumns = computed<string[]>(() => {
  const info = mappingInfo.value
  if (!info) return []
  const candidates = info.headerCandidates ?? []
  const picked =
    candidates.find((c) => c.headerRow === mappingForm.headerRow) ??
    [...candidates].sort((a, b) => b.confidence - a.confidence)[0]
  if (picked?.columns?.length) {
    return picked.columns.filter((c) => c && c.trim())
  }
  const set = new Set<string>()
  Object.values(info.columnMapping ?? {}).forEach((c) => c && set.add(c))
  info.columnMappingInfo?.unmappedColumns?.forEach((c) => c && set.add(c))
  return [...set]
})

const mappedCount = computed(
  () => Object.values(mappingDraft.value).filter((v) => v).length,
)

async function openMapping(row: BomJob) {
  mappingJob.value = row
  mappingInfo.value = null
  mappingDialogVisible.value = true
  mappingLoading.value = true
  try {
    const info = await getBomMapping(row.jobUuid)
    mappingInfo.value = info
    mappingForm.headerRow = info.headerRow ?? 0
    mappingForm.dataStartRow = info.dataStartRow ?? mappingForm.headerRow + 1
    mappingForm.saveProfile = false
    mappingForm.autoConfirmNextTime = false
    const draft: Record<string, string> = {}
    info.standardFields.forEach((f) => {
      draft[f] = info.columnMapping?.[f] ?? ''
    })
    mappingDraft.value = draft
  } catch {
    mappingDialogVisible.value = false
  } finally {
    mappingLoading.value = false
  }
}

function handleHeaderRowChange(v: number | undefined) {
  mappingForm.headerRow = v ?? 0
  mappingForm.dataStartRow = mappingForm.headerRow + 1
}

async function submitMapping() {
  if (!mappingJob.value) return
  const mappings: Record<string, string> = {}
  Object.entries(mappingDraft.value).forEach(([field, col]) => {
    if (col) mappings[field] = col
  })
  if (Object.keys(mappings).length === 0) {
    ElMessage.warning('至少需要映射一个字段')
    return
  }
  mappingSubmitting.value = true
  try {
    await confirmBomMapping(mappingJob.value.jobUuid, {
      headerRow: mappingForm.headerRow,
      dataStartRow: mappingForm.dataStartRow,
      mappings,
      saveProfile: mappingForm.saveProfile,
      autoConfirmNextTime: mappingForm.saveProfile && mappingForm.autoConfirmNextTime,
    })
    ElMessage.success('列映射已确认，任务继续执行')
    mappingDialogVisible.value = false
    await loadList()
  } catch {
    // request.ts 已提示
  } finally {
    mappingSubmitting.value = false
  }
}

function formatTime(ts: string) {
  if (!ts) return '-'
  return ts.replace('T', ' ').substring(0, 19)
}

onMounted(loadList)
</script>

<template>
  <div class="page-container">
    <div class="page-header">
      <h2>BOM 任务管理</h2>
      <div>
        <el-button type="primary" @click="goToWorkspace">前往工作台</el-button>
        <el-button @click="openCreate">新建任务（旧）</el-button>
        <el-button :icon="Refresh" @click="loadList" :loading="loading">刷新</el-button>
      </div>
    </div>

    <el-table :data="list" v-loading="loading" stripe border style="width: 100%">
      <el-table-column prop="jobUuid" label="任务ID" width="140" show-overflow-tooltip />
      <el-table-column prop="customerCode" label="客户编码" width="120" />
      <el-table-column prop="projectNo" label="项目号" width="120" />
      <el-table-column prop="bomType" label="BOM类型" width="100" />
      <el-table-column label="状态" width="150">
        <template #default="{ row }">
          <el-tooltip
            v-if="row.status === 'FAILED'"
            placement="top" :show-after="200" max-width="420">
            <template #content>
              <div>失败步骤：{{ failedStepLabel(row.failedStep) }}</div>
              <div v-if="row.errorMessage">原因：{{ row.errorMessage }}</div>
              <div>{{ row.retryable ? `点击「重试」将从【${failedStepLabel(row.failedStep)}】继续，无需重新上传` : '该任务无法续跑，请新建任务' }}</div>
            </template>
            <el-tag :type="(statusColorMap[row.status] || '') as any" size="small">
              {{ row.status }}（{{ failedStepLabel(row.failedStep) }}）
            </el-tag>
          </el-tooltip>
          <el-tag v-else :type="(statusColorMap[row.status] || '') as any" size="small">{{ row.status }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="创建时间" width="170">
        <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
      </el-table-column>
      <el-table-column label="更新时间" width="170">
        <template #default="{ row }">{{ formatTime(row.updatedAt) }}</template>
      </el-table-column>
      <el-table-column label="操作" min-width="260" fixed="right">
        <template #default="{ row }">
          <el-button
            v-if="row.sessionId"
            size="small" :icon="ChatDotRound" @click="viewConversation(row)">对话</el-button>
          <el-button size="small" :icon="View" @click="openDetail(row)">结果</el-button>
          <el-button
            v-if="row.status === 'MAPPING_PENDING'"
            size="small" type="primary" @click="openMapping(row)">确认映射</el-button>
          <el-button
            v-if="['REVIEW_READY', 'REVIEW_PROCESSING', 'COMPLETED'].includes(row.status)"
            size="small" :icon="Download" @click="handleDownloadReview(row)">审核表</el-button>
          <el-button
            v-if="row.status === 'COMPLETED'"
            size="small" type="success" :icon="Download" @click="handleDownloadFinal(row)">最终BOM</el-button>
          <el-button
            v-if="row.status === 'FAILED' ? row.retryable !== false : ['PARSING', 'MAPPING', 'MATCHING_DET', 'MATCHING_PARAM', 'ADJUDICATING', 'ASSEMBLING'].includes(row.status)"
            size="small" type="warning" @click="handleRetry(row)">重试</el-button>
          <el-button
            v-if="!['COMPLETED', 'FAILED', 'CANCELLED'].includes(row.status)"
            size="small" type="danger" @click="handleCancel(row)">取消</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div class="pagination-wrapper" v-if="total > pageSize">
      <el-pagination
        background layout="total, prev, pager, next"
        :total="total" :page-size="pageSize" :current-page="page"
        @current-change="handlePageChange" />
    </div>

    <!-- 创建任务 -->
    <el-dialog v-model="createDialogVisible" title="新建 BOM 转换任务" width="520px">
      <el-form label-width="100px">
        <el-form-item label="BOM 文件" required>
          <el-upload
            :auto-upload="false" :show-file-list="false" accept=".xlsx,.xls"
            @change="handleUpload">
            <el-button :icon="UploadFilled" :loading="uploading">
              {{ uploadedFileName || '选择 Excel 文件' }}
            </el-button>
          </el-upload>
          <el-tag v-if="createForm.fileUuid" type="success" size="small" style="margin-left: 8px">
            已上传
          </el-tag>
        </el-form-item>
        <el-form-item label="客户编码" required>
          <el-input v-model="createForm.customerCode" placeholder="如 CUST001" />
        </el-form-item>
        <el-form-item label="项目号">
          <el-input v-model="createForm.projectNo" placeholder="如 PRJ-2026-001" />
        </el-form-item>
        <el-form-item label="BOM 类型">
          <el-select v-model="createForm.bomType">
            <el-option label="标准 BOM" value="STANDARD" />
            <el-option label="样机 BOM" value="PROTOTYPE" />
          </el-select>
        </el-form-item>
        <el-form-item label="所属部门">
          <el-select v-model="createForm.options.dept" style="width: 100%">
            <el-option label="10-传统家电【电动工具、国内家电、海外家电等】" value="2" />
            <el-option label="20-汽车电子" value="1" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="handleCreate">创建任务</el-button>
      </template>
    </el-dialog>

    <!-- 列映射确认 -->
    <el-dialog v-model="mappingDialogVisible" title="确认列映射" width="720px" destroy-on-close>
      <div v-loading="mappingLoading" style="min-height: 120px">
        <template v-if="mappingInfo">
          <el-alert
            v-if="mappingInfo.columnMappingInfo"
            type="info" :closable="false" show-icon style="margin-bottom: 12px"
            :title="`映射来源：${mappingInfo.columnMappingInfo.source}，置信度 ${mappingInfo.columnMappingInfo.confidence}；已映射 ${mappedCount} / ${mappingInfo.standardFields.length} 个标准字段`" />
          <el-form inline label-width="90px" style="margin-bottom: 4px">
            <el-form-item label="Sheet">
              <el-input :model-value="mappingInfo.sheetName || '-'" disabled style="width: 160px" />
            </el-form-item>
            <el-form-item label="表头行号">
              <el-input-number
                :model-value="mappingForm.headerRow" :min="0" controls-position="right"
                style="width: 120px" @change="handleHeaderRowChange" />
            </el-form-item>
            <el-form-item label="数据起始行">
              <el-input-number
                v-model="mappingForm.dataStartRow" :min="mappingForm.headerRow + 1"
                controls-position="right" style="width: 120px" />
            </el-form-item>
          </el-form>
          <div style="color: #909399; font-size: 12px; margin-bottom: 8px">行号从 0 开始计数</div>

          <el-table :data="mappingInfo.standardFields.map((f) => ({ field: f }))" border size="small" max-height="380px">
            <el-table-column prop="field" label="标准字段" width="200" />
            <el-table-column label="客户 Excel 列">
              <template #default="{ row }">
                <el-select
                  v-model="mappingDraft[row.field]" clearable filterable placeholder="不映射"
                  style="width: 100%">
                  <el-option v-for="c in customerColumns" :key="c" :label="c" :value="c" />
                </el-select>
              </template>
            </el-table-column>
          </el-table>

          <div style="margin-top: 12px">
            <el-checkbox v-model="mappingForm.saveProfile">保存为该客户的列映射模板</el-checkbox>
            <el-checkbox
              v-model="mappingForm.autoConfirmNextTime" :disabled="!mappingForm.saveProfile"
              style="margin-left: 16px">下次相同表头自动确认</el-checkbox>
          </div>
        </template>
      </div>
      <template #footer>
        <el-button @click="mappingDialogVisible = false">取消</el-button>
        <el-button
          type="primary" :loading="mappingSubmitting" :disabled="!mappingInfo"
          @click="submitMapping">确认并继续</el-button>
      </template>
    </el-dialog>

    <!-- 匹配结果详情 -->
    <el-dialog v-model="detailDialogVisible" title="匹配结果详情" width="90%">
      <template v-if="detailJob">
        <el-descriptions :column="4" border size="small" style="margin-bottom: 16px">
          <el-descriptions-item label="任务ID">{{ detailJob.jobUuid }}</el-descriptions-item>
          <el-descriptions-item label="客户编码">{{ detailJob.customerCode }}</el-descriptions-item>
          <el-descriptions-item label="状态">
            <el-tag :type="(statusColorMap[detailJob.status] || '') as any" size="small">
              {{ detailJob.status }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="创建时间">{{ formatTime(detailJob.createdAt) }}</el-descriptions-item>
        </el-descriptions>
      </template>

      <el-table :data="detailResults" v-loading="detailLoading" stripe border max-height="500px">
        <el-table-column prop="seq" label="#" width="50" />
        <el-table-column prop="custMaterialNo" label="客户物料编码" width="140" show-overflow-tooltip />
        <el-table-column prop="description" label="描述/规格" min-width="200" show-overflow-tooltip />
        <el-table-column prop="wrapper" label="封装" width="80" />
        <el-table-column prop="mpnA" label="客户MPN" width="120" show-overflow-tooltip />
        <el-table-column prop="materialCode" label="推荐料号" width="130" show-overflow-tooltip />
        <el-table-column prop="source" label="匹配来源" width="100" />
        <el-table-column prop="score" label="得分" width="70">
          <template #default="{ row }">{{ row.score ?? '-' }}</template>
        </el-table-column>
        <el-table-column label="风险" width="80">
          <template #default="{ row }">
            <el-tag
              :type="row.riskLevel === 'RED' ? 'danger' : row.riskLevel === 'GREEN' ? 'success' : 'warning'"
              size="small">{{ row.riskLevel || '-' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="reviewDecision" label="审核决策" width="100">
          <template #default="{ row }">{{ row.reviewDecision || '-' }}</template>
        </el-table-column>
        <el-table-column prop="finalMaterialCode" label="最终料号" width="130" show-overflow-tooltip>
          <template #default="{ row }">{{ row.finalMaterialCode || '-' }}</template>
        </el-table-column>
      </el-table>

      <div class="pagination-wrapper" v-if="detailTotal > 50">
        <el-pagination
          background layout="total, prev, pager, next"
          :total="detailTotal" :page-size="50" :current-page="detailPage"
          @current-change="handleDetailPageChange" />
      </div>
    </el-dialog>
  </div>
</template>

<style scoped>
.page-container {
  padding: 20px;
}
.page-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 16px;
}
.page-header h2 {
  margin: 0;
  font-size: 18px;
}
.pagination-wrapper {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}
</style>
