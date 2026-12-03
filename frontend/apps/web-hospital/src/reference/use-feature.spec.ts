// RS-27：功能开关的会话内缓存、权限刷新后重新拉取、失败重试。数据全部虚构。
import { flushPromises } from '@vue/test-utils';

import { beforeEach, describe, expect, it, vi } from 'vitest';

import { reloadFeatureSwitches, useFeature } from './use-feature';

const authApi = vi.hoisted(() => ({ getFeatureSwitchesApi: vi.fn() }));
vi.mock('#/api/core/auth', () => authApi);

// 模块级缓存跨用例共享：后面的用例都用 reloadFeatureSwitches（总会重新请求）确定起点
beforeEach(() => {
  authApi.getFeatureSwitchesApi.mockReset();
});

describe('useFeature：登录后拉一次、会话内缓存', () => {
  it('首次调用拉取，之后复用；未配置的开关按关闭处理', async () => {
    authApi.getFeatureSwitchesApi.mockResolvedValue({ implant: true });
    const { isEnabled, switches } = useFeature();

    // 尚未返回：入口维持隐藏
    expect(isEnabled('implant')).toBe(false);
    await flushPromises();
    expect(isEnabled('implant')).toBe(true);
    expect(isEnabled('eri_cycle')).toBe(false);
    expect(switches.value).toEqual({ implant: true });

    useFeature();
    await flushPromises();
    expect(authApi.getFeatureSwitchesApi).toHaveBeenCalledTimes(1);
  });
});

describe('useFeature：权限刷新后重新拉取（RS-27）', () => {
  it('reloadFeatureSwitches 重新请求并替换开关表，之后仍复用缓存', async () => {
    authApi.getFeatureSwitchesApi
      .mockResolvedValueOnce({ implant: false })
      .mockResolvedValueOnce({ eri_cycle: true, implant: true });
    const { isEnabled } = useFeature();
    await reloadFeatureSwitches();
    await flushPromises();
    expect(isEnabled('implant')).toBe(false);

    await reloadFeatureSwitches();
    expect(isEnabled('implant')).toBe(true);
    expect(isEnabled('eri_cycle')).toBe(true);
    expect(authApi.getFeatureSwitchesApi).toHaveBeenCalledTimes(2);

    useFeature();
    await flushPromises();
    expect(authApi.getFeatureSwitchesApi).toHaveBeenCalledTimes(2);
  });

  it('上一次请求晚到：不覆盖重新拉取的结果', async () => {
    let release: (value: Record<string, boolean>) => void = () => {};
    authApi.getFeatureSwitchesApi
      .mockReturnValueOnce(
        new Promise<Record<string, boolean>>((resolve) => {
          release = resolve;
        }),
      )
      .mockResolvedValueOnce({ implant: true });
    const { isEnabled } = useFeature();
    void reloadFeatureSwitches(); // 旧请求挂起
    await flushPromises();

    await reloadFeatureSwitches(); // 新请求先返回
    release({ implant: false });
    await flushPromises();
    expect(isEnabled('implant')).toBe(true);
  });

  it('重新拉取失败：保留旧值、不缓存失败结果，下次调用重试', async () => {
    authApi.getFeatureSwitchesApi
      .mockResolvedValueOnce({ implant: true })
      .mockRejectedValueOnce(new Error('网络异常（示例）'))
      .mockResolvedValueOnce({ implant: false });
    const { isEnabled } = useFeature();
    await reloadFeatureSwitches();
    await flushPromises();

    await reloadFeatureSwitches();
    expect(isEnabled('implant')).toBe(true);

    useFeature();
    await flushPromises();
    expect(authApi.getFeatureSwitchesApi).toHaveBeenCalledTimes(3);
    expect(isEnabled('implant')).toBe(false);
  });
});
