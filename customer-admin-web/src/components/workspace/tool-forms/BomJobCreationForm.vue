<template>
  <el-card class="bom-job-form">
    <template #header>📋 创建 BOM 转换任务</template>
    <el-form :model="form" label-width="100px">
      <el-form-item label="BOM 文件" required>
        <el-upload
          :action="uploadUrl"
          :headers="uploadHeaders"
          :on-success="onUploadSuccess"
          :on-error="onUploadError"
          :limit="1"
          accept=".xlsx,.xls"
        >
          <el-button type="primary">选择文件</el-button>
        </el-upload>
        <span v-if="form.fileUuid" class="upload-hint">✅ {{ uploadedFileName }}</span>
      </el-form-item>
      <el-form-item label="客户编码" required>
        <el-input v-model="form.customerCode" placeholder="请输入客户编码" />
      </el-form-item>
      <el-form-item label="项目编号">
        <el-input v-model="form.projectNo" placeholder="可选" />
      </el-form-item>
      <el-form-item label="BOM 类型">
        <el-select v-model="form.bomType">
          <el-option label="OEM" value="OEM" />
          <el-option label="ODM" value="ODM" />
        </el-select>
      </el-form-item>
      <el-form-item label="部门">
        <el-select v-model="form.dept">
          <el-option label="部门1" value="1" />
          <el-option label="部门2" value="2" />
        </el-select>
      </el-form-item>
      <el-form-item>
        <el-button @click="$emit('cancel')">取消</el-button>
        <el-button
          type="primary"
          :disabled="!form.fileUuid || !form.customerCode"
          @click="$emit('confirm', form)"
        >
          确认提交
        </el-button>
      </el-form-item>
    </el-form>
  </el-card>
</template>

<script setup lang="ts">
import { reactive, ref, computed } from 'vue'
import { useAuthStore } from '@/store/auth'

defineProps<{ formData?: Record<string, any> }>()
defineEmits<{
  confirm: [data: Record<string, any>]
  cancel: []
}>()

const auth = useAuthStore()
const uploadUrl = '/api/bom/files'
const uploadHeaders = computed(() => ({ Authorization: auth.token ?? '' }))
const uploadedFileName = ref('')

const form = reactive({
  fileUuid: '',
  customerCode: '',
  projectNo: '',
  bomType: 'OEM',
  dept: '2',
})

function onUploadSuccess(response: any) {
  if (response?.data?.fileUuid) {
    form.fileUuid = response.data.fileUuid
    uploadedFileName.value = response.data.fileName || '已上传'
  }
}

function onUploadError() {
  ElMessage.error('文件上传失败，请重试')
}
</script>

<style scoped>
.bom-job-form {
  max-width: 600px;
}
.upload-hint {
  margin-left: 8px;
  color: var(--el-color-success);
  font-size: 13px;
}
</style>
