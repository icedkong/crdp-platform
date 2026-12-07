import type {
  CreatableFormFieldType,
  FieldOption,
  FieldRange,
  FormFieldCreateRequest,
  FormFieldDef,
  FormFieldUpdateRequest,
} from '@crdp/api';

import {
  CREATABLE_FIELD_TYPES,
  fieldHasNumericMetadata,
  isOptionFieldType,
  isValidFieldRange,
} from '@crdp/api';

/**
 * E11-T01 / A-FLD-001、A-FLD-002 · 字段字典页逻辑（纯函数）。
 * 显示名与编码分离：编辑模型只含可维护列（显示名 / 帮助 / 单位 / 软范围 / 必填 / 状态 / 选项
 * 显示名与排序），稳定键、字段编码、类型、硬范围、敏感标记、存储方式不可改也不上送。
 * 校验与后端 FieldDictionaryService 同口径（40001 的前端第一道拦截）。
 */

export interface OptionEditModel {
  code: null | number;
  label: string;
  sortNo: number;
  status: 'DISABLED' | 'ENABLED';
}

export interface FieldEditModel {
  helpText: string;
  label: string;
  options: OptionEditModel[];
  required: boolean;
  softRangeMax: null | number;
  softRangeMin: null | number;
  status: 'DISABLED' | 'ENABLED';
  unit: string;
}

export function toFieldEditModel(field: FormFieldDef): FieldEditModel {
  return {
    helpText: field.help ?? '',
    label: field.label,
    options: (field.options ?? []).map((option) => toOptionModel(option)),
    required: field.required,
    softRangeMax: field.softRange?.max ?? null,
    softRangeMin: field.softRange?.min ?? null,
    status: field.status,
    unit: field.unit ?? '',
  };
}

function toOptionModel(option: FieldOption): OptionEditModel {
  return {
    code: option.code,
    label: option.label,
    sortNo: option.sortNo,
    status: option.status,
  };
}

/** 组装 PUT 请求：编辑模型是全集直接全送；编码没填的新增行由 validateFieldEditModel 先拦下，这里兜底丢弃。 */
export function buildFieldUpdate(
  model: FieldEditModel,
  optionField: boolean,
): FormFieldUpdateRequest {
  return {
    helpText: model.helpText.trim() || null,
    label: model.label.trim(),
    options: optionField
      ? model.options
          .filter((option) => option.code !== null)
          .map((option) => ({
            code: option.code ?? 0,
            label: option.label.trim(),
            sortNo: option.sortNo,
            status: option.status,
          }))
      : undefined,
    required: model.required,
    softRange: softRangeOf(model),
    status: model.status,
    unit: model.unit.trim() || null,
  };
}

function softRangeOf(model: FieldEditModel): FieldRange | null {
  if (model.softRangeMin === null && model.softRangeMax === null) {
    return null;
  }
  return { max: model.softRangeMax, min: model.softRangeMin };
}

/** 编辑校验：显示名必填 ≤128、帮助 ≤500、单位 ≤32、软范围 min≤max、选项编码 / 显示名 / 编码不重复。 */
export function validateFieldEditModel(
  model: FieldEditModel,
  optionField: boolean,
): string[] {
  const errors: string[] = [];
  if (!model.label.trim()) {
    errors.push('显示名不能为空');
  }
  if (model.label.trim().length > 128) {
    errors.push('显示名不能超过 128 字');
  }
  if (model.helpText.length > 500) {
    errors.push('帮助说明不能超过 500 字');
  }
  if (model.unit.length > 32) {
    errors.push('单位不能超过 32 字');
  }
  if (!isValidFieldRange(softRangeOf(model))) {
    errors.push('提示范围的最小值不能大于最大值');
  }
  if (optionField) {
    const codes = new Set<number>();
    for (const option of model.options) {
      if (option.code === null || Number.isNaN(option.code)) {
        errors.push('新增选项必须填选项编码');
        break;
      }
      if (codes.has(option.code)) {
        errors.push(`选项编码重复：${option.code}`);
        break;
      }
      codes.add(option.code);
    }
    if (model.options.some((option) => !option.label.trim())) {
      errors.push('选项显示名不能为空');
    }
  }
  return errors;
}

/** 行内启停的请求体（保持其余可维护列不变，只翻状态）。 */
export function buildStatusToggleUpdate(
  field: FormFieldDef,
  status: 'DISABLED' | 'ENABLED',
): FormFieldUpdateRequest {
  return {
    helpText: field.help ?? null,
    label: field.label,
    options: field.options?.map((option) => ({
      code: option.code,
      label: option.label,
      sortNo: option.sortNo,
      status: option.status,
    })),
    required: field.required,
    softRange: field.softRange ?? null,
    status,
    unit: field.unit ?? null,
  };
}

// ---------------------------------------------------------------- 新建字段与发布（RS-28，pages.md §10.1）

/** 新建弹窗里的选项行：编码、显示名，带序数 / 互斥 / 需补充说明三个实施标记。 */
export interface OptionCreateModel {
  code: null | number;
  exclusive: boolean;
  label: string;
  needsDetail: boolean;
  ordinal: null | number;
}

export interface FieldCreateModel {
  categoryKey: string;
  decimals: null | number;
  hardMax: null | number;
  hardMin: null | number;
  help: string;
  label: string;
  /** 沿用的选项集编码；空串 = 还没选（Select 的值不能是 null）。 */
  optionSetCode: string;
  optionSource: 'existing' | 'new';
  options: OptionCreateModel[];
  required: boolean;
  sensitive: boolean;
  softMax: null | number;
  softMin: null | number;
  sortNo: null | number;
  type: CreatableFormFieldType;
  unit: string;
}

/** 分类里的缺省排序：现有最大排序 + 10；分类里还没有字段时为 10（与后端同一口径）。 */
export function categoryDefaultSortNo(
  fields: FormFieldDef[],
  categoryKey: string,
): number {
  const sortNos = fields
    .filter((field) => field.categoryKey === categoryKey)
    .map((field) => Number(field.sortNo ?? 0));
  return (sortNos.length === 0 ? 0 : Math.max(...sortNos)) + 10;
}

/** 新增选项行的编码：现有最大编码 + 1（从 0 起）。 */
export function nextOptionCode(options: OptionCreateModel[]): number {
  const codes = options
    .filter((option) => option.code !== null)
    .map((option) => option.code as number);
  return (codes.length === 0 ? -1 : Math.max(...codes)) + 1;
}

export function newOptionCreateModel(code: number): OptionCreateModel {
  return {
    code,
    exclusive: false,
    label: '',
    needsDetail: false,
    ordinal: null,
  };
}

/** 新建模型的缺省值：数值类型、选填、不敏感、排到分类末尾、选项来源为新建（预置 0 / 1 两行）。 */
export function toFieldCreateModel(
  categoryKey: string,
  defaultSortNo: number,
): FieldCreateModel {
  return {
    categoryKey,
    decimals: null,
    hardMax: null,
    hardMin: null,
    help: '',
    label: '',
    optionSetCode: '',
    optionSource: 'new',
    options: [newOptionCreateModel(0), newOptionCreateModel(1)],
    required: false,
    sensitive: false,
    softMax: null,
    softMin: null,
    sortNo: defaultSortNo,
    type: 'number',
    unit: '',
  };
}

function isNonNegativeInteger(value: null | number | undefined): boolean {
  return (
    value !== null &&
    value !== undefined &&
    Number.isInteger(value) &&
    value >= 0
  );
}

function isValidRange(min: null | number, max: null | number): boolean {
  return min === null || max === null || min <= max;
}

/** 新建校验（与后端 FieldCreateService 同口径，40001 的前端第一道拦截）。 */
export function validateFieldCreateModel(
  model: FieldCreateModel,
  categoryKeys: string[],
): string[] {
  const errors: string[] = [];
  if (!model.label.trim()) {
    errors.push('显示名不能为空');
  }
  if (model.label.trim().length > 128) {
    errors.push('显示名不能超过 128 字');
  }
  if (!model.categoryKey) {
    errors.push('分类必选');
  } else if (!categoryKeys.includes(model.categoryKey)) {
    errors.push('分类不在表单分类中');
  }
  if (!CREATABLE_FIELD_TYPES.includes(model.type)) {
    errors.push('该类型不能在界面新建');
  }
  if (fieldHasNumericMetadata(model.type)) {
    if (model.unit.trim().length > 32) {
      errors.push('单位不能超过 32 字');
    }
    if (
      model.decimals !== null &&
      (!isNonNegativeInteger(model.decimals) || model.decimals > 6)
    ) {
      errors.push('小数位须为 0–6 的整数');
    }
    if (!isValidRange(model.hardMin, model.hardMax)) {
      errors.push('拦截范围的下限不能大于上限');
    }
    if (!isValidRange(model.softMin, model.softMax)) {
      errors.push('提示范围的下限不能大于上限');
    }
  }
  if (model.help.length > 500) {
    errors.push('帮助说明不能超过 500 字');
  }
  if (isOptionFieldType(model.type)) {
    if (model.optionSource === 'existing') {
      if (!model.optionSetCode) {
        errors.push('请选择要沿用的选项集');
      }
    } else if (model.options.length === 0) {
      errors.push('选项至少 1 行');
    } else {
      const seen = new Set<number>();
      for (const option of model.options) {
        if (!isNonNegativeInteger(option.code)) {
          errors.push('选项编码必填（非负整数）');
          break;
        }
        if (seen.has(option.code as number)) {
          errors.push(`选项编码重复：${option.code}`);
          break;
        }
        seen.add(option.code as number);
        if (!option.label.trim()) {
          errors.push('选项显示名不能为空');
          break;
        }
        if (option.label.trim().length > 128) {
          errors.push('选项显示名不能超过 128 字');
          break;
        }
        if (option.ordinal !== null && !isNonNegativeInteger(option.ordinal)) {
          errors.push('选项序数须为非负整数');
          break;
        }
      }
    }
  }
  if (model.sortNo !== null && !Number.isInteger(model.sortNo)) {
    errors.push('排序须为整数');
  }
  return errors;
}

/**
 * 组装 POST /form/fields 请求：单位 / 小数位 / 范围只对数值类型上送；选项按来源二选一
 * （沿用 = 选项集编码，新建 = 选项清单）；没打开的敏感标记、空的帮助说明不上送。
 */
export function buildFieldCreateRequest(
  formCode: string,
  model: FieldCreateModel,
): FormFieldCreateRequest {
  const request: FormFieldCreateRequest = {
    categoryKey: model.categoryKey,
    formCode,
    label: model.label.trim(),
    required: model.required,
    sortNo: model.sortNo,
    type: model.type,
  };
  if (fieldHasNumericMetadata(model.type)) {
    request.unit = model.unit.trim() || null;
    request.decimals = model.decimals;
    request.hardMin = model.hardMin;
    request.hardMax = model.hardMax;
    request.softMin = model.softMin;
    request.softMax = model.softMax;
  }
  if (model.help.trim()) {
    request.help = model.help.trim();
  }
  if (model.sensitive) {
    request.sensitive = true;
  }
  if (isOptionFieldType(model.type)) {
    if (model.optionSource === 'existing') {
      request.optionSetCode = model.optionSetCode || null;
    } else {
      request.options = model.options.map((option) => ({
        code: option.code as number,
        label: option.label.trim(),
        ...(option.ordinal === null ? {} : { ordinal: option.ordinal }),
        ...(option.exclusive ? { exclusive: true } : {}),
        ...(option.needsDetail ? { needsDetail: true } : {}),
      }));
    }
  }
  return request;
}

/** 新建成功提示（pages.md §10.1）。 */
export function fieldCreateSuccessText(label: string, key: string): string {
  return `已新建字段「${label}」（${key}）。发布新版本后进入表单。`;
}

/** 发布确认框正文（pages.md §10.1）。 */
export function publishConfirmText(
  currentVersion: number,
  enabledCount: number,
): string {
  return `把当前的 ${enabledCount} 个启用字段固化为版本 v${currentVersion + 1}（当前 v${currentVersion}）。字典里新建或调整过的字段自这次发布起进入表单；已保存的记录仍按保存时的版本展示，不受影响。`;
}

/** 发布成功提示（pages.md §10.1）。 */
export function publishSuccessText(
  name: string,
  version: number,
  fieldCount: number,
): string {
  return `已发布「${name}」v${version}（启用字段 ${fieldCount} 个）`;
}

/** 选项型字段才展示选项维护区（是否类按 0=否 / 1=是 兜底，无选项集）。 */
export function isOptionField(field: FormFieldDef): boolean {
  return isOptionFieldType(field.type) && (field.options?.length ?? 0) > 0;
}

/** 状态切换按钮文案（Popconfirm 标题用）。 */
export function statusActionText(status: 'DISABLED' | 'ENABLED'): string {
  return status === 'ENABLED' ? '停用' : '启用';
}

// ---------------------------------------------------------------- 变更记录（A-FLD-009、C-FLD-009）

/** 变更快照里可读比较的列（label / help / unit / required / status / 软范围 / 选项）。 */
interface FieldSnapshot {
  help?: null | string;
  label?: null | string;
  options?: Array<{
    code: number;
    label: string;
    sortNo: number;
    status: string;
  }> | null;
  required?: boolean;
  softRange?: null | { max: null | number; min: null | number };
  status?: null | string;
  unit?: null | string;
}

function parseSnapshot(json: null | string): FieldSnapshot | null {
  if (!json) {
    return null;
  }
  try {
    return JSON.parse(json) as FieldSnapshot;
  } catch {
    return null;
  }
}

function rangeText(range: { max: null | number; min: null | number }): string {
  return `${range.min ?? '不限'}–${range.max ?? '不限'}`;
}

function optionText(
  options: Array<{ code: number; label: string }> | null | undefined,
): string {
  return (options ?? [])
    .map((option) => `${option.code}=${option.label}`)
    .join('、');
}

/**
 * 变更摘要（变更记录弹窗「调整内容」列）：比较前后快照的可维护列，逐项列出
 * 「显示名：A → B」这类变化；新增记录（无前值）列出新值要点；无变化返回兜底文案。
 */
export function summarizeFieldChange(
  beforeJson: null | string,
  afterJson: null | string,
): string {
  const before = parseSnapshot(beforeJson);
  const after = parseSnapshot(afterJson);
  if (!after) {
    return '快照缺失';
  }
  const parts: string[] = [];
  if (!before) {
    parts.push(`显示名「${after.label ?? ''}」`);
    if (after.options?.length) {
      parts.push(`选项 ${optionText(after.options)}`);
    }
    return parts.join('；') || '新增配置';
  }
  if (before.label !== after.label) {
    parts.push(`显示名「${before.label ?? ''}」→「${after.label ?? ''}」`);
  }
  if ((before.help ?? '') !== (after.help ?? '')) {
    parts.push('帮助说明已调整');
  }
  if ((before.unit ?? '') !== (after.unit ?? '')) {
    parts.push(`单位「${before.unit || '无'}」→「${after.unit || '无'}」`);
  }
  const beforeRange = before.softRange ? rangeText(before.softRange) : '';
  const afterRange = after.softRange ? rangeText(after.softRange) : '';
  if (beforeRange !== afterRange) {
    parts.push(`提示范围「${beforeRange || '无'}」→「${afterRange || '无'}」`);
  }
  if (before.required !== after.required) {
    parts.push(after.required ? '改为必填' : '改为选填');
  }
  if (before.status !== after.status) {
    parts.push(
      after.status === 'DISABLED'
        ? '字段停用（表单不再下发，已有数据保留）'
        : '字段启用',
    );
  }
  const beforeOptions = optionText(before.options);
  const afterOptions = optionText(after.options);
  if (beforeOptions !== afterOptions) {
    parts.push('选项已调整（显示名 / 排序 / 停用 / 新增）');
  }
  return parts.join('；') || '无变化';
}
