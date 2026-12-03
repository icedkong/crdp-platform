import type { ResearchImportIssueCode, ResearchImportStatus } from '@crdp/api';

import type { ResearchImportTarget } from '#/api/core/research-import';

/**
 * RS-11 / RS-16 研究导入（research-pages.md「研究导入」）。
 * 四步：选目标、上传工作簿、核对预检、确认或撤回。非创建者或患者不在本人范围内的作业
 * 返回 40400，统一提示「作业不存在或无权访问」。
 */

const ISSUE_TEXT: Record<ResearchImportIssueCode, string> = {
  FIELD_NOT_IN_TEMPLATE: '字段不在该行的表单版本里',
  FIELD_VALIDATION: '字段校验未通过',
  INVALID_ID_OR_DATE: '编号或日期格式不正确',
  TARGET_UNAVAILABLE: '目标入组不可用',
};

/** 预检原因文案；未登记的原因码原样显示。 */
export function importIssueText(code: string) {
  return ISSUE_TEXT[code as ResearchImportIssueCode] ?? code;
}

/** 按原因码汇总的条数（核对预检时先看有几类问题）。 */
export function importIssueSummary(codes: string[]) {
  const counts = new Map<string, number>();
  for (const code of codes) counts.set(code, (counts.get(code) ?? 0) + 1);
  return [...counts].map(
    ([code, count]) => `${importIssueText(code)} ${count} 行`,
  );
}

export function importStatusText(status: ResearchImportStatus) {
  switch (status) {
    case 'COMMITTED': {
      return '已写入';
    }
    case 'INVALID': {
      return '预检未通过';
    }
    case 'READY': {
      return '待确认';
    }
    default: {
      return '已撤回';
    }
  }
}

export function importStatusColor(status: ResearchImportStatus) {
  switch (status) {
    case 'COMMITTED': {
      return 'success';
    }
    case 'INVALID': {
      return 'error';
    }
    case 'READY': {
      return 'processing';
    }
    default: {
      return 'default';
    }
  }
}

/** 四个目标字段齐全才能下载模板。 */
export function importTargetComplete(target: Partial<ResearchImportTarget>) {
  return Boolean(
    target.patientId &&
    target.enrollmentId &&
    target.nodeId &&
    target.visitDate,
  );
}

/** 工作簿只接收 .xlsx（真实类型与大小由服务端校验）。 */
export function isXlsxFile(file: File) {
  return /\.xlsx$/i.test(file.name);
}

/** 失败文案：越范围或非创建者统一提示；版本冲突提示重新打开；其余按接口返回的原因。 */
export function importActionError(code: number | undefined, fallback: string) {
  if (code === 40_400) return '作业不存在或无权访问';
  if (code === 40_900) return '作业已被更新，请重新打开';
  return fallback;
}
