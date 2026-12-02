import { describe, expect, it } from 'vitest';

import {
  initialPatientDetailTab,
  visiblePatientDetailTabs,
} from '#/views/followup/patient/detail-tabs-logic';

import {
  enrollmentChoices,
  researchDraftKey,
  researchRecordRoute,
} from './logic';

describe('研究录入上下文', () => {
  it('两个研究以及退出后新增的入组使用各自的路由和草稿键', () => {
    const target = researchRecordRoute('11', '21', '31');
    expect(target.params).toEqual({
      enrollmentId: '21',
      id: '11',
      recordId: '31',
    });
    const keys = [
      researchDraftKey('demoa', '1', '11', '21', '31'),
      researchDraftKey('demoa', '1', '11', '22', '31'),
      researchDraftKey('demoa', '1', '11', '23', '31'),
      researchDraftKey('demob', '1', '11', '21', '31'),
      researchDraftKey('demoa', '2', '11', '21', '31'),
    ];
    expect(new Set(keys).size).toBe(5);
    expect(researchDraftKey(undefined, '1', '11', '21', '31')).toBe('');
  });

  it('再次加入仅列出该项目当前可用方案', () => {
    const a = {
      planName: '随访计划（示例）',
      planVersion: 1,
      projectId: '11',
      projectName: '项目甲（示例）',
      protocolId: '21',
    };
    const b = {
      ...a,
      projectId: '12',
      projectName: '项目乙（示例）',
      protocolId: '22',
    };
    expect(enrollmentChoices([a, b], '11').map(({ value }) => value)).toEqual([
      '21',
    ]);
    expect(enrollmentChoices([b], '11')).toEqual([]);
  });

  it('模块关闭时研究页签及其直达参数均不生效', () => {
    expect(
      visiblePatientDetailTabs(true, true).some(
        (tab) => tab.key === 'research',
      ),
    ).toBe(false);
    expect(initialPatientDetailTab('research', true, true)).toBe('baseline');
    expect(initialPatientDetailTab('research', true, true, true)).toBe(
      'research',
    );
  });
});
