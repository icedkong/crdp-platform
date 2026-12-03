import type {
  ResearchContactMethod,
  ResearchContactResult,
  ResearchContactView,
  ResearchContactWrite,
  ResearchTaskView,
} from '@crdp/api';

/**
 * RS-11 / RS-16 研究联系记录（research-pages.md「研究联系记录与前次对比」）。
 * 联系记录归本次研究入组，与患者主档的「沟通记录」页签各自独立；联系结果只记录本次沟通。
 */

/** 写入只在入组在组且具备编辑权限时可用；退出后只读。 */
export function canEditResearchContacts(status: string, editable: boolean) {
  return status === 'ACTIVE' && editable;
}

/** 「记录沟通」弹窗的表单；时间为 `YYYY-MM-DDTHH:mm:ss`（本地），提交时补时区。 */
export interface ResearchContactForm {
  /** 联系时间：新建时可空（空则服务端取当前时间）；编辑时服务端保留原时间，不可改。 */
  contactTime: null | string;
  method: ResearchContactMethod;
  nextContactTime: null | string;
  note: string;
  result: ResearchContactResult;
  /** 关联的本入组任务；null 表示不关联。 */
  taskId: null | string;
}

export function emptyResearchContactForm(): ResearchContactForm {
  return {
    contactTime: null,
    method: 'PHONE',
    nextContactTime: null,
    note: '',
    result: 'REACHED',
    taskId: null,
  };
}

export function researchContactFormOf(
  row: ResearchContactView,
): ResearchContactForm {
  return {
    contactTime: localDateTime(row.contactTime),
    method: row.method,
    nextContactTime: localDateTime(row.nextContactTime),
    note: row.note ?? '',
    result: row.result,
    taskId: row.taskId,
  };
}

/** 去掉时区后的本地时间文本（`YYYY-MM-DDTHH:mm:ss`），供 DatePicker 回显。 */
export function localDateTime(value: null | string) {
  return value ? value.slice(0, 19) : null;
}

/** 校验：方式和结果必填；下次联系时间须晚于联系时间。返回错误文案，null 表示通过。 */
export function researchContactFormError(form: ResearchContactForm) {
  if (!form.method || !form.result) return '请选择联系方式和结果';
  if (
    form.nextContactTime &&
    new Date(form.nextContactTime).getTime() <= Date.now()
  )
    return '下次联系时间须晚于现在';
  return null;
}

/**
 * 组装请求体：新建可带联系时间（空则服务端取当前时间）；编辑带 baseVersion 且不带联系时间
 * （服务端保留原时间）。时间一律补时区。
 */
export function researchContactPayload(
  form: ResearchContactForm,
  baseVersion?: number,
): ResearchContactWrite {
  const payload: ResearchContactWrite = {
    method: form.method,
    nextContactTime: withOffset(form.nextContactTime),
    note: form.note.trim() || null,
    result: form.result,
    taskId: form.taskId || null,
  };
  if (baseVersion === undefined) {
    if (form.contactTime) payload.contactTime = withOffset(form.contactTime);
  } else payload.baseVersion = baseVersion;
  return payload;
}

/** 时间带时区（接口约定 ISO-8601）：本地时间 → `…+08:00`。 */
export function withOffset(value: null | string) {
  if (!value) return null;
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return null;
  const offset = -date.getTimezoneOffset();
  const sign = offset >= 0 ? '+' : '-';
  const pad = (part: number) => String(Math.abs(part)).padStart(2, '0');
  return `${value.slice(0, 19)}${sign}${pad(Math.trunc(offset / 60))}:${pad(offset % 60)}`;
}

/** 关联任务（节点与计划日期）。 */
export function researchContactTaskText(task: null | ResearchTaskView) {
  if (!task) return '—';
  return `${task.nodeName ?? '随访任务'} · ${task.planDate ?? '—'}`;
}

/** 失败文案：越范围或非成员的 ID 统一提示「不存在或无权访问」；冲突提示重新打开。 */
export function researchContactError(
  code: number | undefined,
  fallback: string,
) {
  if (code === 40_400) return '联系记录不存在或无权访问';
  if (code === 40_900) return '联系记录已被更新，请重新打开';
  return fallback;
}
