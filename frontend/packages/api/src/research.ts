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
