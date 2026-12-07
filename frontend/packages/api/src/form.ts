/**
 * E11-T01 / A-FLD-001、A-FLD-002、C-FLD-001：字段字典（docs/api/form.md §3）。
 *
 * 显示名与编码分离（A-FLD-002）：`label` 是页面显示的显示名，`code` 是字段编码（导入导出与
 * 库名，创建后不可改），`key` 是稳定键（JSON 数据键）；选项同理——数据库存 `code`（0=否 /
 * 1=是），页面显示 `label`。字段可启停（ENABLED/DISABLED，停用不删除）。
 */

import type { ConditionTree, CrossFieldRule } from '@crdp/rules';

import type { CompareRule } from './compare-rule';

/** 表单摘要（GET /api/hospital/form/forms；完整模板见 FormSchema，E11-T02）。 */
export interface FormSummary {
  code: string;
  currentVersion: number;
  name: string;
  status: FieldDictStatus;
  /** BASELINE 基线 / FOLLOWUP 随访 / IMPLANT 植入 / REPORT 报告单字段集 */
  usage: FormUsage;
}

export type FieldDictStatus = 'DISABLED' | 'ENABLED';

export type FormUsage = 'BASELINE' | 'FOLLOWUP' | 'IMPLANT' | 'REPORT';

/** 字段类型（components.md §10.1 FormField['type'] 同口径）。 */
export type FormFieldType =
  | 'boolean'
  | 'date'
  | 'datetime'
  | 'derived'
  | 'multiselect'
  | 'number'
  | 'pair_number'
  | 'radio'
  | 'select'
  | 'text'
  | 'textarea';

/** 存储方式（tech-plan §6 混合存储）。 */
export type FieldStorage = 'column' | 'encrypted' | 'json';

/** 数值范围（软提示 / 硬拦截同构；空端不限制）。 */
export interface FieldRange {
  max?: null | number;
  min?: null | number;
}

/** 选项：code 是数据库存的编码，label 是页面显示名（A-FLD-002）。 */
export interface FieldOption {
  code: number;
  exclusive?: boolean;
  label: string;
  needsDetail?: boolean;
  ordinal?: null | number;
  sortNo: number;
  status: FieldDictStatus;
}

/** 派生定义（E11-T05 内置函数库；派生字段只读）。 */
export interface FieldDerivedDef {
  args: string[];
  fn: string;
}

/** 字段视图（GET /api/hospital/form/fields 的行）。 */
export interface FormFieldDef {
  categoryKey: string;
  categoryLabel: string;
  code: string;
  decimals?: null | number;
  derivedDef?: FieldDerivedDef | null;
  formCode: string;
  formName: string;
  hardRange?: FieldRange | null;
  help?: null | string;
  key: string;
  label: string;
  options?: FieldOption[] | null;
  required: boolean;
  /** 条件必填（E11-T03；与 FormSchemaField.requiredWhen 同构的条件树）。 */
  requiredWhen?: ConditionTree | null;
  sensitive: boolean;
  softRange?: FieldRange | null;
  /** 排序号，小者在前（RS-28 新建字段时算分类末尾的缺省排序）。 */
  sortNo?: number;
  status: FieldDictStatus;
  storage: FieldStorage;
  type: FormFieldType;
  unit?: null | string;
  updatedAt?: null | string;
  /** 条件显示条件树（E11-T03，字典维护页只读展示；求值与 FormSchemaField 同一套）。 */
  visibleWhen?: ConditionTree | null;
}

/** 选项维护：code 已存在为改（显示名 / 排序 / 停用），不存在为新增；编码不可改、不删除。 */
export interface FieldOptionUpdate {
  code: number;
  label: string;
  sortNo?: number;
  status?: FieldDictStatus;
}

/** 字段维护（PUT /fields/{key}?formCode=；键、编码、类型、硬范围、敏感标记不可改也不上送）。 */
export interface FormFieldUpdateRequest {
  helpText?: null | string;
  label: string;
  options?: FieldOptionUpdate[];
  required: boolean;
  softRange?: FieldRange | null;
  status: FieldDictStatus;
  unit?: null | string;
}

/** 新建选项（RS-28）：编码、显示名，带序数 / 互斥 / 需补充说明三个实施标记。 */
export interface FieldOptionCreate {
  code: number;
  exclusive?: boolean;
  label: string;
  needsDetail?: boolean;
  ordinal?: null | number;
}

/** 可在界面新建的字段类型（RS-28）：没有派生，公式随表单设计器（RS-29）。 */
export type CreatableFormFieldType = Exclude<FormFieldType, 'derived'>;

/**
 * 新建字段（POST /api/hospital/form/fields，followup:field:create，RS-28）。稳定键与字段编码由系统
 * 生成、不上送；单位 / 小数位 / 范围只对 number 生效；选项型给 `optionSetCode`（沿用已有选项集）
 * 或 `options`（新建选项集）二选一；`sensitive` 只有租户视角代为配置的会话能设。
 */
export interface FormFieldCreateRequest {
  categoryKey: string;
  decimals?: null | number;
  formCode: string;
  hardMax?: null | number;
  hardMin?: null | number;
  help?: null | string;
  label: string;
  options?: FieldOptionCreate[];
  optionSetCode?: null | string;
  required: boolean;
  sensitive?: boolean;
  softMax?: null | number;
  softMin?: null | number;
  sortNo?: null | number;
  type: CreatableFormFieldType;
  unit?: null | string;
}

/** 选项集目录行（GET /api/hospital/form/option-sets，followup:field:edit；新建字段沿用已有选项集时用）。 */
export interface FormOptionSetView {
  code: string;
  name: string;
  options: FieldOption[];
}

/** 字段字典变更记录行（GET /fields/{key}/logs?formCode=，倒序最近 100 条；A-FLD-009、C-FLD-009，E11-T08）。 */
export interface FieldDictLogView {
  action: string;
  afterJson: null | string;
  beforeJson: null | string;
  createdAt: string;
  fieldKey: string;
  formCode: string;
  id: number;
  operatorId: null | number;
  /** 操作人姓名（联查 sys_user；账号已删除时为 null）。 */
  operatorName: null | string;
}

export const FIELD_DICT_STATUS_TEXT: Record<FieldDictStatus, string> = {
  DISABLED: '已停用',
  ENABLED: '启用',
};

export function fieldDictStatusText(status: null | string | undefined): string {
  return (
    FIELD_DICT_STATUS_TEXT[status as FieldDictStatus] ?? String(status ?? '—')
  );
}

export const FORM_FIELD_TYPE_TEXT: Record<FormFieldType, string> = {
  boolean: '是否',
  date: '日期',
  datetime: '日期时间',
  derived: '派生（自动计算）',
  multiselect: '多选',
  number: '数值',
  pair_number: '数值 × 2（长 × 宽）',
  radio: '单选',
  select: '下拉单选',
  text: '单行文本',
  textarea: '多行文本',
};

export function formFieldTypeText(type: null | string | undefined): string {
  return FORM_FIELD_TYPE_TEXT[type as FormFieldType] ?? String(type ?? '—');
}

export const FIELD_STORAGE_TEXT: Record<FieldStorage, string> = {
  column: '实体列（计划 / 统计绑定）',
  encrypted: '加密列（敏感，不进 JSON）',
  json: '记录 JSON',
};

export function fieldStorageText(storage: null | string | undefined): string {
  return FIELD_STORAGE_TEXT[storage as FieldStorage] ?? String(storage ?? '—');
}

export const FORM_USAGE_TEXT: Record<FormUsage, string> = {
  BASELINE: '基线',
  FOLLOWUP: '随访',
  IMPLANT: '植入',
  REPORT: '报告单字段集',
};

export function formUsageText(usage: null | string | undefined): string {
  return FORM_USAGE_TEXT[usage as FormUsage] ?? String(usage ?? '—');
}

/** 可在界面新建的字段类型（RS-28），下拉顺序即展示顺序。 */
export const CREATABLE_FIELD_TYPES: CreatableFormFieldType[] = [
  'number',
  'text',
  'textarea',
  'date',
  'datetime',
  'select',
  'radio',
  'multiselect',
  'boolean',
  'pair_number',
];

/** 新建时带数值元数据（单位 / 小数位 / 范围）的类型：目前只有数值。 */
export function fieldHasNumericMetadata(type: FormFieldType | string): boolean {
  return type === 'number';
}

/**
 * 表单能否在界面上新建字段（RS-28）：没有任何 JSON 存储的字段（全是实体列 / 加密列，如登记信息、
 * 医院 C 的植入记录）时，新字段的值没有地方保存，后端同样拒绝。
 */
export function formAcceptsNewFields(fields: FormFieldDef[]): boolean {
  return fields.some((field) => field.storage === 'json');
}

/** 选项型字段（下拉 / 单选 / 多选）才有选项可维护。 */
export function isOptionFieldType(type: FormFieldType | string): boolean {
  return type === 'select' || type === 'radio' || type === 'multiselect';
}

/** 范围展示：「130–210」；只有一端只显一端；空返回空串。 */
export function fieldRangeText(range?: FieldRange | null): string {
  if (!range) return '';
  const { max, min } = range;
  const hasMin = min !== null && min !== undefined;
  const hasMax = max !== null && max !== undefined;
  if (!hasMin && !hasMax) return '';
  if (hasMin && hasMax) return `${min}–${max}`;
  return hasMin ? `≥ ${min}` : `≤ ${max}`;
}

/** 范围校验：两端都有时 min ≤ max。 */
export function isValidFieldRange(range?: FieldRange | null): boolean {
  if (!range) return true;
  const { max, min } = range;
  const hasMin = min !== null && min !== undefined;
  const hasMax = max !== null && max !== undefined;
  if (hasMin && hasMax && (min as number) > (max as number)) {
    return false;
  }
  return true;
}

/** 搜索：命中显示名、字段编码或稳定键（A 规格「按分类列出字段，可搜索」）。 */
export function matchFieldKeyword(
  field: Pick<FormFieldDef, 'code' | 'key' | 'label'>,
  keyword: string,
): boolean {
  const query = keyword.trim().toLowerCase();
  if (!query) return true;
  return (
    field.label.toLowerCase().includes(query) ||
    field.code.toLowerCase().includes(query) ||
    field.key.toLowerCase().includes(query)
  );
}

/* ----------------------------------------------------------------------
 * E11-T02 / A-NFR-002、C-NFR-002：FormSchema（GET /api/hospital/form/forms/{code}?version=，
 * components.md §10.1 契约 + name / usage）。不传 version 取当前发布版；已有记录按其保存时的
 * 版本取（旧版本快照可读）。rules 为 fe_rule 跨字段校验（E11-T04 已落地：实时读取、不进版本快照），
 * 前后端同语义校验见 @crdp/rules 的 validateFormData（共享用例锁定一致）。
 */

export interface FormSchema {
  categories: FormSchemaCategory[];
  code: string;
  /**
   * 对比标红规则（E17-T03 / A-FU-027，components.md §10.1）：租户配置（fu_compare_rule 启用行），
   * FormRenderer 实时求值命中标红。规则属随访域（fe_form 不落库），由记录详情（GET
   * /followup/records/{id} 的 compareRules）下发、记录页并入本字段；功能开关 compare_highlight
   * 关闭时后端不下发（null），前端不标红。求值见 @crdp/rules 的 evaluateCompareRules。
   */
  compareRules?: CompareRule[] | null;
  name: string;
  /** fe_rule 跨字段校验（E11-T04）：severity=HARD 违反拦截（后端提交 42200），SOFT 黄色提示可保存。 */
  rules: CrossFieldRule[];
  usage: FormUsage;
  /** 模板版本：记录保存时固化的 formVersion 用它取旧版本渲染。 */
  version: number;
}

export interface FormSchemaCategory {
  fields: FormSchemaField[];
  /** 稳定锚点键（报告单位置、分类条依赖，模板改版不变）。 */
  key: string;
  label: string;
  order: number;
}

export interface FormSchemaField {
  /**
   * 带入上次值适用字段（E11-T07 / A-FU-015、C-FU-016）：模板配置——用药等设置项可带入
   * 上一次的值再修改，测量值不带入；缺省（false / null）不可带入。后端列随模板配置落地
   * （OQ-67 ①：前端契约先行，fe_field 加列后随 FormSchema 下发）。
   */
  carryOver?: boolean | null;
  /** 字段编码（导入导出名）。 */
  code: string;
  decimals?: null | number;
  derived?: FieldDerivedDef | null;
  hardRange?: FieldRange | null;
  help?: null | string;
  /** 稳定 ASCII 键（如 f019），JSON 数据键。 */
  key: string;
  label: string;
  /** 选项（单选 / 下拉 / 多选）：编码 + 显示名 + 停用标记（A-FLD-002）。 */
  optionSet?: FormSchemaOption[] | null;
  required: boolean;
  /** 条件必填（E11-T03；有效必填 = 显示 &&（required || requiredWhen 成立），@crdp/rules）。 */
  requiredWhen?: ConditionTree | null;
  sensitive: boolean;
  softRange?: FieldRange | null;
  storage: FieldStorage;
  type: FormFieldType;
  unit?: null | string;
  /** 条件显示条件树（E11-T03，前后端一致求值：@crdp/rules evaluateCondition / 后端 FormConditionEngine）。 */
  visibleWhen?: ConditionTree | null;
}

export interface FormSchemaOption {
  /**
   * 选项编码：选项集来源为整数（fe_option.option_code）；业务字典来源（fe_field.dict_code 绑定，
   * E23-T20 / OQ-69④ 定稿，components.md §10.1）为字符串（cfg_dict 稳定编码，库列与 JSON 同向）。
   */
  code: number | string;
  /** 停用选项：不可新选，历史值仍按编码显示（不删除即不失效）。 */
  disabled?: boolean;
  exclusive?: boolean;
  label: string;
  needsDetail?: boolean;
  ordinal?: null | number;
}

/** 发布结果（POST /api/hospital/form/forms/{code}/publish，followup:field:edit）。 */
export interface FormPublishResult {
  code: string;
  /** 本次固化的启用字段数（停用字段不进新版本）。 */
  fieldCount: number;
  name: string;
  publishedAt: string;
  version: number;
}

/* ----------------------------------------------------------------------
 * E11-T11 / A-PAT-021、C-PAT-018（口径 A-PAT-019）：已填 / 应填进度
 * （POST /api/hospital/form/forms/{code}/progress?version=，登录即可；渲染器
 * FormRenderer 的 progress 事件与 @crdp/rules computeCategoryProgress 同口径，
 * 共享用例 form-progress-cases.json 双端锁定一致）。
 */

/** 进度请求体：data 为记录值（键 = 稳定键），context 为条件上下文（C 的 device.* 等）；两者可省。 */
export interface FormProgressQuery {
  context?: Record<string, unknown>;
  data?: Record<string, unknown>;
}

/** 已填 / 应填进度响应（templateVersion 供调用方把锚点与模板版本配对，E16-T13）。 */
export interface FormProgress {
  categories: FormCategoryProgress[];
  formCode: string;
  /** 计算所用模板版本（version 省略时为当前发布版）。 */
  templateVersion: number;
}

/** 一个分类 / 分节的进度（列表有序：分类 order 升序；条件不显示的字段不计入）。 */
export interface FormCategoryProgress {
  /** 已填必填（只计实际显示的字段）。 */
  filled: number;
  /** 模板稳定锚点键（crdp-anchor-<key> 的 key 部分）。 */
  key: string;
  /** 分类显示名（基线「分类」/ 随访「分组」）。 */
  label: string;
  /** 应填必填。 */
  total: number;
}

/** 全表单字段索引：稳定键 → 字段（渲染器按记录 data 的键取定义）。 */
export function indexSchemaFields(
  schema: Pick<FormSchema, 'categories'>,
): Map<string, FormSchemaField> {
  const index = new Map<string, FormSchemaField>();
  for (const category of schema.categories) {
    for (const field of category.fields) {
      index.set(field.key, field);
    }
  }
  return index;
}

/** 选项显示名：按编码取显示名（数据库存编码、页面显示显示名，A-FLD-002）；未知编码回落编码本身。 */
export function schemaOptionLabel(
  field: Pick<FormSchemaField, 'optionSet'>,
  code: null | number | undefined,
): string {
  if (code === null || code === undefined) return '—';
  const option = field.optionSet?.find((item) => item.code === code);
  return option ? option.label : String(code);
}
