import type { TenantFeatureSwitch } from '@crdp/api';

import { createApp, nextTick } from 'vue';

import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import FeaturesTab from './features-tab.vue';

const api = vi.hoisted(() => ({
  listTenantFeatures: vi.fn(),
  switchTenantFeature: vi.fn(),
}));
vi.mock('#/api/core/tenant-feature', () => api);

vi.mock('ant-design-vue', async (importOriginal) => {
  const actual = await importOriginal<typeof import('ant-design-vue')>();
  return { ...actual, message: { ...actual.message, success: vi.fn() } };
});

// 数据全部虚构
function feature(
  code: string,
  name: string,
  patch: Partial<TenantFeatureSwitch> = {},
): TenantFeatureSwitch {
  return {
    blockedBy: [],
    defaultEnabled: false,
    dependsOn: [],
    dependenciesMet: true,
    description: `${name}说明（示例）`,
    enabled: false,
    featureCode: code,
    modifiable: true,
    moduleCode: 'followup',
    moduleOpen: true,
    moduleName: '随访',
    name,
    ...patch,
  };
}

const CATALOG = [
  feature('report', '报告单与资料', { enabled: true }),
  feature('implant', '植入记录'),
  feature('eri_cycle', 'ERI 循环', {
    dependsOn: ['implant'],
    dependenciesMet: false,
    modifiable: false,
  }),
];

const VIEW = {
  code: 'demob',
  features: CATALOG,
  name: '示例医院',
  tenantId: 2,
  tenantStatus: 'ENABLED',
};

// 平台端没有 @vue/test-utils：直接用 createApp 挂到文档上，按 DOM 断言
let app: null | ReturnType<typeof createApp> = null;

beforeEach(() => {
  api.listTenantFeatures.mockReset();
  api.switchTenantFeature.mockReset();
  api.listTenantFeatures.mockResolvedValue(VIEW);
});

afterEach(() => {
  app?.unmount();
  app = null;
  document.body.innerHTML = '';
});

/** 等待已排队的请求与渲染落定。 */
async function settle() {
  for (let round = 0; round < 3; round++) {
    await new Promise((resolve) => setTimeout(resolve, 0));
    await nextTick();
  }
}

async function mountTab(): Promise<HTMLElement> {
  const host = document.createElement('div');
  document.body.append(host);
  app = createApp(FeaturesTab, { tenantId: 2 });
  app.mount(host);
  await settle();
  return host;
}

function switches(): HTMLButtonElement[] {
  return [
    ...document.body.querySelectorAll<HTMLButtonElement>(
      '[data-testid="feature-switch"]',
    ),
  ];
}

function click(button: HTMLElement | null | undefined, what: string) {
  expect(button, `应存在「${what}」`).toBeTruthy();
  (button as HTMLElement).dispatchEvent(
    new MouseEvent('click', { bubbles: true }),
  );
}

function modalText(): string {
  return document.body.querySelector('.ant-modal')?.textContent ?? '';
}

async function confirm(reason = '') {
  const textarea = document.body.querySelector<HTMLTextAreaElement>(
    '.ant-modal textarea',
  );
  expect(textarea, '确认框应有原因输入框').toBeTruthy();
  (textarea as HTMLTextAreaElement).value = reason;
  (textarea as HTMLTextAreaElement).dispatchEvent(new Event('input'));
  await settle();
  click(
    [
      ...document.body.querySelectorAll<HTMLButtonElement>(
        '.ant-modal-footer button',
      ),
    ].find((item) => labelOf(item) !== '取消'),
    '确认',
  );
  await settle();
}

/** antd 会在两个汉字的按钮文案中间插入空格（「取 消」），比较前去掉。 */
function labelOf(button: HTMLElement): string {
  return (button.textContent ?? '').replaceAll(' ', '');
}

describe('rs-27 租户详情 · 功能开关页签', () => {
  it('列出平台登记的开关；依赖未满足的行置灰并提示', async () => {
    const host = await mountTab();

    expect(api.listTenantFeatures).toHaveBeenCalledWith(2);
    const text = host.textContent ?? '';
    expect(text).toContain('植入记录');
    expect(text).toContain('eri_cycle');
    expect(text).toContain('须先开通：植入记录');
    expect(text).toContain('依赖：植入记录');
    expect(switches()).toHaveLength(3);
    expect(switches()[0]?.className).toContain('ant-switch-checked');
    expect(switches()[1]?.disabled).toBe(false);
    expect(switches()[2]?.disabled).toBe(true);
  });

  it('点开关先弹确认框，确认后按载荷提交并刷新列表', async () => {
    api.switchTenantFeature.mockResolvedValue({ ...CATALOG[1], enabled: true });
    const host = await mountTab();

    click(switches()[1], '植入记录开关');
    await settle();
    expect(document.body.querySelector('.ant-modal-title')?.textContent).toBe(
      '开通功能：植入记录',
    );
    expect(modalText()).toContain('医院端的对应入口在用户下一次刷新权限后出现');
    expect(api.switchTenantFeature).not.toHaveBeenCalled();

    await confirm('  合同约定开通（示例） ');
    expect(api.switchTenantFeature).toHaveBeenCalledWith(2, 'implant', {
      enabled: true,
      reason: '合同约定开通（示例）',
    });
    expect(api.listTenantFeatures).toHaveBeenCalledTimes(2);
    const { message } = await import('ant-design-vue');
    expect(message.success).toHaveBeenCalledWith('已开通：植入记录');
    expect(host.textContent ?? '').not.toContain('操作失败');
  });

  it('关闭不带原因：载荷只有 enabled；失败时框内显示后端说明并刷新列表', async () => {
    api.switchTenantFeature.mockRejectedValue(
      new Error('依赖校验失败：须先开通 植入记录（implant）'),
    );
    await mountTab();

    click(switches()[0], '报告单与资料开关');
    await settle();
    expect(document.body.querySelector('.ant-modal-title')?.textContent).toBe(
      '关闭功能：报告单与资料',
    );
    await confirm();
    expect(api.switchTenantFeature).toHaveBeenCalledWith(2, 'report', {
      enabled: false,
    });
    expect(api.listTenantFeatures).toHaveBeenCalledTimes(2);
    expect(modalText()).toContain(
      '操作失败：依赖校验失败：须先开通 植入记录（implant）',
    );
  });

  it('模块未开通：横幅提示，开关全部置灰', async () => {
    api.listTenantFeatures.mockResolvedValue({
      ...VIEW,
      features: CATALOG.map((item) => ({
        ...item,
        moduleOpen: false,
        modifiable: false,
      })),
    });
    const host = await mountTab();

    expect(host.textContent ?? '').toContain(
      '随访模块未开通，功能开关不可修改',
    );
    expect(switches().every((item) => item.disabled)).toBe(true);
  });

  it('加载失败显示重试', async () => {
    api.listTenantFeatures.mockRejectedValueOnce(new Error('网络异常（示例）'));
    const host = await mountTab();

    expect(host.textContent ?? '').toContain('加载失败：网络异常（示例）');
    click(
      [...host.querySelectorAll<HTMLElement>('button')].find(
        (item) => labelOf(item) === '重试',
      ),
      '重试',
    );
    await settle();
    expect(api.listTenantFeatures).toHaveBeenCalledTimes(2);
    expect(host.textContent ?? '').toContain('植入记录');
  });
});
