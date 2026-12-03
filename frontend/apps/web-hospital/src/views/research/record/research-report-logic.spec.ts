import type { ResearchMappingPreview, ResearchReportItem } from '@crdp/api';

import { describe, expect, it } from 'vitest';

import {
  defaultCheckedKeys,
  mappingConfirm,
  mappingOptions,
  mappingRows,
  mappingSourceText,
  mappingValueText,
  researchReportError,
  researchReportRows,
} from './research-report-logic';

const item: ResearchReportItem = {
  fileIds: ['901', '902'],
  files: [
    { fileId: '901', format: 'pdf', name: '超声报告（示例）.pdf' },
    { fileId: '902', format: null, name: null },
  ],
  report: {
    createdAt: '2026-12-03T09:30:00+08:00',
    creatorName: '张医生（示例）',
    id: '77',
    nameSnapshot: null,
    reportDate: '2026-11-20',
    typeCode: 'ECHO',
    typeName: '心脏超声',
  },
};

const preview: ResearchMappingPreview = {
  mappings: [
    {
      blockedReason: null,
      candidates: [
        {
          categoryKey: null,
          categoryLabel: null,
          conflictCount: 1,
          linkRecordId: '36',
          recordLabel: '随访节点（示例） 2026-12-03',
          recordStatus: 'DRAFT',
          targetRecordId: '36',
          targetVersion: 3,
          writes: [
            {
              conflict: false,
              error: null,
              fieldKey: 'f1',
              fieldLabel: '左室射血分数',
              itemCode: 'EF',
              newValue: 55,
              oldValue: null,
              result: null,
              source: 'ITEM',
            },
            {
              conflict: true,
              error: null,
              fieldKey: 'f2',
              fieldLabel: '复查超声',
              itemCode: null,
              newValue: '是',
              oldValue: '否',
              result: null,
              source: 'EXTRA',
            },
            {
              conflict: false,
              error: '无法转换为数值',
              fieldKey: 'f3',
              fieldLabel: '数值',
              itemCode: null,
              newValue: null,
              oldValue: 1,
              result: null,
              source: 'ITEM',
            },
          ],
        },
      ],
      code: 'ECHO_FOLLOWUP',
      mappingId: '5',
      name: '心脏超声映射（示例）',
      phase: null,
      targetFormCode: 'FOLLOWUP-X',
      targetFormName: '随访表单（示例）',
      targetType: 'FOLLOWUP_RECORD',
    },
    {
      blockedReason: '目标记录已提交',
      candidates: [],
      code: 'ECHO_BASELINE',
      mappingId: '6',
      name: '基线映射（示例）',
      phase: null,
      targetFormCode: 'BASELINE-X',
      targetFormName: '基线（示例）',
      targetType: 'BASELINE_SECTION',
    },
  ],
  name: null,
  reportDate: '2026-11-20',
  reportId: '77',
  typeCode: 'ECHO',
  typeName: '心脏超声',
};

function required<T>(value: T | undefined, what = '测试数据缺失'): T {
  if (value === undefined) throw new Error(what);
  return value;
}

describe('research-report-logic（RS-16 研究记录里的报告与附件）', () => {
  it('列表行带上传人、上传时间与可预览的附件，名称为空时回落到类型名', () => {
    const [row] = researchReportRows([item]);
    expect(row?.name).toBe('心脏超声');
    expect(row?.creator).toBe('张医生（示例）');
    expect(row?.fileCount).toBe(2);
    expect(row?.files[1]).toEqual({
      fileId: '902',
      format: null,
      name: '心脏超声',
    });
  });

  it('跨记录、跨入组的报告 ID 统一提示，不区分不存在与无权', () => {
    expect(researchReportError(40_400, '报告不存在')).toBe(
      '报告不存在或不属于该研究记录',
    );
    expect(researchReportError(40_900, '版本冲突')).toBe(
      '记录已被更新，请重新打开后再映射',
    );
    expect(researchReportError(40_901, '本次研究入组已结束')).toBe(
      '本次研究入组已结束',
    );
  });

  it('被拦截的映射选项不可确认，其余选项按 mappingId 取写入行', () => {
    expect(mappingOptions(preview).map((option) => option.mappingId)).toEqual([
      '5',
    ]);
    expect(mappingRows(preview, '5')).toHaveLength(3);
    expect(mappingRows(preview, '6')).toHaveLength(0);
    expect(mappingRows(preview, 'missing')).toHaveLength(0);
  });

  it('默认只勾选无冲突、无错误的写入', () => {
    expect(defaultCheckedKeys(mappingRows(preview, '5'))).toEqual(['f1']);
  });

  it('确认请求带映射、目标记录、记录版本与勾选的键；没有勾选返回 null', () => {
    const mapping = required(mappingOptions(preview)[0], '应有可确认的映射');
    const rows = mappingRows(preview, '5');
    expect(mappingConfirm(mapping, rows, ['f1', 'f2'])).toEqual({
      fieldKeys: ['f1', 'f2'],
      linkRecordId: '36',
      mappingId: '5',
      targetVersion: 3,
    });
    expect(mappingConfirm(mapping, rows, [])).toBeNull();
  });

  it('写入来源与取值的展示文本', () => {
    const [plain, extra, broken] = mappingRows(preview, '5');
    expect(mappingSourceText(required(plain).write)).toBe('报告指标 EF');
    expect(mappingSourceText(required(extra).write)).toBe('额外所见');
    expect(mappingValueText(required(plain).write.oldValue)).toBe('空');
    expect(mappingValueText(required(broken).write.oldValue)).toBe('1');
    expect(mappingValueText({ a: 1 })).toBe('{"a":1}');
  });
});
