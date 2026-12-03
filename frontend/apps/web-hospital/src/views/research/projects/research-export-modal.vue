<script lang="ts" setup>
/**
 * RS-13 / RS-16：研究统计导出弹窗（research-pages.md「研究统计与导出」），沿用患者导出弹窗的结构。
 * 三个页签：提交导出（指标 + 当前筛选 + 申请理由，提交需二次认证）、我的导出、待审批（具备
 * research:export:approve 才有）。导出权限 research:stats:export 是敏感权限：未放开时没有入口。
 * 下载需二次认证，生成 24 小时后不可下载；申请人不能自审。文件按带水印的 UTF-8 CSV 交付。
 */
import type {
  ResearchExportJob,
  ResearchStatsFilters,
  ResearchStatsMetric,
  ResearchStatsOptions,
} from '@crdp/api';

import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue';

import { useUserStore } from '@vben/stores';

import { isReauthCancelled } from '@crdp/api';
import {
  Alert,
  Button,
  Form,
  FormItem,
  message,
  Modal,
  Pagination,
  RadioButton,
  RadioGroup,
  Table,
  TabPane,
  Tabs,
  Tag,
  Textarea,
  Tooltip,
} from 'ant-design-vue';

import {
  approveResearchExport,
  downloadResearchExport,
  myResearchExports,
  pendingResearchExportApprovals,
  rejectResearchExport,
  submitResearchExport,
} from '#/api/core/research-stats';
import ReauthModal from '#/components/reauth-modal.vue';

import { isResearchDenied, researchError } from './logic';
import {
  EXPORT_REASON_MAX,
  exportActionError,
  exportDecisionError,
  exportExpired,
  exportFilterText,
  exportRequestError,
  exportStatusColor,
  exportStatusText,
  metricTitle,
  RESEARCH_METRICS,
} from './project-statistics-logic';

const props = defineProps<{
  canApprove: boolean;
  filters: ResearchStatsFilters;
  /** 筛选项（审批列表里把作业的筛选显示成文案）。 */
  options: null | ResearchStatsOptions;
  projectId: string;
}>();
const emit = defineEmits<{ denied: [] }>();
const open = defineModel<boolean>('open', { default: false });
const users = useUserStore();
const me = computed(() => String(users.userInfo?.userId));
const reauthModal = ref<InstanceType<typeof ReauthModal>>();

/** 失败处理：越范围 / 无权限关闭弹窗并通知父级；授权变化与状态冲突给出统一提示并刷新。 */
function failed(problem: unknown): boolean {
  const failure = researchError(problem);
  if (isResearchDenied(failure.code)) {
    open.value = false;
    emit('denied');
    return true;
  }
  message.error(exportActionError(failure.code, failure.message));
  void reloadMine();
  if (props.canApprove) void reloadPending();
  return false;
}

// ---------------------------------------------------------------- 提交

const activeTab = ref<'mine' | 'pending' | 'submit'>('submit');
const form = reactive({
  metric: undefined as ResearchStatsMetric | undefined,
  reason: '',
});
const submitting = ref(false);
const filterText = computed(() =>
  exportFilterText(props.filters, props.options),
);

async function submitExport() {
  const metric = form.metric;
  const error = exportRequestError(metric, form.reason);
  if (!metric || error) {
    if (error) message.warning(error);
    return;
  }
  submitting.value = true;
  try {
    const job = await reauthModal.value?.run((headers) =>
      submitResearchExport(
        props.projectId,
        {
          doctorId: props.filters.doctorId,
          metric,
          protocolId: props.filters.protocolId,
          reason: form.reason.trim(),
          wardId: props.filters.wardId,
        },
        headers,
      ),
    );
    if (!job) return;
    message.success(
      job.status === 'GENERATING'
        ? '导出已提交，文件生成后可在「我的导出」下载'
        : '导出申请已提交，待审批',
    );
    form.reason = '';
    activeTab.value = 'mine';
    await reloadMine();
  } catch (error_) {
    if (isReauthCancelled(error_)) return;
    failed(error_);
  } finally {
    submitting.value = false;
  }
}

// ---------------------------------------------------------------- 我的导出（生成中每 5 秒刷新）

const mine = ref<ResearchExportJob[]>([]);
const mineLoading = ref(false);
const minePage = ref(1);
const mineTotal = ref(0);
const now = ref(Date.now());
let timer: ReturnType<typeof setInterval> | undefined;

async function reloadMine() {
  mineLoading.value = true;
  try {
    const page = await myResearchExports(props.projectId, minePage.value);
    mine.value = page.items;
    mineTotal.value = page.total;
  } catch (error) {
    failed(error);
  } finally {
    mineLoading.value = false;
  }
}

const generating = computed(() =>
  mine.value.some((job) => job.status === 'GENERATING'),
);

function startTimer() {
  stopTimer();
  timer = setInterval(() => {
    now.value = Date.now();
    if (generating.value && !document.hidden) void reloadMine();
  }, 5000);
}

function stopTimer() {
  if (timer) clearInterval(timer);
  timer = undefined;
}

async function download(job: ResearchExportJob) {
  try {
    // 下载同为敏感操作：二次认证窗口内复用同一令牌
    await reauthModal.value?.run((headers) =>
      downloadResearchExport(
        props.projectId,
        job.id,
        job.fileName ?? '',
        headers,
      ),
    );
    message.success('已下载（含水印，24 小时内可重复下载）');
  } catch (error) {
    if (isReauthCancelled(error)) return;
    failed(error);
  }
}

// ---------------------------------------------------------------- 待审批

const pending = ref<ResearchExportJob[]>([]);
const pendingLoading = ref(false);
const pendingPage = ref(1);
const pendingTotal = ref(0);
const decision = reactive({
  approve: false,
  comment: '',
  error: '',
  job: null as null | ResearchExportJob,
  visible: false,
});
const deciding = ref(false);

async function reloadPending() {
  pendingLoading.value = true;
  try {
    const page = await pendingResearchExportApprovals(
      props.projectId,
      pendingPage.value,
    );
    pending.value = page.items;
    pendingTotal.value = page.total;
  } catch (error) {
    failed(error);
  } finally {
    pendingLoading.value = false;
  }
}

function askDecision(job: ResearchExportJob, approve: boolean) {
  decision.job = job;
  decision.approve = approve;
  decision.comment = '';
  decision.error = '';
  decision.visible = true;
}

async function decide() {
  const job = decision.job;
  if (!job || deciding.value) return;
  const error = exportDecisionError(decision.approve, decision.comment);
  if (error) {
    decision.error = error;
    return;
  }
  deciding.value = true;
  try {
    const action = decision.approve
      ? approveResearchExport
      : rejectResearchExport;
    await action(props.projectId, job.id, decision.comment.trim() || undefined);
    message.success(decision.approve ? '已通过，文件开始生成' : '已驳回');
    decision.visible = false;
    await reloadPending();
  } catch (error_) {
    decision.visible = false;
    failed(error_);
  } finally {
    deciding.value = false;
  }
}

const mineColumns = [
  { key: 'metric', title: '指标', width: 110 },
  { key: 'status', title: '状态', width: 100 },
  { dataIndex: 'rowCount', title: '行数', width: 80 },
  { key: 'filter', title: '筛选' },
  { dataIndex: 'reason', title: '申请理由' },
  { key: 'createdAt', title: '申请时间', width: 160 },
  { key: 'actions', title: '操作', width: 100 },
];
const pendingColumns = [
  { key: 'applicant', title: '申请人', width: 150 },
  { key: 'metric', title: '指标与筛选' },
  { dataIndex: 'rowCount', title: '行数', width: 80 },
  { dataIndex: 'reason', title: '申请理由' },
  { key: 'createdAt', title: '申请时间', width: 160 },
  { key: 'actions', title: '操作', width: 130 },
];

function timeText(value: null | string) {
  return value ? value.slice(0, 16).replaceAll('T', ' ') : '—';
}

watch(open, (value) => {
  if (!value) {
    stopTimer();
    return;
  }
  form.metric = undefined;
  form.reason = '';
  activeTab.value = 'submit';
  minePage.value = 1;
  pendingPage.value = 1;
  now.value = Date.now();
  void reloadMine();
  if (props.canApprove) void reloadPending();
  startTimer();
});
watch(activeTab, (tab) => {
  if (tab === 'pending' && props.canApprove) void reloadPending();
});
onBeforeUnmount(stopTimer);
</script>

<template>
  <Modal
    :footer="null"
    :open="open"
    title="导出研究统计"
    :width="760"
    @cancel="!submitting && (open = false)"
  >
    <Tabs v-model:active-key="activeTab">
      <TabPane key="submit" tab="提交导出">
        <Alert
          class="mb-4"
          message="导出内容按您当前的数据范围与筛选计算，文件含水印；单次最多 10000 行。"
          show-icon
          type="info"
        />
        <Form layout="vertical" @submit.prevent>
          <FormItem label="导出指标" required>
            <RadioGroup v-model:value="form.metric">
              <RadioButton
                v-for="item in RESEARCH_METRICS"
                :key="item.code"
                :value="item.code"
              >
                {{ item.title }}
              </RadioButton>
            </RadioGroup>
          </FormItem>
          <FormItem label="导出筛选（带入当前统计的筛选）">
            <span>{{ filterText }}</span>
          </FormItem>
          <FormItem
            :label="`申请理由（必填，最多 ${EXPORT_REASON_MAX} 字）`"
            required
          >
            <Textarea
              v-model:value="form.reason"
              :maxlength="EXPORT_REASON_MAX"
              :rows="3"
              show-count
            />
          </FormItem>
          <Button
            :loading="submitting"
            type="primary"
            data-testid="research-export-submit"
            @click="submitExport"
          >
            提交导出（需身份验证）
          </Button>
        </Form>
      </TabPane>

      <TabPane key="mine" tab="我的导出">
        <Alert
          v-if="generating"
          class="mb-4"
          message="有文件正在生成，每 5 秒自动刷新"
          show-icon
          type="info"
        />
        <Table
          :columns="mineColumns"
          :data-source="mine"
          :loading="mineLoading"
          :pagination="false"
          row-key="id"
          size="small"
        >
          <template #emptyText><span>暂无导出作业</span></template>
          <template #bodyCell="{ column, record }">
            <span v-if="column.key === 'metric'">{{
              metricTitle(record.metric)
            }}</span>
            <Tag
              v-else-if="column.key === 'status'"
              :color="exportStatusColor(record.status)"
            >
              {{ exportStatusText(record.status) }}
            </Tag>
            <span v-else-if="column.dataIndex === 'rowCount'">
              {{ record.rowCount ?? '—' }}
            </span>
            <span v-else-if="column.key === 'filter'">{{
              exportFilterText(record.filter, options)
            }}</span>
            <span v-else-if="column.key === 'createdAt'">{{
              timeText(record.createdAt)
            }}</span>
            <template v-else-if="column.key === 'actions'">
              <Button
                v-if="record.status === 'READY'"
                :disabled="exportExpired(record, now)"
                size="small"
                type="link"
                @click="download(record)"
              >
                下载
              </Button>
              <Tooltip
                v-if="record.status === 'READY' && exportExpired(record, now)"
                title="已超过 24 小时，请重新申请"
              >
                <span class="hint">已过期</span>
              </Tooltip>
              <span v-else-if="record.status === 'FAILED'" class="hint">{{
                record.failReason ?? '生成失败'
              }}</span>
              <Tooltip
                v-else-if="
                  record.status === 'REJECTED' && record.approveComment
                "
                :title="record.approveComment"
              >
                <span class="hint">{{ record.approveComment }}</span>
              </Tooltip>
              <span v-else-if="record.status !== 'READY'" class="hint">—</span>
            </template>
          </template>
        </Table>
        <Pagination
          v-if="mineTotal > 20"
          :current="minePage"
          :page-size="20"
          :show-size-changer="false"
          :total="mineTotal"
          class="mt-4 text-right"
          @change="
            (value) => {
              minePage = value;
              void reloadMine();
            }
          "
        />
      </TabPane>

      <TabPane v-if="canApprove" key="pending" tab="待审批">
        <Table
          :columns="pendingColumns"
          :data-source="pending"
          :loading="pendingLoading"
          :pagination="false"
          row-key="id"
          size="small"
        >
          <template #emptyText><span>暂无待审批的导出申请</span></template>
          <template #bodyCell="{ column, record }">
            <span v-if="column.key === 'applicant'">{{
              record.applicantName ?? '—'
            }}</span>
            <span v-else-if="column.key === 'metric'">
              {{ metricTitle(record.metric) }} ·
              {{ exportFilterText(record.filter, options) }}
            </span>
            <span v-else-if="column.dataIndex === 'rowCount'">{{
              record.rowCount ?? '—'
            }}</span>
            <span v-else-if="column.key === 'createdAt'">{{
              timeText(record.createdAt)
            }}</span>
            <template v-else-if="column.key === 'actions'">
              <template v-if="record.applicantId !== me">
                <Button
                  size="small"
                  type="link"
                  @click="askDecision(record, true)"
                >
                  通过
                </Button>
                <Button
                  danger
                  size="small"
                  type="link"
                  @click="askDecision(record, false)"
                >
                  驳回
                </Button>
              </template>
              <span v-else class="hint">本人申请</span>
            </template>
          </template>
        </Table>
        <Pagination
          v-if="pendingTotal > 20"
          :current="pendingPage"
          :page-size="20"
          :show-size-changer="false"
          :total="pendingTotal"
          class="mt-4 text-right"
          @change="
            (value) => {
              pendingPage = value;
              void reloadPending();
            }
          "
        />
      </TabPane>
    </Tabs>

    <Modal
      :confirm-loading="deciding"
      :open="decision.visible"
      :ok-button-props="{ danger: !decision.approve }"
      :ok-text="decision.approve ? '通过' : '驳回'"
      :title="decision.approve ? '通过导出申请' : '驳回导出申请'"
      cancel-text="取消"
      :width="480"
      @cancel="!deciding && (decision.visible = false)"
      @ok="decide"
    >
      <Alert
        v-if="decision.error"
        class="mb-4"
        :message="decision.error"
        show-icon
        type="error"
      />
      <Textarea
        v-model:value="decision.comment"
        :maxlength="200"
        :placeholder="
          decision.approve ? '审批意见（选填）' : '驳回意见（必填）'
        "
        :rows="3"
        show-count
      />
    </Modal>

    <ReauthModal ref="reauthModal" />
  </Modal>
</template>

<style scoped>
.hint {
  font-size: 12px;
  color: rgb(0 0 0 / 45%);
}
</style>
