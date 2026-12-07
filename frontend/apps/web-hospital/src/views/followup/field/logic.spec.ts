import type { FormFieldDef } from '@crdp/api';

import type { FieldCreateModel } from './logic';

import { describe, expect, it } from 'vitest';

import {
  buildFieldCreateRequest,
  buildFieldUpdate,
  buildStatusToggleUpdate,
  categoryDefaultSortNo,
  fieldCreateSuccessText,
  isOptionField,
  newOptionCreateModel,
  nextOptionCode,
  publishConfirmText,
  publishSuccessText,
  statusActionText,
  summarizeFieldChange,
  toFieldCreateModel,
  toFieldEditModel,
  validateFieldCreateModel,
  validateFieldEditModel,
} from './logic';

/** A-FLD-002 的关键形态：吸烟史——显示名「吸烟史」、选项 0=否 / 1=是。 */
const smoking: FormFieldDef = {
  categoryKey: 'basic_info',
  categoryLabel: '病例基本信息',
  code: 'smoking_history',
  formCode: 'A_BASELINE',
  formName: '基线档案（示例）',
  key: 'f010',
  label: '吸烟史',
  options: [
    { code: 0, label: '否', sortNo: 10, status: 'ENABLED' },
    { code: 1, label: '是', sortNo: 20, status: 'ENABLED' },
  ],
  required: true,
  sensitive: false,
  status: 'ENABLED',
  storage: 'json',
  type: 'radio',
};

const height: FormFieldDef = {
  categoryKey: 'basic_info',
  categoryLabel: '病例基本信息',
  code: 'height_cm',
  decimals: 1,
  formCode: 'A_BASELINE',
  formName: '基线档案（示例）',
  hardRange: { max: 250, min: 50 },
  key: 'f011',
  label: '身高',
  options: null,
  required: false,
  sensitive: false,
  softRange: { max: 210, min: 130 },
  status: 'ENABLED',
  storage: 'json',
  type: 'number',
  unit: 'cm',
};

describe('e11-t01 字段字典页逻辑', () => {
  it('编辑模型只带可维护列：键与编码不上送、帮助与单位空串转 null', () => {
    const model = toFieldEditModel(smoking);
    model.label = '吸烟史（既往）';
    const request = buildFieldUpdate(model, true);
    expect(request).toEqual({
      helpText: null,
      label: '吸烟史（既往）',
      options: [
        { code: 0, label: '否', sortNo: 10, status: 'ENABLED' },
        { code: 1, label: '是', sortNo: 20, status: 'ENABLED' },
      ],
      required: true,
      softRange: null,
      status: 'ENABLED',
      unit: null,
    });
    expect(request).not.toHaveProperty('key');
    expect(request).not.toHaveProperty('code');
    expect(request).not.toHaveProperty('type');
  });

  it('软范围随编辑模型上送；非选项字段不带 options', () => {
    const model = toFieldEditModel(height);
    const request = buildFieldUpdate(model, false);
    expect(request.softRange).toEqual({ max: 210, min: 130 });
    expect(request.options).toBeUndefined();
    expect(request.unit).toBe('cm');
  });

  it('校验：显示名必填、软范围倒置、选项编码缺失 / 重复 / 显示名空全拦', () => {
    const model = toFieldEditModel(smoking);
    expect(validateFieldEditModel(model, true)).toEqual([]);

    model.label = ' ';
    expect(validateFieldEditModel(model, true)).toContain('显示名不能为空');

    const rangeModel = toFieldEditModel(height);
    rangeModel.softRangeMin = 210;
    rangeModel.softRangeMax = 130;
    expect(validateFieldEditModel(rangeModel, false)).toContain(
      '提示范围的最小值不能大于最大值',
    );

    const optionModel = toFieldEditModel(smoking);
    optionModel.options = [
      { code: null, label: '已戒烟（示例）', sortNo: 30, status: 'ENABLED' },
    ];
    expect(validateFieldEditModel(optionModel, true)).toContain(
      '新增选项必须填选项编码',
    );

    const duplicated = toFieldEditModel(smoking);
    duplicated.options = [
      { code: 1, label: '是', sortNo: 20, status: 'ENABLED' },
      { code: 1, label: '否', sortNo: 10, status: 'ENABLED' },
    ];
    expect(validateFieldEditModel(duplicated, true)).toContain(
      '选项编码重复：1',
    );

    const blankLabel = toFieldEditModel(smoking);
    blankLabel.options = [
      { code: 2, label: ' ', sortNo: 30, status: 'ENABLED' },
    ];
    expect(validateFieldEditModel(blankLabel, true)).toContain(
      '选项显示名不能为空',
    );
  });

  it('行内启停：请求体保持其余可维护列，只翻状态（字段可启停）', () => {
    const request = buildStatusToggleUpdate(smoking, 'DISABLED');
    expect(request.status).toBe('DISABLED');
    expect(request.label).toBe('吸烟史');
    expect(request.options).toHaveLength(2);
    expect(statusActionText('ENABLED')).toBe('停用');
    expect(statusActionText('DISABLED')).toBe('启用');
  });

  it('选项维护区只对带选项集的下拉 / 单选 / 多选开放', () => {
    expect(isOptionField(smoking)).toBe(true);
    expect(isOptionField(height)).toBe(false);
  });
});

describe('e11-t08 字段字典变更记录摘要（A-FLD-009、C-FLD-009）', () => {
  const before = JSON.stringify({
    label: '吸烟史',
    required: true,
    softRange: null,
    status: 'ENABLED',
    unit: null,
  });

  it('显示名与启停的变化逐项列出（前后值、操作人由表格列展示）', () => {
    const summary = summarizeFieldChange(
      before,
      JSON.stringify({
        label: '吸烟史（修订）',
        required: true,
        softRange: null,
        status: 'DISABLED',
        unit: null,
      }),
    );
    expect(summary).toContain('显示名「吸烟史」→「吸烟史（修订）」');
    expect(summary).toContain('字段停用');
  });

  it('软范围与必填变化点明；停用选项进「选项已调整」（C-FLD-009 停用不删除）', () => {
    const summary = summarizeFieldChange(
      before,
      JSON.stringify({
        label: '吸烟史',
        options: [
          { code: 0, label: '否', sortNo: 10, status: 'ENABLED' },
          { code: 1, label: '是', sortNo: 20, status: 'DISABLED' },
        ],
        required: false,
        softRange: { max: 210, min: 130 },
        status: 'ENABLED',
        unit: null,
      }),
    );
    expect(summary).toContain('提示范围「无」→「130–210」');
    expect(summary).toContain('改为选填');
    expect(summary).toContain('选项已调整');
  });

  it('无前值（新增配置）与快照缺失有兜底文案；无变化如实说', () => {
    expect(summarizeFieldChange(null, before)).toContain('显示名「吸烟史」');
    expect(summarizeFieldChange(before, null)).toBe('快照缺失');
    expect(summarizeFieldChange(before, before)).toBe('无变化');
  });
});

/** RS-28（pages.md §10.1）：新建字段的缺省值、校验与请求组装；发布文案。 */
describe('rs-28 新建字段与发布', () => {
  const categories = ['basic_info', 'surgery'];

  it('缺省排序排到分类末尾；分类里还没有字段时为 10', () => {
    expect(
      categoryDefaultSortNo([{ ...smoking, sortNo: 10 }, height], 'basic_info'),
    ).toBe(20);
    expect(
      categoryDefaultSortNo([{ ...height, sortNo: 40 }], 'basic_info'),
    ).toBe(50);
    expect(categoryDefaultSortNo([smoking, height], 'surgery')).toBe(10);
    expect(categoryDefaultSortNo([], 'basic_info')).toBe(10);
  });

  it('新建模型缺省：数值、选填、不敏感、预置 0 / 1 两行选项；新增行的编码接着排', () => {
    const model = toFieldCreateModel('basic_info', 50);
    expect(model.type).toBe('number');
    expect(model.required).toBe(false);
    expect(model.sensitive).toBe(false);
    expect(model.sortNo).toBe(50);
    expect(model.optionSource).toBe('new');
    expect(model.options.map((option) => option.code)).toEqual([0, 1]);
    expect(nextOptionCode(model.options)).toBe(2);
    expect(newOptionCreateModel(7)).toEqual({
      code: 7,
      exclusive: false,
      label: '',
      needsDetail: false,
      ordinal: null,
    });
    expect(nextOptionCode([])).toBe(0);
  });

  it('校验：显示名、分类必选且要在表单分类里，帮助说明限长', () => {
    const model = toFieldCreateModel('basic_info', 50);
    model.label = '示例数值字段（示例）';
    expect(validateFieldCreateModel(model, categories)).toEqual([]);

    expect(
      validateFieldCreateModel({ ...model, label: '  ' }, categories),
    ).toContain('显示名不能为空');
    expect(
      validateFieldCreateModel({ ...model, categoryKey: '' }, categories),
    ).toContain('分类必选');
    expect(
      validateFieldCreateModel(
        { ...model, categoryKey: 'nowhere' },
        categories,
      ),
    ).toContain('分类不在表单分类中');
    expect(
      validateFieldCreateModel(
        { ...model, help: '字'.repeat(501) },
        categories,
      ),
    ).toContain('帮助说明不能超过 500 字');
  });

  it('校验：单位 / 小数位 / 范围只对数值类型生效，上下限不能倒置', () => {
    const model = toFieldCreateModel('basic_info', 50);
    model.label = '示例（示例）';
    model.decimals = 1.5;
    expect(validateFieldCreateModel(model, categories)).toContain(
      '小数位须为 0–6 的整数',
    );
    model.decimals = 2;
    model.hardMin = 500;
    model.hardMax = 0;
    model.softMin = 300;
    model.softMax = 50;
    expect(validateFieldCreateModel(model, categories)).toEqual([
      '拦截范围的下限不能大于上限',
      '提示范围的下限不能大于上限',
    ]);
    // 换成文本类型后，残留的数值输入不参与校验也不上送
    model.type = 'text';
    expect(validateFieldCreateModel(model, categories)).toEqual([]);
    expect(buildFieldCreateRequest('A_BASELINE', model)).not.toHaveProperty(
      'hardMin',
    );
  });

  it('校验与组装：新建选项集要有不重复的编码与显示名；沿用时要选已有选项集', () => {
    const model = toFieldCreateModel('basic_info', 50);
    model.label = '示例选项（示例）';
    model.type = 'radio';
    // 缺省的两行选项还没有显示名：先补上才是合法的
    expect(validateFieldCreateModel(model, categories)).toEqual([
      '选项显示名不能为空',
    ]);
    model.options = [
      { ...newOptionCreateModel(0), label: '否（示例）' },
      { ...newOptionCreateModel(1), label: '是（示例）' },
    ];
    expect(validateFieldCreateModel(model, categories)).toEqual([]);

    expect(
      validateFieldCreateModel({ ...model, options: [] }, categories),
    ).toContain('选项至少 1 行');
    const duplicated = {
      ...model,
      options: [
        { ...newOptionCreateModel(1), label: '甲（示例）' },
        { ...newOptionCreateModel(1), label: '乙（示例）' },
      ],
    };
    expect(validateFieldCreateModel(duplicated, categories)).toContain(
      '选项编码重复：1',
    );
    const blank = {
      ...model,
      options: [{ ...newOptionCreateModel(1), label: ' ' }],
    };
    expect(validateFieldCreateModel(blank, categories)).toContain(
      '选项显示名不能为空',
    );

    const reuse: FieldCreateModel = {
      ...model,
      optionSource: 'existing',
      optionSetCode: '',
    };
    expect(validateFieldCreateModel(reuse, categories)).toContain(
      '请选择要沿用的选项集',
    );
    reuse.optionSetCode = 'a_yesno';
    expect(validateFieldCreateModel(reuse, categories)).toEqual([]);
    const reused = buildFieldCreateRequest('A_BASELINE', reuse);
    expect(reused.optionSetCode).toBe('a_yesno');
    expect(reused).not.toHaveProperty('options');
  });

  it('组装请求：数值元数据、选项实施标记按需上送；没打开的敏感标记与空帮助不上送', () => {
    const model = toFieldCreateModel('basic_info', 50);
    model.label = '  示例数值字段（示例） ';
    model.unit = ' mm ';
    model.decimals = 1;
    model.hardMin = 0;
    model.hardMax = 500;
    model.softMin = 50;
    model.softMax = 300;
    model.required = true;
    expect(buildFieldCreateRequest('A_BASELINE', model)).toEqual({
      categoryKey: 'basic_info',
      decimals: 1,
      formCode: 'A_BASELINE',
      hardMax: 500,
      hardMin: 0,
      label: '示例数值字段（示例）',
      required: true,
      softMax: 300,
      softMin: 50,
      sortNo: 50,
      type: 'number',
      unit: 'mm',
    });
    expect(buildFieldCreateRequest('A_BASELINE', model)).not.toHaveProperty(
      'sensitive',
    );
    expect(buildFieldCreateRequest('A_BASELINE', model)).not.toHaveProperty(
      'help',
    );

    model.sensitive = true;
    model.help = ' 示例帮助 ';
    expect(buildFieldCreateRequest('A_BASELINE', model)).toMatchObject({
      help: '示例帮助',
      sensitive: true,
    });

    model.type = 'radio';
    model.options = [
      { ...newOptionCreateModel(0), label: ' 否（示例） ' },
      {
        ...newOptionCreateModel(1),
        label: '是（示例）',
        ordinal: 2,
        exclusive: true,
      },
    ];
    expect(buildFieldCreateRequest('A_BASELINE', model).options).toEqual([
      { code: 0, label: '否（示例）' },
      { code: 1, label: '是（示例）', ordinal: 2, exclusive: true },
    ]);
  });

  it('文案照 pages.md §10.1：新建成功提醒发布，发布确认说明版本与影响', () => {
    expect(fieldCreateSuccessText('示例（示例）', 'f268')).toBe(
      '已新建字段「示例（示例）」（f268）。发布新版本后进入表单。',
    );
    expect(publishConfirmText(1, 53)).toBe(
      '把当前的 53 个启用字段固化为版本 v2（当前 v1）。字典里新建或调整过的字段自这次发布起进入表单；已保存的记录仍按保存时的版本展示，不受影响。',
    );
    expect(publishSuccessText('年度随访记录（示例）', 2, 57)).toBe(
      '已发布「年度随访记录（示例）」v2（启用字段 57 个）',
    );
  });
});
