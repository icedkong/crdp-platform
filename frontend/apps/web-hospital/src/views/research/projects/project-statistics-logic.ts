import type {
  ResearchExportJob,
  ResearchStatsFilters,
  ResearchStatsItem,
  ResearchStatsMetric,
  ResearchStatsOptions,
} from '@crdp/api';

/**
 * RS-13 / RS-16 研究统计与导出（research-pages.md「研究统计与导出」）。
 * 患者数按患者主档去重；入组次数含已退出的历史入组，重新加入计一次；完成访视数按已提交、
 * 有实际访视日期且未删除的研究随访记录计数。筛选同时作用于指标卡、分组表、明细与导出申请。
 */

export interface ResearchMetric {
  code: ResearchStatsMetric;
  hint: string;
  icon: string;
  title: string;
}

export const RESEARCH_METRICS: ResearchMetric[] = [
  {
    code: 'PATIENTS',
    hint: '按患者主档去重',
    icon: 'ant-design:team-outlined',
    title: '患者数',
  },
  {
    code: 'ENROLLMENTS',
    hint: '含已退出的历史入组，重新加入计一次',
    icon: 'ant-design:user-add-outlined',
    title: '入组次数',
  },
  {
    code: 'VISITS',
    hint: '按已提交、有实际访视日期且未删除的研究随访记录计数',
    icon: 'ant-design:file-done-outlined',
    title: '完成访视数',
  },
];

export function metricTitle(code: ResearchStatsMetric) {
  return RESEARCH_METRICS.find((metric) => metric.code === code)?.title ?? code;
}

/** 「未分配」责任医生的选项：与其余选项同为字符串 ID，提交时转成 doctorId=0。 */
export const UNASSIGNED_DOCTOR = { label: '未分配', value: '0' };

export function exportStatusText(status: ResearchExportJob['status']) {
  switch (status) {
    case 'FAILED': {
      return '生成失败';
    }
    case 'GENERATING': {
      return '生成中';
    }
    case 'PENDING_APPROVAL': {
      return '待审批';
    }
    case 'READY': {
      return '可下载';
    }
    default: {
      return '已驳回';
    }
  }
}

export function exportStatusColor(status: ResearchExportJob['status']) {
  switch (status) {
    case 'FAILED': {
      return 'error';
    }
    case 'GENERATING':
    case 'PENDING_APPROVAL': {
      return 'processing';
    }
    case 'READY': {
      return 'success';
    }
    default: {
      return 'warning';
    }
  }
}

/** 生成后 24 小时内可下载。 */
export function exportExpired(job: ResearchExportJob, now = Date.now()) {
  return job.expiresAt === null || new Date(job.expiresAt).getTime() <= now;
}

export const EXPORT_REASON_MAX = 200;

/** 提交导出的校验：原因必填，不超过 200 字。 */
export function exportRequestError(
  metric: ResearchStatsMetric | undefined,
  reason: string,
) {
  if (!metric) return '请选择导出指标';
  if (!reason.trim()) return '请填写申请理由';
  if (reason.trim().length > EXPORT_REASON_MAX)
    return `申请理由不超过 ${EXPORT_REASON_MAX} 字`;
  return null;
}

/** 审批动作校验：驳回意见必填。 */
export function exportDecisionError(approve: boolean, comment: string) {
  if (!approve && !comment.trim()) return '驳回时必须填写审批意见';
  if (comment.trim().length > 200) return '审批意见不超过 200 字';
  return null;
}

/** 作业里的筛选文案（审批人核对用）：方案 / 病区 / 责任医生。 */
export function exportFilterText(
  filter: null | ResearchStatsFilters,
  options: null | ResearchStatsOptions,
) {
  if (!filter) return '全部';
  const parts: string[] = [];
  if (filter.protocolId) {
    parts.push(
      `方案 ${options?.protocols.find((item) => item.id === String(filter.protocolId))?.label ?? `#${filter.protocolId}`}`,
    );
  }
  if (filter.wardId) {
    parts.push(
      `病区 ${options?.wards.find((item) => item.id === String(filter.wardId))?.label ?? `#${filter.wardId}`}`,
    );
  }
  if (filter.doctorId !== undefined && filter.doctorId !== null) {
    parts.push(
      filter.doctorId === 0
        ? '责任医生 未分配'
        : `责任医生 ${options?.doctors.find((item) => item.id === String(filter.doctorId))?.label ?? `#${filter.doctorId}`}`,
    );
  }
  return parts.length === 0 ? '全部' : parts.join('；');
}

/** 下载或审批时授权已变化（40400、40900）的统一提示。 */
export function exportActionError(code: number | undefined, fallback: string) {
  if (code === 40_400 || code === 40_900) return '授权已变化，操作未完成';
  return fallback;
}

export interface DrillColumn {
  key: string;
  title: string;
  width?: number;
}

/** 明细列（research-pages.md「研究统计与导出」）。 */
export function drillColumns(metric: ResearchStatsMetric): DrillColumn[] {
  switch (metric) {
    case 'ENROLLMENTS': {
      return [
        { key: 'patientName', title: '患者', width: 140 },
        { key: 'protocolLabel', title: '方案' },
        { key: 'status', title: '状态', width: 90 },
        { key: 'enrolledOn', title: '入组时间', width: 120 },
        { key: 'exitedOn', title: '退出时间', width: 120 },
      ];
    }
    case 'VISITS': {
      return [
        { key: 'patientName', title: '患者', width: 140 },
        { key: 'itemId', title: '节点', width: 120 },
        { key: 'visitDate', title: '访视日期', width: 120 },
        { key: 'form', title: '表单编码与固定表单版本', width: 220 },
      ];
    }
    default: {
      return [
        { key: 'patientName', title: '患者（脱敏）', width: 140 },
        { key: 'mrn', title: '病案号（脱敏）', width: 140 },
        { key: 'wardLabel', title: '病区' },
        { key: 'doctorLabel', title: '责任医生' },
      ];
    }
  }
}

/** 明细单元格文字：空值统一为「—」。 */
export function drillCellText(row: ResearchStatsItem, key: string) {
  switch (key) {
    case 'form': {
      return row.formCode ? `${row.formCode} v${row.formVersion ?? '?'}` : '—';
    }
    case 'status': {
      return enrollmentStatusText(row.status);
    }
    default: {
      const value = row[key as keyof ResearchStatsItem];
      return value === null || value === undefined || value === ''
        ? '—'
        : String(value);
    }
  }
}

/** 入组状态文案。 */
export function enrollmentStatusText(status: null | string) {
  if (status === 'ACTIVE') return '在组';
  return status === 'EXITED' ? '已退出' : '—';
}
