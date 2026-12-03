import type { PatientOverview, PatientTimelineEntry } from './patient-overview';

/**
 * E13-T05 / A-PAT-004、A-PAT-013、C-PAT-010 纯逻辑单测（验收「概览显示基线、计划、最近随访」）。
 *
 * 锁定口径：概览派生列（完整度 / 计划 / 最近随访）写入方未落地时显示占位而不是
 * 猜测；已终止患者下次随访显示「—（已终止）」；时间轴 STATUS 节点文案按状态码映射。
 */
import { describe, expect, it } from 'vitest';

import {
  completenessText,
  contactSlotText,
  contactSourceText,
  deviceEriText,
  deviceText,
  genderText,
  latestFollowupText,
  nextVisitText,
  pendingScanText,
  researchLineText,
  statusSourceText,
  timelineEntryLabel,
  timelineProgressText,
} from './patient-overview';

function overview(patch: Partial<PatientOverview> = {}): PatientOverview {
  return {
    actions: [],
    id: '101',
    name: '张*）',
    patientNo: 'IT*******01',
    status: 'ACTIVE',
    terminated: false,
    ...patch,
  };
}

describe('nextVisitText（计划块，E14 写入前为空）', () => {
  it('无计划显示未安排（E14 入组调度写入前）', () => {
    expect(nextVisitText(overview())).toBe('未安排');
  });

  it('有计划显示计划日期与窗口', () => {
    expect(
      nextVisitText(
        overview({
          nextVisit: {
            planDate: '2026-11-05',
            windowEnd: '2026-11-12',
            windowStart: '2026-10-29',
          },
        }),
      ),
    ).toBe('计划 2026-11-05（窗口 2026-10-29 ~ 2026-11-12）');
  });

  it('已终止显示 —（已终止）（pages.md §4.10）', () => {
    expect(
      nextVisitText(
        overview({
          status: 'DEAD',
          terminated: true,
          nextVisit: { planDate: '2026-11-05' },
        }),
      ),
    ).toBe('—（已终止）');
  });
});

describe('latestFollowupText（最近随访块，E15 写入前为空）', () => {
  it('无已提交记录显示暂无随访记录', () => {
    expect(latestFollowupText(overview())).toBe('暂无随访记录');
  });

  it('有记录显示日期与生存状态', () => {
    expect(
      latestFollowupText(
        overview({
          latestFollowup: { date: '2026-06-10', survivalStatus: 'ALIVE' },
        }),
      ),
    ).toBe('2026-06-10 · 生存状态 存活');
  });

  it('未知生存状态显示原码兜底', () => {
    expect(
      latestFollowupText(
        overview({
          latestFollowup: { date: '2026-06-10', survivalStatus: 'X' },
        }),
      ),
    ).toBe('2026-06-10 · 生存状态 X');
  });
});

describe('completenessText（基线块，E13-T02 / E15 写入前为空）', () => {
  it('null 显示 —，不显示 0%', () => {
    expect(completenessText(null)).toBe('—');
    expect(completenessText(undefined)).toBe('—');
  });

  it('有值显示百分比', () => {
    expect(completenessText(92)).toBe('92%');
    expect(completenessText(78.5)).toBe('78.5%');
  });
});

// ---------------------------------------------------------------- E21-T22 器械卡片与待录入扫描件数（C-PAT-010）

describe('deviceText / deviceEriText（E21-T22 器械行，implant 开关门控）', () => {
  it('device 为 null（implant 关闭的 A / B 租户、无在用器械）返回空串——整行不显示', () => {
    expect(deviceText(overview({ device: null }))).toBe('');
    expect(deviceEriText(overview({ device: null }))).toBe('');
  });

  it('器械行显示「当前器械 CRT-D · 植入 1 年 5 个月」+ ERI 段（components.md §4 C 另加行）', () => {
    const withDevice = overview({
      device: {
        eri: '正常',
        implantDuration: '1 年 5 个月',
        typeLabel: 'CRT-D',
      },
    });
    expect(deviceText(withDevice)).toBe('当前器械 CRT-D · 植入 1 年 5 个月');
    expect(deviceEriText(withDevice)).toBe('ERI：正常');
  });

  it('无植入时长只显示类型（无植入日期防御）', () => {
    expect(
      deviceText(
        overview({ device: { implantDuration: null, typeLabel: 'DDD' } }),
      ),
    ).toBe('当前器械 DDD');
  });

  it('eri_cycle 关闭（eri 为 null）只隐藏 ERI 段，器械行照常', () => {
    const eriHidden = overview({
      device: { eri: null, implantDuration: '5 个月', typeLabel: 'ICD' },
    });
    expect(deviceText(eriHidden)).toBe('当前器械 ICD · 植入 5 个月');
    expect(deviceEriText(eriHidden)).toBe('');
  });

  it('接近 / 已达 ERI 文案原样透传（后端三值口径）', () => {
    expect(
      deviceEriText(
        overview({ device: { eri: '接近ERI', typeLabel: 'CRT-D' } }),
      ),
    ).toBe('ERI：接近ERI');
    expect(
      deviceEriText(
        overview({ device: { eri: '已达ERI(EOI)', typeLabel: 'CRT-D' } }),
      ),
    ).toBe('ERI：已达ERI(EOI)');
  });
});

describe('pendingScanText（C-PAT-010 本患者待录入扫描件数，scan_progress 门控）', () => {
  it('scan_progress 关闭（null / undefined）返回空串——不显示该段', () => {
    expect(pendingScanText(overview({ pendingScanCount: null }))).toBe('');
    expect(pendingScanText(overview({}))).toBe('');
  });

  it('开启时计数 0 也显示（顶部固定显示该段）', () => {
    expect(pendingScanText(overview({ pendingScanCount: 0 }))).toBe(
      '待录入扫描件 0',
    );
    expect(pendingScanText(overview({ pendingScanCount: 3 }))).toBe(
      '待录入扫描件 3',
    );
  });
});

describe('timelineEntryLabel（A-PAT-013 状态文案）', () => {
  it('状态节点按状态码映射（死亡 / 已暂停）', () => {
    expect(
      timelineEntryLabel({
        date: '2026-09-01',
        kind: 'STATUS',
        status: 'DEAD',
      }),
    ).toBe('死亡');
    expect(
      timelineEntryLabel({
        date: '2026-07-01',
        kind: 'STATUS',
        status: 'PAUSED',
      }),
    ).toBe('已暂停');
  });

  it('出院节点用后端数据名', () => {
    const entry: PatientTimelineEntry = {
      date: '2026-03-08',
      kind: 'DISCHARGE',
      label: '出院',
    };
    expect(timelineEntryLabel(entry)).toBe('出院');
  });

  it('未知状态码原样返回', () => {
    expect(
      timelineEntryLabel({
        date: '2026-09-01',
        kind: 'STATUS',
        status: 'NEW_ONE',
      }),
    ).toBe('NEW_ONE');
  });
});

describe('genderText', () => {
  it('性别 M / F 映射，未知显示 —', () => {
    expect(genderText('M')).toBe('男');
    expect(genderText('F')).toBe('女');
    expect(genderText(null)).toBe('—');
  });
});

describe('联系方式与变更记录文案（A-PAT-004「从概览进入」）', () => {
  it('槽位与来源映射，未知原样返回', () => {
    expect(contactSlotText('PHONE_1')).toBe('电话1');
    expect(contactSlotText('PHONE_2')).toBe('电话2');
    expect(contactSourceText('REGISTRATION')).toBe('登记时');
    expect(contactSourceText('MANUAL')).toBe('页面维护');
    expect(contactSourceText('X')).toBe('X');
  });

  it('状态来源映射（登记 / 人工流转）', () => {
    expect(statusSourceText('REGISTRATION')).toBe('登记');
    expect(statusSourceText('MANUAL')).toBe('人工流转');
  });
});

// ---------------------------------------------------------------- E15-T07 随访节点（A-FU-023、C-FU-023）

describe('timelineEntryLabel（E15-T07 随访节点名）', () => {
  it('pLANNED 节点显示「下次随访」（A-FU-023 末尾下次计划日期）', () => {
    const entry = {
      date: '2027-11-05',
      kind: 'PLANNED',
      planDate: '2027-11-05',
      status: 'PLANNED',
    } as PatientTimelineEntry;
    expect(timelineEntryLabel(entry)).toBe('下次随访');
  });

  it('fOLLOWUP / BACKFILL 节点用后端数据名（数据驱动，不写死年度）', () => {
    expect(
      timelineEntryLabel({
        date: '2026-11-05',
        kind: 'FOLLOWUP',
        label: '年度随访（示例）',
      } as PatientTimelineEntry),
    ).toBe('年度随访（示例）');
    expect(
      timelineEntryLabel({
        date: '2025-06-01',
        kind: 'BACKFILL',
        label: '历史补录',
      } as PatientTimelineEntry),
    ).toBe('历史补录');
  });

  // E21-T12 / C-FU-025：远程监测节点用后端数据名「远程监测」（与门诊程控记录区分）
  it('rEMOTE 节点用后端数据名「远程监测」（E21-T12 / C-FU-025）', () => {
    expect(
      timelineEntryLabel({
        date: '2026-11-02',
        kind: 'REMOTE',
        label: '远程监测',
      } as PatientTimelineEntry),
    ).toBe('远程监测');
  });
});

describe('timelineProgressText（A-FU-023 完成进度 x/y）', () => {
  it('随访节点显示进度 x/y', () => {
    const entry = {
      date: '2026-11-05',
      kind: 'FOLLOWUP',
      progressDone: 0,
      progressTotal: 1,
    } as PatientTimelineEntry;
    expect(timelineProgressText(entry)).toBe('进度 0/1');
  });

  it('无进度列的节点（出院 / 状态 / 计划中）返回空串', () => {
    expect(
      timelineProgressText({
        date: '2026-03-08',
        kind: 'DISCHARGE',
      } as PatientTimelineEntry),
    ).toBe('');
    expect(
      timelineProgressText({
        date: '2027-11-05',
        kind: 'PLANNED',
      } as PatientTimelineEntry),
    ).toBe('');
  });
});

describe('researchLineText（RS-REQ-02 项目标签与最近研究活动）', () => {
  it('获授权的项目逐个列出，并带最近研究活动', () => {
    expect(
      researchLineText({
        research: {
          latest: { nodeName: '1 年随访（示例）', visitDate: '2026-11-20' },
          projects: [
            {
              projectId: '21',
              projectName: '课题甲（示例）',
              status: 'ACTIVE',
            },
            {
              projectId: '22',
              projectName: '课题乙（示例）',
              status: 'EXITED',
            },
          ],
        },
      } as PatientOverview),
    ).toBe(
      '参与研究：课题甲（示例）（在组）、课题乙（示例）（已退出） · 最近研究活动 1 年随访（示例） 2026-11-20',
    );
  });

  it('没有获授权的项目、或还没有已提交的研究记录时不提示未授权项目', () => {
    expect(researchLineText({} as PatientOverview)).toBe('');
    expect(
      researchLineText({
        research: { latest: null, projects: [] },
      } as PatientOverview),
    ).toBe('');
    expect(
      researchLineText({
        research: {
          latest: null,
          projects: [
            {
              projectId: '21',
              projectName: '课题甲（示例）',
              status: 'ACTIVE',
            },
          ],
        },
      } as PatientOverview),
    ).toBe('参与研究：课题甲（示例）（在组）');
  });
});
