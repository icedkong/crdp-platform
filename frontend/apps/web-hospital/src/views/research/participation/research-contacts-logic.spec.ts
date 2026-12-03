import type { ResearchContactView } from '@crdp/api';

import { afterEach, describe, expect, it, vi } from 'vitest';

import {
  canEditResearchContacts,
  emptyResearchContactForm,
  localDateTime,
  researchContactError,
  researchContactFormError,
  researchContactFormOf,
  researchContactPayload,
  researchContactTaskText,
  withOffset,
} from './research-contacts-logic';

const row: ResearchContactView = {
  contactTime: '2026-12-03T09:30:00+08:00',
  createdBy: '7',
  id: '11',
  method: 'WECHAT',
  nextContactTime: null,
  note: '已联系（示例）',
  result: 'FAMILY',
  taskId: '3',
  updatedAt: '2026-12-03T09:31:00+08:00',
  version: 2,
};

describe('research-contacts-logic（RS-16 研究联系记录）', () => {
  afterEach(() => vi.useRealTimers());

  it('写入只在入组在组且具备编辑权限时可用', () => {
    expect(canEditResearchContacts('ACTIVE', true)).toBe(true);
    expect(canEditResearchContacts('EXITED', true)).toBe(false);
    expect(canEditResearchContacts('ACTIVE', false)).toBe(false);
  });

  it('新建载荷：空的联系时间不传、备注去空白、未关联任务传 null', () => {
    const form = emptyResearchContactForm();
    form.note = '  ';
    expect(researchContactPayload(form)).toEqual({
      method: 'PHONE',
      nextContactTime: null,
      note: null,
      result: 'REACHED',
      taskId: null,
    });
  });

  it('填写了联系时间才随新建请求带出，并补上时区', () => {
    const form = emptyResearchContactForm();
    form.contactTime = '2026-12-03T09:00:00';
    const payload = researchContactPayload(form);
    expect(payload.contactTime).toBe(withOffset('2026-12-03T09:00:00'));
    expect(payload.contactTime).toMatch(/^2026-12-03T09:00:00[+-]\d{2}:\d{2}$/);
    expect(payload.baseVersion).toBeUndefined();
  });

  it('编辑载荷带 baseVersion、不带联系时间（服务端保留原时间）', () => {
    const payload = researchContactPayload(researchContactFormOf(row), 2);
    expect(payload.baseVersion).toBe(2);
    expect(payload.contactTime).toBeUndefined();
    expect(payload.method).toBe('WECHAT');
    expect(payload.taskId).toBe('3');
  });

  it('下次联系时间不晚于现在时给出错误', () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-03T10:00:00'));
    const form = emptyResearchContactForm();
    form.nextContactTime = '2026-12-03T09:59:00';
    expect(researchContactFormError(form)).toBe('下次联系时间须晚于现在');
    form.nextContactTime = '2026-12-04T09:59:00';
    expect(researchContactFormError(form)).toBeNull();
  });

  it('方式和结果必填', () => {
    const form = emptyResearchContactForm();
    form.method = undefined as unknown as 'PHONE';
    expect(researchContactFormError(form)).toBe('请选择联系方式和结果');
  });

  it('越范围的 ID 统一提示不存在或无权访问，不区分两种情况', () => {
    expect(researchContactError(40_400, '研究联系记录不存在或不可访问')).toBe(
      '联系记录不存在或无权访问',
    );
    expect(researchContactError(40_900, '版本冲突')).toBe(
      '联系记录已被更新，请重新打开',
    );
    expect(researchContactError(40_901, '本次研究入组已结束')).toBe(
      '本次研究入组已结束',
    );
  });

  it('关联任务显示节点与计划日期', () => {
    expect(
      researchContactTaskText({
        nodeName: '1 年随访',
        planDate: '2027-06-01',
      } as never),
    ).toBe('1 年随访 · 2027-06-01');
    expect(researchContactTaskText(null)).toBe('—');
  });

  it('本地时间文本与带时区文本的转换', () => {
    expect(localDateTime('2026-12-03T09:30:00+08:00')).toBe(
      '2026-12-03T09:30:00',
    );
    expect(localDateTime(null)).toBeNull();
    expect(withOffset('')).toBeNull();
    expect(withOffset('not a date')).toBeNull();
  });
});
