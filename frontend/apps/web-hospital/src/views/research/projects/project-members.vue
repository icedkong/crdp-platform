<script lang="ts" setup>
import type { ResearchMemberView, ResearchProjectView } from '@crdp/api';

import { onUnmounted, ref } from 'vue';

import {
  Alert,
  Button,
  Empty,
  message,
  Modal,
  Pagination,
  Skeleton,
  Table,
  Tag,
} from 'ant-design-vue';

import {
  addResearchMember,
  fetchResearchProject,
  listResearchMembers,
  removeResearchMember,
} from '#/api/core/research';

import { isResearchDenied, researchError } from './logic';
import ResearchUserPicker from './research-user-picker.vue';

const props = defineProps<{ project: ResearchProjectView }>();
const emit = defineEmits<{
  denied: [];
  updated: [project: ResearchProjectView];
}>();

const items = ref<ResearchMemberView[]>([]);
const total = ref(0);
const page = ref(1);
const version = ref(props.project.version);
const busy = ref(false);
const loading = ref(false);
const conflict = ref(false);
const error = ref('');
const actionError = ref('');
const action = ref<'add' | 'remove'>();
const user = ref<string>();
const removing = ref<ResearchMemberView>();
let active = true;
let sequence = 0;

const columns = [
  { dataIndex: 'displayName', title: '姓名' },
  { key: 'role', title: '角色' },
  { key: 'actions', title: '操作' },
];

function handleFailure(problem: unknown) {
  const failure = researchError(problem);
  if (isResearchDenied(failure.code)) {
    items.value = [];
    action.value = undefined;
    emit('denied');
    return '';
  }
  return failure.message;
}

async function load(checkVersion = false) {
  const id = ++sequence;
  loading.value = true;
  items.value = [];
  error.value = '';
  try {
    if (checkVersion) {
      const latest = await fetchResearchProject(props.project.id);
      if (!active || id !== sequence) return;
      version.value = latest.version;
      emit('updated', latest);
    }
    const data = await listResearchMembers(props.project.id, page.value);
    if (!active || id !== sequence) return;
    if (data.items.length === 0 && page.value > 1) {
      page.value = Math.max(1, Math.ceil(data.total / 20));
      void load();
      return;
    }
    items.value = data.items;
    total.value = data.total;
  } catch (error_) {
    if (active && id === sequence) error.value = handleFailure(error_);
  } finally {
    if (active && id === sequence) loading.value = false;
  }
}

function openAdd() {
  user.value = undefined;
  actionError.value = '';
  action.value = 'add';
}

function openRemove(userId: string, displayName: string) {
  if (userId === props.project.leadUserId) return;
  removing.value = { displayName, role: 'MEMBER', userId };
  actionError.value = '';
  action.value = 'remove';
}

async function update() {
  if (busy.value || !action.value) return;
  const add = action.value === 'add';
  const target = add ? user.value : removing.value?.userId;
  if (!target || target === props.project.leadUserId) {
    actionError.value = '请选择一位普通成员';
    return;
  }
  busy.value = true;
  actionError.value = '';
  conflict.value = false;
  try {
    const change = add ? addResearchMember : removeResearchMember;
    const latest = await change(props.project.id, target, version.value);
    if (!active) return;
    version.value = latest.version;
    emit('updated', latest);
    action.value = undefined;
    if (add) page.value = 1;
    message.success(add ? '成员已添加' : '成员已移除');
    await load();
  } catch (error_) {
    if (!active) return;
    if (researchError(error_).code === 40_900) {
      action.value = undefined;
      conflict.value = true;
      await load(true);
    } else {
      actionError.value = handleFailure(error_);
    }
  } finally {
    busy.value = false;
  }
}

function onPage(value: number) {
  page.value = value;
  void load();
}

void load();
onUnmounted(() => {
  active = false;
});
</script>

<template>
  <section>
    <div class="mb-4 flex items-center justify-between gap-4">
      <h3 class="font-semibold">项目成员</h3>
      <Button :disabled="loading || !!error" type="primary" @click="openAdd">
        添加成员
      </Button>
    </div>
    <Alert
      v-if="conflict"
      class="mb-4"
      message="成员列表已发生变化，请核对后重试。"
      show-icon
      type="warning"
    />
    <Skeleton v-if="loading" active />
    <Alert v-else-if="error" :message="error" show-icon type="error">
      <template #action>
        <Button size="small" @click="load(true)">重试</Button>
      </template>
    </Alert>
    <Table
      v-else-if="items.length > 0"
      :columns="columns"
      :data-source="items"
      :pagination="false"
      row-key="userId"
    >
      <template #bodyCell="{ column, record }">
        <Tag
          v-if="column.key === 'role'"
          :color="record.role === 'LEAD' ? 'processing' : undefined"
        >
          {{ record.role === 'LEAD' ? '负责人' : '普通成员' }}
        </Tag>
        <Button
          v-if="column.key === 'actions' && record.role !== 'LEAD'"
          danger
          type="link"
          @click="openRemove(record.userId, record.displayName)"
        >
          移除
        </Button>
      </template>
    </Table>
    <Empty v-else description="暂无项目成员" />
    <Pagination
      v-if="!loading && !error && total > 20"
      :current="page"
      :page-size="20"
      :show-size-changer="false"
      :total="total"
      class="mt-4 text-right"
      @change="onPage"
    />

    <Modal
      :confirm-loading="busy"
      :mask-closable="false"
      :ok-text="action === 'add' ? '添加' : '移除'"
      :ok-button-props="{ danger: action === 'remove' }"
      :open="!!action"
      :title="action === 'add' ? '添加成员' : '移除成员'"
      destroy-on-close
      @cancel="!busy && (action = undefined)"
      @ok="update"
    >
      <Alert
        v-if="actionError"
        :message="actionError"
        class="mb-4"
        show-icon
        type="error"
      />
      <ResearchUserPicker
        v-if="action === 'add'"
        :value="user"
        @change="user = $event"
      />
      <p v-else>确认移除成员「{{ removing?.displayName }}」？</p>
    </Modal>
  </section>
</template>
