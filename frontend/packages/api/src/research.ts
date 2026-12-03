import type { CompareRule } from './compare-rule';
import type { FormSchema } from './form';

/** RS-02 医院端科研项目契约。所有标识为本租户中的字符串 ID。 */
export interface ResearchProjectCreate {
  code: string;
  leadUserId: string;
  name: string;
}

export interface ResearchProjectView extends ResearchProjectCreate {
  id: string;
  version: number;
}

export interface ResearchVersionCheck {
  baseVersion: number;
}

export interface ResearchMemberView {
  displayName: string;
  role: 'LEAD' | 'MEMBER';
  userId: string;
}

export interface ResearchFormRef {
  formCode: string;
  formVersion: number;
}

/** planId 指向具体计划版本；只保存采集节点的表单绑定。 */
export interface ResearchProtocolDraft extends ResearchVersionCheck {
  baseline: ResearchFormRef;
  nodes: Array<{ form: ResearchFormRef; nodeId: string }>;
  planId: string;
}

export interface ResearchProtocolView {
  baseline: ResearchFormRef;
  id: string;
  nodes: ResearchProtocolDraft['nodes'];
  planId: string;
  projectId: string;
  status: 'DRAFT' | 'PUBLISHED';
  version: number;
}

export interface ResearchEnrollmentCreate {
  patientId: string;
  protocolId: string;
}

export interface ResearchEnrollmentView extends ResearchEnrollmentCreate {
  id: string;
  projectId: string;
  projectName: string;
  status: 'ACTIVE' | 'EXITED';
  version: number;
}

export interface ResearchTaskView {
  formCode: null | string;
  formVersion: null | number;
  id: string;
  nodeId: string;
  nodeName: null | string;
  planDate: string;
  recordId: null | string;
  status: string;
  taskType: 'FORM' | 'REMINDER';
  windowEnd: string;
  windowStart: string;
}

export interface ResearchTemporaryTaskRequest {
  nodeId: string;
  planDate: string;
  windowDays?: number;
}

export interface ResearchRecordView extends ResearchFormRef {
  id: string;
  nodeName: null | string;
  source: 'BACKFILL' | 'TASK';
  status: 'DRAFT' | 'SUBMITTED';
  taskId: null | string;
  updatedAt: string;
  version: number;
  visitDate: null | string;
}

export interface ResearchRecordDetail {
  active: boolean;
  data: Record<string, unknown>;
  projectName: string;
  record: ResearchRecordView;
  schema: FormSchema;
}

export interface ResearchBackfillRequest {
  nodeId: string;
  taskId?: string;
  visitDate: string;
}

export interface ResearchRecordDraftRequest extends ResearchVersionCheck {
  changes: Record<string, unknown>;
  overwrite?: boolean;
}

export interface ResearchRecordSubmitRequest extends ResearchVersionCheck {
  data: Record<string, unknown>;
  visitDate?: string;
}

export interface ResearchRecordSubmitResult {
  record: ResearchRecordView;
  warnings: Array<{
    categoryKey: null | string;
    key: null | string;
    message: string;
    rule: string;
  }>;
}

export interface ResearchPlanOption {
  code: string;
  id: string;
  name: string;
  status: 'DISABLED' | 'PAUSED' | 'PUBLISHED' | 'UNPUBLISHED';
  version: number;
}

export interface ResearchNodeOption {
  groupName: null | string;
  id: string;
  name: string;
  planId: string;
  taskType: 'FORM' | 'REMINDER';
}

export interface ResearchFormOption extends ResearchFormRef {
  name: string;
  usage: 'BASELINE' | 'FOLLOWUP';
}

export interface ResearchProtocolOptions {
  forms: ResearchFormOption[];
  nodes: ResearchNodeOption[];
  plans: ResearchPlanOption[];
}

export interface ResearchProtocolPreview {
  nodes: ResearchNodeOption[];
  plan: null | ResearchPlanOption;
  protocol: ResearchProtocolView;
}

export interface ResearchEnrollmentOption {
  planName: string;
  planVersion: number;
  projectId: string;
  projectName: string;
  protocolId: string;
}

export interface ResearchWorkItem {
  enrollmentId: string;
  nodeName: string;
  patientId: string;
  planDate: string;
  status: string;
  taskId: string;
  taskType: 'FORM' | 'REMINDER';
  windowEnd: string;
  windowStart: string;
}

// ---------------------------------------------------------------- RS-10 报告与附件（docs/api/research.md）

/** 报告附件的基本信息：格式供查看器选择渲染方式，名称供下载与列表显示。 */
export interface ResearchReportFile {
  fileId: string;
  format: null | string;
  name: null | string;
}

/** 研究记录下的一份报告。位置由记录固定，报告始终归档到路径指向的那条记录。 */
export interface ResearchReportItem {
  fileIds: string[];
  files: ResearchReportFile[];
  report: {
    createdAt: null | string;
    /** 上传人显示名（账号已删除时为 null）。 */
    creatorName: null | string;
    id: string;
    nameSnapshot: null | string;
    reportDate: string;
    typeCode: string;
    typeName: string;
  };
}

/** 报告单上传接口返回（POST …/records/{record}/files）。 */
export interface ResearchFileUpload {
  fileId: string;
  format: string;
  mime: string;
  originalName: string;
  pages: null | number;
  sha256: string;
  size: number;
}

/** 映射候选里的一处写入：报告指标或额外所见 → 本记录固定表单版本的字段。 */
export interface ResearchMappingWrite {
  conflict: boolean;
  error: null | string;
  fieldKey: string;
  fieldLabel: string;
  itemCode: null | string;
  newValue: unknown;
  oldValue: unknown;
  result: null | string;
  source: 'EXTRA' | 'ITEM';
}

export interface ResearchMappingCandidate {
  categoryKey: null | string;
  categoryLabel: null | string;
  conflictCount: number;
  linkRecordId: null | string;
  recordLabel: null | string;
  recordStatus: null | string;
  targetRecordId: null | string;
  targetVersion: number;
  writes: ResearchMappingWrite[];
}

/** 一个映射选项；blockedReason 非空时不可写（如记录已提交）。 */
export interface ResearchMappingOption {
  blockedReason: null | string;
  candidates: ResearchMappingCandidate[];
  code: string;
  mappingId: string;
  name: string;
  phase: null | string;
  targetFormCode: string;
  targetFormName: string;
  targetType: string;
}

export interface ResearchMappingPreview {
  mappings: ResearchMappingOption[];
  name: null | string;
  reportDate: string;
  reportId: string;
  typeCode: string;
  typeName: string;
}

/** 确认映射：只写入该记录的草稿；targetVersion 是记录当前版本。 */
export interface ResearchMappingConfirm {
  fieldKeys: string[];
  linkRecordId?: null | string;
  mappingId: string;
  targetVersion: number;
}

/** 草稿暂存结果。 */
export interface ResearchDraftSaved {
  savedAt: string;
  version: number;
}

// ---------------------------------------------------------------- RS-11 联系记录与前次对比

export type ResearchContactMethod =
  | 'FACE_TO_FACE'
  | 'OTHER'
  | 'PHONE'
  | 'WECHAT';
export type ResearchContactResult =
  | 'DECEASED'
  | 'FAMILY'
  | 'NOT_REACHED'
  | 'REACHED'
  | 'REFUSED'
  | 'WRONG_NUMBER';

/** 新增或编辑联系记录；编辑必须带 baseVersion，taskId 只能是本入组的任务。 */
export interface ResearchContactWrite {
  baseVersion?: number;
  contactTime?: null | string;
  method: ResearchContactMethod;
  nextContactTime?: null | string;
  note?: null | string;
  result: ResearchContactResult;
  /** 关联的本入组任务（与任务、入组 ID 一样按字符串传递，避免长 ID 失真）；不关联时为 null。 */
  taskId?: null | string;
}

export interface ResearchContactView {
  contactTime: string;
  createdBy: string;
  id: string;
  method: ResearchContactMethod;
  nextContactTime: null | string;
  note: null | string;
  result: ResearchContactResult;
  taskId: null | string;
  updatedAt: string;
  version: number;
}

/** 同一研究的前次访视值；没有规则命中或没有前次记录时为 null。 */
export interface ResearchPrevious {
  kind: 'BASELINE' | 'FOLLOWUP';
  recordId: null | string;
  source: null | string;
  values: Record<string, unknown>;
  visitDate: null | string;
}

export interface ResearchComparison {
  previous: null | ResearchPrevious;
  rules: CompareRule[];
}

// ---------------------------------------------------------------- RS-11 研究导入

export type ResearchImportIssueCode =
  | 'FIELD_NOT_IN_TEMPLATE'
  | 'FIELD_VALIDATION'
  | 'INVALID_ID_OR_DATE'
  | 'TARGET_UNAVAILABLE';
export type ResearchImportStatus =
  | 'COMMITTED'
  | 'INVALID'
  | 'READY'
  | 'ROLLED_BACK';

export interface ResearchImportIssue {
  code: ResearchImportIssueCode | string;
  rowNo: number;
}

/** 一次导入作业；issues 只有行号与原因码。 */
export interface ResearchImportJob {
  createdAt: null | string;
  id: string;
  issues: ResearchImportIssue[];
  status: ResearchImportStatus;
  total: number;
  version: number;
}

// ---------------------------------------------------------------- RS-13 研究统计与导出

export type ResearchStatsMetric = 'ENROLLMENTS' | 'PATIENTS' | 'VISITS';

/** 筛选项都可省略；doctorId 传 0 表示未分配责任医生。 */
export interface ResearchStatsFilters {
  doctorId?: number;
  protocolId?: number;
  wardId?: number;
}

export interface ResearchStatsCounts {
  enrollments: number;
  patients: number;
  visits: number;
}

export interface ResearchStatsOption {
  id: string;
  label: string;
}

export interface ResearchStatsOptions {
  doctors: ResearchStatsOption[];
  protocols: ResearchStatsOption[];
  wards: ResearchStatsOption[];
}

export interface ResearchDoctorWorkload extends ResearchStatsCounts {
  doctorId: string;
  label: string;
}

/** 明细行；患者姓名与病案号已按接收人字段策略脱敏。 */
export interface ResearchStatsItem {
  doctorLabel: null | string;
  enrolledOn: null | string;
  enrollmentId: string;
  exitedOn: null | string;
  formCode: null | string;
  formVersion: null | number;
  itemId: string;
  mrn: null | string;
  patientId: string;
  patientName: null | string;
  protocolId: null | string;
  protocolLabel: null | string;
  recordId: null | string;
  source: null | string;
  status: null | string;
  visitDate: null | string;
  wardLabel: null | string;
}

export type ResearchExportStatus =
  | 'FAILED'
  | 'GENERATING'
  | 'PENDING_APPROVAL'
  | 'READY'
  | 'REJECTED';

/** 提交导出：metric 必填，reason 不超过 200 字；敏感操作，需二次认证。 */
export interface ResearchExportRequest extends ResearchStatsFilters {
  metric: ResearchStatsMetric;
  reason?: null | string;
}

/** 导出作业；filter 是申请时固化的筛选，approveComment 仅已驳回的作业返回。 */
export interface ResearchExportJob {
  applicantId: string;
  applicantName: null | string;
  approveComment: null | string;
  createdAt: string;
  expiresAt: null | string;
  failReason: null | string;
  fileName: null | string;
  filter: null | ResearchStatsFilters;
  id: string;
  metric: ResearchStatsMetric;
  reason: null | string;
  rowCount: null | number;
  status: ResearchExportStatus;
}
