import { describe, expect, it } from 'vitest';

import {
  importActionError,
  importIssueSummary,
  importIssueText,
  importStatusColor,
  importStatusText,
  importTargetComplete,
  isXlsxFile,
} from './project-imports-logic';

describe('project-imports-logic（RS-16 研究导入）', () => {
  it('预检原因按接口的原因码显示文案，未登记的原因码原样显示', () => {
    expect(importIssueText('INVALID_ID_OR_DATE')).toBe('编号或日期格式不正确');
    expect(importIssueText('TARGET_UNAVAILABLE')).toBe('目标入组不可用');
    expect(importIssueText('FIELD_NOT_IN_TEMPLATE')).toBe(
      '字段不在该行的表单版本里',
    );
    expect(importIssueText('FIELD_VALIDATION')).toBe('字段校验未通过');
    expect(importIssueText('SOMETHING_NEW')).toBe('SOMETHING_NEW');
    expect(
      importIssueSummary([
        'FIELD_VALIDATION',
        'INVALID_ID_OR_DATE',
        'FIELD_VALIDATION',
      ]),
    ).toEqual(['字段校验未通过 2 行', '编号或日期格式不正确 1 行']);
  });

  it('四种作业状态各有文案与颜色', () => {
    expect(importStatusText('INVALID')).toBe('预检未通过');
    expect(importStatusText('READY')).toBe('待确认');
    expect(importStatusText('COMMITTED')).toBe('已写入');
    expect(importStatusText('ROLLED_BACK')).toBe('已撤回');
    expect(importStatusColor('INVALID')).toBe('error');
    expect(importStatusColor('COMMITTED')).toBe('success');
  });

  it('四个目标字段齐全才能下载模板', () => {
    const target = {
      enrollmentId: '21',
      nodeId: '5',
      patientId: '11',
      visitDate: '2026-12-03',
    };
    expect(importTargetComplete(target)).toBe(true);
    expect(importTargetComplete({ ...target, nodeId: undefined })).toBe(false);
    expect(importTargetComplete({ ...target, visitDate: '' })).toBe(false);
  });

  it('工作簿只接收 .xlsx', () => {
    expect(isXlsxFile(new File(['x'], 'a.XLSX'))).toBe(true);
    expect(isXlsxFile(new File(['x'], 'a.xls'))).toBe(false);
    expect(isXlsxFile(new File(['x'], 'a.xlsx.zip'))).toBe(false);
  });

  it('非创建者或越范围的作业统一提示；版本冲突提示重新打开；其余按接口原因', () => {
    expect(importActionError(40_400, '研究导入作业不存在或不可访问')).toBe(
      '作业不存在或无权访问',
    );
    expect(importActionError(40_900, '版本冲突')).toBe(
      '作业已被更新，请重新打开',
    );
    expect(importActionError(40_901, '记录已修改，不能撤回')).toBe(
      '记录已修改，不能撤回',
    );
  });
});
