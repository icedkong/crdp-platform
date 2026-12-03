/**
 * RS-11 / RS-16：研究导入。前缀 `/research/projects/{project}/imports`；契约见
 * docs/api/research.md「研究导入、联系记录与前次对比」。需要 research:import:manage
 * 与有效项目成员身份（不随普通历史导入的开关 wide_import，RS-16a 已解绑）；查询和操作作业需要当前操作者是创建者，
 * 且各有效行的患者仍在本人数据范围内（越范围返回 40400）。
 */
import type { PageView, ResearchImportJob } from '@crdp/api';

import { useAccessStore } from '@vben/stores';

import { apiPath, requestClient } from '#/api/request';

const importPath = (project: string) =>
  apiPath(`/research/projects/${encodeURIComponent(project)}/imports`);

/** 导入目标：患者、在组入组、采集节点与访视日期（模板按入组锁定的表单版本生成）。 */
export interface ResearchImportTarget {
  enrollmentId: string;
  nodeId: string;
  patientId: string;
  visitDate: string;
}

/** 本人在本项目创建的作业（id 倒序，每页 20 条）。 */
export function listResearchImports(project: string, pageNo: number) {
  return requestClient.get<PageView<ResearchImportJob>>(importPath(project), {
    params: { pageNo, pageSize: 20 },
  });
}

/** 读取作业状态与预检问题。 */
export function fetchResearchImport(project: string, job: string) {
  return requestClient.get<ResearchImportJob>(
    `${importPath(project)}/${encodeURIComponent(job)}`,
  );
}

/** 上传工作簿（只接收 .xlsx）并逐行预检。 */
export function uploadResearchWorkbook(project: string, file: File) {
  const form = new FormData();
  form.append('file', file);
  return requestClient.post<ResearchImportJob>(importPath(project), form);
}

/** 用新工作簿替换待提交数据并重新预检；baseVersion 是作业当前版本。 */
export function retryResearchWorkbook(
  project: string,
  job: string,
  baseVersion: number,
  file: File,
) {
  const form = new FormData();
  form.append('file', file);
  return requestClient.post<ResearchImportJob>(
    `${importPath(project)}/${encodeURIComponent(job)}/retry`,
    form,
    { params: { baseVersion } },
  );
}

/** 确认写入：同一事务复核目标并写入全部随访记录。 */
export function confirmResearchImport(
  project: string,
  job: string,
  baseVersion: number,
) {
  return requestClient.post<ResearchImportJob>(
    `${importPath(project)}/${encodeURIComponent(job)}/confirm`,
    { baseVersion },
  );
}

/** 整批撤回该作业创建的随访记录。 */
export function rollbackResearchImport(
  project: string,
  job: string,
  baseVersion: number,
) {
  return requestClient.post<ResearchImportJob>(
    `${importPath(project)}/${encodeURIComponent(job)}/rollback`,
    { baseVersion },
  );
}

/**
 * 下载空白模板；响应是文件流，无统一信封。失败时解析统一响应里的错误码与文案
 * （researchError 可识别 code），例如患者不在本人范围内时为 40400。
 */
export async function downloadResearchImportTemplate(
  project: string,
  target: ResearchImportTarget,
) {
  const query = new URLSearchParams({
    patientId: target.patientId,
    enrollmentId: target.enrollmentId,
    nodeId: target.nodeId,
    visitDate: target.visitDate,
  });
  const token = useAccessStore().accessToken;
  const response = await fetch(`${importPath(project)}/template?${query}`, {
    headers: token ? { Authorization: `Bearer ${token}` } : {},
  });
  if (!response.ok) {
    const body = (await response.json().catch(() => null)) as null | {
      code?: number;
      message?: string;
    };
    throw Object.assign(
      new Error(body?.message ?? `下载失败（${response.status}）`),
      { code: body?.code },
    );
  }
  const objectUrl = URL.createObjectURL(await response.blob());
  const anchor = document.createElement('a');
  anchor.href = objectUrl;
  anchor.download = `研究导入模板-${target.visitDate}.xlsx`;
  anchor.click();
  URL.revokeObjectURL(objectUrl);
}
