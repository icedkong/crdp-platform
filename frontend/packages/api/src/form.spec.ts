import type { FormFieldDef } from './form';

import { describe, expect, it } from 'vitest';

import {
  CREATABLE_FIELD_TYPES,
  fieldDictStatusText,
  fieldHasNumericMetadata,
  fieldRangeText,
  fieldStorageText,
  formAcceptsNewFields,
  formFieldTypeText,
  formUsageText,
  indexSchemaFields,
  isOptionFieldType,
  isValidFieldRange,
  matchFieldKeyword,
  schemaOptionLabel,
} from './form';

/** E11-T01 / A-FLD-002：显示名与编码分离的展示与筛选逻辑。 */
describe('e11-t01 字段字典类型与助手', () => {
  it('状态与类型文案：启停、派生只读、加密列', () => {
    expect(fieldDictStatusText('ENABLED')).toBe('启用');
    expect(fieldDictStatusText('DISABLED')).toBe('已停用');
    expect(formFieldTypeText('radio')).toBe('单选');
    expect(formFieldTypeText('derived')).toBe('派生（自动计算）');
    expect(fieldStorageText('encrypted')).toBe('加密列（敏感，不进 JSON）');
    expect(formUsageText('BASELINE')).toBe('基线');
  });

  it('选项型字段判定：下拉 / 单选 / 多选可维护选项，是否类与文本类不可', () => {
    expect(isOptionFieldType('select')).toBe(true);
    expect(isOptionFieldType('radio')).toBe(true);
    expect(isOptionFieldType('multiselect')).toBe(true);
    expect(isOptionFieldType('boolean')).toBe(false);
    expect(isOptionFieldType('text')).toBe(false);
    expect(isOptionFieldType('number')).toBe(false);
  });

  it('范围展示：区间、单端、空', () => {
    expect(fieldRangeText({ max: 210, min: 130 })).toBe('130–210');
    expect(fieldRangeText({ min: 0 })).toBe('≥ 0');
    expect(fieldRangeText({ max: 250 })).toBe('≤ 250');
    expect(fieldRangeText(null)).toBe('');
    expect(fieldRangeText({ max: null, min: null })).toBe('');
  });

  it('范围校验：min ≤ max 才合法', () => {
    expect(isValidFieldRange({ max: 210, min: 130 })).toBe(true);
    expect(isValidFieldRange({ max: 130, min: 210 })).toBe(false);
    expect(isValidFieldRange(null)).toBe(true);
    expect(isValidFieldRange({ min: 1 })).toBe(true);
  });

  it('搜索命中显示名 / 字段编码 / 稳定键，大小写不敏感', () => {
    const smoking = { code: 'smoking_history', key: 'f010', label: '吸烟史' };
    expect(matchFieldKeyword(smoking, '吸烟')).toBe(true);
    expect(matchFieldKeyword(smoking, 'SMOKING')).toBe(true);
    expect(matchFieldKeyword(smoking, 'f010')).toBe(true);
    expect(matchFieldKeyword(smoking, ' ')).toBe(true);
    expect(matchFieldKeyword(smoking, '体重')).toBe(false);
  });
});

/** 示例模板（后端种子 A_BASELINE v1 的子集，全部虚构）。 */
const schema: FormSchema = {
  categories: [
    {
      fields: [
        {
          code: 'smoking_history',
          key: 'f010',
          label: '吸烟史',
          optionSet: [
            { code: 0, label: '否' },
            { code: 1, label: '是' },
          ],
          required: true,
          sensitive: false,
          storage: 'json',
          type: 'radio',
        },
        {
          code: 'height_cm',
          decimals: 1,
          hardRange: { max: 250, min: 50 },
          key: 'f011',
          label: '身高',
          required: false,
          sensitive: false,
          softRange: { max: 210, min: 130 },
          storage: 'json',
          type: 'number',
          unit: 'cm',
        },
      ],
      key: 'basic_info',
      label: '病例基本信息',
      order: 10,
    },
  ],
  code: 'A_BASELINE',
  name: '基线档案（示例）',
  rules: [],
  usage: 'BASELINE',
  version: 1,
};

/** E11-T02 / A-NFR-002、C-NFR-002：FormSchema 按版本读取与字段索引。 */
describe('e11-t02 FormSchema 类型与助手', () => {
  it('字段索引：稳定键 → 字段定义（渲染器按记录 data 的键取）', () => {
    const index = indexSchemaFields(schema);
    expect(index.size).toBe(2);
    expect(index.get('f010')?.label).toBe('吸烟史');
    expect(index.get('f011')?.hardRange).toEqual({ max: 250, min: 50 });
    expect(index.get('f999')).toBeUndefined();
  });

  it('选项显示名：按编码取显示名，空值与未知编码有兜底（A-FLD-002）', () => {
    const smoking = indexSchemaFields(schema).get('f010');
    expect(smoking).toBeDefined();
    if (!smoking) return;
    expect(schemaOptionLabel(smoking, 0)).toBe('否');
    expect(schemaOptionLabel(smoking, 1)).toBe('是');
    expect(schemaOptionLabel(smoking, 9)).toBe('9');
    expect(schemaOptionLabel(smoking, null)).toBe('—');
  });
});

/** RS-28：界面新建字段的类型范围，以及表单能不能新建（值要有地方保存）。 */
describe('rs-28 新建字段的类型与表单判定', () => {
  it('可新建的类型不含派生；只有数值带单位 / 小数位 / 范围', () => {
    expect(CREATABLE_FIELD_TYPES).not.toContain('derived');
    expect(CREATABLE_FIELD_TYPES).toEqual(
      expect.arrayContaining(['number', 'text', 'select', 'boolean']),
    );
    expect(
      CREATABLE_FIELD_TYPES.every((type) => formFieldTypeText(type) !== '—'),
    ).toBe(true);
    expect(fieldHasNumericMetadata('number')).toBe(true);
    expect(fieldHasNumericMetadata('pair_number')).toBe(false);
    expect(fieldHasNumericMetadata('text')).toBe(false);
  });

  it('表单里有一个 JSON 存储的字段就能新建；全是实体列 / 加密列或没有字段时不能', () => {
    const base: FormFieldDef = {
      categoryKey: 'basic',
      categoryLabel: '基本信息',
      code: 'example',
      formCode: 'PT_REG_A',
      formName: '登记信息（示例）',
      key: 'example',
      label: '示例字段（示例）',
      required: false,
      sensitive: false,
      status: 'ENABLED',
      storage: 'column',
      type: 'text',
    };
    expect(
      formAcceptsNewFields([base, { ...base, key: 'b', storage: 'json' }]),
    ).toBe(true);
    expect(formAcceptsNewFields([base])).toBe(false);
    expect(formAcceptsNewFields([{ ...base, storage: 'encrypted' }])).toBe(
      false,
    );
    expect(formAcceptsNewFields([])).toBe(false);
  });
});
