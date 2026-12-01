<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { UploadFilled, Download, View, Refresh } from '@element-plus/icons-vue'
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
  type BomJob,
  type BomMatchResult,
  type CreateJobRequest,
} from '@/api/bom'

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
  options: { dept: '1' },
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

function openCreate() {
  createForm.fileUuid = ''
  createForm.customerCode = ''
  createForm.projectNo = ''
  createForm.bomType = 'STANDARD'
  createForm.options = { dept: '1' }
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

async function handleRetry(row: BomJob) {
  try {
    await retryBomJob(row.jobUuid)
    ElMessage.success('重试已提交')
    await loadList()
  } catch {
    // request.ts 已提示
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
        <el-button type="primary" @click="openCreate">新建任务</el-button>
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
          <el-tag :type="(statusColorMap[row.status] || '') as any" size="small">{{ row.status }}</el-tag>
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
          <el-button size="small" :icon="View" @click="openDetail(row)">结果</el-button>
          <el-button
            v-if="['REVIEW_READY', 'REVIEW_PROCESSING', 'COMPLETED'].includes(row.status)"
            size="small" :icon="Download" @click="handleDownloadReview(row)">审核表</el-button>
          <el-button
            v-if="row.status === 'COMPLETED'"
            size="small" type="success" :icon="Download" @click="handleDownloadFinal(row)">最终BOM</el-button>
          <el-button
            v-if="row.status === 'FAILED'"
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
        <el-form-item label="事业部">
          <el-select v-model="createForm.options.dept">
            <el-option label="事业部一" value="1" />
            <el-option label="事业部二" value="2" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="handleCreate">创建任务</el-button>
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
