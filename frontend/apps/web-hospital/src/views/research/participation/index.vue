<script lang="ts" setup>
import type {
  ResearchEnrollmentOption,
  ResearchEnrollmentView,
  ResearchRecordView,
  ResearchTaskView,
  TaskStatus,
} from '@crdp/api';

import { computed, onMounted, onUnmounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';

import { useUserStore } from '@vben/stores';

import { taskDisplayStatus } from '@crdp/api';
import {
  Alert,
  Button,
  Card,
  Empty,
  message,
  Modal,
  Pagination,
  Segmented,
  Select,
  Skeleton,
  Space,
  Table,
  Tag,
} from 'ant-design-vue';

import {
  enrollInResearch,
  exitResearchEnrollment,
  listResearchEnrollmentOptions,
  listResearchEnrollments,
  listResearchRecords,
  listResearchTasks,
  openResearchTask,
} from '#/api/core/research';
import { useBreakpoint } from '#/reference/use-breakpoint';
import { usePermission } from '#/reference/use-permission';

import { isResearchDenied, researchError } from '../projects/logic';
import {
  canOpenResearchTask,
  enrollmentChoices,
  researchRecordRoute,
} from './logic';
import ResearchContacts from './research-contacts.vue';

const props = defineProps<{ patientId: string }>();
const { hasPermission } = usePermission();
const { isMobile } = useBreakpoint();
const router = useRouter();
const users = useUserStore();
const permissionVersion = computed(
  () =>
    (users.userInfo as null | { permissionVersion?: number })
      ?.permissionVersion,
);

const rows = ref<ResearchEnrollmentView[]>([]);
const page = ref(1);
const total = ref(0);
const loading = ref(false);
const error = ref('');
const selected = ref<ResearchEnrollmentView>();
const activity = ref<'contacts' | 'records' | 'tasks'>('tasks');
/** 联系记录页签只对具备查看权限的用户出现（RS-16）。 */
const activityOptions = computed(() => [
  { label: '研究任务', value: 'tasks' },
  { label: '随访记录', value: 'records' },
  ...(hasPermission('research:contact:view')
    ? [{ label: '联系记录', value: 'contacts' }]
    : []),
]);
const tasks = ref<ResearchTaskView[]>([]);
const records = ref<ResearchRecordView[]>([]);
const activityPage = ref(1);
const activityTotal = ref(0);
const activityLoading = ref(false);
const activityError = ref('');
const opening = ref('');
const dialog = ref<'exit' | 'join'>();
const target = ref<ResearchEnrollmentView>();
const options = ref<ResearchEnrollmentOption[]>([]);
const protocol = ref<string>();
const dialogLoading = ref(false);
const pending = ref(false);
const dialogError = ref('');
const choices = computed(() =>
  enrollmentChoices(options.value, target.value?.projectId),
);
let scope = 0;
let currentActivity = 0;
let currentDialog = 0;

function closeDialog() {
  currentDialog++;
  dialog.value = undefined;
  target.value = undefined;
  protocol.value = undefined;
  options.value = [];
  dialogError.value = '';
  dialogLoading.value = false;
}

async function load(keepSelection = false) {
  const token = ++scope;
  const prior = keepSelection ? selected.value?.id : undefined;
  selected.value = undefined;
  currentActivity++;
  tasks.value = [];
  records.value = [];
  rows.value = [];
  total.value = 0;
  error.value = '';
  loading.value = true;
  try {
    const result = await listResearchEnrollments(props.patientId, page.value);
    if (scope !== token) return;
    rows.value = result.items;
    total.value = result.total;
    const match = rows.value.find((row) => row.id === prior);
    if (match) selectEnrollment(match);
  } catch (error_) {
    if (scope === token) {
      const failure = researchError(error_);
      error.value = isResearchDenied(failure.code)
        ? '研究信息不可访问'
        : failure.message;
    }
  } finally {
    if (scope === token) loading.value = false;
  }
}

async function loadActivity() {
  const enrollment = selected.value;
  if (!enrollment || !hasPermission('research:record:view')) return;
  const request = ++currentActivity;
  activityError.value = '';
  activityLoading.value = activity.value !== 'contacts';
  tasks.value = [];
  records.value = [];
  if (activity.value === 'contacts') return; // 联系记录组件自行加载
  try {
    if (activity.value === 'tasks') {
      const result = await listResearchTasks(
        props.patientId,
        enrollment.id,
        activityPage.value,
      );
      if (request !== currentActivity) return;
      tasks.value = result.items;
      activityTotal.value = result.total;
    } else {
      const result = await listResearchRecords(
        props.patientId,
        enrollment.id,
        activityPage.value,
      );
      if (request !== currentActivity) return;
      records.value = result.items;
      activityTotal.value = result.total;
    }
  } catch (error_) {
    if (request !== currentActivity) return;
    const failure = researchError(error_);
    if (isResearchDenied(failure.code)) void load();
    else activityError.value = failure.message;
  } finally {
    if (request === currentActivity) activityLoading.value = false;
  }
}

function selectEnrollment(row: ResearchEnrollmentView) {
  selected.value = row;
  activity.value = 'tasks';
  activityPage.value = 1;
  void loadActivity();
}

function goRecord(enrollment: string, record: string) {
  void router.push(researchRecordRoute(props.patientId, enrollment, record));
}

async function openTask(row: ResearchTaskView) {
  const entry = selected.value;
  if (
    !entry ||
    opening.value ||
    !canOpenResearchTask(
      row,
      entry.status === 'ACTIVE',
      hasPermission('research:record:edit'),
    )
  )
    return;
  const token = scope;
  opening.value = row.id;
  try {
    const newRecord = row.recordId
      ? undefined
      : await openResearchTask(props.patientId, entry.id, row.id);
    const id = row.recordId ?? newRecord?.id;
    if (!id) return;
    if (scope === token && selected.value?.id === entry.id)
      goRecord(entry.id, id);
  } catch (error_) {
    if (scope !== token) return;
    const failure = researchError(error_);
    if (isResearchDenied(failure.code)) void load();
    else activityError.value = failure.message;
  } finally {
    opening.value = '';
  }
}

async function join(row?: ResearchEnrollmentView) {
  closeDialog();
  target.value = row;
  dialog.value = 'join';
  const request = ++currentDialog;
  dialogLoading.value = true;
  try {
    const result = await listResearchEnrollmentOptions(props.patientId);
    if (request === currentDialog) options.value = result;
  } catch (error_) {
    if (request !== currentDialog) return;
    const failure = researchError(error_);
    if (isResearchDenied(failure.code)) {
      closeDialog();
      void load();
    } else dialogError.value = failure.message;
  } finally {
    if (request === currentDialog) dialogLoading.value = false;
  }
}

function exit(row: ResearchEnrollmentView) {
  closeDialog();
  target.value = row;
  dialog.value = 'exit';
}

async function confirm() {
  const action = dialog.value;
  const entry = target.value;
  const choice = options.value.find(
    (option) => option.protocolId === protocol.value,
  );
  const request = currentDialog;
  if (
    pending.value ||
    (action === 'join' && !choice) ||
    (action === 'exit' && !entry)
  )
    return;
  pending.value = true;
  dialogError.value = '';
  try {
    if (
      action === 'join' &&
      choice &&
      hasPermission('research:enrollment:create')
    ) {
      await enrollInResearch(choice.projectId, {
        patientId: props.patientId,
        protocolId: choice.protocolId,
      });
      if (request !== currentDialog) return;
      page.value = 1;
      message.success('已加入研究');
    } else if (
      action === 'exit' &&
      entry &&
      hasPermission('research:enrollment:exit')
    ) {
      await exitResearchEnrollment(entry.projectId, entry.id, entry.version);
      if (request !== currentDialog) return;
      message.success('已退出本次入组');
    } else return;
    closeDialog();
    await load(true);
  } catch (error_) {
    if (request !== currentDialog) return;
    const failure = researchError(error_);
    if (
      isResearchDenied(failure.code) ||
      [40_900, 40_901, 40_902].includes(failure.code ?? 0)
    ) {
      closeDialog();
      if (!isResearchDenied(failure.code)) message.warning(failure.message);
      await load(true);
    } else dialogError.value = failure.message;
  } finally {
    pending.value = false;
  }
}

watch(permissionVersion, () => {
  closeDialog();
  void load();
});
function refreshVisible() {
  if (document.hidden) return;
  closeDialog();
  void load(true);
}

onMounted(() => document.addEventListener('visibilitychange', refreshVisible));
onUnmounted(() => {
  scope++;
  currentActivity++;
  closeDialog();
  document.removeEventListener('visibilitychange', refreshVisible);
});
void load();

const historyColumns = [
  { dataIndex: 'projectName', title: '项目' },
  { dataIndex: 'id', title: '入组编号' },
  { dataIndex: 'protocolId', title: '方案编号' },
  { key: 'status', title: '状态' },
  { key: 'actions', title: '操作' },
];
const taskColumns = [
  { dataIndex: 'nodeName', title: '节点' },
  { dataIndex: 'planDate', title: '计划日期' },
  { key: 'taskStatus', title: '状态' },
  { key: 'openTask', title: '操作' },
];
const recordColumns = [
  { dataIndex: 'nodeName', title: '节点' },
  { dataIndex: 'visitDate', title: '访视日期' },
  { key: 'form', title: '表单版本' },
  { key: 'recordStatus', title: '状态' },
  { key: 'openRecord', title: '操作' },
];
</script>

<template>
  <Card title="参与研究">
    <template #extra>
      <Button
        v-if="hasPermission('research:enrollment:create')"
        type="primary"
        @click="join()"
      >
        加入研究
      </Button>
    </template>
    <Skeleton v-if="loading" active />
    <Alert v-else-if="error" :message="error" show-icon type="error">
      <template #action>
        <Button size="small" @click="load()">重试</Button>
      </template>
    </Alert>
    <Empty v-else-if="rows.length === 0" description="暂无研究入组记录" />
    <template v-else>
      <div v-if="isMobile" class="flex flex-col gap-4">
        <Card
          v-for="row in rows"
          :key="row.id"
          size="small"
          :title="row.projectName"
        >
          <p>
            入组 #{{ row.id }} ·
            {{ row.status === 'ACTIVE' ? '在组' : '已退出' }}
          </p>
          <Space wrap>
            <Button
              v-if="hasPermission('research:record:view')"
              size="small"
              @click="selectEnrollment(row)"
            >
              任务与记录
            </Button>
            <Button
              v-if="hasPermission('research:baseline:view')"
              size="small"
              @click="
                router.push({
                  name: 'ResearchBaselineEdit',
                  params: { id: patientId, enrollmentId: row.id },
                })
              "
            >
              研究基线
            </Button>
            <Button
              v-if="
                row.status === 'ACTIVE' &&
                hasPermission('research:enrollment:exit')
              "
              size="small"
              danger
              @click="exit(row)"
            >
              退出
            </Button>
            <Button
              v-if="
                row.status === 'EXITED' &&
                hasPermission('research:enrollment:create')
              "
              size="small"
              @click="join(row)"
            >
              再次加入
            </Button>
          </Space>
        </Card>
      </div>
      <Table
        v-else
        :columns="historyColumns"
        :data-source="rows"
        :pagination="false"
        row-key="id"
      >
        <template #bodyCell="{ column, record }">
          <Tag
            v-if="column.key === 'status'"
            :color="record.status === 'ACTIVE' ? 'processing' : undefined"
          >
            {{ record.status === 'ACTIVE' ? '在组' : '已退出' }}
          </Tag>
          <Space v-if="column.key === 'actions'" wrap>
            <Button
              v-if="hasPermission('research:record:view')"
              type="link"
              @click="selectEnrollment(record as ResearchEnrollmentView)"
            >
              任务与记录
            </Button>
            <Button
              v-if="hasPermission('research:baseline:view')"
              type="link"
              @click="
                router.push({
                  name: 'ResearchBaselineEdit',
                  params: { id: patientId, enrollmentId: record.id },
                })
              "
            >
              研究基线
            </Button>
            <Button
              v-if="
                record.status === 'ACTIVE' &&
                hasPermission('research:enrollment:exit')
              "
              type="link"
              danger
              @click="exit(record as ResearchEnrollmentView)"
            >
              退出
            </Button>
            <Button
              v-if="
                record.status === 'EXITED' &&
                hasPermission('research:enrollment:create')
              "
              type="link"
              @click="join(record as ResearchEnrollmentView)"
            >
              再次加入
            </Button>
          </Space>
        </template>
      </Table>
    </template>
    <Pagination
      v-if="!loading && total > 20"
      :current="page"
      :page-size="20"
      :total="total"
      :show-size-changer="false"
      class="mt-4 text-right"
      @change="
        (value) => {
          page = value;
          void load();
        }
      "
    />
    <Card
      v-if="selected && hasPermission('research:record:view')"
      class="mt-4"
      size="small"
      :title="`${selected.projectName} · 入组 #${selected.id}`"
    >
      <Segmented
        v-model:value="activity"
        :options="activityOptions"
        class="mb-4"
        @change="
          () => {
            activityPage = 1;
            void loadActivity();
          }
        "
      />
      <Skeleton v-if="activityLoading" active />
      <Alert
        v-else-if="activityError"
        :message="activityError"
        show-icon
        type="error"
      >
        <template #action>
          <Button size="small" @click="loadActivity">重试</Button>
        </template>
      </Alert>
      <template v-else-if="isMobile">
        <ResearchContacts
          v-if="activity === 'contacts'"
          :enrollment="selected"
          :key="selected.id"
          :patient-id="patientId"
          @refresh="load(true)"
        />
        <div
          v-else-if="activity === 'tasks' && tasks.length > 0"
          class="flex flex-col gap-4"
        >
          <Card
            v-for="row in tasks"
            :key="row.id"
            size="small"
            :title="row.nodeName ?? '随访任务'"
          >
            <p>
              {{ row.planDate }} ·
              {{ taskDisplayStatus({ status: row.status as TaskStatus }) }}
            </p>
            <Button
              v-if="
                canOpenResearchTask(
                  row,
                  selected.status === 'ACTIVE',
                  hasPermission('research:record:edit'),
                )
              "
              size="small"
              :loading="opening === row.id"
              @click="openTask(row)"
            >
              {{ row.recordId ? '打开记录' : '录入随访' }}
            </Button>
          </Card>
        </div>
        <div
          v-else-if="activity === 'records' && records.length > 0"
          class="flex flex-col gap-4"
        >
          <Card
            v-for="row in records"
            :key="row.id"
            size="small"
            :title="row.nodeName ?? '随访记录'"
          >
            <p>
              {{ row.visitDate ?? '待提交' }} · {{ row.formCode }} v{{
                row.formVersion
              }}
            </p>
            <Button size="small" @click="goRecord(selected.id, row.id)">
              打开记录
            </Button>
          </Card>
        </div>
        <Empty
          v-else
          :description="activity === 'tasks' ? '暂无研究任务' : '暂无随访记录'"
        />
      </template>
      <ResearchContacts
        v-else-if="activity === 'contacts'"
        :enrollment="selected"
        :key="selected.id"
        :patient-id="patientId"
        @refresh="load(true)"
      />
      <Table
        v-else-if="activity === 'tasks'"
        :columns="taskColumns"
        :data-source="tasks"
        :pagination="false"
        row-key="id"
        size="small"
      >
        <template #emptyText><Empty description="暂无研究任务" /></template>
        <template #bodyCell="{ column, record }">
          <span v-if="column.key === 'taskStatus'">{{
            taskDisplayStatus({ status: record.status as TaskStatus })
          }}</span>
          <Button
            v-if="
              column.key === 'openTask' &&
              canOpenResearchTask(
                record as ResearchTaskView,
                selected.status === 'ACTIVE',
                hasPermission('research:record:edit'),
              )
            "
            type="link"
            :loading="opening === record.id"
            @click="openTask(record as ResearchTaskView)"
          >
            {{ record.recordId ? '打开记录' : '录入随访' }}
          </Button>
        </template>
      </Table>
      <Table
        v-else
        :columns="recordColumns"
        :data-source="records"
        :pagination="false"
        row-key="id"
        size="small"
      >
        <template #emptyText><Empty description="暂无随访记录" /></template>
        <template #bodyCell="{ column, record }">
          <span v-if="column.key === 'form'">
            {{ record.formCode }} v{{ record.formVersion }}
          </span>
          <span v-if="column.key === 'recordStatus'">{{
            record.status === 'SUBMITTED' ? '已提交' : '草稿'
          }}</span>
          <Button
            v-if="column.key === 'openRecord'"
            type="link"
            @click="goRecord(selected.id, record.id)"
          >
            打开记录
          </Button>
        </template>
      </Table>
      <Pagination
        v-if="!activityLoading && activityTotal > 20"
        :current="activityPage"
        :page-size="20"
        :total="activityTotal"
        :show-size-changer="false"
        class="mt-4 text-right"
        @change="
          (value) => {
            activityPage = value;
            void loadActivity();
          }
        "
      />
    </Card>
    <Modal
      :open="Boolean(dialog)"
      :title="
        dialog === 'exit' ? '退出研究' : target ? '再次加入研究' : '加入研究'
      "
      :confirm-loading="pending"
      :ok-button-props="{ disabled: dialog === 'join' && !protocol }"
      @cancel="!pending && closeDialog()"
      @ok="confirm"
    >
      <Alert
        v-if="dialogError"
        class="mb-4"
        :message="dialogError"
        show-icon
        type="error"
      />
      <p v-if="dialog === 'exit'">
        确认退出「{{ target?.projectName }}」的本次入组 #{{
          target?.id
        }}？已完成的记录仍可查阅。
      </p>
      <Skeleton v-else-if="dialogLoading" active />
      <Select
        v-else-if="choices.length > 0"
        v-model:value="protocol"
        class="w-full"
        :options="choices"
        placeholder="请选择研究及发布方案"
        option-filter-prop="label"
        show-search
      />
      <Empty v-else-if="!dialogError" description="暂无可加入的研究方案" />
    </Modal>
  </Card>
</template>
