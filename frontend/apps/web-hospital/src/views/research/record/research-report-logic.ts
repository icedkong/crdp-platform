import type {
  ResearchMappingCandidate,
  ResearchMappingConfirm,
  ResearchMappingOption,
  ResearchMappingPreview,
  ResearchMappingWrite,
  ResearchReportItem,
} from '@crdp/api';

/**
 * RS-10 / RS-16 研究记录里的报告与附件（research-pages.md「研究记录里的报告与附件」）。
 * 报告始终归档到路径指向的那条研究记录；列表、预览、下载只含本条记录的内容。
 */

export interface ResearchReportFileView {
  fileId: string;
  format: null | string;
  name: string;
}

export interface ResearchReportRow {
  createdAt: null | string;
  creator: null | string;
  fileCount: number;
  files: ResearchReportFileView[];
  id: string;
  name: string;
  reportDate: string;
  type: string;
}

/** 列表项 → 表格行；名称为空时回落到类型名。 */
export function researchReportRows(
  items: ResearchReportItem[],
): ResearchReportRow[] {
  return items.map((item) => ({
    createdAt: item.report.createdAt,
    creator: item.report.creatorName,
    fileCount: item.files.length,
    files: item.files.map((file) => ({
      fileId: file.fileId,
      format: file.format,
      name: file.name ?? item.report.nameSnapshot ?? item.report.typeName,
    })),
    id: item.report.id,
    name: item.report.nameSnapshot ?? item.report.typeName,
    reportDate: item.report.reportDate,
    type: item.report.typeName,
  }));
}

/** 失败文案：跨入组、跨记录或已撤权的 ID 统一提示，不区分「不存在」与「无权」。 */
export function researchReportError(
  code: number | undefined,
  fallback: string,
) {
  if (code === 40_400) return '报告不存在或不属于该研究记录';
  if (code === 40_900) return '记录已被更新，请重新打开后再映射';
  return fallback;
}

/** 可确认的映射选项（blockedReason 非空的是时相边界 / 锁定 / 配置问题，确认会被拦截）。 */
export function mappingOptions(preview: ResearchMappingPreview) {
  return preview.mappings.filter((option) => !option.blockedReason);
}

/** 映射预览里可供勾选的一行写入。 */
export interface MappingRow {
  candidate: ResearchMappingCandidate;
  write: ResearchMappingWrite;
}

/** 某个映射选项下、本记录这个候选目标的全部写入行（研究记录的位置由路径固定）。 */
export function mappingRows(
  preview: ResearchMappingPreview,
  mappingId: string,
): MappingRow[] {
  const mapping = preview.mappings.find(
    (option) => option.mappingId === mappingId,
  );
  if (!mapping || mapping.blockedReason) return [];
  return (mapping.candidates ?? []).flatMap((candidate) =>
    (candidate.writes ?? []).map((write) => ({ candidate, write })),
  );
}

/** 默认勾选：无冲突、无转换错误的写入；冲突项由用户逐项确认覆盖。 */
export function defaultCheckedKeys(rows: MappingRow[]) {
  return rows
    .filter((row) => !row.write.conflict && !row.write.error)
    .map((row) => row.write.fieldKey);
}

/** 组装确认请求：一个映射选项一次确认，fieldKeys 为勾选的键；没有勾选返回 null。 */
export function mappingConfirm(
  mapping: ResearchMappingOption,
  rows: MappingRow[],
  checked: string[],
): null | ResearchMappingConfirm {
  const first = rows.find((row) => checked.includes(row.write.fieldKey));
  if (!first) return null;
  return {
    fieldKeys: checked,
    linkRecordId: first.candidate.linkRecordId ?? undefined,
    mappingId: mapping.mappingId,
    targetVersion: first.candidate.targetVersion,
  };
}

/** 写入值的展示文本：对象 / 数组按 JSON，空值为「空」。 */
export function mappingValueText(value: unknown) {
  if (value === null || value === undefined || value === '') return '空';
  if (typeof value === 'object') return JSON.stringify(value);
  return String(value);
}

/** 写入来源：报告指标（带项目编码）或额外所见。 */
export function mappingSourceText(write: ResearchMappingWrite) {
  return write.source === 'EXTRA'
    ? '额外所见'
    : `报告指标${write.itemCode ? ` ${write.itemCode}` : ''}`;
}
