/**
 * 租户详情 · 功能开关页签的纯逻辑（RS-27，pages.md §11.1）：行的可切换性与提示、依赖展示、
 * 确认框文案、原因校验、提交载荷。页面只做展示与编排；前端只挡明显不可用的情况，
 * 最终校验在后端（40901 带说明）。
 */
import type {
  TenantFeaturesView,
  TenantFeatureSwitch,
  TenantFeatureSwitchRequest,
} from '@crdp/api';

export const SWITCH_REASON_MAX = 200;

function nameOf(view: null | TenantFeaturesView, code: string): string {
  return view?.features.find((item) => item.featureCode === code)?.name ?? code;
}

function namesText(view: null | TenantFeaturesView, codes: string[]): string {
  return codes.map((code) => nameOf(view, code)).join('、');
}

/**
 * 行上开关旁的置灰原因；可切换返回 undefined。
 * 模块未开通时不在行内重复提示（表格上方有横幅）。
 */
export function switchDisabledReason(
  item: TenantFeatureSwitch,
  view: null | TenantFeaturesView,
): string | undefined {
  if (!item.modifiable) {
    if (!item.moduleOpen) return undefined;
    if (item.enabled && item.blockedBy.length > 0) {
      return `须先关闭：${namesText(view, item.blockedBy)}`;
    }
    if (!item.enabled && !item.dependenciesMet) {
      return `须先开通：${namesText(view, unmetDependencies(item, view))}`;
    }
  }
  return undefined;
}

/** 依赖里尚未开启的开关编码。 */
export function unmetDependencies(
  item: TenantFeatureSwitch,
  view: null | TenantFeaturesView,
): string[] {
  return item.dependsOn.filter(
    (code) =>
      !view?.features.find((feature) => feature.featureCode === code)?.enabled,
  );
}

/** 依赖列：没有依赖显示「—」。 */
export function dependsOnText(
  item: TenantFeatureSwitch,
  view: null | TenantFeaturesView,
): string {
  return item.dependsOn.length === 0
    ? '—'
    : `依赖：${namesText(view, item.dependsOn)}`;
}

/** 所属模块未开通的模块名（去重，保持出现顺序）；空数组 = 全部已开通。 */
export function closedModuleNames(view: null | TenantFeaturesView): string[] {
  const names: string[] = [];
  for (const item of view?.features ?? []) {
    if (!item.moduleOpen && !names.includes(item.moduleName)) {
      names.push(item.moduleName);
    }
  }
  return names;
}

export function closedModuleBanner(name: string): string {
  return `${name}模块未开通，功能开关不可修改`;
}

/** 确认框标题：「开通功能：{名称}」/「关闭功能：{名称}」。 */
export function confirmTitle(
  item: null | TenantFeatureSwitch,
  enabled: boolean,
): string {
  return item ? `${confirmActionText(enabled)}功能：${item.name}` : '';
}

export function confirmActionText(enabled: boolean): string {
  return enabled ? '开通' : '关闭';
}

/** 确认框正文：变更的影响（pages.md §11.1 文案照抄）。 */
export function impactLines(enabled: boolean): string[] {
  return enabled
    ? [
        '开通后，该院的后端接口立即按开关放行；',
        '医院端的对应入口在用户下一次刷新权限后出现（重新登录或刷新页面）。',
      ]
    : [
        '关闭后，该院的后端接口立即拒绝对应请求（40301）；',
        '医院端在用户下一次刷新权限后隐藏对应入口。已录入的数据保留。',
      ];
}

/** 原因可留空；填了 ≤200 字（留痕）。 */
export function validateSwitchReason(reason: string): string | undefined {
  if (reason.trim().length > SWITCH_REASON_MAX) {
    return `原因过长（最多 ${SWITCH_REASON_MAX} 个字符）`;
  }
  return undefined;
}

/** 提交载荷：原因去首尾空格，空白不送。 */
export function toSwitchRequest(
  enabled: boolean,
  reason: string,
): TenantFeatureSwitchRequest {
  const trimmed = reason.trim();
  return trimmed ? { enabled, reason: trimmed } : { enabled };
}

export function switchSuccessText(
  item: TenantFeatureSwitch,
  enabled: boolean,
): string {
  return `已${confirmActionText(enabled)}：${item.name}`;
}

export function failureText(error: unknown): string {
  return error instanceof Error ? error.message : String(error);
}
