import type { TenantFeaturesView, TenantFeatureSwitch } from '@crdp/api';

import { describe, expect, it } from 'vitest';

import {
  closedModuleBanner,
  closedModuleNames,
  confirmActionText,
  confirmTitle,
  dependsOnText,
  failureText,
  impactLines,
  SWITCH_REASON_MAX,
  switchDisabledReason,
  switchSuccessText,
  toSwitchRequest,
  unmetDependencies,
  validateSwitchReason,
} from './tenant-features';

// 数据全部虚构
function feature(
  code: string,
  patch: Partial<TenantFeatureSwitch> = {},
): TenantFeatureSwitch {
  return {
    blockedBy: [],
    defaultEnabled: false,
    dependsOn: [],
    dependenciesMet: true,
    description: `${code} 说明（示例）`,
    enabled: false,
    featureCode: code,
    modifiable: true,
    moduleCode: 'followup',
    moduleOpen: true,
    moduleName: '随访',
    name: `${code} 名称（示例）`,
    ...patch,
  };
}

function view(features: TenantFeatureSwitch[]): TenantFeaturesView {
  return {
    code: 'demoa',
    features,
    name: '示例医院',
    tenantId: 1,
    tenantStatus: 'ENABLED',
  };
}

/** 取第 index 行（noUncheckedIndexedAccess 下标访问可能为 undefined）。 */
function at(items: TenantFeaturesView, index: number): TenantFeatureSwitch {
  const item = items.features[index];
  if (!item) throw new Error(`缺少第 ${index} 行`);
  return item;
}

describe('rs-27 租户功能开关：行提示与依赖展示', () => {
  it('依赖未满足：置灰并提示须先开通；依赖列写依赖名称', () => {
    const items = view([
      feature('implant', { name: '植入记录' }),
      feature('eri_cycle', {
        name: 'ERI 循环',
        dependsOn: ['implant'],
        dependenciesMet: false,
        modifiable: false,
      }),
    ]);
    const eri = at(items, 1);

    expect(switchDisabledReason(eri, items)).toBe('须先开通：植入记录');
    expect(dependsOnText(eri, items)).toBe('依赖：植入记录');
    expect(unmetDependencies(eri, items)).toEqual(['implant']);
    // 可切换的行没有提示；没有依赖显示「—」
    expect(switchDisabledReason(at(items, 0), items)).toBeUndefined();
    expect(dependsOnText(at(items, 0), items)).toBe('—');
  });

  it('被依赖方开启：置灰并提示须先关闭', () => {
    const items = view([
      feature('implant', {
        name: '植入记录',
        enabled: true,
        blockedBy: ['eri_cycle'],
        modifiable: false,
      }),
      feature('eri_cycle', {
        name: 'ERI 循环',
        dependsOn: ['implant'],
        enabled: true,
      }),
    ]);
    expect(switchDisabledReason(at(items, 0), items)).toBe(
      '须先关闭：ERI 循环',
    );
  });

  it('模块未开通：行内不重复提示，横幅列出模块名（去重）', () => {
    const items = view([
      feature('implant', { moduleOpen: false, modifiable: false }),
      feature('report', { moduleOpen: false, modifiable: false }),
      feature('other', {
        moduleCode: 'research',
        moduleOpen: false,
        moduleName: '科研项目',
        modifiable: false,
      }),
    ]);
    expect(switchDisabledReason(at(items, 0), items)).toBeUndefined();
    expect(closedModuleNames(items)).toEqual(['随访', '科研项目']);
    expect(closedModuleNames(view([feature('report')]))).toEqual([]);
    expect(closedModuleBanner('随访')).toBe('随访模块未开通，功能开关不可修改');
  });

  it('目录外的编码回落为编码本身', () => {
    const item = feature('eri_cycle', {
      dependsOn: ['ghost'],
      dependenciesMet: false,
      modifiable: false,
    });
    expect(dependsOnText(item, view([item]))).toBe('依赖：ghost');
    expect(switchDisabledReason(item, view([item]))).toBe('须先开通：ghost');
  });
});

describe('rs-27 租户功能开关：确认框文案与提交载荷', () => {
  it('标题、按钮、影响说明、成功提示按目标状态取文案', () => {
    const item = feature('implant', { name: '植入记录' });
    expect(confirmTitle(item, true)).toBe('开通功能：植入记录');
    expect(confirmTitle(item, false)).toBe('关闭功能：植入记录');
    expect(confirmTitle(null, true)).toBe('');
    expect(confirmActionText(true)).toBe('开通');
    expect(confirmActionText(false)).toBe('关闭');
    expect(impactLines(true)).toEqual([
      '开通后，该院的后端接口立即按开关放行；',
      '医院端的对应入口在用户下一次刷新权限后出现（重新登录或刷新页面）。',
    ]);
    expect(impactLines(false)[1]).toBe(
      '医院端在用户下一次刷新权限后隐藏对应入口。已录入的数据保留。',
    );
    expect(switchSuccessText(item, true)).toBe('已开通：植入记录');
    expect(switchSuccessText(item, false)).toBe('已关闭：植入记录');
  });

  it('原因选填：去首尾空格，空白不送，超长报错', () => {
    expect(toSwitchRequest(true, '  合同约定开通（示例） ')).toEqual({
      enabled: true,
      reason: '合同约定开通（示例）',
    });
    expect(toSwitchRequest(false, '   ')).toEqual({ enabled: false });
    expect(validateSwitchReason('')).toBeUndefined();
    expect(
      validateSwitchReason('长'.repeat(SWITCH_REASON_MAX)),
    ).toBeUndefined();
    expect(validateSwitchReason('长'.repeat(SWITCH_REASON_MAX + 1))).toBe(
      '原因过长（最多 200 个字符）',
    );
  });

  it('失败文案取错误信息', () => {
    expect(failureText(new Error('依赖校验失败（示例）'))).toBe(
      '依赖校验失败（示例）',
    );
    expect(failureText('x')).toBe('x');
  });
});
