<script lang="ts" setup>
import type {
  ResearchFormOption,
  ResearchFormRef,
  ResearchProtocolOptions,
  ResearchProtocolPreview,
} from '@crdp/api';

import type { ProtocolAction } from './logic';

import { computed, onUnmounted, ref } from 'vue';

import {
  Alert,
  Button,
  Descriptions,
  DescriptionsItem,
  Empty,
  Form,
  FormItem,
  message,
  Select,
  Skeleton,
  Space,
  Table,
  Tag,
} from 'ant-design-vue';

import {
  createResearchProtocol,
  fetchResearchProtocolOptions,
  previewResearchProtocol,
  publishResearchProtocol,
  saveResearchProtocol,
} from '#/api/core/research';

import {
  formKey,
  isResearchDenied,
  missingNodes,
  protocolDraft,
  researchError,
} from './logic';

const props = defineProps<{ action: ProtocolAction; projectId: string }>();
const emit = defineEmits<{ back: []; changed: []; denied: [] }>();

const options = ref<ResearchProtocolOptions>();
const preview = ref<ResearchProtocolPreview>();
const conflict = ref<ResearchProtocolPreview>();
const currentMode = ref(props.action.mode);
const planId = ref<string>();
const baseline = ref<ResearchFormRef>();
const bindings = ref<Record<string, ResearchFormRef | undefined>>({});
const loading = ref(false);
const busy = ref(false);
const loadError = ref('');
const actionError = ref('');
let sequence = 0;
let active = true;

const isEditor = computed(() =>
  ['copy', 'create', 'edit'].includes(currentMode.value),
);
const title = computed(
  () =>
    ({
      copy: '从已发布版本新建草稿',
      create: '新建方案草稿',
      edit: '编辑方案草稿',
      preview: '方案预览',
      publish: '发布前预览',
    })[currentMode.value],
);
const baselineChoices = computed(
  () => options.value?.forms.filter((form) => form.usage === 'BASELINE') ?? [],
);
const followupChoices = computed(
  () => options.value?.forms.filter((form) => form.usage === 'FOLLOWUP') ?? [],
);
const plans = computed(() =>
  (options.value?.plans ?? []).map((plan) => ({
    label: `${plan.name} · v${plan.version}`,
    value: plan.id,
  })),
);
const planIsSelectable = computed(() =>
  plans.value.some((plan) => plan.value === planId.value),
);
const nodes = computed(() => {
  if (!isEditor.value || !planIsSelectable.value)
    return preview.value?.nodes ?? [];
  return (
    options.value?.nodes.filter((node) => node.planId === planId.value) ?? []
  );
});
const missing = computed(() => missingNodes(nodes.value, bindings.value));
const columns = [
  { dataIndex: 'groupName', title: '子计划' },
  { dataIndex: 'name', title: '节点' },
  { key: 'type', title: '类型' },
  { key: 'form', title: '采集表单版本' },
];

function apply(value?: ResearchProtocolPreview) {
  preview.value = value;
  planId.value = value?.protocol.planId;
  baseline.value = value?.protocol.baseline;
  bindings.value = Object.fromEntries(
    value?.protocol.nodes.map((node) => [node.nodeId, node.form]) ?? [],
  );
}

function fail(problem: unknown) {
  const failure = researchError(problem);
  if (isResearchDenied(failure.code)) {
    apply();
    conflict.value = undefined;
    options.value = undefined;
    emit('denied');
    return '';
  }
  return failure.message;
}

async function load() {
  const id = ++sequence;
  loading.value = true;
  loadError.value = '';
  try {
    const [catalog, stored] = await Promise.all([
      isEditor.value
        ? fetchResearchProtocolOptions(props.projectId)
        : undefined,
      'id' in props.action
        ? previewResearchProtocol(props.projectId, props.action.id)
        : undefined,
    ]);
    if (id !== sequence) return;
    options.value = catalog;
    if (
      stored?.protocol.status === 'PUBLISHED' &&
      (currentMode.value === 'edit' || currentMode.value === 'publish')
    ) {
      currentMode.value = 'preview';
    }
    apply(stored);
  } catch (error) {
    if (id === sequence) loadError.value = fail(error);
  } finally {
    if (id === sequence) loading.value = false;
  }
}

function planChanged(value: unknown) {
  const selected = typeof value === 'string' ? value : undefined;
  if (selected === planId.value) return;
  planId.value = selected;
  bindings.value = {};
}

function label(value?: ResearchFormRef) {
  return value ? `${value.formCode} · v${value.formVersion}` : '未绑定';
}

function formOptions(choices: ResearchFormOption[], current?: ResearchFormRef) {
  const items = choices.map((form) => ({
    disabled: false,
    label: `${form.name} · v${form.formVersion}`,
    value: formKey(form),
  }));
  if (current && !choices.some((form) => formKey(form) === formKey(current))) {
    items.push({
      disabled: true,
      label: label(current),
      value: formKey(current),
    });
  }
  return items;
}

function selectForm(choices: ResearchFormOption[], key: unknown) {
  return choices.find((form) => formKey(form) === key);
}

async function refreshConflict(problem: unknown) {
  const failure = researchError(problem);
  if (
    (failure.code !== 40_900 && failure.code !== 40_901) ||
    !('id' in props.action)
  ) {
    actionError.value = fail(problem);
    return;
  }
  try {
    const latest = await previewResearchProtocol(
      props.projectId,
      props.action.id,
    );
    if (!active) return;
    if (latest.protocol.status === 'PUBLISHED') {
      conflict.value = undefined;
      currentMode.value = 'preview';
      apply(latest);
      actionError.value = '该方案已发布，当前显示服务器版本。';
    } else if (currentMode.value === 'publish') {
      apply(latest);
      actionError.value = '方案已有新修改，请核对后重新发布。';
    } else {
      conflict.value = latest;
    }
  } catch (refreshError) {
    if (active) actionError.value = fail(refreshError);
  }
}

function useServerVersion() {
  apply(conflict.value);
  conflict.value = undefined;
  actionError.value = '';
}

async function save(baseVersion = preview.value?.protocol.version ?? 0) {
  if (busy.value) return;
  actionError.value = '';
  if (
    !planId.value ||
    !planIsSelectable.value ||
    !baseline.value ||
    !baselineChoices.value.some(
      (form) => formKey(form) === formKey(baseline.value),
    )
  ) {
    actionError.value = '请选择已发布的基线表单版本和随访计划版本';
    return;
  }
  const editing = currentMode.value === 'edit' && 'id' in props.action;
  const draft = protocolDraft(
    planId.value,
    baseline.value,
    nodes.value,
    bindings.value,
    editing ? baseVersion : 0,
  );
  busy.value = true;
  conflict.value = undefined;
  try {
    await (editing && 'id' in props.action
      ? saveResearchProtocol(props.projectId, props.action.id, draft)
      : createResearchProtocol(props.projectId, draft));
    if (!active) return;
    message.success('方案草稿已保存');
    emit('changed');
  } catch (error) {
    if (active) await refreshConflict(error);
  } finally {
    busy.value = false;
  }
}

async function publish() {
  const current = preview.value;
  if (
    busy.value ||
    !current ||
    current.protocol.status !== 'DRAFT' ||
    current.plan?.status !== 'PUBLISHED' ||
    missing.value.length > 0
  )
    return;
  busy.value = true;
  actionError.value = '';
  try {
    await publishResearchProtocol(
      props.projectId,
      current.protocol.id,
      current.protocol.version,
    );
    if (!active) return;
    message.success('研究方案已发布');
    emit('changed');
  } catch (error) {
    if (active) await refreshConflict(error);
  } finally {
    busy.value = false;
  }
}

void load();
onUnmounted(() => {
  active = false;
  sequence++;
});
</script>

<template>
  <section>
    <div class="mb-4 flex flex-wrap items-center justify-between gap-4">
      <h3 class="font-semibold">{{ title }}</h3>
      <Button :disabled="busy" @click="emit('back')">返回方案列表</Button>
    </div>
    <Skeleton v-if="loading" active />
    <Alert v-else-if="loadError" :message="loadError" show-icon type="error">
      <template #action>
        <Button size="small" @click="load">重试</Button>
      </template>
    </Alert>
    <template v-else>
      <Alert
        v-if="actionError"
        :message="actionError"
        class="mb-4"
        show-icon
        type="error"
      />
      <Alert
        v-if="conflict"
        class="mb-4"
        message="方案草稿已被修改，请选择如何处理。"
        show-icon
        type="warning"
      >
        <template #action>
          <Space wrap>
            <Button size="small" @click="useServerVersion">
              载入服务器版本
            </Button>
            <Button
              :loading="busy"
              size="small"
              type="primary"
              @click="save(conflict?.protocol.version)"
            >
              保留我的并覆盖
            </Button>
          </Space>
        </template>
      </Alert>
      <Form v-if="isEditor" layout="vertical" @submit.prevent>
        <FormItem
          html-for="research-baseline-version"
          label="基线表单版本"
          required
        >
          <Select
            :disabled="busy"
            id="research-baseline-version"
            aria-label="基线表单版本"
            :options="formOptions(baselineChoices, baseline)"
            :value="formKey(baseline)"
            option-filter-prop="label"
            placeholder="选择已发布的基线表单版本"
            show-search
            @change="baseline = selectForm(baselineChoices, $event)"
          />
        </FormItem>
        <FormItem
          html-for="research-plan-version"
          label="随访计划版本"
          required
        >
          <Select
            :disabled="busy"
            id="research-plan-version"
            aria-label="随访计划版本"
            :options="plans"
            :value="planIsSelectable ? planId : undefined"
            option-filter-prop="label"
            placeholder="选择已发布的随访计划版本"
            show-search
            @change="planChanged"
          />
          <Alert
            v-if="planId && !planIsSelectable"
            class="mt-4"
            message="原计划版本已不可选，请选择已发布的计划版本。"
            show-icon
            type="warning"
          />
        </FormItem>
      </Form>
      <Descriptions
        v-else-if="preview"
        :column="2"
        bordered
        class="mb-4"
        size="small"
      >
        <DescriptionsItem label="基线表单版本">
          {{ label(baseline) }}
        </DescriptionsItem>
        <DescriptionsItem label="随访计划版本">
          {{
            preview.plan
              ? `${preview.plan.name} · v${preview.plan.version}`
              : '计划版本不可用'
          }}
        </DescriptionsItem>
        <DescriptionsItem label="方案状态">
          {{ preview.protocol.status === 'PUBLISHED' ? '已发布' : '草稿' }}
        </DescriptionsItem>
      </Descriptions>

      <Alert
        v-if="
          currentMode === 'publish' && preview?.plan?.status !== 'PUBLISHED'
        "
        class="mb-4"
        message="随访计划版本已不可用，请在草稿中重新选择。"
        show-icon
        type="warning"
      />
      <Alert
        v-if="missing.length > 0"
        :message="`缺少采集表单的节点：${missing.map((node) => node.name).join('、')}`"
        class="mb-4"
        show-icon
        type="warning"
      />
      <Table
        v-if="nodes.length > 0"
        :columns="columns"
        :data-source="nodes"
        :pagination="false"
        row-key="id"
        size="small"
      >
        <template #bodyCell="{ column, record }">
          <span v-if="column.key === 'type'">{{
            record.taskType === 'FORM' ? '采集' : '提醒'
          }}</span>
          <template v-if="column.key === 'form'">
            <span v-if="record.taskType === 'REMINDER'">无需表单</span>
            <Select
              v-else-if="isEditor"
              :allow-clear="true"
              :aria-label="`${record.name}采集表单版本`"
              :id="`research-node-${record.id}`"
              :disabled="busy || !planIsSelectable"
              :options="formOptions(followupChoices, bindings[record.id])"
              :value="formKey(bindings[record.id])"
              class="w-full"
              option-filter-prop="label"
              placeholder="选择采集表单版本"
              show-search
              @change="
                bindings[record.id] = selectForm(followupChoices, $event)
              "
            />
            <Tag v-else-if="!bindings[record.id]" color="warning">未绑定</Tag>
            <span v-else>{{ label(bindings[record.id]) }}</span>
          </template>
        </template>
      </Table>
      <Empty v-else-if="planId" description="该计划版本没有可展示的节点" />
      <div
        v-if="isEditor || currentMode === 'publish'"
        class="mt-4 flex justify-end"
      >
        <Button
          v-if="isEditor"
          :disabled="!!conflict"
          :loading="busy"
          type="primary"
          @click="save()"
        >
          保存草稿
        </Button>
        <Button
          v-else
          :disabled="
            missing.length > 0 || preview?.plan?.status !== 'PUBLISHED'
          "
          :loading="busy"
          type="primary"
          @click="publish"
        >
          确认发布
        </Button>
      </div>
    </template>
  </section>
</template>
