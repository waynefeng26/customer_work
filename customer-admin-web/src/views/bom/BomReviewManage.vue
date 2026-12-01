<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { Download, Upload, Refresh } from '@element-plus/icons-vue'
import type { UploadFile } from 'element-plus'
import {
  listBomJobs,
  downloadReviewFile,
  uploadReviewFile,
  downloadFinalFile,
  type BomJob,
} from '@/api/bom'

const loading = ref(false)
const list = ref<BomJob[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(20)

// 上传审核
const uploadDialogVisible = ref(false)
const uploadTarget = ref<BomJob | null>(null)
const uploadResult = ref<Record<string, unknown> | null>(null)
const uploading = ref(false)

const reviewStatuses = ['REVIEW_READY', 'REVIEW_PROCESSING', 'COMPLETED']

async function loadList() {
  loading.value = true
  try {
    const data = await listBomJobs(page.value, pageSize.value)
    list.value = data.records.filter((j) => reviewStatuses.includes(j.status))
    total.value = list.value.length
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

function openUpload(row: BomJob) {
  uploadTarget.value = row
  uploadResult.value = null
  uploadDialogVisible.value = true
}

async function handleUploadReview(uploadFile: UploadFile) {
  if (!uploadFile.raw || !uploadTarget.value) return
  uploading.value = true
  try {
    const result = await uploadReviewFile(uploadTarget.value.jobUuid, uploadFile.raw)
    uploadResult.value = result
    if (result.success) {
      ElMessage.success('审核结果上传成功')
      await loadList()
    } else {
      ElMessage.error(String(result.reason || '审核文件校验失败'))
    }
  } catch {
    // request.ts 已提示
  } finally {
    uploading.value = false
  }
}

function statusLabel(status: string): string {
  const map: Record<string, string> = {
    REVIEW_READY: '待审核',
    REVIEW_PROCESSING: '处理中',
    COMPLETED: '已完成',
  }
  return map[status] || status
}

function statusType(status: string) {
  const map: Record<string, string> = {
    REVIEW_READY: 'warning',
    REVIEW_PROCESSING: '',
    COMPLETED: 'success',
  }
  return map[status] || 'info'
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
      <h2>BOM 审核管理</h2>
      <el-button :icon="Refresh" @click="loadList" :loading="loading">刷新</el-button>
    </div>

    <el-table :data="list" v-loading="loading" stripe border style="width: 100%">
      <el-table-column prop="jobUuid" label="任务ID" width="140" show-overflow-tooltip />
      <el-table-column prop="customerCode" label="客户编码" width="120" />
      <el-table-column prop="projectNo" label="项目号" width="120" />
      <el-table-column label="审核状态" width="120">
        <template #default="{ row }">
          <el-tag :type="statusType(row.status) as any" size="small">
            {{ statusLabel(row.status) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="创建时间" width="170">
        <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
      </el-table-column>
      <el-table-column label="操作" min-width="300" fixed="right">
        <template #default="{ row }">
          <el-button size="small" :icon="Download" @click="handleDownloadReview(row)">
            下载审核表
          </el-button>
          <el-button
            v-if="row.status === 'REVIEW_READY'"
            size="small" type="primary" :icon="Upload" @click="openUpload(row)">
            上传审核结果
          </el-button>
          <el-button
            v-if="row.status === 'COMPLETED'"
            size="small" type="success" :icon="Download" @click="handleDownloadFinal(row)">
            下载最终BOM
          </el-button>
        </template>
      </el-table-column>
    </el-table>

    <div class="pagination-wrapper" v-if="total > pageSize">
      <el-pagination
        background layout="total, prev, pager, next"
        :total="total" :page-size="pageSize" :current-page="page"
        @current-change="handlePageChange" />
    </div>

    <!-- 上传审核结果 -->
    <el-dialog v-model="uploadDialogVisible" title="上传审核结果" width="520px">
      <template v-if="uploadTarget">
        <el-descriptions :column="2" border size="small" style="margin-bottom: 16px">
          <el-descriptions-item label="任务ID">{{ uploadTarget.jobUuid }}</el-descriptions-item>
          <el-descriptions-item label="客户编码">{{ uploadTarget.customerCode }}</el-descriptions-item>
        </el-descriptions>
      </template>

      <el-upload
        drag :auto-upload="false" :show-file-list="false" accept=".xlsx,.xls"
        @change="handleUploadReview">
        <el-icon style="font-size: 48px; color: #c0c4cc"><UploadFilled /></el-icon>
        <div style="margin-top: 8px">
          {{ uploading ? '上传中...' : '拖拽审核 Excel 到此处，或点击选择文件' }}
        </div>
      </el-upload>

      <!-- 上传结果展示 -->
      <template v-if="uploadResult">
        <el-divider />
        <el-result
          :icon="uploadResult.success ? 'success' : 'error'"
          :title="uploadResult.success ? '审核提交成功' : '审核校验失败'"
          :sub-title="uploadResult.success ? undefined : String(uploadResult.reason || '')">
          <template #extra v-if="uploadResult.success">
            <el-descriptions :column="2" border size="small">
              <el-descriptions-item label="总行数">{{ uploadResult.totalRows }}</el-descriptions-item>
              <el-descriptions-item label="有效行">{{ uploadResult.validRows }}</el-descriptions-item>
              <el-descriptions-item label="无效行">{{ uploadResult.invalidRows }}</el-descriptions-item>
              <el-descriptions-item label="跳过行">{{ uploadResult.skippedRows }}</el-descriptions-item>
            </el-descriptions>
            <div v-if="(uploadResult.warnings as string[])?.length" style="margin-top: 12px">
              <el-text type="warning" size="small">警告：</el-text>
              <ul style="margin: 4px 0; padding-left: 20px">
                <li v-for="(w, i) in (uploadResult.warnings as string[])" :key="i">
                  <el-text size="small" type="warning">{{ w }}</el-text>
                </li>
              </ul>
            </div>
          </template>
        </el-result>
      </template>

      <template #footer>
        <el-button @click="uploadDialogVisible = false">关闭</el-button>
      </template>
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
