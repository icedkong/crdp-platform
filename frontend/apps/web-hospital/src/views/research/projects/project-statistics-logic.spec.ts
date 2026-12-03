import type { ResearchExportJob, ResearchStatsItem } from '@crdp/api';

import { describe, expect, it } from 'vitest';

import {
  drillCellText,
  drillColumns,
  enrollmentStatusText,
  exportActionError,
  exportDecisionError,
  exportExpired,
  exportFilterText,
  exportRequestError,
  exportStatusText,
  metricTitle,
  UNASSIGNED_DOCTOR,
} from './project-statistics-logic';

const options = {
  doctors: [{ id: '7', label: '张医生（示例）' }],
  protocols: [{ id: '3', label: '方案甲（示例）' }],
  wards: [{ id: '5', label: '心内科一病区（示例）' }],
};

function job(overrides: Partial<ResearchExportJob>): ResearchExportJob {
  return {
    applicantId: '11',
    applicantName: 'zhangyisheng（示例）',
    approveComment: null,
    createdAt: '2026-12-03T09:00:00+08:00',
    expiresAt: '2026-12-04T09:00:00+08:00',
    failReason: null,
    fileName: null,
    filter: null,
    id: '900',
    metric: 'PATIENTS',
    reason: '课题汇总（示例）',
    rowCount: 12,
    status: 'READY',
    ...overrides,
  };
}

describe('project-statistics-logic（RS-16 研究统计与导出）', () => {
  it('三项指标的名称与提示', () => {
    expect(metricTitle('PATIENTS')).toBe('患者数');
    expect(metricTitle('ENROLLMENTS')).toBe('入组次数');
    expect(metricTitle('VISITS')).toBe('完成访视数');
  });

  it('提交导出：指标必选、理由必填且不超过 200 字', () => {
    expect(exportRequestError(undefined, '课题汇总（示例）')).toBe(
      '请选择导出指标',
    );
    expect(exportRequestError('VISITS', '  ')).toBe('请填写申请理由');
    expect(exportRequestError('VISITS', '长'.repeat(201))).toBe(
      '申请理由不超过 200 字',
    );
    expect(exportRequestError('VISITS', '课题汇总（示例）')).toBeNull();
  });

  it('审批：驳回意见必填，通过可空', () => {
    expect(exportDecisionError(false, '')).toBe('驳回时必须填写审批意见');
    expect(exportDecisionError(false, '范围过大（示例）')).toBeNull();
    expect(exportDecisionError(true, '')).toBeNull();
  });

  it('作业状态文案；生成 24 小时后不可下载', () => {
    expect(exportStatusText('PENDING_APPROVAL')).toBe('待审批');
    expect(exportStatusText('GENERATING')).toBe('生成中');
    expect(exportStatusText('READY')).toBe('可下载');
    expect(exportStatusText('REJECTED')).toBe('已驳回');
    expect(exportStatusText('FAILED')).toBe('生成失败');
    const ready = job({});
    expect(exportExpired(ready, Date.parse('2026-12-03T12:00:00+08:00'))).toBe(
      false,
    );
    expect(exportExpired(ready, Date.parse('2026-12-05T12:00:00+08:00'))).toBe(
      true,
    );
    expect(exportExpired(job({ expiresAt: null }), 0)).toBe(true);
  });

  it('作业里的筛选用选项文案显示，未分配责任医生与无筛选各有文案', () => {
    expect(exportFilterText(null, options)).toBe('全部');
    expect(
      exportFilterText({ doctorId: 0, protocolId: 3, wardId: 5 }, options),
    ).toBe('方案 方案甲（示例）；病区 心内科一病区（示例）；责任医生 未分配');
    expect(exportFilterText({ doctorId: 99 }, options)).toBe('责任医生 #99');
    expect(UNASSIGNED_DOCTOR.value).toBe('0');
  });

  it('下载或审批时授权已变化给出统一提示', () => {
    expect(exportActionError(40_400, '研究导出作业不存在或不可访问')).toBe(
      '授权已变化，操作未完成',
    );
    expect(exportActionError(40_900, '该申请已处理')).toBe(
      '授权已变化，操作未完成',
    );
    expect(exportActionError(40_901, '导出文件尚未生成或已不可下载')).toBe(
      '导出文件尚未生成或已不可下载',
    );
  });

  it('明细列随指标变化，空值显示「—」', () => {
    expect(drillColumns('PATIENTS').map((column) => column.key)).toEqual([
      'patientName',
      'mrn',
      'wardLabel',
      'doctorLabel',
    ]);
    expect(drillColumns('VISITS').map((column) => column.key)).toEqual([
      'patientName',
      'itemId',
      'visitDate',
      'form',
    ]);
    const row = {
      doctorLabel: '未分配',
      enrolledOn: null,
      enrollmentId: '21',
      exitedOn: null,
      formCode: 'FOLLOWUP-X',
      formVersion: 3,
      itemId: '5',
      mrn: 'MRN***1',
      patientId: '11',
      patientName: '张*',
      protocolId: null,
      protocolLabel: null,
      recordId: null,
      source: null,
      status: null,
      visitDate: null,
      wardLabel: null,
    } as ResearchStatsItem;
    expect(drillCellText(row, 'form')).toBe('FOLLOWUP-X v3');
    expect(drillCellText(row, 'wardLabel')).toBe('—');
    expect(drillCellText(row, 'patientName')).toBe('张*');
    expect(drillCellText(row, 'status')).toBe('—');
    expect(enrollmentStatusText('ACTIVE')).toBe('在组');
    expect(enrollmentStatusText('EXITED')).toBe('已退出');
  });
});
