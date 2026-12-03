<script lang="ts" setup>
/**
 * RS-13 / RS-16：项目页「统计」分段（research-pages.md「研究统计与导出」），桌面与平板可用。
 * 三张指标卡（患者数、入组次数、完成访视数）、方案 / 病区 / 责任医生筛选、责任医生分组表，
 * 点数字看明细（明细抽屉）。筛选项只含可见入组对应的选项；数据范围为空时显示 0 与空表。
 * 「导出」只在具备敏感权限 research:stats:export 时出现。
 */
import type {
  ResearchDoctorWorkload,
  ResearchStatsCounts,
  ResearchStatsFilters,
  ResearchStatsMetric,
  ResearchStatsOptions,
} from '@crdp/api';

import { computed, ref, watch } from 'vue';

import {
  Alert,
  Button,
  Empty,
  Select,
  Skeleton,
  Table,
  Tooltip,
} from 'ant-design-vue';

import {
  fetchResearchDoctorWorkload,
  fetchResearchStats,
  fetchResearchStatsOptions,
} from '#/api/core/research-stats';
import StatCard from '#/components/followup/stat-card.vue';
import { usePermission } from '#/reference/use-permission';

import { isResearchDenied, researchError } from './logic';
import {
  metricTitle,
  RESEARCH_METRICS,
  UNASSIGNED_DOCTOR,
} from './project-statistics-logic';
import ResearchExportModal from './research-export-modal.vue';
import ResearchStatsDrillDrawer from './research-stats-drill-drawer.vue';

const props = defineProps<{ projectId: string }>();
const emit = defineEmits<{ denied: [] }>();
const { hasPermission } = usePermission();
const canExport = computed(() => hasPermission('research:stats:export'));
const canApprove = computed(() => hasPermission('research:export:approve'));

const filters = ref<ResearchStatsFilters>({});
const options = ref<null | ResearchStatsOptions>(null);
const counts = ref<null | ResearchStatsCounts>(null);
const workload = ref<ResearchDoctorWorkload[]>([]);
const loading = ref(false);
const error = ref('');
let generation = 0;

async function load() {
  const current = ++generation;
  error.value = '';
  loading.value = true;
  try {
    const [summary, groups, choices] = await Promise.all([
      fetchResearchStats(props.projectId, filters.value),
      fetchResearchDoctorWorkload(props.projectId, filters.value),
      options.value
        ? Promise.resolve(options.value)
        : fetchResearchStatsOptions(props.projectId),
    ]);
    if (current !== generation) return;
    counts.value = summary;
    workload.value = groups;
    options.value = choices;
  } catch (error_) {
    if (current !== generation) return;
    const failure = researchError(error_);
    if (isResearchDenied(failure.code)) emit('denied');
    else error.value = failure.message;
  } finally {
    if (current === generation) loading.value = false;
  }
}

function updateFilter(key: keyof ResearchStatsFilters, value: unknown) {
  const next = { ...filters.value };
  if (value === undefined || value === null) delete next[key];
  else Object.assign(next, { [key]: value });
  filters.value = next;
  void load();
}

/** 筛选下拉清空时回传 undefined，等价于不筛。 */
function selectValue(key: keyof ResearchStatsFilters) {
  return filters.value[key] === undefined
    ? undefined
    : String(filters.value[key]);
}

function select(key: keyof ResearchStatsFilters, value: unknown) {
  updateFilter(
    key,
    typeof value === 'string' && value !== '' ? Number(value) : undefined,
  );
}

/** 指标卡的数字；未加载时为 null（卡片显示「—」）。 */
function countOf(code: ResearchStatsMetric): null | number {
  if (!counts.value) return null;
  if (code === 'PATIENTS') return counts.value.patients;
  return code === 'ENROLLMENTS'
    ? counts.value.enrollments
    : counts.value.visits;
}

// ---------------------------------------------------------------- 明细

const drill = ref<{
  expected: null | number;
  filters: ResearchStatsFilters;
  metric: ResearchStatsMetric;
  open: boolean;
}>({
  expected: null,
  filters: {},
  metric: 'PATIENTS',
  open: false,
});

/**
 * 点数字看明细。指标卡带入当前筛选；责任医生分组表里的数字再限定到该医生
 * （doctorId=0 表示未分配），明细与被点的数字同一口径。
 */
function openDrill(
  metric: ResearchStatsMetric,
  expected: null | number,
  doctor?: ResearchDoctorWorkload,
) {
  drill.value = {
    expected,
    filters: doctor
      ? { ...filters.value, doctorId: Number(doctor.doctorId) }
      : filters.value,
    metric,
    open: true,
  };
}

const exportOpen = ref(false);
watch(
  () => props.projectId,
  () => void load(),
  { immediate: true },
);

const workloadColumns = [
  { dataIndex: 'label', title: '责任医生' },
  { key: 'patients', title: '患者数', width: 120 },
  { key: 'enrollments', title: '入组次数', width: 120 },
  { key: 'visits', title: '完成访视数', width: 120 },
];
</script>

<template>
  <div data-testid="research-statistics">
    <div class="mb-3 flex flex-wrap items-center justify-between gap-3">
      <h3 class="m-0 text-base font-semibold">研究统计</h3>
      <Button
        v-if="canExport"
        data-testid="research-export-open"
        type="primary"
        @click="exportOpen = true"
      >
        导出
      </Button>
    </div>
    <div class="mb-4 flex flex-wrap gap-3">
      <Select
        allow-clear
        class="w-48"
        data-testid="research-filter-protocol"
        :options="
          (options?.protocols ?? []).map((item) => ({
            label: item.label,
            value: item.id,
          }))
        "
        placeholder="方案"
        :value="selectValue('protocolId')"
        @change="(value: unknown) => select('protocolId', value)"
      />
      <Select
        allow-clear
        class="w-48"
        data-testid="research-filter-ward"
        :options="
          (options?.wards ?? []).map((item) => ({
            label: item.label,
            value: item.id,
          }))
        "
        placeholder="病区"
        :value="selectValue('wardId')"
        @change="(value: unknown) => select('wardId', value)"
      />
      <Select
        allow-clear
        class="w-48"
        data-testid="research-filter-doctor"
        :options="[
          UNASSIGNED_DOCTOR,
          ...(options?.doctors ?? []).map((item) => ({
            label: item.label,
            value: item.id,
          })),
        ]"
        placeholder="责任医生"
        :value="selectValue('doctorId')"
        @change="(value: unknown) => select('doctorId', value)"
      />
    </div>
    <Alert v-if="error" :message="error" class="mb-4" show-icon type="error">
      <template #action>
        <Button size="small" @click="load">重试</Button>
      </template>
    </Alert>
    <Skeleton v-else-if="loading && !counts" active />
    <template v-else>
      <div class="grid grid-cols-1 gap-4 md:grid-cols-3">
        <Tooltip
          v-for="metric in RESEARCH_METRICS"
          :key="metric.code"
          :title="metric.hint"
        >
          <StatCard
            :icon="metric.icon"
            :loading="loading"
            :metric-code="metric.code"
            :title="metric.title"
            :value="countOf(metric.code)"
            @drill="openDrill(metric.code, countOf(metric.code))"
          />
        </Tooltip>
      </div>
      <h4 class="mt-6 mb-2 font-semibold">责任医生分组</h4>
      <Table
        :columns="workloadColumns"
        :data-source="workload"
        :loading="loading"
        :pagination="false"
        row-key="doctorId"
        size="small"
      >
        <template #emptyText>
          <Empty description="暂无可见的研究数据" />
        </template>
        <template #bodyCell="{ column, record }">
          <Button
            v-if="
              typeof column.key === 'string' &&
              ['enrollments', 'patients', 'visits'].includes(column.key)
            "
            size="small"
            type="link"
            @click="
              openDrill(
                column.key.toUpperCase() as ResearchStatsMetric,
                record[column.key],
                record as ResearchDoctorWorkload,
              )
            "
          >
            {{ record[column.key] }}
          </Button>
        </template>
      </Table>
      <p class="hint mt-2">
        {{
          metricTitle('PATIENTS')
        }}按患者主档去重；入组次数含已退出的历史入组；完成访视数按已提交、有实际访视日期且未删除的研究随访记录计数。
      </p>
    </template>

    <ResearchStatsDrillDrawer
      v-model:open="drill.open"
      :expected="drill.expected"
      :filters="drill.filters"
      :metric="drill.metric"
      :project-id="projectId"
      @denied="emit('denied')"
    />
    <ResearchExportModal
      v-if="canExport"
      v-model:open="exportOpen"
      :can-approve="canApprove"
      :filters="filters"
      :options="options"
      :project-id="projectId"
      @denied="emit('denied')"
    />
  </div>
</template>

<style scoped>
.hint {
  font-size: 12px;
  color: rgb(0 0 0 / 45%);
}
</style>
