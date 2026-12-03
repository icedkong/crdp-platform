import { flushPromises, mount } from '@vue/test-utils';

import { Modal } from 'ant-design-vue';
import { expect, it, vi } from 'vitest';

import ProjectMembers from './project-members.vue';

const api = vi.hoisted(() => ({
  detail: vi.fn(),
  list: vi.fn(),
  remove: vi.fn(),
}));

vi.mock('#/api/core/research', () => ({
  addResearchMember: vi.fn(),
  fetchResearchProject: api.detail,
  listResearchMembers: api.list,
  removeResearchMember: api.remove,
}));
vi.mock('#/api/core/user', () => ({ userOptions: vi.fn() }));

it('成员移除冲突后刷新成员与项目版本，重新确认才发送新请求', async () => {
  const project = {
    code: 'RS-DEMO',
    id: '21',
    leadUserId: '11',
    name: '研究项目（示例）',
    version: 1,
  };
  const leader = { displayName: '负责人（示例）', role: 'LEAD', userId: '11' };
  const member = {
    displayName: '研究成员（示例）',
    role: 'MEMBER',
    userId: '12',
  };
  api.list
    .mockResolvedValueOnce({ items: [leader, member], total: 2 })
    .mockResolvedValueOnce({ items: [leader, member], total: 2 })
    .mockResolvedValueOnce({ items: [leader], total: 1 });
  api.detail.mockResolvedValueOnce({ ...project, version: 2 });
  api.remove
    .mockRejectedValueOnce({ code: 40_900 })
    .mockResolvedValueOnce({ ...project, version: 3 });
  const wrapper = mount(ProjectMembers, {
    attachTo: document.body,
    props: { project },
  });
  const remove = () =>
    wrapper.get('tbody tr:last-child button').trigger('click');
  try {
    await flushPromises();
    expect(wrapper.get('tbody tr:first-child').find('button').exists()).toBe(
      false,
    );
    await remove();
    wrapper.getComponent(Modal).vm.$emit('ok');
    await flushPromises();
    expect(wrapper.text()).toContain('成员列表已发生变化');
    expect(api.list).toHaveBeenCalledTimes(2);
    expect(api.remove).toHaveBeenCalledTimes(1);
    await remove();
    wrapper.getComponent(Modal).vm.$emit('ok');
    await flushPromises();
    expect(api.remove).toHaveBeenNthCalledWith(1, '21', '12', 1);
    expect(api.remove).toHaveBeenNthCalledWith(2, '21', '12', 2);
    expect(wrapper.text()).not.toContain('研究成员（示例）');
  } finally {
    wrapper.unmount();
    document.body.innerHTML = '';
  }
});
