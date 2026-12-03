import { describe, expect, it } from 'vitest';

import {
  TENANT_ROLE_SCOPE_OPTIONS,
  tenantFieldPolicyText,
  tenantRoleScopeTypeText,
} from './tenant-role';

describe('e07-T06 数据范围选项（PLT-PERM-007 七种平台口径）', () => {
  it('只含七种平台口径；研究项目类型不再提供勾选（ADR 0010）', () => {
    expect(TENANT_ROLE_SCOPE_OPTIONS.map((option) => option.type)).toEqual([
      'ALL',
      'WARD',
      'RESPONSIBLE_DEPT',
      'RESPONSIBLE_PATIENT',
      'DEPT',
      'SELF',
      'CUSTOM_DEPT',
    ]);
  });

  it('只有自定义科室需要勾选科室清单', () => {
    expect(
      TENANT_ROLE_SCOPE_OPTIONS.filter((option) => option.requiresDeptIds).map(
        (option) => option.type,
      ),
    ).toEqual(['CUSTOM_DEPT']);
  });

  it('历史角色上残留的研究项目类型显示为已停用', () => {
    expect(tenantRoleScopeTypeText('RESEARCH_PROJECT')).toBe(
      '研究项目（已停用）',
    );
  });
});

describe('e07-T06 字段策略文案（PLT-PERM-009）', () => {
  it('三种策略与未覆盖态的文案', () => {
    expect(tenantFieldPolicyText('VISIBLE')).toBe('可见');
    expect(tenantFieldPolicyText('MASKED')).toBe('脱敏');
    expect(tenantFieldPolicyText('HIDDEN')).toBe('隐藏');
  });
});
