/**
 * RS-13 / RS-16：研究统计与导出。前缀 `/research/projects/{project}/statistics`；契约见
 * docs/api/research.md「研究统计与导出」。统计 research:stats:view；导出是敏感权限
 * research:stats:export，提交与下载需二次认证（X-Reauth-Token，E04-T08）；审批
 * research:export:approve，申请人不能自审。
 */
import type {
  PageView,
  ResearchDoctorWorkload,
  ResearchExportJob,
  ResearchExportRequest,
  ResearchStatsCounts,
  ResearchStatsFilters,
  ResearchStatsItem,
  ResearchStatsMetric,
  ResearchStatsOptions,
} from '@crdp/api';

import { useAccessStore } from '@vben/stores';

import { apiPath, requestClient } from '#/api/request';

const statsPath = (project: string) =>
  apiPath(`/research/projects/${encodeURIComponent(project)}/statistics`);

/** 筛选参数；未选的不传，doctorId=0（未分配责任医生）照传。 */
function filterParams(filters?: ResearchStatsFilters) {
  const params: Record<string, number> = {};
  for (const key of ['doctorId', 'protocolId', 'wardId'] as const) {
    const value = filters?.[key];
    if (value !== undefined && value !== null) params[key] = value;
  }
  return params;
}

/** 三项指标：患者数、入组次数、完成访视数。 */
export function fetchResearchStats(
  project: string,
  filters?: ResearchStatsFilters,
) {
  return requestClient.get<ResearchStatsCounts>(statsPath(project), {
    params: filterParams(filters),
  });
}

/** 可见入组对应的方案、病区和责任医生选项。 */
export function fetchResearchStatsOptions(project: string) {
  return requestClient.get<ResearchStatsOptions>(
    `${statsPath(project)}/filters`,
  );
}

/** 按患者当前责任医生分组的三项指标。 */
export function fetchResearchDoctorWorkload(
  project: string,
  filters?: ResearchStatsFilters,
) {
  return requestClient.get<ResearchDoctorWorkload[]>(
    `${statsPath(project)}/doctor-workload`,
    { params: filterParams(filters) },
  );
}

/** 指标明细（每页 20 条）；患者姓名与病案号为脱敏值。 */
export function fetchResearchStatsDrill(
  project: string,
  metric: ResearchStatsMetric,
  pageNo: number,
  filters?: ResearchStatsFilters,
) {
  return requestClient.get<PageView<ResearchStatsItem>>(
    `${statsPath(project)}/drill`,
    { params: { ...filterParams(filters), metric, pageNo, pageSize: 20 } },
  );
}

/** 申请导出：固化已授权的导出行。敏感操作：需二次认证。 */
export function submitResearchExport(
  project: string,
  data: ResearchExportRequest,
  headers?: Record<string, string>,
) {
  return requestClient.post<ResearchExportJob>(
    `${statsPath(project)}/exports`,
    data,
    { headers },
  );
}

/** 本人的导出作业（仍有权访问的）。 */
export function myResearchExports(project: string, pageNo = 1) {
  return requestClient.get<PageView<ResearchExportJob>>(
    `${statsPath(project)}/exports`,
    { params: { pageNo, pageSize: 20 } },
  );
}

/** 读取本人某个作业的状态。 */
export function fetchResearchExport(project: string, job: string) {
  return requestClient.get<ResearchExportJob>(
    `${statsPath(project)}/exports/${encodeURIComponent(job)}`,
  );
}

/** 当前有权审批的待审批作业。 */
export function pendingResearchExportApprovals(project: string, pageNo = 1) {
  return requestClient.get<PageView<ResearchExportJob>>(
    `${statsPath(project)}/export-approvals`,
    { params: { pageNo, pageSize: 20 } },
  );
}

/** 审批通过：PENDING_APPROVAL → GENERATING，异步生成文件。 */
export function approveResearchExport(
  project: string,
  job: string,
  comment?: string,
) {
  return requestClient.post<ResearchExportJob>(
    `${statsPath(project)}/export-approvals/${encodeURIComponent(job)}/approve`,
    { comment },
  );
}

/** 审批驳回（终态）。 */
export function rejectResearchExport(
  project: string,
  job: string,
  comment?: string,
) {
  return requestClient.post<ResearchExportJob>(
    `${statsPath(project)}/export-approvals/${encodeURIComponent(job)}/reject`,
    { comment },
  );
}

/**
 * 下载导出文件（仅申请人，生成后 24 小时内有效）；响应是文件流，无统一信封。
 * 敏感操作：需二次认证。失败时带出统一响应里的错误码（40400 / 40900 等由页面区分提示）。
 */
export async function downloadResearchExport(
  project: string,
  job: string,
  fileName: string,
  headers: Record<string, string> = {},
) {
  const token = useAccessStore().accessToken;
  const response = await fetch(
    `${statsPath(project)}/exports/${encodeURIComponent(job)}/download`,
    {
      headers: {
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
        ...headers,
      },
    },
  );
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
  anchor.download = fileName || `研究统计-${job}.csv`;
  anchor.click();
  URL.revokeObjectURL(objectUrl);
}
