<template>
  <el-card class="bom-job-form">
    <template #header>📋 创建 BOM 转换任务</template>
    <el-form ref="formRef" :model="form" :rules="rules" label-width="150px" class="bom-job-form__body">
      <section class="bom-job-form__section">
        <h4 class="section-title">基础信息</h4>

        <el-form-item label="客户编号" prop="customerCode">
          <el-select
            v-model="form.customerCode"
            filterable
            remote
            reserve-keyword
            clearable
            placeholder="请搜索选择客户编号"
            :remote-method="searchCustomers"
            :loading="customerLoading"
            style="width: 100%"
            @visible-change="(v: boolean) => v && !customerOptions.length && searchCustomers('')"
          >
            <el-option
              v-for="c in customerOptions"
              :key="c.customerCode"
              :label="`${c.customerCode}  ${c.customerName ?? ''}`"
              :value="c.customerCode"
            />
          </el-select>
        </el-form-item>

        <el-form-item label="项目编号" prop="projectNo">
          <el-select
            v-model="form.projectNo"
            filterable
            remote
            reserve-keyword
            clearable
            placeholder="请搜索选择项目编号"
            :remote-method="searchProjects"
            :loading="projectLoading"
            style="width: 100%"
            @visible-change="(v: boolean) => v && !projectOptions.length && searchProjects('')"
          >
            <el-option
              v-for="p in projectOptions"
              :key="p.id"
              :label="`${p.projectNo}  ${p.projectName ?? ''}`"
              :value="p.projectNo"
            />
          </el-select>
        </el-form-item>

        <el-form-item label="客户版本号" prop="custVersionNo">
          <el-input v-model="form.custVersionNo" maxlength="64" placeholder="请输入客户版本号" />
        </el-form-item>

        <el-form-item label="上传客户 BOM 清单" prop="fileUuid">
          <el-upload
            :action="uploadUrl"
            :headers="uploadHeaders"
            :on-success="onUploadSuccess"
            :on-error="onUploadError"
            :on-remove="onUploadRemove"
            :limit="1"
            accept=".xlsx,.xls"
          >
            <el-button>上传</el-button>
          </el-upload>
        </el-form-item>

        <el-form-item label="备注" prop="remark">
          <el-input
            v-model="form.remark"
            type="textarea"
            :rows="3"
            maxlength="500"
            show-word-limit
            placeholder="请输入备注"
          />
        </el-form-item>
      </section>

      <section class="bom-job-form__section">
        <h4 class="section-title">过滤条件</h4>

        <el-form-item label="物料状态" prop="materialStatus">
          <el-select v-model="form.materialStatus" multiple placeholder="请选择物料状态" style="width: 100%">
            <el-option v-for="o in materialStatusOptions" :key="o.value" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>

        <el-form-item label="合并位号" prop="mergeTags">
          <el-select v-model="form.mergeTags" style="width: 100%">
            <el-option v-for="o in YES_NO_MERGE" :key="o.label" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>

        <el-form-item label="所属部门" prop="dept">
          <el-select v-model="form.dept" placeholder="请选择" style="width: 100%">
            <el-option v-for="o in deptOptions" :key="o.value" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>

        <el-form-item label="过滤客供料" prop="excludeCustomerSupply">
          <el-select v-model="form.excludeCustomerSupply" style="width: 100%">
            <el-option v-for="o in YES_NO" :key="o.label" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>

        <el-form-item label="过滤客户专用料标识" prop="excludeLoa">
          <el-select v-model="form.excludeLoa" style="width: 100%">
            <el-option v-for="o in YES_NO" :key="o.label" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>

        <el-form-item label="AVL 匹配需要匹配品牌" prop="amlMatchBrand">
          <el-select v-model="form.amlMatchBrand" style="width: 100%">
            <el-option v-for="o in YES_NO" :key="o.label" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>
      </section>
    </el-form>

    <div class="bom-job-form__footer">
      <el-button @click="$emit('cancel')">取消</el-button>
      <el-button type="primary" @click="submit">确认提交</el-button>
    </div>
  </el-card>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import type { FormInstance, FormRules } from 'element-plus'
import { useAuthStore } from '@/store/auth'
import {
  getBomJobFormOptions,
  searchBomCustomers,
  searchBomProjects,
  type BomCustomer,
  type BomJobFormOptions,
  type BomOption,
  type BomProject,
} from '@/api/bom'

const props = defineProps<{ formData?: Record<string, any> }>()
const emit = defineEmits<{
  confirm: [data: Record<string, any>]
  cancel: []
}>()

/** 后端不可用时的兜底下拉（与 BomDept / MaterialStatus 一致：部门 key=2→10 传统家电，key=1→20 汽车电子）。 */
const FALLBACK_OPTIONS: BomJobFormOptions = {
  depts: [
    { value: '2', label: '10-传统家电【电动工具、国内家电、海外家电等】' },
    { value: '1', label: '20-汽车电子' },
  ],
  materialStatuses: [
    { value: 'CA', label: '试产' },
    { value: 'AP', label: '批量' },
    { value: 'YF', label: '研发' },
    { value: 'NA', label: '测试' },
  ],
  defaults: {
    bomType: 'OEM',
    dept: '2',
    materialStatus: ['CA', 'AP'],
    mergeTags: 1,
    excludeCustomerSupply: true,
    excludeLoa: true,
    amlMatchBrand: false,
  },
}

const YES_NO = [
  { label: '是', value: true },
  { label: '否', value: false },
]
const YES_NO_MERGE = [
  { label: '是', value: 1 },
  { label: '否', value: 0 },
]

const auth = useAuthStore()
const uploadUrl = '/api/bom/files'
const uploadHeaders = computed(() => ({ Authorization: auth.token ?? '' }))

const formRef = ref<FormInstance>()
const deptOptions = ref<BomOption[]>(FALLBACK_OPTIONS.depts)
const materialStatusOptions = ref<BomOption[]>(FALLBACK_OPTIONS.materialStatuses)

const form = reactive({
  fileUuid: '',
  customerCode: '',
  projectNo: '',
  custVersionNo: '',
  remark: '',
  bomType: FALLBACK_OPTIONS.defaults.bomType,
  materialStatus: [...FALLBACK_OPTIONS.defaults.materialStatus],
  mergeTags: FALLBACK_OPTIONS.defaults.mergeTags,
  dept: FALLBACK_OPTIONS.defaults.dept,
  excludeCustomerSupply: FALLBACK_OPTIONS.defaults.excludeCustomerSupply,
  excludeLoa: FALLBACK_OPTIONS.defaults.excludeLoa,
  amlMatchBrand: FALLBACK_OPTIONS.defaults.amlMatchBrand,
})

const rules: FormRules = {
  customerCode: [{ required: true, message: '请选择客户编号', trigger: 'change' }],
  fileUuid: [{ required: true, message: '请上传客户 BOM 清单', trigger: 'change' }],
  materialStatus: [{ required: true, type: 'array', min: 1, message: '请选择物料状态', trigger: 'change' }],
  mergeTags: [{ required: true, message: '请选择是否合并位号', trigger: 'change' }],
  dept: [{ required: true, message: '请选择所属部门', trigger: 'change' }],
  excludeCustomerSupply: [{ required: true, message: '请选择是否过滤客供料', trigger: 'change' }],
  excludeLoa: [{ required: true, message: '请选择是否过滤客户专用料标识', trigger: 'change' }],
  amlMatchBrand: [{ required: true, message: '请选择 AVL 匹配是否需要匹配品牌', trigger: 'change' }],
}

// ---------- 下拉选项与默认值 ----------

function applyOptions(opts: Partial<BomJobFormOptions> | undefined) {
  if (!opts) return
  if (opts.depts?.length) deptOptions.value = opts.depts
  if (opts.materialStatuses?.length) materialStatusOptions.value = opts.materialStatuses
}

function applyDefaults(d: Partial<BomJobFormOptions['defaults']> | undefined) {
  if (!d) return
  if (d.bomType) form.bomType = d.bomType
  if (d.dept) form.dept = d.dept
  if (d.materialStatus?.length) form.materialStatus = [...d.materialStatus]
  if (typeof d.mergeTags === 'number') form.mergeTags = d.mergeTags
  if (typeof d.excludeCustomerSupply === 'boolean') form.excludeCustomerSupply = d.excludeCustomerSupply
  if (typeof d.excludeLoa === 'boolean') form.excludeLoa = d.excludeLoa
  if (typeof d.amlMatchBrand === 'boolean') form.amlMatchBrand = d.amlMatchBrand
}

onMounted(async () => {
  // 优先用工具挂起载荷里带的选项/默认值；老版本后端没带时再请求接口，仍失败则用兜底。
  const payload = props.formData
  if (payload?.options?.depts) {
    applyOptions(payload.options)
    applyDefaults(payload.defaults)
    return
  }
  try {
    const opts = await getBomJobFormOptions()
    applyOptions(opts)
    applyDefaults(opts.defaults)
  } catch {
    applyDefaults(payload?.defaults)
  }
})

// ---------- 客户 / 项目远程检索 ----------

const customerOptions = ref<BomCustomer[]>([])
const customerLoading = ref(false)
const projectOptions = ref<BomProject[]>([])
const projectLoading = ref(false)

async function searchCustomers(keyword: string) {
  customerLoading.value = true
  try {
    customerOptions.value = (await searchBomCustomers(keyword.trim())).records
  } catch {
    // request.ts 已提示
  } finally {
    customerLoading.value = false
  }
}

async function searchProjects(keyword: string) {
  projectLoading.value = true
  try {
    projectOptions.value = (await searchBomProjects(keyword.trim())).records
  } catch {
    // request.ts 已提示
  } finally {
    projectLoading.value = false
  }
}

// ---------- 上传 ----------

function onUploadSuccess(response: any) {
  if (response?.data?.fileUuid) {
    form.fileUuid = response.data.fileUuid
    formRef.value?.validateField('fileUuid')
  } else {
    ElMessage.error(response?.message || '文件上传失败，请重试')
  }
}

function onUploadRemove() {
  form.fileUuid = ''
}

function onUploadError() {
  ElMessage.error('文件上传失败，请重试')
}

// ---------- 提交 ----------

/**
 * 提交的 JSON 会作为用户消息交给智能体，智能体据此再次调用 create_bom_job，
 * 因此字段名与该工具的入参一一对应（见后端 BomToolDefinitions.createJobProperties）。
 */
async function submit() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return
  emit('confirm', {
    fileUuid: form.fileUuid,
    customerCode: form.customerCode,
    projectNo: form.projectNo || undefined,
    custVersionNo: form.custVersionNo.trim() || undefined,
    remark: form.remark.trim() || undefined,
    bomType: form.bomType,
    dept: form.dept,
    materialStatus: form.materialStatus,
    mergeTags: form.mergeTags,
    excludeCustomerSupply: form.excludeCustomerSupply,
    excludeLoa: form.excludeLoa,
    amlMatchBrand: form.amlMatchBrand,
  })
}
</script>

<style scoped>
.bom-job-form {
  max-width: 980px;
}
.bom-job-form__body {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(380px, 1fr));
  column-gap: 32px;
}
.section-title {
  margin: 0 0 16px;
  padding-left: 8px;
  border-left: 3px solid var(--el-color-primary);
  font-size: 14px;
  font-weight: 600;
}
.bom-job-form__footer {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 8px;
}
</style>
