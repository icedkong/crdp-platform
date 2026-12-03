<script lang="ts" setup>
import type { ResearchWorkItem, TaskStatus } from '@crdp/api';

import { onUnmounted, ref } from 'vue';
import { useRouter } from 'vue-router';

import { taskDisplayStatus } from '@crdp/api';
import {
  Alert,
  Button,
  Empty,
  Pagination,
  Skeleton,
  Table,
} from 'ant-design-vue';

import { listResearchWork, openResearchTask } from '#/api/core/research';
import { usePermission } from '#/reference/use-permission';

import { researchRecordRoute } from '../participation/logic';
import { isResearchDenied, researchError } from './logic';

const props = defineProps<{ projectId: string }>();
const emit = defineEmits<{ denied: [] }>();
const { hasPermission } = usePermission();
const router = useRouter();
const page = ref(1);
const total = ref(0);
const rows = ref<ResearchWorkItem[]>([]);
const loading = ref(false);
const error = ref('');
const actionError = ref('');
const opening = ref('');
let sequence = 0;

const columns = [
  { dataIndex: 'nodeName', title: '研究节点' },
  { dataIndex: 'patientId', title: '患者编号' },
  { dataIndex: 'planDate', title: '计划日期' },
  { key: 'status', title: '状态' },
  { key: 'open', title: '操作' },
];

function failure(problem: unknown) {
  const result = researchError(problem);
  if (isResearchDenied(result.code)) {
    rows.value = [];
    emit('denied');
    return '';
  }
  return result.message;
}

async function load() {
  const token = ++sequence;
  loading.value = true;
  error.value = '';
  actionError.value = '';
  rows.value = [];
  try {
    const result = await listResearchWork(props.projectId, page.value);
    if (token !== sequence) return;
    rows.value = result.items;
    total.value = result.total;
  } catch (error_) {
    if (token === sequence) error.value = failure(error_);
  } finally {
    if (token === sequence) loading.value = false;
  }
}

async function open(row: ResearchWorkItem) {
  if (
    opening.value ||
    !hasPermission('research:record:edit') ||
    row.taskType !== 'FORM'
  )
    return;
  const token = sequence;
  opening.value = row.taskId;
  actionError.value = '';
  try {
    const record = await openResearchTask(
      row.patientId,
      row.enrollmentId,
      row.taskId,
    );
    if (token === sequence)
      void router.push(
        researchRecordRoute(row.patientId, row.enrollmentId, record.id),
      );
  } catch (error_) {
    if (token === sequence) actionError.value = failure(error_);
  } finally {
    opening.value = '';
  }
}
onUnmounted(() => {
  sequence++;
});
void load();
</script>

<template>
  <section>
    <h3 class="mb-4 font-semibold">研究待办</h3>
    <Skeleton v-if="loading" active />
    <Alert v-else-if="error" :message="error" show-icon type="error">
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
      <Table
        :columns="columns"
        :data-source="rows"
        :pagination="false"
        row-key="taskId"
      >
        <template #emptyText><Empty description="暂无研究待办" /></template>
        <template #bodyCell="{ column, record }">
          <span v-if="column.key === 'status'">{{
            taskDisplayStatus({ status: record.status as TaskStatus })
          }}</span>
          <Button
            v-if="
              column.key === 'open' &&
              record.taskType === 'FORM' &&
              hasPermission('research:record:edit')
            "
            type="link"
            :loading="opening === record.taskId"
            @click="open(record as ResearchWorkItem)"
          >
            录入随访
          </Button>
        </template>
      </Table>
      <Pagination
        v-if="total > 20"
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
    </template>
  </section>
</template>
