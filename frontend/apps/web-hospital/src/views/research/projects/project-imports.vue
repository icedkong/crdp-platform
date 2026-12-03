<script lang="ts" setup>
/**
 * RS-11 / RS-16：项目页「导入」分段（research-pages.md「研究导入」），仅桌面。
 * 四步：选目标（患者、在组入组、采集节点、访视日期）→ 下载模板并上传工作簿 → 核对逐行预检 →
 * 确认写入或整批撤回。入口需 research:import:manage 与有效项目成员身份（不随普通导入开关 wide_import）；
 * 操作作业要求本人是创建者且各有效行的患者仍在本人数据范围内。页面下方列出本项目本人的作业。
 */
import type {
  ResearchEnrollmentView,
  ResearchImportJob,
  ResearchNodeOption,
  ResearchProtocolPreview,
} from '@crdp/api';

import type { ResearchImportTarget } from '#/api/core/research-import';

import { computed, ref, watch } from 'vue';

import {
  Alert,
  Button,
  DatePicker,
  Empty,
  message,
  Modal,
  Pagination,
  Select,
  Skeleton,
  Space,
  Table,
  Tag,
  Upload,
} from 'ant-design-vue';

import { searchPatients } from '#/api/core/patient';
import {
  listResearchEnrollments,
  previewResearchProtocol,
} from '#/api/core/research';
import {
  confirmResearchImport,
  downloadResearchImportTemplate,
  fetchResearchImport,
  listResearchImports,
  retryResearchWorkbook,
  rollbackResearchImport,
  uploadResearchWorkbook,
} from '#/api/core/research-import';

import { isResearchDenied, researchError } from './logic';
import {
  importActionError,
  importIssueSummary,
  importIssueText,
  importStatusColor,
  importStatusText,
  importTargetComplete,
  isXlsxFile,
} from './project-imports-logic';

const props = defineProps<{ projectId: string }>();
const emit = defineEmits<{ denied: [] }>();

// ---------------------------------------------------------------- 第一步：选目标

interface PatientOption {
  label: string;
  value: string;
}

const patientId = ref<string>();
const patientOptions = ref<PatientOption[]>([]);
const patientSearching = ref(false);
const enrollments = ref<ResearchEnrollmentView[]>([]);
const enrollmentId = ref<string>();
const nodes = ref<Array<{ label: string; value: string }>>([]);
const nodeId = ref<string>();
const visitDate = ref<string>();
const targetError = ref('');
let patientSearch = 0;

/** 患者：只列本人数据范围内的患者（检索接口按数据范围过滤，姓名为脱敏值）。 */
async function searchPatientsInRange(keyword: string) {
  const token = ++patientSearch;
  patientSearching.value = true;
  try {
    const page = await searchPatients({
      filters: {},
      keyword: keyword.trim(),
      pageNo: 1,
      pageSize: 20,
    });
    if (token !== patientSearch) return;
    patientOptions.value = page.items.map((row) => ({
      label: `${row.name} · ${row.patientNo}${row.wardName ? ` · ${row.wardName}` : ''}`,
      value: row.id,
    }));
  } catch {
    if (token === patientSearch) patientOptions.value = [];
  } finally {
    if (token === patientSearch) patientSearching.value = false;
  }
}

/** 入组：该患者在本次研究里的在组入组。 */
async function loadEnrollments() {
  enrollmentId.value = undefined;
  nodes.value = [];
  nodeId.value = undefined;
  enrollments.value = [];
  const patient = patientId.value;
  if (!patient) return;
  try {
    const page = await listResearchEnrollments(patient, 1);
    enrollments.value = page.items.filter(
      (row) => row.projectId === props.projectId && row.status === 'ACTIVE',
    );
  } catch (error) {
    const failure = researchError(error);
    if (isResearchDenied(failure.code)) emit('denied');
    else targetError.value = failure.message;
  }
}

/** 采集节点：入组方案里绑定了表单的节点（需要研究方案查看权限）。 */
async function loadNodes() {
  nodeId.value = undefined;
  nodes.value = [];
  const enrollment = enrollments.value.find(
    (row) => row.id === enrollmentId.value,
  );
  if (!enrollment) return;
  try {
    const preview: ResearchProtocolPreview = await previewResearchProtocol(
      props.projectId,
      enrollment.protocolId,
    );
    const bound = new Set(preview.protocol.nodes.map((node) => node.nodeId));
    nodes.value = preview.nodes
      .filter(
        (node: ResearchNodeOption) =>
          bound.has(node.id) && node.taskType === 'FORM',
      )
      .map((node) => ({ label: node.name, value: node.id }));
  } catch (error) {
    const failure = researchError(error);
    if (isResearchDenied(failure.code)) emit('denied');
    else targetError.value = failure.message;
  }
}

const target = computed<Partial<ResearchImportTarget>>(() => ({
  enrollmentId: enrollmentId.value,
  nodeId: nodeId.value,
  patientId: patientId.value,
  visitDate: visitDate.value,
}));
const targetReady = computed(() => importTargetComplete(target.value));

async function downloadTemplate() {
  if (!targetReady.value) return;
  targetError.value = '';
  try {
    await downloadResearchImportTemplate(
      props.projectId,
      target.value as ResearchImportTarget,
    );
    message.success('模板已下载');
  } catch (error) {
    const failure = researchError(error);
    if (isResearchDenied(failure.code)) emit('denied');
    else targetError.value = importActionError(failure.code, failure.message);
  }
}

watch(patientId, () => void loadEnrollments());
watch(enrollmentId, () => void loadNodes());

// ---------------------------------------------------------------- 第二步：上传与第四步的作业

const job = ref<null | ResearchImportJob>(null);
const jobLoading = ref(false);
const busy = ref(false);
const jobError = ref('');
const conflict = ref(false);
let jobRequest = 0;

function applyJob(next: ResearchImportJob) {
  job.value = next;
  jobError.value = '';
  conflict.value = false;
  void loadJobs();
}

function fail(error: unknown) {
  const failure = researchError(error);
  if (isResearchDenied(failure.code)) {
    emit('denied');
    return;
  }
  jobError.value = importActionError(failure.code, failure.message);
  conflict.value = failure.code === 40_900;
  if (failure.code === 40_901) void loadJobs();
}

async function beforeUpload(file: File) {
  if (!isXlsxFile(file)) {
    message.error('工作簿只接收 .xlsx 文件');
    return false;
  }
  const current = job.value;
  busy.value = true;
  jobError.value = '';
  try {
    // INVALID / READY 的作业用「重新上传」替换待提交数据并重新预检；其余情况新建作业
    applyJob(
      current && (current.status === 'INVALID' || current.status === 'READY')
        ? await retryResearchWorkbook(
            props.projectId,
            current.id,
            current.version,
            file,
          )
        : await uploadResearchWorkbook(props.projectId, file),
    );
  } catch (error) {
    fail(error);
  } finally {
    busy.value = false;
  }
  return false;
}

async function openJob(id: string) {
  const token = ++jobRequest;
  jobLoading.value = true;
  try {
    const next = await fetchResearchImport(props.projectId, id);
    if (token === jobRequest) applyJob(next);
  } catch (error) {
    if (token === jobRequest) fail(error);
  } finally {
    if (token === jobRequest) jobLoading.value = false;
  }
}

const confirming = ref(false);
async function write() {
  const current = job.value;
  if (!current || confirming.value) return;
  confirming.value = true;
  try {
    applyJob(
      await confirmResearchImport(props.projectId, current.id, current.version),
    );
    message.success(`已写入 ${job.value?.total ?? 0} 条随访记录`);
  } catch (error) {
    fail(error);
  } finally {
    confirming.value = false;
  }
}

/** 确认框写明将写入的随访记录条数（research-pages.md「研究导入」）。 */
function confirmImport() {
  const current = job.value;
  if (!current || current.status !== 'READY') return;
  Modal.confirm({
    cancelText: '取消',
    content: `将按独立补录写入 ${current.total} 条随访记录，字段历史记为导入；确认后可整批撤回。`,
    okText: '确认写入',
    onOk: () => write(),
    title: '确认写入随访记录',
  });
}

const rollingBack = ref(false);
async function withdraw() {
  const current = job.value;
  if (!current || rollingBack.value) return;
  rollingBack.value = true;
  try {
    applyJob(
      await rollbackResearchImport(
        props.projectId,
        current.id,
        current.version,
      ),
    );
    message.success('已撤回本批记录');
  } catch (error) {
    fail(error);
  } finally {
    rollingBack.value = false;
  }
}

function rollback() {
  const current = job.value;
  if (!current || current.status !== 'COMMITTED') return;
  Modal.confirm({
    cancelText: '取消',
    content: `将整批撤回本作业创建的 ${current.total} 条随访记录。记录已修改、已有有效报告或附件，或入组已结束时不能撤回。`,
    okButtonProps: { danger: true },
    okText: '撤回',
    onOk: () => withdraw(),
    title: '撤回本批记录',
  });
}

const issueRows = computed(() =>
  (job.value?.issues ?? []).map((issue) => ({
    key: `${issue.rowNo}-${issue.code}`,
    rowNo: issue.rowNo,
    reason: importIssueText(issue.code),
  })),
);
const issueColumns = [
  { dataIndex: 'rowNo', title: '行号', width: 100 },
  { dataIndex: 'reason', title: '原因' },
];

// ---------------------------------------------------------------- 作业列表

const jobs = ref<ResearchImportJob[]>([]);
const jobsTotal = ref(0);
const jobsPage = ref(1);
const jobsLoading = ref(false);
let jobsRequest = 0;

async function loadJobs() {
  const token = ++jobsRequest;
  jobsLoading.value = true;
  try {
    const page = await listResearchImports(props.projectId, jobsPage.value);
    if (token !== jobsRequest) return;
    jobs.value = page.items;
    jobsTotal.value = page.total;
  } catch (error) {
    if (token !== jobsRequest) return;
    const failure = researchError(error);
    if (isResearchDenied(failure.code)) emit('denied');
  } finally {
    if (token === jobsRequest) jobsLoading.value = false;
  }
}

watch(
  () => props.projectId,
  () => void loadJobs(),
  { immediate: true },
);

const jobColumns = [
  { key: 'id', title: '作业', width: 100 },
  { key: 'status', title: '状态', width: 110 },
  { dataIndex: 'total', title: '行数', width: 80 },
  { key: 'createdAt', title: '创建时间', width: 170 },
  { key: 'actions', title: '操作', width: 100 },
];
</script>

<template>
  <div data-testid="research-imports">
    <h3 class="mb-2 text-base font-semibold">导入研究记录</h3>
    <p class="hint mb-4">
      一次导入只针对一个入组的一个采集节点；随访记录按独立补录写入，字段历史记为导入。
      确认后可整批撤回。
    </p>

    <ol class="steps">
      <li>
        <h4 class="step-title">1. 选目标</h4>
        <div class="grid gap-3 md:grid-cols-2">
          <label>
            <span class="label">患者（本人数据范围内）</span>
            <Select
              v-model:value="patientId"
              :filter-option="false"
              not-found-content="未找到患者"
              :options="patientOptions"
              placeholder="输入姓名、病案号或编号检索"
              show-search
              @search="searchPatientsInRange"
            />
          </label>
          <label>
            <span class="label">在组入组（本项目）</span>
            <Select
              v-model:value="enrollmentId"
              :options="
                enrollments.map((row) => ({
                  label: `入组 #${row.id} · 方案 #${row.protocolId}`,
                  value: row.id,
                }))
              "
              placeholder="先选择患者"
            />
          </label>
          <label>
            <span class="label">采集节点</span>
            <Select
              v-model:value="nodeId"
              :options="nodes"
              placeholder="先选择入组"
            />
          </label>
          <label>
            <span class="label">访视日期</span>
            <DatePicker
              v-model:value="visitDate"
              style="width: 100%"
              value-format="YYYY-MM-DD"
            />
          </label>
        </div>
        <Button
          class="mt-3"
          data-testid="research-import-template"
          :disabled="!targetReady"
          @click="downloadTemplate"
        >
          下载模板
        </Button>
        <p v-if="!targetReady" class="hint mt-2">
          先选患者、入组、采集节点和访视日期
        </p>
      </li>

      <li>
        <h4 class="step-title">2. 上传工作簿</h4>
        <Upload
          :before-upload="beforeUpload"
          accept=".xlsx"
          data-testid="research-import-upload"
          :file-list="[]"
          :max-count="1"
        >
          <Button :loading="busy" :type="targetReady ? 'primary' : 'default'">
            {{ job?.status === 'INVALID' ? '重新上传' : '上传工作簿（.xlsx）' }}
          </Button>
        </Upload>
      </li>

      <li>
        <h4 class="step-title">3. 核对预检</h4>
        <Skeleton v-if="jobLoading" active />
        <template v-else-if="job">
          <Alert
            v-if="job.status === 'INVALID' || job.status === 'READY'"
            :message="
              job.status === 'INVALID'
                ? `预检未通过：${importIssueSummary(job.issues.map((issue) => issue.code)).join('；')}。修正后重新上传。`
                : `预检通过，共 ${job.total} 行，可以确认写入。`
            "
            :type="job.status === 'INVALID' ? 'error' : 'success'"
            class="mb-3"
            show-icon
          />
          <Alert
            v-else-if="job.status === 'COMMITTED'"
            :message="`已写入 ${job.total} 条随访记录。记录已修改、已有有效报告或附件、入组已结束时不能撤回。`"
            class="mb-3"
            show-icon
            type="success"
          />
          <Alert
            v-else
            message="本批记录已撤回，作业只读。"
            class="mb-3"
            show-icon
            type="info"
          />
          <Table
            v-if="issueRows.length > 0"
            class="mt-3"
            :columns="issueColumns"
            :data-source="issueRows"
            :pagination="issueRows.length > 20 ? { pageSize: 20 } : false"
            row-key="key"
            size="small"
          />
        </template>
        <p v-else class="hint">上传后在这里显示逐行预检结果。</p>
      </li>

      <li>
        <h4 class="step-title">4. 确认或撤回</h4>
        <Alert
          v-if="conflict"
          class="mb-3"
          message="作业已被更新，请重新打开"
          show-icon
          type="warning"
        >
          <template #action>
            <Button v-if="job" size="small" @click="openJob(job.id)">
              重新打开
            </Button>
          </template>
        </Alert>
        <Alert
          v-else-if="jobError"
          :message="jobError"
          class="mb-3"
          show-icon
          type="error"
        />
        <Space v-if="job" wrap>
          <Button
            v-if="job.status === 'READY'"
            data-testid="research-import-confirm"
            :loading="confirming"
            type="primary"
            @click="confirmImport"
          >
            确认写入 {{ job.total }} 条
          </Button>
          <Button
            v-if="job.status === 'COMMITTED'"
            danger
            :loading="rollingBack"
            @click="rollback"
          >
            撤回本批（{{ job.total }} 条）
          </Button>
          <span v-if="job.status === 'ROLLED_BACK'" class="hint">已撤回</span>
        </Space>
      </li>
    </ol>

    <h3 class="mb-2 mt-6 text-base font-semibold">我的导入作业</h3>
    <Table
      :columns="jobColumns"
      :data-source="jobs"
      :loading="jobsLoading"
      :pagination="false"
      row-key="id"
      size="small"
    >
      <template #emptyText><Empty description="暂无导入作业" /></template>
      <template #bodyCell="{ column, record }">
        <span v-if="column.key === 'id'">#{{ record.id }}</span>
        <Tag
          v-else-if="column.key === 'status'"
          :color="importStatusColor(record.status)"
        >
          {{ importStatusText(record.status) }}
        </Tag>
        <span v-else-if="column.key === 'createdAt'">
          {{ record.createdAt?.slice(0, 16).replaceAll('T', ' ') ?? '—' }}
        </span>
        <Button
          v-else-if="
            column.key === 'actions' && record.status !== 'ROLLED_BACK'
          "
          size="small"
          type="link"
          @click="openJob(record.id)"
        >
          打开
        </Button>
      </template>
    </Table>
    <Pagination
      v-if="jobsTotal > 20"
      :current="jobsPage"
      :page-size="20"
      :show-size-changer="false"
      :total="jobsTotal"
      class="mt-4 text-right"
      @change="
        (value) => {
          jobsPage = value;
          void loadJobs();
        }
      "
    />
    <Alert
      v-if="targetError"
      class="mt-4"
      :message="targetError"
      show-icon
      type="error"
    >
      <template #action>
        <Button size="small" @click="targetError = ''">关闭</Button>
      </template>
    </Alert>
  </div>
</template>

<style scoped>
.hint {
  font-size: 12px;
  color: rgb(0 0 0 / 45%);
}

.label {
  display: block;
  margin-bottom: 4px;
}

.steps {
  padding: 0;
  margin: 0;
  list-style: none;
}

.steps > li {
  padding: 12px 0;
  border-bottom: 1px solid rgb(0 0 0 / 6%);
}

.step-title {
  margin: 0 0 8px;
  font-size: 14px;
  font-weight: 600;
}
</style>
