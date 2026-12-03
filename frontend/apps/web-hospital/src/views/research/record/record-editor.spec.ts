import type { ResearchRecordDetail } from '@crdp/api';

import { flushPromises, mount } from '@vue/test-utils';

import { afterEach, expect, it, vi } from 'vitest';

import RecordEditor from './record-editor.vue';

const api = vi.hoisted(() => ({
  fetch: vi.fn(),
  save: vi.fn(),
  submit: vi.fn(),
}));
vi.mock('#/api/core/research', () => ({
  fetchResearchRecord: api.fetch,
  saveResearchRecord: api.save,
  submitResearchRecord: api.submit,
}));
// RS-16：前次对比经 mock；「报告与附件」分段另有自己的组件与接口，这里只验证接入
const contact = vi.hoisted(() => ({ comparison: vi.fn() }));
vi.mock('#/api/core/research-contact', () => ({
  fetchResearchComparison: contact.comparison,
}));
vi.mock('./research-reports.vue', () => ({
  default: {
    props: ['active', 'enrollmentId', 'locationText', 'submitted'],
    template:
      '<section data-testid="research-reports">{{ locationText }}|{{ submitted ? "已提交" : "草稿" }}|{{ active ? "在组" : "已退出" }}</section>',
  },
}));
vi.mock('#/reference/use-permission', () => ({
  usePermission: () => ({ hasPermission: () => true }),
}));
vi.mock('#/store', () => ({ useTenantViewStore: () => ({ active: false }) }));
vi.mock('@vben/stores', () => ({
  useUserStore: () => ({ userInfo: { tenantCode: 'demoa', userId: '11' } }),
}));
vi.mock('@vben/common-ui', () => ({
  Page: { template: '<main><slot /></main>' },
}));
vi.mock('vue-router', () => ({
  onBeforeRouteLeave: vi.fn(),
  useRoute: () => ({ name: 'ResearchRecordForm', params: {} }),
  useRouter: () => ({ push: vi.fn() }),
}));

vi.mock('@crdp/form-engine', async (importOriginal) => {
  const original = await importOriginal<typeof import('@crdp/form-engine')>();
  const { defineComponent, h } = await import('vue');
  return {
    ...original,
    FormRenderer: defineComponent({
      props: { modelValue: { required: true, type: Object } },
      emits: ['field-blur', 'update:modelValue'],
      setup(props, { emit, expose }) {
        expose({ validate: async () => ({ ok: true }) });
        return () =>
          h('input', {
            'data-testid': 'answer',
            onBlur: () => emit('field-blur'),
            onInput: (event: Event) => {
              const target = event.target as HTMLInputElement;
              emit('update:modelValue', { answer: target.value });
            },
            value: props.modelValue.answer,
          });
      },
    }),
  };
});

function detail(
  enrollment: string,
  record: string,
  answer = '',
  submitted = false,
): ResearchRecordDetail {
  return {
    active: true,
    data: { answer },
    projectName: `研究项目 ${enrollment}（示例）`,
    record: {
      formCode: `FOLLOWUP-${enrollment}`,
      formVersion: 1,
      id: record,
      nodeName: '随访节点（示例）',
      source: 'TASK',
      status: submitted ? 'SUBMITTED' : 'DRAFT',
      taskId: '51',
      updatedAt: '',
      version: 0,
      visitDate: null,
    },
    schema: {
      categories: [
        {
          fields: [
            {
              code: 'answer',
              key: 'answer',
              label: '答案（示例）',
              required: false,
              sensitive: false,
              storage: 'json',
              type: 'text',
            },
          ],
          key: 'visit',
          label: '随访（示例）',
          order: 1,
        },
      ],
      code: `FOLLOWUP-${enrollment}`,
      name: '随访表单（示例）',
      rules: [],
      usage: 'FOLLOWUP',
      version: 1,
    },
  };
}

const mounts: Array<{ unmount: () => void }> = [];
function editor(enrollmentId: string, recordId: string) {
  const wrapper = mount(RecordEditor, {
    attachTo: document.body,
    props: { enrollmentId, patientId: '11', recordId },
  });
  mounts.push(wrapper);
  return wrapper;
}

afterEach(() => {
  mounts.splice(0).forEach((wrapper) => wrapper.unmount());
  document.body.innerHTML = '';
  vi.resetAllMocks();
});

it('两个研究可提交不同答案，各自使用固定的入组和记录', async () => {
  api.fetch.mockImplementation((_patient, enrollment, record) =>
    Promise.resolve(detail(enrollment, record)),
  );
  api.submit.mockImplementation((_patient, enrollment, record, command) =>
    Promise.resolve({
      record: detail(enrollment, record, command.data.answer, true).record,
      warnings: [],
    }),
  );
  const first = editor('21', '31');
  const second = editor('22', '32');
  await flushPromises();
  await first.get('[data-testid=answer]').setValue('甲研究答案（示例）');
  await second.get('[data-testid=answer]').setValue('乙研究答案（示例）');
  for (const wrapper of [first, second]) {
    const button = wrapper
      .findAll('button')
      .find((item) => item.text() === '提交随访');
    if (!button) throw new Error('录入页应显示提交操作');
    await button.trigger('click');
    await flushPromises();
  }
  expect(api.submit).toHaveBeenNthCalledWith(
    1,
    '11',
    '21',
    '31',
    expect.objectContaining({ data: { answer: '甲研究答案（示例）' } }),
  );
  expect(api.submit).toHaveBeenNthCalledWith(
    2,
    '11',
    '22',
    '32',
    expect.objectContaining({ data: { answer: '乙研究答案（示例）' } }),
  );
});

it('权限失效后清空记录标题和表单', async () => {
  api.fetch.mockResolvedValue(detail('23', '33', '暂存答案（示例）'));
  api.save.mockRejectedValue({
    code: 40_400,
    message: '研究入组或记录不存在或不可访问',
  });
  const wrapper = editor('23', '33');
  await flushPromises();
  await wrapper.get('[data-testid=answer]').setValue('未保存答案（示例）');
  const save = wrapper
    .findAll('button')
    .find((button) => button.text() === '暂存草稿');
  if (!save) throw new Error('录入页应显示暂存操作');
  await save.trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('研究记录不可访问');
  expect(wrapper.text()).not.toContain('研究项目 23');
  expect(wrapper.find('[data-testid=answer]').exists()).toBe(false);
});

it('恢复草稿只应用于原入组和记录', async () => {
  api.fetch.mockImplementation((_patient, enrollment, record) =>
    Promise.resolve(detail(enrollment, record)),
  );
  const original = editor('24', '34');
  await flushPromises();
  await original.get('[data-testid=answer]').setValue('本机答案（示例）');
  await original.get('input[type=date]').setValue('2024-01-01');
  await original.get('input[type=date]').trigger('blur');
  await flushPromises();
  original.unmount();
  const index = mounts.indexOf(original);
  if (index !== -1) mounts.splice(index, 1);

  const other = editor('25', '34');
  await flushPromises();
  expect(
    (other.get('[data-testid=answer]').element as HTMLInputElement).value,
  ).toBe('');

  const reopened = editor('24', '34');
  await flushPromises();
  await vi.waitFor(() => {
    const confirm = [
      ...document.querySelectorAll<HTMLButtonElement>(
        '.ant-modal-confirm-btns button',
      ),
    ].find((button) => button.textContent?.trim() === '恢复草稿');
    if (!confirm) throw new Error('应提示恢复原入组草稿');
    confirm.click();
  });
  await flushPromises();
  expect(
    (reopened.get('[data-testid=answer]').element as HTMLInputElement).value,
  ).toBe('本机答案（示例）');
  expect(
    (reopened.get('input[type=date]').element as HTMLInputElement).value,
  ).toBe('2024-01-01');
  expect(
    (other.get('[data-testid=answer]').element as HTMLInputElement).value,
  ).toBe('');
});

it('前次对比只取同一研究的前次访视，没有前次记录时显示首次采集', async () => {
  const rule = {
    categoryKey: 'visit',
    enabled: true,
    formCode: 'FOLLOWUP-26',
    id: 1,
    message: '与上次相比变化明显（示例）',
    name: '答案变化（示例）',
    params: {},
    ruleCode: 'ANSWER_CHANGE',
    ruleType: 'CHANGE_ABS',
    ruleTypeLabel: '变化值',
    targetField: 'answer',
  };
  contact.comparison.mockResolvedValue({ previous: null, rules: [rule] });
  api.fetch.mockResolvedValue(detail('26', '36'));
  const wrapper = editor('26', '36');
  await flushPromises();
  expect(contact.comparison).toHaveBeenCalledWith('11', '26', '36');
  expect(wrapper.get('[data-testid=research-comparison-text]').text()).toBe(
    '首次采集',
  );
  expect(wrapper.get('[data-testid=research-reports]').text()).toMatch(
    /^随访节点（示例） · \d{4}-\d{2}-\d{2}\|草稿\|在组$/,
  );
});

it('有前次随访时显示上次随访日期，前次是研究基线时显示研究基线', async () => {
  contact.comparison.mockResolvedValue({
    previous: {
      kind: 'FOLLOWUP',
      recordId: '35',
      source: 'TASK',
      values: { answer: '上次答案（示例）' },
      visitDate: '2026-05-01',
    },
    rules: [
      {
        categoryKey: 'visit',
        enabled: true,
        formCode: 'FOLLOWUP-27',
        id: 1,
        message: '（示例）',
        name: '（示例）',
        params: {},
        ruleCode: 'ANSWER_CHANGE',
        ruleType: 'CHANGE_ABS',
        ruleTypeLabel: '变化值',
        targetField: 'answer',
      },
    ],
  });
  api.fetch.mockResolvedValue(detail('27', '37', '', true));
  const wrapper = editor('27', '37');
  await flushPromises();
  expect(wrapper.get('[data-testid=research-comparison-text]').text()).toBe(
    '上次随访 2026-05-01',
  );
  expect(wrapper.get('[data-testid=research-reports]').text()).toMatch(
    /^随访节点（示例） · \d{4}-\d{2}-\d{2}\|已提交\|在组$/,
  );
});

it('没有启用对比规则时不显示对比口径', async () => {
  contact.comparison.mockResolvedValue({ previous: null, rules: [] });
  api.fetch.mockResolvedValue(detail('28', '38'));
  const wrapper = editor('28', '38');
  await flushPromises();
  expect(wrapper.find('[data-testid=research-comparison-text]').exists()).toBe(
    false,
  );
});

it('对照录入写入草稿后重新加载记录，表单换成服务端数据', async () => {
  contact.comparison.mockResolvedValue({ previous: null, rules: [] });
  api.fetch.mockResolvedValue(detail('29', '39', '映射写入的答案（示例）'));
  const wrapper = editor('29', '39');
  await flushPromises();
  expect(api.fetch).toHaveBeenCalledTimes(1);
  wrapper.findComponent('[data-testid=research-reports]').vm.$emit('mapped');
  await flushPromises();
  expect(api.fetch).toHaveBeenCalledTimes(2);
  expect(
    (wrapper.get('[data-testid=answer]').element as HTMLInputElement).value,
  ).toBe('映射写入的答案（示例）');
});
