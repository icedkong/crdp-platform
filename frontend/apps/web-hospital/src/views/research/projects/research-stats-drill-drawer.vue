<script lang="ts" setup>
/**
 * RS-13 / RS-16：研究统计明细抽屉（research-pages.md「研究统计与导出」）。右侧 80%，每页 20 条；
 * 列随指标变化。明细 total 与点击的数字不一致时提示「统计结果或可见范围已变化」。
 * 患者姓名与病案号是服务端按接收人字段策略脱敏后的值，列表不提供逐行明文。
 */
import type {
  ResearchStatsFilters,
  ResearchStatsItem,
  ResearchStatsMetric,
} from '@crdp/api';

import { ref, watch } from 'vue';

import { Alert, Button, Drawer, Empty, Skeleton, Table } from 'ant-design-vue';

import { fetchResearchStatsDrill } from '#/api/core/research-stats';

import { isResearchDenied, researchError } from './logic';
import {
  drillCellText,
  drillColumns,
  metricTitle,
} from './project-statistics-logic';

const props = defineProps<{
  /** 点击的数字（指标卡或分组表）；与明细 total 不一致时提示。 */
  expected: null | number;
  filters: ResearchStatsFilters;
  metric: ResearchStatsMetric;
  open: boolean;
  projectId: string;
}>();
const emit = defineEmits<{
  /** 项目成员身份或权限已变化。 */
  denied: [];
  'update:open': [open: boolean];
}>();

const rows = ref<ResearchStatsItem[]>([]);
const total = ref(0);
const page = ref(1);
const loading = ref(false);
const error = ref('');
let generation = 0;

async function load() {
  const current = ++generation;
  error.value = '';
  rows.value = [];
  if (!props.open) return;
  loading.value = true;
  try {
    const result = await fetchResearchStatsDrill(
      props.projectId,
      props.metric,
      page.value,
      props.filters,
    );
    if (current !== generation) return;
    rows.value = result.items;
    total.value = result.total;
  } catch (error_) {
    if (current !== generation) return;
    const failure = researchError(error_);
    if (isResearchDenied(failure.code)) emit('denied');
    else error.value = failure.message;
  } finally {
    if (current === generation) loading.value = false;
  }
}

function changePage(value: number) {
  page.value = value;
  void load();
}

watch(
  () => [props.open, props.metric, props.filters, props.projectId],
  () => {
    page.value = 1;
    void load();
  },
  { immediate: true },
);

const columns = (metric: ResearchStatsMetric) => [
  { dataIndex: 'itemId', title: '序号', width: 70 },
  ...drillColumns(metric),
];
</script>

<template>
  <Drawer
    :open="open"
    placement="right"
    :title="`${metricTitle(metric)}明细`"
    width="80%"
    @close="emit('update:open', false)"
  >
    <Alert
      v-if="!loading && !error && expected !== null && total !== expected"
      class="mb-4"
      data-testid="research-drill-changed"
      message="统计结果或可见范围已变化，以下为当前可查看的明细。"
      show-icon
      type="warning"
    />
    <Skeleton v-if="loading" active />
    <Alert v-else-if="error" :message="error" show-icon type="error">
      <template #action>
        <Button size="small" @click="load">重试</Button>
      </template>
    </Alert>
    <template v-else>
      <Table
        :columns="columns(metric)"
        :data-source="rows"
        :pagination="{
          current: page,
          pageSize: 20,
          showSizeChanger: false,
          total,
        }"
        :row-key="
          (row: ResearchStatsItem) =>
            `${row.enrollmentId}:${row.itemId}:${row.recordId ?? ''}`
        "
        size="small"
        @change="
          (pagination: { current?: number }) =>
            changePage(pagination.current ?? 1)
        "
      >
        <template #emptyText>
          <Empty description="暂无可见的研究数据" />
        </template>
        <template #bodyCell="{ column, record }">
          <span>{{
            drillCellText(record as ResearchStatsItem, String(column.key))
          }}</span>
        </template>
      </Table>
      <p class="hint mt-2">共 {{ total }} 条 · 患者姓名与病案号为脱敏值</p>
    </template>
  </Drawer>
</template>

<style scoped>
.hint {
  font-size: 12px;
  color: rgb(0 0 0 / 45%);
}
</style>
