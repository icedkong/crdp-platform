import { ref } from 'vue';

import { getFeatureSwitchesApi } from '#/api/core/auth';

/**
 * 功能开关（components.md §1.3 `useFeature(code)`；OQ-03 定稿：GET /api/hospital/auth/features
 * 返回 `{ featureCode: enabled }`）。开关存租户库 cfg_feature，登录后拉一次、会话内缓存，权限刷新时重新拉取；
 * 关闭的功能页签 / 按钮 / 卡片直接隐藏不置灰——后端每个接口仍按开关 40301 兜底（AGENTS §5.7）。
 *
 * 未配置的开关不在返回里，`isEnabled` 按默认关闭（false）处理，与后端「无行视为默认关闭」同口径。
 * 拉取失败（如弱网）不阻断页面：开关表保持空、入口隐藏，下次进入页面重试。
 *
 * 平台端在「租户详情 · 功能开关」变更该院开关后会递增用户权限版本（RS-27），auth store 随之走
 * refreshAccess 并调用 {@link reloadFeatureSwitches}：旧值保留到新值到达，入口不闪烁。
 */
const switches = ref<Record<string, boolean>>({});
let pending: null | Promise<void> = null;
// 重新拉取时上一次请求可能尚未返回：只采纳最后一次请求的结果，避免旧值晚到覆盖新值
let generation = 0;

function fetchSwitches() {
  const current = ++generation;
  return getFeatureSwitchesApi()
    .then((map) => {
      if (current === generation) switches.value = map;
    })
    .catch(() => {
      // 失败不缓存结果：下次调用重试（入口维持隐藏，不做错误提示）
      if (current === generation) pending = null;
    });
}

function loadSwitches() {
  if (!pending) {
    pending = fetchSwitches();
  }
  return pending;
}

/** 权限刷新后重新拉取开关（RS-27）；失败时清掉单飞状态，下次调用重试。 */
export function reloadFeatureSwitches() {
  pending = fetchSwitches();
  return pending;
}

export function useFeature() {
  void loadSwitches();
  function isEnabled(code: string): boolean {
    return switches.value[code] === true;
  }
  return { isEnabled, switches };
}
