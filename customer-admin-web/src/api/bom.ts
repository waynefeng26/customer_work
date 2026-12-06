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
  projectNo: string
  bomType: string
  options: {
    dept: string
  }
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
