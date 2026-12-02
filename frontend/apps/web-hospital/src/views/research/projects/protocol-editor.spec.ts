import type {
  ResearchProtocolOptions,
  ResearchProtocolPreview,
} from '@crdp/api';

import { flushPromises, mount } from '@vue/test-utils';

import { Button, Select } from 'ant-design-vue';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { formKey } from './logic';
import ProtocolEditor from './protocol-editor.vue';

const api = vi.hoisted(() => ({
  create: vi.fn(),
  options: vi.fn(),
  preview: vi.fn(),
  publish: vi.fn(),
  save: vi.fn(),
}));
vi.mock('#/api/core/research', () => ({
  createResearchProtocol: api.create,
  fetchResearchProtocolOptions: api.options,
  previewResearchProtocol: api.preview,
  publishResearchProtocol: api.publish,
  saveResearchProtocol: api.save,
}));

const base = { formCode: 'BASE', formVersion: 2 };
const visit = { formCode: 'FOLLOWUP', formVersion: 3 };
const fixture: ResearchProtocolOptions = {
  forms: [
    { ...base, name: '基线表单（示例）', usage: 'BASELINE' },
    { ...visit, name: '随访表单（示例）', usage: 'FOLLOWUP' },
  ],
  nodes: [
    {
      groupName: '子计划（示例）',
      id: '31',
      name: '采集节点（示例）',
      planId: '11',
      taskType: 'FORM',
    },
    {
      groupName: '子计划（示例）',
      id: '32',
      name: '提醒节点（示例）',
      planId: '11',
      taskType: 'REMINDER',
    },
    {
      groupName: null,
      id: '33',
      name: '新采集节点（示例）',
      planId: '12',
      taskType: 'FORM',
    },
  ],
  plans: [
    {
      code: 'PLAN',
      id: '11',
      name: '随访计划一（示例）',
      status: 'PUBLISHED',
      version: 1,
    },
    {
      code: 'PLAN_NEW',
      id: '12',
      name: '随访计划二（示例）',
      status: 'PUBLISHED',
      version: 2,
    },
  ],
};

function preview(version = 1, bound = true): ResearchProtocolPreview {
  return {
    nodes: fixture.nodes.filter((node) => node.planId === '11'),
    plan: fixture.plans[0] ?? null,
    protocol: {
      baseline: base,
      id: '41',
      nodes: bound ? [{ form: visit, nodeId: '31' }] : [],
      planId: '11',
      projectId: '21',
      status: 'DRAFT',
      version,
    },
  };
}

const mounts: Array<{ unmount: () => void }> = [];
type Action = InstanceType<typeof ProtocolEditor>['$props']['action'];

function mountEditor(action: Action) {
  const wrapper = mount(ProtocolEditor, {
    attachTo: document.body,
    props: { action, projectId: '21' },
  });
  mounts.push(wrapper);
  return wrapper;
}

async function click(wrapper: ReturnType<typeof mountEditor>, title: string) {
  const button = wrapper
    .findAllComponents(Button)
    .find((current) => current.text() === title);
  if (!button) throw new Error(`未找到按钮：${title}`);
  await button.trigger('click');
  await flushPromises();
}

beforeEach(() => {
  vi.resetAllMocks();
  api.options.mockResolvedValue(fixture);
});

afterEach(() => {
  mounts.splice(0).forEach((wrapper) => wrapper.unmount());
  document.body.innerHTML = '';
});

describe('科研方案编辑', () => {
  it('只允许采集节点绑定表单，更换计划清除旧绑定，允许暂存未配齐的草稿', async () => {
    api.create.mockResolvedValue({});
    const wrapper = mountEditor({ mode: 'create' });
    await flushPromises();
    const [baseline, plan] = wrapper.findAllComponents(Select);
    baseline?.vm.$emit('change', formKey(base));
    plan?.vm.$emit('change', '11');
    await flushPromises();
    expect(wrapper.text()).toContain('无需表单');
    expect(wrapper.findAllComponents(Select)).toHaveLength(3);
    wrapper.findAllComponents(Select)[2]?.vm.$emit('change', formKey(visit));
    await flushPromises();
    plan?.vm.$emit('change', '12');
    await flushPromises();
    expect(wrapper.text()).toContain('缺少采集表单的节点：新采集节点（示例）');
    await click(wrapper, '保存草稿');
    expect(api.create).toHaveBeenCalledWith('21', {
      baseline: base,
      baseVersion: 0,
      nodes: [],
      planId: '12',
    });
  });

  it('保存冲突后等待明确选择，覆盖使用服务器版本号', async () => {
    api.preview
      .mockResolvedValueOnce(preview())
      .mockResolvedValueOnce(preview(2));
    api.save.mockRejectedValueOnce({ code: 40_900 }).mockResolvedValueOnce({});
    const wrapper = mountEditor({ id: '41', mode: 'edit' });
    await flushPromises();
    await click(wrapper, '保存草稿');
    expect(api.preview).toHaveBeenCalledTimes(2);
    expect(api.save).toHaveBeenCalledTimes(1);
    expect(wrapper.text()).toContain('方案草稿已被修改');
    await click(wrapper, '保留我的并覆盖');
    expect(api.save).toHaveBeenLastCalledWith('21', '41', {
      baseline: base,
      baseVersion: 2,
      nodes: [{ form: visit, nodeId: '31' }],
      planId: '11',
    });
  });

  it('发布前定位缺少绑定的节点，锁定已发布方案', async () => {
    api.preview.mockResolvedValueOnce(preview(1, false));
    const incomplete = mountEditor({ id: '41', mode: 'publish' });
    await flushPromises();
    expect(incomplete.text()).toContain('采集节点（示例）');
    expect(
      incomplete
        .findAllComponents(Button)
        .find((button) => button.text() === '确认发布')
        ?.props('disabled'),
    ).toBe(true);
    const latest = preview(2);
    api.preview.mockResolvedValueOnce({
      ...latest,
      protocol: { ...latest.protocol, status: 'PUBLISHED' },
    });
    const published = mountEditor({ id: '41', mode: 'edit' });
    await flushPromises();
    expect(published.text()).toContain('已发布');
    expect(published.findAllComponents(Select)).toHaveLength(0);
    expect(published.text()).not.toContain('保存草稿');
  });
});
