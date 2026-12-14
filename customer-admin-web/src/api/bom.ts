import { request, download } from './request'

// BOM Agent 后端用 BomResponse（code/message/data），与 admin Result 结构一致，
// request.ts 拦截器可直接解包。分页用 MyBatis-Plus IPage 格式。

export interface BomJob {
  id: number
  jobUuid: string
  tenantId: string
  ownerId: string
  sessionId?: string
  customerCode: string
  projectNo: string
  bomType: string
  status: string
  progress: string
  stats: string
  createdAt: string
  updatedAt: string
  /** 失败原因（status=FAILED 时有值） */
  errorMessage?: string
  /** 失败所处步骤：PARSING / MATCHING_DET / MATCHING_PARAM / ASSEMBLING */
  failedStep?: string
  /** 失败类型：RETRYABLE（可直接重试）/ NEEDS_FIX（需先修复）/ FATAL（不可续跑） */
  errorKind?: string
  retryCount?: number
  /** 当前能否从失败步骤续跑 */
  retryable?: boolean
}

export interface BomJobPage {
  records: BomJob[]
  total: number
  current: number
  size: number
}

export interface BomMatchResult {
  id: number
  seq: number
  custMaterialNo: string
  description: string
  wrapper: string
  mpnA: string
  materialCode: string
  source: string
  score: number | null
  riskLevel: string
  reasonText: string
  reviewDecision: string | null
  finalMaterialCode: string | null
}

export interface BomResultPage {
  records: BomMatchResult[]
  total: number
  page: number
  pageSize: number
}

export interface CreateJobRequest {
  fileUuid: string
  customerCode: string
  projectNo?: string
  /** 客户版本号 */
  custVersionNo?: string
  remark?: string
  bomType: string
  options: {
    /** 所属部门：2=10-传统家电，1=20-汽车电子（取值与下拉见 getBomJobFormOptions） */
    dept: string
    /** 物料状态编码，多选：CA=试产 / AP=批量 / YF=研发 / NA=测试 */
    materialStatus?: string[]
    /** 合并位号：1=是，0=否，2=是但物料等级不同的不合并 */
    mergeTags?: number
    /** 过滤客供料 */
    excludeCustomerSupply?: boolean
    /** 过滤客户专用料标识 */
    excludeLoa?: boolean
    /** AVL 匹配需要匹配品牌 */
    amlMatchBrand?: boolean
  }
}

export interface BomOption {
  value: string
  label: string
}

/** "新建任务"表单的下拉选项与默认值（GET /bom/jobs/form-options） */
export interface BomJobFormOptions {
  depts: BomOption[]
  materialStatuses: BomOption[]
  defaults: {
    bomType: string
    dept: string
    materialStatus: string[]
    mergeTags: number
    excludeCustomerSupply: boolean
    excludeLoa: boolean
    amlMatchBrand: boolean
  }
}

export interface BomCustomer {
  id: string
  customerCode: string
  customerName: string
  groupAbbreviation?: string
  ruleType?: string
}

export interface BomProject {
  id: string
  projectNo: string
  projectName: string
  customerNo?: string
}

interface BomPageResult<T> {
  records: T[]
  total: number
  page: number
  size: number
}

export function getBomJobFormOptions() {
  return request<BomJobFormOptions>({ url: '/bom/jobs/form-options', method: 'get' })
}

/** 客户检索（jeecg-boot 库 het_customer_info），keyword 模糊匹配编码/名称/集团 */
export function searchBomCustomers(keyword: string, size = 20) {
  return request<BomPageResult<BomCustomer>>({
    url: '/bom/customers', method: 'get', params: { keyword, page: 1, size },
  })
}

/** 项目检索（jeecg-boot 库 het_project_info），keyword 模糊匹配编号/名称 */
export function searchBomProjects(keyword: string, size = 20) {
  return request<BomPageResult<BomProject>>({
    url: '/bom/projects', method: 'get', params: { keyword, page: 1, size },
  })
}

export function uploadBomFile(file: File) {
  const fd = new FormData()
  fd.append('file', file)
  return request<{ fileUuid: string }>({ url: '/bom/files', method: 'post', data: fd })
}

export function createBomJob(data: CreateJobRequest) {
  return request<{ jobUuid: string }>({ url: '/bom/jobs', method: 'post', data })
}

export function listBomJobs(page = 1, pageSize = 20) {
  return request<BomJobPage>({ url: '/bom/jobs', method: 'get', params: { page, pageSize } })
}

export function getBomJob(uuid: string) {
  return request<BomJob>({ url: `/bom/jobs/${uuid}`, method: 'get' })
}

export function getBomResults(uuid: string, page = 1, pageSize = 50) {
  return request<BomResultPage>({ url: `/bom/jobs/${uuid}/results`, method: 'get', params: { page, pageSize } })
}

export function downloadReviewFile(uuid: string) {
  return download({ url: `/bom/jobs/${uuid}/review-file`, method: 'get' }, `review_${uuid}.xlsx`)
}

export function uploadReviewFile(uuid: string, file: File) {
  const fd = new FormData()
  fd.append('file', file)
  return request<Record<string, unknown>>({ url: `/bom/jobs/${uuid}/review`, method: 'post', data: fd })
}

export function downloadFinalFile(uuid: string) {
  return download({ url: `/bom/jobs/${uuid}/final-file`, method: 'get' }, `final_${uuid}.xlsx`)
}

export function cancelBomJob(uuid: string) {
  return request<void>({ url: `/bom/jobs/${uuid}/cancel`, method: 'post' })
}

export function retryBomJob(uuid: string) {
  return request<void>({ url: `/bom/jobs/${uuid}/retry`, method: 'post' })
}

export interface BomHeaderCandidate {
  sheetIndex: number
  headerRow: number
  columns: string[]
  confidence: number
}

export interface BomMappingInfo {
  status: string
  sheetName: string | null
  headerRow: number | null
  dataStartRow: number | null
  /** 标准模板字段标签（有序） */
  standardFields: string[]
  /** key=标准字段标签, value=客户 Excel 列名 */
  columnMapping: Record<string, string> | null
  sheets?: { index: number; name: string; rowCount: number }[]
  headerCandidates?: BomHeaderCandidate[]
  columnMappingInfo?: {
    source: string
    confidence: number
    unmappedColumns?: string[]
  }
}

export interface ConfirmMappingRequest {
  headerRow: number
  dataStartRow: number
  mappings: Record<string, string>
  saveProfile?: boolean
  autoConfirmNextTime?: boolean
}

export function getBomMapping(uuid: string) {
  return request<BomMappingInfo>({ url: `/bom/jobs/${uuid}/mapping`, method: 'get' })
}

export function confirmBomMapping(uuid: string, data: ConfirmMappingRequest) {
  return request<void>({ url: `/bom/jobs/${uuid}/mapping`, method: 'put', data })
}
