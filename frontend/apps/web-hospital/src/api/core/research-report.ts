/**
 * RS-10 / RS-16：研究记录里的报告与附件。前缀
 * `/research/patients/{p}/enrollments/{e}/records/{record}`；契约见 docs/api/research.md
 * 「研究报告归档、映射与文件授权」。报告始终归档到路径指向的那条研究记录。
 */
import type {
  MobileUploadIssue,
  MobileUploadStatus,
  PageView,
  ReportCreatedView,
  ReportCreateRequest,
  ResearchDraftSaved,
  ResearchFileUpload,
  ResearchMappingConfirm,
  ResearchMappingPreview,
  ResearchReportItem,
} from '@crdp/api';

import { apiPath, requestClient } from '#/api/request';

import { enrollmentPath, pagination } from './research';

const recordPath = (patient: string, enrollment: string, record: string) =>
  `${enrollmentPath(patient, enrollment)}/records/${encodeURIComponent(record)}`;

/** 本条研究记录的报告单（每项带附件 ID）。查看需 research:report:view。 */
export function listResearchReports(
  patient: string,
  enrollment: string,
  record: string,
  pageNo: number,
) {
  return requestClient.get<PageView<ResearchReportItem>>(
    `${recordPath(patient, enrollment, record)}/reports`,
    pagination(pageNo),
  );
}

/** 上传附件并绑定到该记录与上传人（multipart 字段 file）。 */
export function uploadResearchFile(
  patient: string,
  enrollment: string,
  record: string,
  file: File,
) {
  const form = new FormData();
  form.append('file', file);
  return requestClient.post<ResearchFileUpload>(
    `${recordPath(patient, enrollment, record)}/files`,
    form,
  );
}

/** 添加报告单；位置由路径固定，请求里不带 locations。 */
export function createResearchReport(
  patient: string,
  enrollment: string,
  record: string,
  body: ReportCreateRequest,
) {
  return requestClient.post<ReportCreatedView>(
    `${recordPath(patient, enrollment, record)}/reports`,
    body,
  );
}

/** 按配置计算对本记录固定表单版本的写入候选（只读，不写数据）。 */
export function previewResearchMapping(
  patient: string,
  enrollment: string,
  record: string,
  report: string,
) {
  return requestClient.get<ResearchMappingPreview>(
    `${recordPath(patient, enrollment, record)}/reports/${encodeURIComponent(report)}/mapping/preview`,
  );
}

/** 确认映射：只写入本记录的草稿，返回记录的新版本。 */
export function confirmResearchMapping(
  patient: string,
  enrollment: string,
  record: string,
  report: string,
  body: ResearchMappingConfirm,
) {
  return requestClient.post<ResearchDraftSaved>(
    `${recordPath(patient, enrollment, record)}/reports/${encodeURIComponent(report)}/mapping/confirm`,
    body,
  );
}

/** 签发绑定该记录和签发会话的手机上传二维码。 */
export function issueResearchUploadToken(
  patient: string,
  enrollment: string,
  record: string,
) {
  return requestClient.post<MobileUploadIssue>(
    `${recordPath(patient, enrollment, record)}/upload-tokens`,
  );
}

/** 签发会话查询二维码进度和归档结果。 */
export function fetchResearchUploadStatus(token: string) {
  return requestClient.get<MobileUploadStatus>(
    apiPath(`/research/upload-tokens/${encodeURIComponent(token)}`),
  );
}
