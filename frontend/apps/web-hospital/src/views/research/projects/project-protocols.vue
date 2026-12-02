<script lang="ts" setup>
import type { ResearchProtocolView } from '@crdp/api';

import type { ProtocolAction } from './logic';

import { onUnmounted, ref, watch } from 'vue';

import {
  Alert,
  Button,
  Empty,
  Pagination,
  Skeleton,
  Space,
  Table,
  Tag,
} from 'ant-design-vue';

import { listResearchProtocols } from '#/api/core/research';

import { isResearchDenied, researchError } from './logic';
import ProtocolEditor from './protocol-editor.vue';

const props = defineProps<{
  canEdit: boolean;
  canPublish: boolean;
  projectId: string;
}>();
const emit = defineEmits<{ denied: [] }>();

const rows = ref<ResearchProtocolView[]>([]);
const action = ref<ProtocolAction>();
const page = ref(1);
const total = ref(0);
const loading = ref(false);
const error = ref('');
let sequence = 0;

const columns = [
  { dataIndex: 'id', title: '方案编号' },
  { key: 'baseline', title: '基线表单版本' },
  { key: 'status', title: '状态' },
  { key: 'actions', title: '操作' },
];

async function load() {
  const request = ++sequence;
  loading.value = true;
  error.value = '';
  rows.value = [];
  try {
    const data = await listResearchProtocols(props.projectId, page.value);
    if (request !== sequence) return;
    rows.value = data.items;
    total.value = data.total;
  } catch (error_) {
    if (request !== sequence) return;
    const failure = researchError(error_);
    if (isResearchDenied(failure.code)) emit('denied');
    else error.value = failure.message;
  } finally {
    if (request === sequence) loading.value = false;
  }
}

function close(changed = false) {
  action.value = undefined;
  if (changed) page.value = 1;
  void load();
}

function onPage(current: number) {
  page.value = current;
  void load();
}

watch(
  () => [props.canEdit, props.canPublish],
  () => close(),
);

void load();
onUnmounted(() => {
  sequence++;
});
</script>

<template>
  <ProtocolEditor
    v-if="action"
    :action="action"
    :project-id="projectId"
    @back="close()"
    @changed="close(true)"
    @denied="emit('denied')"
  />
  <section v-else>
    <div class="mb-4 flex items-center justify-between gap-4">
      <h3 class="font-semibold">研究方案</h3>
      <Button
        v-if="canEdit"
        type="primary"
        @click="action = { mode: 'create' }"
      >
        新建草稿
      </Button>
    </div>
    <Skeleton v-if="loading" active />
    <Alert v-else-if="error" :message="error" show-icon type="error">
      <template #action>
        <Button size="small" @click="load">重试</Button>
      </template>
    </Alert>
    <Table
      v-else-if="rows.length > 0"
      :columns="columns"
      :data-source="rows"
      :pagination="false"
      row-key="id"
    >
      <template #bodyCell="{ column, record }">
        <span v-if="column.key === 'baseline'">
          {{ record.baseline.formCode }} · v{{ record.baseline.formVersion }}
        </span>
        <Tag
          v-if="column.key === 'status'"
          :color="record.status === 'PUBLISHED' ? 'success' : undefined"
        >
          {{ record.status === 'PUBLISHED' ? '已发布' : '草稿' }}
        </Tag>
        <Space v-if="column.key === 'actions'" wrap>
          <Button
            type="link"
            @click="action = { id: record.id, mode: 'preview' }"
          >
            预览
          </Button>
          <Button
            v-if="canEdit && record.status === 'DRAFT'"
            type="link"
            @click="action = { id: record.id, mode: 'edit' }"
          >
            编辑
          </Button>
          <Button
            v-if="canEdit && record.status === 'PUBLISHED'"
            type="link"
            @click="action = { id: record.id, mode: 'copy' }"
          >
            从此版本新建草稿
          </Button>
          <Button
            v-if="canPublish && record.status === 'DRAFT'"
            type="link"
            @click="action = { id: record.id, mode: 'publish' }"
          >
            发布
          </Button>
        </Space>
      </template>
    </Table>
    <Empty v-else description="暂无可查看的研究方案" />
    <Pagination
      v-if="!loading && !error && total > 20"
      :current="page"
      :page-size="20"
      :show-size-changer="false"
      :total="total"
      class="mt-4 text-right"
      @change="onPage"
    />
  </section>
</template>
