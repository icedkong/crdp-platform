<script lang="ts" setup>
/**
 * RS-11 / RS-16：研究联系记录（research-pages.md「研究联系记录与前次对比」）。
 * 患者详情「参与研究」里按入组列出沟通记录：新增、编辑、删除，可关联本入组的任务。
 * 写入只在入组在组且具备编辑权限时可用，退出后只读；与患者主档的「沟通记录」页签
 * 各自独立，两边都不显示对方的数据。查看 research:contact:view，写入 research:contact:edit。
 */
import type { ResearchContactView, ResearchEnrollmentView } from '@crdp/api';

import { computed, onMounted, reactive, ref, watch } from 'vue';

import {
  CONTACT_METHOD_OPTIONS,
  CONTACT_RESULT_OPTIONS,
  contactMethodText,
  contactResultText,
} from '@crdp/api';
import {
  Alert,
  Button,
  DatePicker,
  Empty,
  Form,
  FormItem,
  message,
  Modal,
  Pagination,
  Select,
  Skeleton,
  Table,
  Textarea,
} from 'ant-design-vue';

import { listResearchTasks } from '#/api/core/research';
import {
  createResearchContact,
  deleteResearchContact,
  listResearchContacts,
  updateResearchContact,
} from '#/api/core/research-contact';
import { usePermission } from '#/reference/use-permission';

import { isResearchDenied, researchError } from '../projects/logic';
import {
  canEditResearchContacts,
  emptyResearchContactForm,
  researchContactError,
  researchContactFormError,
  researchContactFormOf,
  researchContactPayload,
  researchContactTaskText,
} from './research-contacts-logic';

const props = defineProps<{
  enrollment: ResearchEnrollmentView;
  patientId: string;
}>();
const emit = defineEmits<{
  /** 入组状态或权限已变化（40400 / 40901 等）：父级重新加载入组与任务。 */
  refresh: [];
}>();
const { hasPermission } = usePermission();
const editable = computed(() =>
  canEditResearchContacts(
    props.enrollment.status,
    hasPermission('research:contact:edit'),
  ),
);

const rows = ref<ResearchContactView[]>([]);
const page = ref(1);
const total = ref(0);
const loading = ref(false);
const error = ref('');
let sequence = 0;

/** 关联任务候选：只列本入组的任务（最多前 100 条）。 */
const taskOptions = ref<Array<{ label: string; value: string }>>([]);
async function loadTasks() {
  const options: Array<{ label: string; value: string }> = [];
  try {
    for (let pageNo = 1; pageNo <= 5; pageNo++) {
      const result = await listResearchTasks(
        props.patientId,
        props.enrollment.id,
        pageNo,
      );
      for (const task of result.items)
        options.push({
          label: researchContactTaskText(task),
          value: task.id,
        });
      if (options.length >= result.total) break;
    }
  } catch {
    // 任务列表读取失败只影响「关联任务」下拉，不影响联系记录本身
  }
  taskOptions.value = options;
}

async function load() {
  const token = ++sequence;
  const enrollment = props.enrollment.id;
  loading.value = true;
  error.value = '';
  try {
    const result = await listResearchContacts(
      props.patientId,
      enrollment,
      page.value,
    );
    if (token !== sequence) return;
    rows.value = result.items;
    total.value = result.total;
  } catch (error_) {
    if (token !== sequence) return;
    const failure = researchError(error_);
    if (isResearchDenied(failure.code)) emit('refresh');
    else error.value = failure.message;
  } finally {
    if (token === sequence) loading.value = false;
  }
}

function turn(pageNo: number) {
  page.value = pageNo;
  void load();
}

// ---------------------------------------------------------------- 记录沟通

const dialogOpen = ref(false);
const editing = ref<null | ResearchContactView>(null);
const form = reactive(emptyResearchContactForm());
const saving = ref(false);
const dialogError = ref('');

function openDialog(row: null | ResearchContactView = null) {
  if (!editable.value) return;
  editing.value = row;
  Object.assign(
    form,
    row ? researchContactFormOf(row) : emptyResearchContactForm(),
  );
  dialogError.value = '';
  dialogOpen.value = true;
  if (taskOptions.value.length === 0) void loadTasks();
}

async function save() {
  const invalid = researchContactFormError(form);
  if (invalid) {
    dialogError.value = invalid;
    return;
  }
  saving.value = true;
  dialogError.value = '';
  const row = editing.value;
  const token = sequence;
  try {
    if (row) {
      await updateResearchContact(
        props.patientId,
        props.enrollment.id,
        row.id,
        researchContactPayload(form, row.version),
      );
      message.success('联系记录已修改');
    } else {
      await createResearchContact(
        props.patientId,
        props.enrollment.id,
        researchContactPayload(form),
      );
      message.success('已记录本次沟通');
    }
    if (token !== sequence) return;
    dialogOpen.value = false;
    void load();
  } catch (error_) {
    if (token !== sequence) return;
    const failure = researchError(error_);
    if (isResearchDenied(failure.code) || failure.code === 40_901) {
      dialogOpen.value = false;
      message.warning(failure.message);
      emit('refresh');
    } else if (failure.code === 40_900) {
      dialogOpen.value = false;
      message.warning(researchContactError(failure.code, failure.message));
      void load();
    } else dialogError.value = failure.message;
  } finally {
    saving.value = false;
  }
}

// ---------------------------------------------------------------- 删除

const removing = ref<null | ResearchContactView>(null);
const deleting = ref(false);

function askRemove(row: ResearchContactView) {
  if (!editable.value) return;
  removing.value = row;
}

async function remove() {
  const row = removing.value;
  if (!row || deleting.value) return;
  deleting.value = true;
  const token = sequence;
  try {
    await deleteResearchContact(
      props.patientId,
      props.enrollment.id,
      row.id,
      row.version,
    );
    if (token !== sequence) return;
    removing.value = null;
    message.success('联系记录已删除');
    void load();
  } catch (error_) {
    if (token !== sequence) return;
    const failure = researchError(error_);
    removing.value = null;
    if (isResearchDenied(failure.code) || failure.code === 40_901) {
      message.warning(failure.message);
      emit('refresh');
    } else {
      message.warning(researchContactError(failure.code, failure.message));
      if (failure.code === 40_900) void load();
    }
  } finally {
    deleting.value = false;
  }
}

watch(
  () => props.enrollment.id,
  () => {
    page.value = 1;
    dialogOpen.value = false;
    removing.value = null;
    taskOptions.value = [];
    rows.value = [];
    void load();
  },
);
onMounted(() => void load());
defineExpose({ reload: load });

const columns = [
  { key: 'method', title: '联系方式', width: 100 },
  { key: 'result', title: '结果', width: 100 },
  { key: 'task', title: '关联任务', width: 220 },
  { key: 'contactTime', title: '联系时间', width: 150 },
  { key: 'nextContactTime', title: '下次联系时间', width: 150 },
  { dataIndex: 'note', title: '备注' },
  { key: 'actions', title: '操作', width: 130 },
];
</script>

<template>
  <div class="mb-3 flex items-center justify-between gap-3">
    <span class="hint">
      只记录本次研究入组的沟通，与患者主档「沟通记录」互不显示{{
        enrollment.status === 'ACTIVE' ? '' : '；本次入组已退出，联系记录只读'
      }}
    </span>
    <Button
      v-if="editable"
      data-testid="research-contact-add"
      type="primary"
      @click="openDialog()"
    >
      记录沟通
    </Button>
  </div>
  <Skeleton v-if="loading" active />
  <Alert v-else-if="error" :message="error" show-icon type="error">
    <template #action>
      <Button size="small" @click="load">重试</Button>
    </template>
  </Alert>
  <Table
    v-else
    :columns="columns"
    :data-source="rows"
    :pagination="false"
    row-key="id"
    size="small"
  >
    <template #emptyText><Empty description="暂无联系记录" /></template>
    <template #bodyCell="{ column, record }">
      <span v-if="column.key === 'method'">
        {{ contactMethodText(record.method) }}
      </span>
      <span v-else-if="column.key === 'result'">
        {{ contactResultText(record.result) }}
      </span>
      <span v-else-if="column.key === 'task'">
        {{
          taskOptions.find((option) => option.value === record.taskId)?.label ??
          (record.taskId ? '本入组任务' : '—')
        }}
      </span>
      <span v-else-if="column.key === 'contactTime'">
        {{ record.contactTime?.slice(0, 16).replaceAll('T', ' ') ?? '—' }}
      </span>
      <span v-else-if="column.key === 'nextContactTime'">
        {{ record.nextContactTime?.slice(0, 16).replaceAll('T', ' ') ?? '—' }}
      </span>
      <template v-else-if="column.key === 'actions' && editable">
        <Button
          size="small"
          type="link"
          @click="openDialog(record as ResearchContactView)"
        >
          编辑
        </Button>
        <Button
          danger
          size="small"
          type="link"
          @click="askRemove(record as ResearchContactView)"
        >
          删除
        </Button>
      </template>
    </template>
  </Table>
  <Pagination
    v-if="!loading && total > 20"
    :current="page"
    :page-size="20"
    :show-size-changer="false"
    :total="total"
    class="mt-4 text-right"
    @change="turn"
  />

  <Modal
    :confirm-loading="saving"
    :open="dialogOpen"
    :title="editing ? '修改联系记录' : '记录沟通'"
    :width="520"
    cancel-text="取消"
    :ok-text="editing ? '保存' : '记录'"
    @cancel="!saving && (dialogOpen = false)"
    @ok="save"
  >
    <Alert
      v-if="dialogError"
      class="mb-4"
      :message="dialogError"
      show-icon
      type="error"
    />
    <Form layout="vertical" @submit.prevent>
      <FormItem v-if="editing" label="联系时间（不可修改）">
        <span>{{ form.contactTime?.replaceAll('T', ' ') ?? '—' }}</span>
      </FormItem>
      <FormItem v-else help="留空则取当前时间" label="联系时间（可选）">
        <DatePicker
          v-model:value="form.contactTime"
          show-time
          style="width: 100%"
          value-format="YYYY-MM-DDTHH:mm:ss"
        />
      </FormItem>
      <FormItem label="联系方式" required>
        <Select v-model:value="form.method" :options="CONTACT_METHOD_OPTIONS" />
      </FormItem>
      <FormItem label="结果" required>
        <Select v-model:value="form.result" :options="CONTACT_RESULT_OPTIONS" />
      </FormItem>
      <FormItem label="关联任务（可选，只列本次入组的任务）">
        <Select
          v-model:value="form.taskId"
          allow-clear
          :options="taskOptions"
          option-filter-prop="label"
          placeholder="不关联任务"
          show-search
        />
      </FormItem>
      <FormItem label="下次联系时间（可选）">
        <DatePicker
          v-model:value="form.nextContactTime"
          show-time
          style="width: 100%"
          value-format="YYYY-MM-DDTHH:mm:ss"
        />
      </FormItem>
      <FormItem label="备注（可选）">
        <Textarea v-model:value="form.note" :maxlength="2000" :rows="3" />
      </FormItem>
    </Form>
  </Modal>

  <Modal
    :confirm-loading="deleting"
    :open="Boolean(removing)"
    ok-text="删除"
    :ok-button-props="{ danger: true }"
    title="删除联系记录"
    :width="420"
    cancel-text="取消"
    @cancel="!deleting && (removing = null)"
    @ok="remove"
  >
    <p>
      确认删除
      {{ removing?.contactTime.slice(0, 16).replaceAll('T', ' ') }}
      的这条联系记录？删除后不可恢复。
    </p>
  </Modal>
</template>

<style scoped>
.hint {
  font-size: 12px;
  color: rgb(0 0 0 / 45%);
}
</style>
