<script lang="ts" setup>
import type {
  FieldDictLogView,
  FormFieldDef,
  FormOptionSetView,
  FormSchemaCategory,
  FormSummary,
} from '@crdp/api';

import type { FieldCreateModel, FieldEditModel } from './logic';

import { computed, onMounted, reactive, ref, watch } from 'vue';

import { Page } from '@vben/common-ui';

import {
  CREATABLE_FIELD_TYPES,
  fieldDictStatusText,
  fieldHasNumericMetadata,
  fieldRangeText,
  fieldStorageText,
  formAcceptsNewFields,
  formFieldTypeText,
  formUsageText,
  isOptionFieldType,
  matchFieldKeyword,
} from '@crdp/api';
import {
  Alert,
  Button,
  Card,
  Checkbox,
  Empty,
  Form,
  FormItem,
  Input,
  InputNumber,
  message,
  Modal,
  Pagination,
  Popconfirm,
  Radio,
  RadioGroup,
  Result,
  Select,
  SelectOption,
  Spin,
  Switch,
  Table,
  Tag,
  Textarea,
  Tooltip,
} from 'ant-design-vue';

import {
  createFormField,
  fetchFormSchema,
  listFormFieldLogs,
  listFormFields,
  listFormOptionSets,
  listForms,
  publishForm,
  updateFormField,
} from '#/api/core/form';
import { useBreakpoint } from '#/reference/use-breakpoint';
import { usePermission } from '#/reference/use-permission';
import { useTenantViewStore } from '#/store';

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

defineOptions({ name: 'FollowupField' });

/**
 * E11-T01 / A-FLD-001、A-FLD-002、C-FLD-001 · 字段字典（/system/field，pages.md §10）：
 * 按分类列出字段、可搜索；编辑显示名、帮助、单位、软范围、必填、选项（显示名 / 排序 / 停用 / 新增）；
 * 字段可启停（停用不删除）。显示名与编码分离——表格同时展示稳定键、字段编码与显示名，
 * 选项显示「编码 · 显示名」。键、编码、类型、硬范围、敏感标记、存储方式不可改。仅桌面 / 平板。
 * E11-T08 / A-FLD-009、C-FLD-009：每个字段可查变更记录（前后值、操作人、时间）。
 * RS-28（pages.md §10.1）：「新建字段」只对平台侧开放（followup:field:create 是敏感权限，医院用户默认没有；
 * 租户视角按代为配置合成显隐），稳定键与字段编码由系统生成；「发布新版本」把字典里的新建与调整固化进表单。
 */
const { isMobile } = useBreakpoint();
const { hasPermission } = usePermission();
const tenantViewStore = useTenantViewStore();

const canCreate = computed(() => hasPermission('followup:field:create'));
const canPublish = computed(() => hasPermission('followup:field:edit'));
const selectedFormSummary = computed(() =>
  forms.value.find((form) => form.code === selectedForm.value),
);
/** 表单没有任何 JSON 存储的字段（全是系统绑定项）时不能新建：值没有地方保存。 */
const acceptsCreate = computed(() => formAcceptsNewFields(fields.value));
const enabledCount = computed(
  () => fields.value.filter((field) => field.status === 'ENABLED').length,
);

const loading = ref(false);
const loadError = ref('');
const forms = ref<FormSummary[]>([]);
const fields = ref<FormFieldDef[]>([]);

const selectedForm = ref('');
const selectedCategory = ref('');
const keyword = ref('');
const pageNo = ref(1);
const pageSize = 20;

const saving = ref(false);
const logsOpen = ref(false);
const logsLoading = ref(false);
const logs = ref<FieldDictLogView[]>([]);
const logsField = ref<FormFieldDef | null>(null);
const editOpen = ref(false);
const editErrors = ref<string[]>([]);
const editing = ref<FormFieldDef | null>(null);
const editForm = reactive<FieldEditModel>(
  toFieldEditModel({
    categoryKey: '',
    categoryLabel: '',
    code: '',
    formCode: '',
    formName: '',
    key: '',
    label: '',
    required: false,
    sensitive: false,
    status: 'ENABLED',
    storage: 'json',
    type: 'text',
  }),
);

// RS-28：新建字段与发布新版本
const createOpen = ref(false);
const createErrors = ref<string[]>([]);
const creating = ref(false);
/** 表单的全部分类（取自表单模板，含还没有字段的分类）。 */
const schemaCategories = ref<FormSchemaCategory[]>([]);
const optionSets = ref<FormOptionSetView[]>([]);
const createForm = reactive<FieldCreateModel>(toFieldCreateModel('', 10));
const createOptionField = computed(() => isOptionFieldType(createForm.type));
const createNumeric = computed(() => fieldHasNumericMetadata(createForm.type));
const reusedSet = computed(() =>
  optionSets.value.find((set) => set.code === createForm.optionSetCode),
);
const publishOpen = ref(false);
const publishing = ref(false);
const publishError = ref('');

const columns = [
  { dataIndex: 'label', key: 'label', title: '显示名' },
  { dataIndex: 'code', key: 'code', title: '字段编码（导入导出名）' },
  { dataIndex: 'key', key: 'key', title: '稳定键', width: 90 },
  {
    dataIndex: 'categoryLabel',
    key: 'categoryLabel',
    title: '分类',
    width: 130,
  },
  { dataIndex: 'type', key: 'type', title: '类型', width: 120 },
  { key: 'unit', title: '单位', width: 80 },
  { key: 'required', title: '必填', width: 70 },
  { key: 'sensitive', title: '敏感', width: 70 },
  { key: 'range', title: '范围（提示 / 拦截）', width: 170 },
  { dataIndex: 'status', key: 'status', title: '状态', width: 90 },
  { key: 'action', title: '操作', width: 210 },
];

const logColumns = [
  { key: 'createdAt', title: '时间', width: 180 },
  { key: 'operatorName', title: '操作人', width: 130 },
  { key: 'change', title: '调整内容（前 → 后）' },
];

const categoryOptions = computed(() => {
  const seen = new Map<string, string>();
  for (const field of fields.value) {
    seen.set(field.categoryKey, field.categoryLabel);
  }
  return [...seen.entries()].map(([value, label]) => ({ label, value }));
});

const filteredFields = computed(() =>
  fields.value.filter(
    (field) =>
      (!selectedCategory.value ||
        field.categoryKey === selectedCategory.value) &&
      matchFieldKeyword(field, keyword.value),
  ),
);

const pagedFields = computed(() =>
  filteredFields.value.slice(
    (pageNo.value - 1) * pageSize,
    pageNo.value * pageSize,
  ),
);

watch([selectedCategory, keyword], () => {
  pageNo.value = 1;
});

const editingOptionField = computed(() => {
  const field = editing.value;
  return field ? isOptionField(field) : false;
});

async function loadForms() {
  const list = await listForms();
  forms.value = list;
  // E24-T07：下标替代 list.at(0)（微信 XWeb 等旧内核无 Array.prototype.at）
  const first = list[0];
  if (!selectedForm.value && first) {
    selectedForm.value = first.code;
  }
}

async function loadFields() {
  if (!selectedForm.value) {
    fields.value = [];
    return;
  }
  loading.value = true;
  loadError.value = '';
  try {
    fields.value = await listFormFields(selectedForm.value);
  } catch (error) {
    loadError.value = error instanceof Error ? error.message : String(error);
    fields.value = [];
  } finally {
    loading.value = false;
  }
}

async function reload() {
  loading.value = true;
  loadError.value = '';
  try {
    await loadForms();
    await loadFields();
  } catch (error) {
    loadError.value = error instanceof Error ? error.message : String(error);
  } finally {
    loading.value = false;
  }
}

watch(selectedForm, () => {
  selectedCategory.value = '';
  void loadFields();
});

onMounted(reload);

// ---------------------------------------------------------------- 编辑

function openEdit(row: FormFieldDef) {
  editing.value = row;
  Object.assign(editForm, toFieldEditModel(row));
  editErrors.value = [];
  editOpen.value = true;
}

function addOptionRow() {
  editForm.options.push({
    code: null,
    label: '',
    // E24-T07：下标替代 options.at(-1)（微信 XWeb 等旧内核无 Array.prototype.at）
    sortNo: (editForm.options[editForm.options.length - 1]?.sortNo ?? 0) + 10,
    status: 'ENABLED',
  });
}

async function submitEdit() {
  const field = editing.value;
  if (!field) return;
  editErrors.value = validateFieldEditModel(editForm, editingOptionField.value);
  if (editErrors.value.length > 0) return;
  saving.value = true;
  try {
    const updated = await updateFormField(
      field.formCode,
      field.key,
      buildFieldUpdate(editForm, editingOptionField.value),
    );
    const index = fields.value.findIndex((row) => row.key === field.key);
    if (index !== -1) fields.value.splice(index, 1, updated);
    editOpen.value = false;
    message.success(`已保存「${updated.label}」的调整，并已记录变更`);
  } catch (error) {
    editErrors.value = [error instanceof Error ? error.message : String(error)];
  } finally {
    saving.value = false;
  }
}

// ---------------------------------------------------------------- 新建字段（RS-28）

async function openCreate() {
  if (!selectedForm.value) return;
  createErrors.value = [];
  Object.assign(createForm, toFieldCreateModel(selectedCategory.value, 10));
  createOpen.value = true;
  try {
    const schema = await fetchFormSchema(selectedForm.value);
    schemaCategories.value = schema.categories;
    if (
      !schema.categories.some((item) => item.key === createForm.categoryKey)
    ) {
      createForm.categoryKey = schema.categories[0]?.key ?? '';
    }
    createForm.sortNo = categoryDefaultSortNo(
      fields.value,
      createForm.categoryKey,
    );
  } catch (error) {
    createErrors.value = [
      error instanceof Error ? error.message : String(error),
    ];
  }
}

// 选项集目录只在用到时加载一次（选了选项型才需要）
watch(createOptionField, (optionField) => {
  if (optionField && optionSets.value.length === 0) {
    void loadOptionSets();
  }
});

async function loadOptionSets() {
  try {
    optionSets.value = await listFormOptionSets();
  } catch (error) {
    optionSets.value = [];
    message.error(error instanceof Error ? error.message : String(error));
  }
}

/** InputNumber 回传 string | number（清空时不回传）：新建模型里统一存 number | null。 */
function toModelNumber(value: unknown): null | number {
  if (value === null || value === undefined || value === '') {
    return null;
  }
  const parsed = Number(value);
  return Number.isNaN(parsed) ? null : parsed;
}

function addCreateOptionRow() {
  createForm.options.push(
    newOptionCreateModel(nextOptionCode(createForm.options)),
  );
}

async function submitCreate() {
  createErrors.value = validateFieldCreateModel(
    createForm,
    schemaCategories.value.map((category) => category.key),
  );
  if (createErrors.value.length > 0) return;
  creating.value = true;
  try {
    const created = await createFormField(
      buildFieldCreateRequest(selectedForm.value, createForm),
    );
    createOpen.value = false;
    message.success(fieldCreateSuccessText(created.label, created.key));
    // 当前的分类筛选不是新字段所在分类时清除筛选，让新字段出现在列表里
    if (
      selectedCategory.value &&
      selectedCategory.value !== created.categoryKey
    ) {
      selectedCategory.value = '';
    }
    await loadFields();
  } catch (error) {
    createErrors.value = [
      error instanceof Error ? error.message : String(error),
    ];
  } finally {
    creating.value = false;
  }
}

// ---------------------------------------------------------------- 发布新版本（RS-28）

function openPublish() {
  publishError.value = '';
  publishOpen.value = true;
}

async function submitPublish() {
  const form = selectedFormSummary.value;
  if (!form) return;
  publishing.value = true;
  try {
    const result = await publishForm(form.code);
    publishOpen.value = false;
    message.success(
      publishSuccessText(result.name, result.version, result.fieldCount),
    );
    await loadForms();
  } catch (error) {
    publishError.value = `操作失败：${error instanceof Error ? error.message : String(error)}`;
    // 例如 40900：版本已被他人更新，刷新后确认框里显示新的当前版本
    await loadForms();
  } finally {
    publishing.value = false;
  }
}

async function openLogs(row: FormFieldDef) {
  logsField.value = row;
  logsOpen.value = true;
  logsLoading.value = true;
  try {
    logs.value = await listFormFieldLogs(row.formCode, row.key);
  } catch (error) {
    logs.value = [];
    message.error(error instanceof Error ? error.message : String(error));
  } finally {
    logsLoading.value = false;
  }
}

async function toggleStatus(row: FormFieldDef) {
  const next = row.status === 'ENABLED' ? 'DISABLED' : 'ENABLED';
  saving.value = true;
  try {
    const updated = await updateFormField(
      row.formCode,
      row.key,
      buildStatusToggleUpdate(row, next),
    );
    const index = fields.value.findIndex((item) => item.key === row.key);
    if (index !== -1) fields.value.splice(index, 1, updated);
    message.success(
      next === 'DISABLED'
        ? `已停用「${updated.label}」，表单不再下发该字段`
        : `已启用「${updated.label}」`,
    );
  } catch (error) {
    message.error(error instanceof Error ? error.message : String(error));
  } finally {
    saving.value = false;
  }
}
</script>

<template>
  <Result v-if="isMobile" status="info" title="请在电脑或平板上操作">
    <template #extra>
      <Button type="primary" @click="$router.push('/dashboard')">
        返回首页
      </Button>
    </template>
  </Result>
  <Page
    v-else
    title="字段字典"
    description="表单模板驱动录入、校验、导入导出与统计；这里只调显示名、帮助、范围、必填与选项，编码与类型由字段字典统一定义，字段可停用（不删除）。"
  >
    <Card>
      <div class="filter-bar">
        <Select
          v-model:value="selectedForm"
          class="filter-item"
          placeholder="选择表单"
          style="width: 240px"
        >
          <SelectOption
            v-for="form in forms"
            :key="form.code"
            :value="form.code"
            :label="`${form.name}（${formUsageText(form.usage)}）`"
          >
            {{ form.name }}（{{ formUsageText(form.usage) }}）
          </SelectOption>
        </Select>
        <Select
          v-model:value="selectedCategory"
          allow-clear
          class="filter-item"
          placeholder="全部分类"
          style="width: 160px"
        >
          <SelectOption
            v-for="category in categoryOptions"
            :key="category.value"
            :value="category.value"
          >
            {{ category.label }}
          </SelectOption>
        </Select>
        <Input
          v-model:value="keyword"
          allow-clear
          class="filter-item"
          placeholder="搜索显示名、字段编码或稳定键"
          style="width: 260px"
        />
        <Button :loading="loading" @click="reload">刷新</Button>
        <span v-if="selectedFormSummary" class="version-hint">
          当前版本 v{{ selectedFormSummary.currentVersion }} ·
          字典里的新建与调整要发布后才进入表单
        </span>
        <div class="filter-actions">
          <Button
            v-if="canPublish"
            :disabled="!selectedFormSummary"
            @click="openPublish"
          >
            发布新版本
          </Button>
          <Tooltip
            v-if="canCreate"
            :title="
              acceptsCreate ? '' : '该表单的字段全部是系统绑定项，不能新建字段'
            "
          >
            <span>
              <Button
                type="primary"
                :disabled="!selectedFormSummary || !acceptsCreate"
                @click="openCreate"
              >
                新建字段
              </Button>
            </span>
          </Tooltip>
        </div>
      </div>

      <Alert
        v-if="loadError"
        :message="loadError"
        show-icon
        type="error"
        style="margin-bottom: 12px"
      />

      <Spin :spinning="loading">
        <Empty
          v-if="fields.length === 0 && !loading && !loadError"
          :description="
            canCreate
              ? '暂无字段 · 新建字段后发布新版本'
              : '暂无字段（示例租户由迁移预置；正式字段由实施新建或导入）'
          "
        >
          <Button v-if="canCreate" type="primary" @click="openCreate">
            新建字段
          </Button>
        </Empty>
        <template v-else>
          <Table
            :columns="columns"
            :data-source="pagedFields"
            :pagination="false"
            row-key="key"
            size="middle"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'label'">
                <div>{{ record.label }}</div>
                <div v-if="record.help" class="cell-sub">{{ record.help }}</div>
              </template>
              <template v-else-if="column.key === 'code'">
                <div>{{ record.code }}</div>
                <div v-if="record.type === 'derived'" class="cell-sub">
                  派生公式：{{ record.derivedDef?.fn }}（自动计算，只读）
                </div>
              </template>
              <template v-else-if="column.key === 'type'">
                {{ formFieldTypeText(record.type) }}
                <Tag v-if="record.type === 'derived'" color="blue">
                  自动计算
                </Tag>
              </template>
              <template v-else-if="column.key === 'unit'">
                {{ record.unit || '—' }}
              </template>
              <template v-else-if="column.key === 'required'">
                {{ record.required ? '必填' : '选填' }}
              </template>
              <template v-else-if="column.key === 'sensitive'">
                <Tag v-if="record.sensitive" color="red">敏感 · 默认脱敏</Tag>
                <template v-else>—</template>
              </template>
              <template v-else-if="column.key === 'range'">
                <div v-if="record.softRange">
                  提示 {{ fieldRangeText(record.softRange) }}
                </div>
                <div v-if="record.hardRange" class="cell-sub">
                  拦截 {{ fieldRangeText(record.hardRange) }}
                </div>
                <div v-if="!record.softRange && !record.hardRange">—</div>
              </template>
              <template v-else-if="column.key === 'status'">
                <Tag
                  :color="record.status === 'ENABLED' ? 'success' : 'default'"
                >
                  {{ fieldDictStatusText(record.status) }}
                </Tag>
              </template>
              <template v-else-if="column.key === 'action'">
                <Button size="small" type="link" @click="openEdit(record)">
                  编辑
                </Button>
                <Popconfirm
                  :title="
                    record.status === 'ENABLED'
                      ? `停用「${record.label}」？停用后表单不再下发该字段，已有数据保留。`
                      : `启用「${record.label}」？`
                  "
                  ok-text="确定"
                  cancel-text="取消"
                  @confirm="toggleStatus(record)"
                >
                  <Button size="small" type="link">
                    {{ statusActionText(record.status) }}
                  </Button>
                </Popconfirm>
                <Button size="small" type="link" @click="openLogs(record)">
                  变更记录
                </Button>
              </template>
            </template>
          </Table>
          <div class="pager">
            <Pagination
              v-model:current="pageNo"
              :page-size="pageSize"
              :total="filteredFields.length"
              show-quick-jumper
              size="small"
            />
          </div>
        </template>
      </Spin>
    </Card>

    <Modal
      v-model:open="editOpen"
      :confirm-loading="saving"
      :title="editing ? `编辑字段：${editing.label}` : '编辑字段'"
      width="720px"
      ok-text="保存"
      cancel-text="取消"
      @ok="submitEdit"
    >
      <Alert
        v-if="editErrors.length > 0"
        :message="editErrors.join('；')"
        show-icon
        type="error"
        style="margin-bottom: 12px"
      />
      <div v-if="editing" class="readonly-grid">
        <span>稳定键：{{ editing.key }}</span>
        <span>字段编码：{{ editing.code }}（不可改）</span>
        <span>类型：{{ formFieldTypeText(editing.type) }}</span>
        <span>存储：{{ fieldStorageText(editing.storage) }}</span>
        <span v-if="editing.hardRange">
          拦截范围：{{ fieldRangeText(editing.hardRange) }}（不可改）
        </span>
        <span v-if="editing.sensitive">敏感字段 · 默认脱敏（不可改）</span>
      </div>
      <Form layout="vertical">
        <FormItem label="显示名" required>
          <Input
            v-model:value="editForm.label"
            :maxlength="128"
            placeholder="如「吸烟史」，不带“(否=0，是=1)”编码说明"
          />
        </FormItem>
        <FormItem label="帮助说明">
          <Textarea
            v-model:value="editForm.helpText"
            :maxlength="500"
            :rows="2"
            placeholder="保留原表判定口径，如肾功能不全的判定标准"
          />
        </FormItem>
        <FormItem label="单位">
          <Input
            v-model:value="editForm.unit"
            :maxlength="32"
            placeholder="如 mm、ml、%"
          />
        </FormItem>
        <FormItem label="提示范围（超出黄色提示，可保存）">
          <div class="range-row">
            <InputNumber
              v-model:value="editForm.softRangeMin"
              :max="editForm.softRangeMax ?? undefined"
              placeholder="最小值"
              style="width: 160px"
            />
            <span class="range-sep">–</span>
            <InputNumber
              v-model:value="editForm.softRangeMax"
              :min="editForm.softRangeMin ?? undefined"
              placeholder="最大值"
              style="width: 160px"
            />
          </div>
        </FormItem>
        <FormItem label="必填">
          <Switch v-model:checked="editForm.required" />
        </FormItem>
        <FormItem label="状态">
          <Switch
            :checked="editForm.status === 'ENABLED'"
            checked-children="启用"
            un-checked-children="停用"
            @change="editForm.status = $event ? 'ENABLED' : 'DISABLED'"
          />
        </FormItem>
        <FormItem
          v-if="editingOptionField"
          label="选项（编码存数据库、页面显示显示名；编码不可改，停用不删除）"
        >
          <div class="option-list">
            <div
              v-for="(option, index) in editForm.options"
              :key="`${option.code ?? 'new'}-${index}`"
              class="option-row"
            >
              <InputNumber
                v-if="option.code === null"
                v-model:value="option.code"
                :min="0"
                placeholder="编码"
                style="width: 90px"
              />
              <span v-else class="option-code">{{ option.code }}</span>
              <Input
                v-model:value="option.label"
                :maxlength="128"
                placeholder="选项显示名"
                style="width: 220px"
              />
              <InputNumber
                v-model:value="option.sortNo"
                :min="0"
                style="width: 90px"
              />
              <Switch
                :checked="option.status === 'ENABLED'"
                checked-children="启用"
                size="small"
                un-checked-children="停用"
                @change="option.status = $event ? 'ENABLED' : 'DISABLED'"
              />
            </div>
            <Button size="small" type="dashed" @click="addOptionRow">
              新增选项
            </Button>
          </div>
        </FormItem>
      </Form>
    </Modal>

    <Modal
      v-model:open="createOpen"
      :confirm-loading="creating"
      title="新建字段"
      width="800px"
      ok-text="保存"
      cancel-text="取消"
      @ok="submitCreate"
    >
      <Alert
        message="稳定键与字段编码由系统生成，创建后不可修改；保存后在列表里查看。新建的字段要发布新版本后才进入表单。"
        show-icon
        type="info"
        style="margin-bottom: 12px"
      />
      <Alert
        v-if="createErrors.length > 0"
        :message="createErrors.join('；')"
        show-icon
        type="error"
        style="margin-bottom: 12px"
      />
      <Form layout="vertical">
        <div class="create-grid">
          <FormItem label="显示名" required class="span-2">
            <Input
              v-model:value="createForm.label"
              :maxlength="128"
              placeholder="如「吸烟史」，不带编码说明"
            />
          </FormItem>
          <FormItem label="分类" required>
            <Select
              v-model:value="createForm.categoryKey"
              placeholder="选择分类"
            >
              <SelectOption
                v-for="category in schemaCategories"
                :key="category.key"
                :value="category.key"
              >
                {{ category.label }}
              </SelectOption>
            </Select>
          </FormItem>
          <FormItem label="类型" required>
            <Select v-model:value="createForm.type">
              <SelectOption
                v-for="type in CREATABLE_FIELD_TYPES"
                :key="type"
                :value="type"
              >
                {{ formFieldTypeText(type) }}
              </SelectOption>
            </Select>
          </FormItem>
          <template v-if="createNumeric">
            <FormItem label="单位">
              <Input
                v-model:value="createForm.unit"
                :maxlength="32"
                placeholder="如 mm、ml、%"
              />
            </FormItem>
            <FormItem label="小数位">
              <InputNumber
                :value="createForm.decimals ?? undefined"
                @update:value="createForm.decimals = toModelNumber($event)"
                :max="6"
                :min="0"
                :precision="0"
                style="width: 100%"
              />
            </FormItem>
            <FormItem label="拦截范围" extra="超出不可保存；创建后不可修改">
              <div class="range-row">
                <InputNumber
                  :value="createForm.hardMin ?? undefined"
                  @update:value="createForm.hardMin = toModelNumber($event)"
                  placeholder="下限"
                  style="width: 100%"
                />
                <span class="range-sep">–</span>
                <InputNumber
                  :value="createForm.hardMax ?? undefined"
                  @update:value="createForm.hardMax = toModelNumber($event)"
                  placeholder="上限"
                  style="width: 100%"
                />
              </div>
            </FormItem>
            <FormItem
              label="提示范围"
              extra="超出黄色提示，可保存；之后可在「编辑」里调整"
            >
              <div class="range-row">
                <InputNumber
                  :value="createForm.softMin ?? undefined"
                  @update:value="createForm.softMin = toModelNumber($event)"
                  placeholder="下限"
                  style="width: 100%"
                />
                <span class="range-sep">–</span>
                <InputNumber
                  :value="createForm.softMax ?? undefined"
                  @update:value="createForm.softMax = toModelNumber($event)"
                  placeholder="上限"
                  style="width: 100%"
                />
              </div>
            </FormItem>
          </template>
          <FormItem label="必填">
            <Switch v-model:checked="createForm.required" />
          </FormItem>
          <FormItem
            v-if="tenantViewStore.active"
            label="敏感字段"
            extra="不进科研表单、高级检索与随访摘要，变更历史里的值脱敏；创建后不可修改"
          >
            <Switch v-model:checked="createForm.sensitive" />
          </FormItem>
          <FormItem label="排序">
            <InputNumber
              :value="createForm.sortNo ?? undefined"
              @update:value="createForm.sortNo = toModelNumber($event)"
              :precision="0"
              style="width: 100%"
            />
          </FormItem>
          <FormItem label="帮助说明" class="span-4">
            <Textarea
              v-model:value="createForm.help"
              :maxlength="500"
              :rows="2"
              placeholder="保留判定口径等说明文字"
            />
          </FormItem>
          <FormItem
            v-if="createOptionField"
            class="span-4"
            label="选项（数据库存编码、页面显示显示名；编码创建后不可改）"
            required
          >
            <RadioGroup v-model:value="createForm.optionSource">
              <Radio value="new">新建选项集</Radio>
              <Radio value="existing">沿用已有选项集</Radio>
            </RadioGroup>
            <div
              v-if="createForm.optionSource === 'new'"
              class="option-list"
              style="margin-top: 8px"
            >
              <div
                v-for="(option, index) in createForm.options"
                :key="index"
                class="option-row"
              >
                <InputNumber
                  :min="0"
                  :precision="0"
                  :value="option.code ?? undefined"
                  placeholder="编码"
                  @update:value="option.code = toModelNumber($event)"
                  style="width: 90px"
                />
                <Input
                  v-model:value="option.label"
                  :maxlength="128"
                  placeholder="选项显示名"
                  style="width: 220px"
                />
                <InputNumber
                  :min="0"
                  :precision="0"
                  :value="option.ordinal ?? undefined"
                  placeholder="序数（选填）"
                  @update:value="option.ordinal = toModelNumber($event)"
                  style="width: 110px"
                />
                <Checkbox v-model:checked="option.exclusive">互斥</Checkbox>
                <Checkbox v-model:checked="option.needsDetail">
                  需补充说明
                </Checkbox>
                <Button
                  danger
                  size="small"
                  type="link"
                  @click="createForm.options.splice(index, 1)"
                >
                  删除
                </Button>
              </div>
              <Button size="small" type="dashed" @click="addCreateOptionRow">
                新增选项
              </Button>
            </div>
            <template v-else>
              <Select
                v-model:value="createForm.optionSetCode"
                placeholder="选择已有选项集"
                style="width: 100%"
              >
                <SelectOption
                  v-for="set in optionSets"
                  :key="set.code"
                  :value="set.code"
                >
                  {{ set.name }}（{{ set.code }}）
                </SelectOption>
              </Select>
              <div v-if="reusedSet" class="cell-sub">
                选项：{{
                  reusedSet.options
                    .map((option) => `${option.code}=${option.label}`)
                    .join('、')
                }}
              </div>
            </template>
          </FormItem>
        </div>
      </Form>
    </Modal>

    <Modal
      v-model:open="publishOpen"
      :confirm-loading="publishing"
      :title="
        selectedFormSummary
          ? `发布新版本：${selectedFormSummary.name}`
          : '发布新版本'
      "
      ok-text="发布"
      cancel-text="取消"
      width="520px"
      @ok="submitPublish"
    >
      <Alert
        v-if="publishError"
        :message="publishError"
        show-icon
        type="error"
        style="margin-bottom: 12px"
      />
      <p class="publish-text">
        {{
          publishConfirmText(
            selectedFormSummary?.currentVersion ?? 0,
            enabledCount,
          )
        }}
      </p>
    </Modal>

    <Modal
      v-model:open="logsOpen"
      :title="
        logsField
          ? `变更记录 · ${logsField.label}（${logsField.key}）`
          : '变更记录'
      "
      :footer="null"
      width="760px"
    >
      <div class="logs-hint">
        每次维护（含启停与选项调整）都会留痕：前后值、操作人、时间；完整快照见审计中心。
      </div>
      <Spin :spinning="logsLoading">
        <Empty
          v-if="logs.length === 0 && !logsLoading"
          description="暂无变更记录（该字段创建后未被维护过）"
        />
        <Table
          v-else
          :columns="logColumns"
          :data-source="logs"
          :pagination="false"
          row-key="id"
          size="small"
        >
          <template #bodyCell="{ column, record }">
            <template v-if="column.key === 'createdAt'">
              {{ (record as FieldDictLogView).createdAt }}
            </template>
            <template v-else-if="column.key === 'operatorName'">
              {{ (record as FieldDictLogView).operatorName ?? '—' }}
            </template>
            <template v-else-if="column.key === 'change'">
              {{
                summarizeFieldChange(
                  (record as FieldDictLogView).beforeJson,
                  (record as FieldDictLogView).afterJson,
                )
              }}
            </template>
          </template>
        </Table>
      </Spin>
    </Modal>
  </Page>
</template>

<style scoped>
.filter-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 16px;
}

.filter-item + .filter-item {
  margin-left: 0;
}

.filter-actions {
  display: flex;
  gap: 8px;
  align-items: center;
  margin-left: auto;
}

.version-hint {
  font-size: 12px;
  color: rgb(0 0 0 / 45%);
}

.cell-sub {
  font-size: 12px;
  color: rgb(0 0 0 / 45%);
}

.create-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 0 16px;
}

.span-2 {
  grid-column: span 2;
}

.span-4 {
  grid-column: span 4;
}

.publish-text {
  margin: 0;
}

.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}

.logs-hint {
  margin-bottom: 12px;
  font-size: 12px;
  color: rgb(0 0 0 / 45%);
}

.readonly-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 4px 16px;
  padding: 12px;
  margin-bottom: 12px;
  font-size: 12px;
  color: rgb(0 0 0 / 65%);
  background: rgb(0 0 0 / 3%);
  border-radius: 6px;
}

.range-row {
  display: flex;
  gap: 8px;
  align-items: center;
}

.range-sep {
  color: rgb(0 0 0 / 45%);
}

.option-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.option-row {
  display: flex;
  gap: 8px;
  align-items: center;
}

.option-code {
  display: inline-block;
  width: 90px;
  color: rgb(0 0 0 / 65%);
  text-align: center;
}
</style>
