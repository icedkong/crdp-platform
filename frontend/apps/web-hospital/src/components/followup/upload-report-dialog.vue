<script lang="ts" setup>
import type {
  ReportCatalogName,
  ReportCatalogType,
  ReportCreatedView,
  ReportLocationInput,
  ReportLocationNode,
} from '@crdp/api';
import type { Dayjs } from 'dayjs';

import type { PhotoUploadItem } from './photo-upload-queue';
import type { CallContactOption, IndicatorRow } from './report-dialog-logic';

import type { UploadProgressEvent } from '#/api/core/file';

import { computed, reactive, ref, watch } from 'vue';

import { reportIndicatorFlag, uploadFailureInfo } from '@crdp/api';
// E16-T10 / OQ-116⑤：压缩链路上提共享包（手机 H5 同一实现）
import { compressImageFile, isHeicFile } from '@crdp/photo';
import { viewportHeightUnit } from '@crdp/responsive';
import {
  Button,
  DatePicker,
  Form,
  FormItem,
  Input,
  message,
  Modal,
  Progress,
  Select,
  Table,
  Upload,
} from 'ant-design-vue';
import dayjs from 'dayjs';

import { fetchPatientContacts } from '#/api/core/contact';
import { fetchUploadPolicy, uploadFile } from '#/api/core/file';
import {
  createReport,
  fetchCatalogReportNames,
  fetchCatalogReportTypes,
  fetchReportLocations,
} from '#/api/core/report';
import {
  createResearchReport,
  uploadResearchFile,
} from '#/api/core/research-report';
import { useBreakpoint } from '#/reference/use-breakpoint';
import { usePermission } from '#/reference/use-permission';
import { useWatermarkViewer } from '#/reference/use-watermark-viewer';

import { downloadFileById } from './file-download';
import LocationPicker from './location-picker.vue';
import {
  applyProgress,
  createPhotoItem,
  markCompressing,
  markFailed,
  markUploading,
  photoStatusText,
  progressPercent,
  retryItem,
  undecodableNoteText,
} from './photo-upload-queue';
import {
  attachmentCountText,
  attachmentOverLimit,
  buildIndicatorRows,
  CALL_TYPE_CODE,
  callContactOptions,
  hasReportFormError,
  indicatorPayload,
  initialLocations,
  locationRequired,
  moveItem,
  reportConclusionLabel,
  reportDateLabel,
  reportFindingsLabel,
  reportNoteLabel,
  sameReportLocation,
  validateReportForm,
  withIndicatorFlag,
} from './report-dialog-logic';
import WatermarkPreview from './watermark-preview.vue';

/**
 * E16-T02 / A-ATT-001、A-ATT-002；C-SCAN-001、C-SCAN-010（pages.md §6.1 添加报告单，弹窗
 * 800–960）：先选类型 → 名称（名称字典）/ 报告时间 / 指标表（按名称绑定模板自动带出）/ 所见与结论
 * （按类型显示）/ 位置（LocationPicker 必填可多选，从分类或分组内打开已预选）/ 附件 / 备注。
 * 心脏超声映射确认（A-ATT-013）随 E16-T07；手机扫码（A-ATT-015）随 E16-T10。
 *
 * E16-T03 / A-ATT-004、C-SCAN-006：多附件——打开时取上传策略，超过每份上限（A 默认
 * 10 个）的选择直接拦截并提示（服务端同口径 40001 兜底）；附件可上移 / 下移调整顺序
 * （顺序随 sortNo 落库）、可移除。
 *
 * E24-T06 / NFR-RESP-003（design-system §12 拍照上传）：附件区新增「拍照」（input
 * capture=environment，可连拍多页）与「相册选图」（多选）；图片（含「选择文件」里的
 * 图片）上传前压缩——长边 ≤ 2560、转 JPEG（含 HEIC）、去 EXIF 定位（image-compress）；
 * 每页显示压缩 / 上传进度，弱网失败可重试（photo-upload-queue，重试从压缩重新开始）；
 * 上限口径 = 已上传附件 + 队列在途（attachmentOverLimit）。手机上对话框全宽
 * （crdp-form：输入 36/16，触控 ≥ 40px 由全局样式保证）。
 */
const props = defineProps<{
  open: boolean;
  /** 指标参考范围按患者性别选定（A-ATT-012 可按性别区分） */
  patientGender?: 'F' | 'M' | null;
  patientId: string;
  /** 从基线分类 / 随访记录（整条或分组）内打开时预选该位置 */
  preset?: ReportLocationInput[];
  /**
   * RS-16：从研究记录页打开时传入。报告固定归档到这条研究记录（位置不可选，
   * 不能关联普通随访的沟通记录），上传与创建走研究接口；不传即普通随访口径。
   */
  research?: null | { enrollmentId: string; recordId: string };
}>();

const emit = defineEmits<{
  created: [view: ReportCreatedView];
  'update:open': [open: boolean];
}>();

const isResearch = computed(() => Boolean(props.research));

const types = ref<ReportCatalogType[]>([]);
const typesLoading = ref(false);
const maxFilesPerReport = ref(0);
const names = ref<ReportCatalogName[]>([]);
const namesLoading = ref(false);
const treeOptions = ref<ReportLocationNode[]>([]);
const treeLoading = ref(false);
const submitting = ref(false);

const typeCode = ref<null | string>(null);
// E16-T08 / A-ATT-017：仅「通话记录」显示「关联沟通记录」（录音即附件，两处同一数据）
const contactOptions = ref<CallContactOption[]>([]);
const contactLogId = ref<null | string>(null);
const contactsLoading = ref(false);
const nameId = ref<null | string>(null);
const reportDate = ref<Dayjs | null>(null);
const findings = ref('');
const conclusion = ref('');
const note = ref('');
const locations = ref<ReportLocationInput[]>([]);
/** 已上传附件（fileId + 后端真实格式 + 原文件名；格式供预览方式判定）。 */
const files = ref<Array<{ fileId: string; format: string; name: string }>>([]);
const uploading = ref(false);
const showErrors = ref(false);

// ------------------------------ E16-T06 全屏查看器（A-ATT-005 / C-SCAN-006 旋转）

const { hasPermission } = usePermission();
const watermarkViewer = useWatermarkViewer();
const canDownloadFile = computed(() => hasPermission('followup:scan:download'));
const previewOpen = ref(false);
const previewIndex = ref(0);

// ------------------------------ E24-T06 拍照多页上传（NFR-RESP-003）

const { isMobile } = useBreakpoint();
/** 弹窗宽度：桌面 880（pages.md §6.1），手机全宽（报告单上传是 5 个响应式页面之一）。 */
const dialogWidth = computed(() => (isMobile.value ? '100%' : 880));

/**
 * 内容区 maxHeight：iOS Safari 的 100vh 是「大视口」（工具栏可见时比可视区域高），
 * 底部会被工具栏盖住——E24-T07：支持 dvh 的内核（Safari 15.4+ / Chromium 108+）
 * 用 100dvh 跟随可视区域，旧内核（微信 XWeb）回退 100vh 不劣化。
 */
const dialogBodyStyle = computed(() => ({
  maxHeight: `calc(100${viewportHeightUnit()} - 200px)`,
  overflowY: 'auto',
}));

/** 拍照 / 相册的上传队列（每页一条：压缩中 → 上传中 → 完成 / 失败可重试）。 */
const photoQueue = ref<PhotoUploadItem[]>([]);
/** 队列页的源文件（重试从压缩重新开始，需要原文件）。 */
const photoSources = new Map<string, File>();
let photoSeq = 0;
/** 串行处理标记：多页逐张上传（页序即附件顺序），不并发。 */
let queueRunning = false;
/** 弹窗会话号：关闭重开（resetForm）后旧会话的完成回调不再写入新表单。 */
let photoSession = 0;

const captureInput = ref<HTMLInputElement>();
const galleryInput = ref<HTMLInputElement>();

/** 选入一页 / 多页：上限拦截（已上传 + 队列在途 + 本次将进的数量），再逐张处理。 */
function enqueuePhotos(picked: File[]) {
  const over = attachmentOverLimit(
    files.value.length + photoQueue.value.length,
    picked.length,
    maxFilesPerReport.value,
  );
  if (over) {
    message.warning(over);
    return;
  }
  for (const file of picked) {
    photoSeq += 1;
    const id = `photo-${photoSeq}`;
    photoSources.set(id, file);
    photoQueue.value = [...photoQueue.value, createPhotoItem(id, file.name)];
  }
  void runPhotoQueue();
}

/** 逐张压缩 → 上传（串行保证页序；失败停留 failed 等待重试）。 */
async function runPhotoQueue(): Promise<void> {
  if (queueRunning) return;
  queueRunning = true;
  const session = photoSession;
  try {
    for (;;) {
      if (session !== photoSession) break;
      const next = photoQueue.value.find((item) => item.status === 'pending');
      if (!next) break;
      await processPhotoItem(next.id, session);
    }
  } finally {
    queueRunning = false;
  }
}

async function processPhotoItem(id: string, session: number): Promise<void> {
  const source = photoSources.get(id);
  if (!source) {
    photoQueue.value = photoQueue.value.filter((item) => item.id !== id);
    return;
  }
  photoQueue.value = markCompressing(photoQueue.value, id);
  const compressed = await compressImageFile(source);
  if (session !== photoSession) return;
  if (compressed.note === 'undecodable') {
    message.warning(undecodableNoteText(isHeicFile(source)));
  }
  photoQueue.value = markUploading(photoQueue.value, id);
  try {
    const uploaded = await uploadAttachment(compressed.file, {
      onUploadProgress: (event) => {
        if (session !== photoSession) return;
        photoQueue.value = applyProgress(
          photoQueue.value,
          id,
          progressPercent(event.loaded, event.total),
        );
      },
    });
    if (session !== photoSession) return;
    files.value.push({
      fileId: uploaded.fileId,
      format: uploaded.format,
      name: uploaded.originalName,
    });
    photoSources.delete(id);
    photoQueue.value = photoQueue.value.filter((item) => item.id !== id);
  } catch (error) {
    // 错误提示由统一拦截器弹出；这里保留该页等待「重试」。
    // E22-T16 / 等保 D-01 前端面：病毒检出（40001）与扫描不可用（50300）在队列内
    // 内联展示后端原文（弱网等普通失败不带原因，维持 design-system §12 口径）。
    if (session !== photoSession) return;
    const failure = uploadFailureInfo(error);
    photoQueue.value = markFailed(
      photoQueue.value,
      id,
      failure.kind === 'other' ? undefined : failure.message,
    );
  }
}

/** 弱网失败重试：从压缩重新开始（源文件还在）。 */
function retryPhoto(id: string) {
  photoQueue.value = retryItem(photoQueue.value, id);
  void runPhotoQueue();
}

/** 移除失败的一页（放弃该页）。 */
function removePhoto(id: string) {
  photoSources.delete(id);
  photoQueue.value = photoQueue.value.filter((item) => item.id !== id);
}

/** 拍照 / 相册 change：取文件后清空 value，同名文件可连续重选（连拍多页）。 */
function onPhotoChange(event: Event) {
  const input = event.target as HTMLInputElement;
  const picked = [...(input.files ?? [])];
  input.value = '';
  if (picked.length > 0) {
    enqueuePhotos(picked);
  }
}

/** 「预览」→ 全屏查看器打开该附件（水印不可关闭；下载按 followup:scan:download）。 */
function openFilePreview(index: number) {
  previewIndex.value = index;
  previewOpen.value = true;
}

async function handlePreviewDownload(fileId: number | string) {
  const ok = await downloadFileById(fileId);
  if (!ok) {
    message.error('下载失败，请稍后重试');
  }
}

const currentType = computed(
  () => types.value.find((item) => item.code === typeCode.value) ?? null,
);
const currentName = computed(
  () => names.value.find((item) => item.id === nameId.value) ?? null,
);
const dateLabel = computed(() =>
  reportDateLabel(currentType.value?.fields ?? []),
);
const findingsLabel = computed(() =>
  reportFindingsLabel(currentType.value?.fields ?? []),
);
const conclusionLabel = computed(() =>
  reportConclusionLabel(currentType.value?.fields ?? []),
);
const noteLabel = computed(() =>
  reportNoteLabel(currentType.value?.fields ?? []),
);

const indicatorRows = reactive<IndicatorRow[]>(
  buildIndicatorRows(null, props.patientGender),
);

const errors = computed(() =>
  validateReportForm({
    nameId: nameId.value,
    nameRequired: currentType.value?.nameRequired ?? true,
    reportDate: reportDate.value ? 'set' : null,
    typeCode: typeCode.value,
  }),
);
const locationInvalid = computed(
  () =>
    showErrors.value &&
    locations.value.length === 0 &&
    locationRequired(typeCode.value, contactLogId.value),
);

const indicatorColumns = [
  { dataIndex: 'itemName', title: '项目' },
  { dataIndex: 'result', title: '结果' },
  { dataIndex: 'unit', title: '单位' },
  { dataIndex: 'refRange', title: '参考范围' },
  { dataIndex: 'flag', title: '', width: 40 },
];

watch(
  () => props.open,
  (open) => {
    if (!open) return;
    resetForm();
    void loadTypes();
    void loadTree();
    void loadPolicy();
  },
  { immediate: true },
);

/** 上传策略（E16-T03）：每份报告单文件数上限，选择附件时前置拦截（后端 40001 兜底）。 */
async function loadPolicy() {
  try {
    const policy = await fetchUploadPolicy();
    maxFilesPerReport.value = policy.maxFilesPerReport;
  } catch {
    maxFilesPerReport.value = 0;
  }
}

function resetForm() {
  typeCode.value = null;
  contactLogId.value = null;
  nameId.value = null;
  reportDate.value = dayjs();
  findings.value = '';
  conclusion.value = '';
  note.value = '';
  locations.value = initialLocations(props.preset);
  files.value = [];
  // E24-T06：拍照队列与源文件随弹窗关闭一并丢弃（未完成页不残留；
  // 会话号 +1 让在途上传的完成回调不再写入新表单）
  photoQueue.value = [];
  photoSources.clear();
  photoSession += 1;
  showErrors.value = false;
  replaceRows(buildIndicatorRows(null, props.patientGender));
}

async function loadTypes() {
  typesLoading.value = true;
  try {
    types.value = await fetchCatalogReportTypes();
  } catch {
    types.value = [];
  } finally {
    typesLoading.value = false;
  }
}

async function loadTree() {
  // 研究记录的位置由路径固定，不取普通随访的位置树
  if (isResearch.value) {
    treeOptions.value = [];
    return;
  }
  treeLoading.value = true;
  try {
    treeOptions.value = await fetchReportLocations(props.patientId);
    normalizeLocationsWithTree();
  } catch {
    treeOptions.value = [];
  } finally {
    treeLoading.value = false;
  }
}

/**
 * 预选位置与树对齐：anchorTemplateVersion 以树带出为准（进入位置只给了四元组时回填版本，
 * A-ATT-002「锚点所属模板版本」；树里已不存在的位置保留原样，由后端校验兜底）。
 */
function normalizeLocationsWithTree() {
  const leaves: ReportLocationInput[] = [];
  const walk = (nodes: ReportLocationNode[]) => {
    for (const node of nodes) {
      if (node.value) leaves.push(node.value);
      if (node.children) walk(node.children);
    }
  };
  walk(treeOptions.value);
  locations.value = locations.value.map(
    (item) => leaves.find((leaf) => sameReportLocation(leaf, item)) ?? item,
  );
}

async function onTypeChange(code: string) {
  typeCode.value = code;
  contactLogId.value = null;
  nameId.value = null;
  replaceRows(buildIndicatorRows(null, props.patientGender));
  namesLoading.value = true;
  try {
    names.value = await fetchCatalogReportNames(code);
  } catch {
    names.value = [];
  } finally {
    namesLoading.value = false;
  }
  if (
    code === CALL_TYPE_CODE &&
    !isResearch.value &&
    contactOptions.value.length === 0
  ) {
    // 只在首次选「通话记录」时拉取（最近 100 条沟通记录足够覆盖关联候选）
    contactsLoading.value = true;
    try {
      const page = await fetchPatientContacts(props.patientId, {
        pageNo: 1,
        pageSize: 100,
      });
      contactOptions.value = callContactOptions(page.items);
    } catch {
      contactOptions.value = [];
    } finally {
      contactsLoading.value = false;
    }
  }
}

function onNameChange(id: string) {
  nameId.value = id;
  replaceRows(buildIndicatorRows(currentName.value, props.patientGender));
}

function replaceRows(rows: IndicatorRow[]) {
  indicatorRows.splice(0, indicatorRows.length, ...rows);
}

function onResultInput(row: IndicatorRow, value: string) {
  const next = withIndicatorFlag({ ...row, result: value });
  const index = indicatorRows.indexOf(row);
  if (index !== -1) indicatorRows.splice(index, 1, next);
}

/** 上传前即时标 ↑ / ↓（与服务端同口径；最终以后端落库为准）。 */
function flagText(refRange: null | string, result: string): string {
  return reportIndicatorFlag(refRange, result) ?? '';
}

async function customRequest(options: {
  file: File;
  onError: (error: Error) => void;
  onSuccess: (body: unknown) => void;
}) {
  // A-ATT-004 / C-SCAN-006：超过每份上限的选择直接拦截，不上传（后端同口径 40001 兜底；
  // E24-T06 起已上传附件 + 拍照队列在途一并计入）
  const over = attachmentOverLimit(
    files.value.length + photoQueue.value.length,
    1,
    maxFilesPerReport.value,
  );
  if (over) {
    message.warning(over);
    options.onError(new Error(over));
    return;
  }
  // E24-T06 / NFR-RESP-003：图片先压缩（长边 ≤ 2560、转 JPEG 含 HEIC、去 EXIF 定位）
  const compressed = await compressImageFile(options.file);
  if (compressed.note === 'undecodable') {
    message.warning(undecodableNoteText(isHeicFile(options.file)));
  }
  uploading.value = true;
  try {
    const uploaded = await uploadAttachment(compressed.file);
    files.value.push({
      fileId: uploaded.fileId,
      format: uploaded.format,
      name: uploaded.originalName,
    });
    options.onSuccess(uploaded);
  } catch (error) {
    options.onError(error as Error);
  } finally {
    uploading.value = false;
  }
}

/**
 * 附件上传：研究记录走研究接口（文件绑定该记录与上传人；接口不回传进度），否则走通用上传。
 */
function uploadAttachment(
  file: File,
  config?: { onUploadProgress?: (event: UploadProgressEvent) => void },
) {
  const target = props.research;
  return target
    ? uploadResearchFile(
        props.patientId,
        target.enrollmentId,
        target.recordId,
        file,
      )
    : uploadFile(file, config);
}

function removeFile(fileId: string) {
  files.value = files.value.filter((item) => item.fileId !== fileId);
}

/** 附件顺序调整（C-SCAN-006「可调整顺序」）：顺序随提交落 sortNo。 */
function moveFile(fileId: string, delta: -1 | 1) {
  const index = files.value.findIndex((item) => item.fileId === fileId);
  files.value = moveItem(files.value, index, delta);
}

const fileCountHint = computed(() =>
  attachmentCountText(files.value.length, maxFilesPerReport.value),
);

function beforeUpload() {
  // 由 customRequest 接管，阻止 antd 自动上传（与 ContactLogModal 同口径）
  return false;
}

async function handleSubmit() {
  showErrors.value = true;
  if (
    hasReportFormError(errors.value) ||
    (!isResearch.value &&
      locations.value.length === 0 &&
      locationRequired(typeCode.value, contactLogId.value))
  ) {
    return;
  }
  submitting.value = true;
  try {
    const target = props.research;
    const request = {
      conclusion: conclusion.value.trim() || null,
      fields: {},
      fileIds: files.value.map((item) => item.fileId),
      findings: findings.value.trim() || null,
      indicators: indicatorPayload(indicatorRows),
      locations: locations.value,
      nameId: nameId.value,
      note: note.value.trim() || null,
      patientId: props.patientId,
      reportDate: reportDate.value?.format('YYYY-MM-DD') ?? '',
      typeCode: typeCode.value ?? '',
    };
    const created = target
      ? await createResearchReport(
          props.patientId,
          target.enrollmentId,
          target.recordId,
          request,
        )
      : await createReport({
          ...request,
          contactLogId:
            typeCode.value === CALL_TYPE_CODE ? contactLogId.value : null,
        });
    message.success(
      target
        ? `报告单已归档到本研究记录：${created.typeName}`
        : `报告单已保存：${created.typeName}，位置 ${created.locationCount} 个`,
    );
    emit('created', created);
    emit('update:open', false);
  } catch {
    // 错误提示由统一拦截器弹出（40001 位置 / 附件上限与 40400 越范围在后端校验）
  } finally {
    submitting.value = false;
  }
}

function handleCancel() {
  emit('update:open', false);
}

// 测试驱动口（对话框内容经 Modal teleport，事件从 DOM 直取不便）
defineExpose({
  indicatorRows,
  contactLogId,
  contactOptions,
  customRequest,
  files,
  moveFile,
  onNameChange,
  onResultInput,
  onTypeChange,
});
</script>

<template>
  <Modal
    :body-style="dialogBodyStyle"
    :confirm-loading="submitting"
    :footer="null"
    :open="open"
    title="添加报告单"
    :width="dialogWidth"
    @update:open="emit('update:open', $event)"
  >
    <!-- crdp-form：手机上输入 36/16、触控 ≥ 40px（E24-T06，globalCss 手机媒体查询入口） -->
    <Form class="crdp-form" layout="vertical" @submit.prevent>
      <FormItem label="类型" required>
        <Select
          data-testid="report-type-select"
          :loading="typesLoading"
          :options="
            types.map((item) => ({ label: item.name, value: item.code }))
          "
          placeholder="请选择类型"
          :value="typeCode"
          @update:value="onTypeChange"
        />
        <p v-if="showErrors && errors.typeCode" class="error">
          {{ errors.typeCode }}
        </p>
        <p v-else-if="!typesLoading && types.length === 0" class="hint">
          暂无可用资料类型，请在「报告单设置」中配置。
        </p>
      </FormItem>

      <FormItem label="名称" :required="currentType?.nameRequired ?? true">
        <Select
          data-testid="report-name-select"
          :disabled="!typeCode"
          :loading="namesLoading"
          :options="names.map((item) => ({ label: item.name, value: item.id }))"
          :placeholder="typeCode ? '请选择名称' : '请先选择类型'"
          show-search
          :value="nameId"
          @update:value="onNameChange"
        />
        <p v-if="showErrors && errors.nameId" class="error">
          {{ errors.nameId }}
        </p>
      </FormItem>

      <!-- E16-T08 / A-ATT-017：通话记录可选关联某条沟通记录，录音即附件（同一批文件，两处同一数据） -->
      <FormItem
        v-if="typeCode === 'CALL' && !research"
        label="关联沟通记录"
        data-testid="call-contact-link"
      >
        <Select
          :loading="contactsLoading"
          :options="contactOptions"
          allow-clear
          data-testid="call-contact-select"
          placeholder="选择带录音的沟通记录（可选）"
          :value="contactLogId"
          @update:value="contactLogId = $event"
        />
        <p class="hint">
          关联后该沟通的录音即本报告单附件（同一文件、不重复存储）；位置留空时自动取该沟通关联任务的随访记录（无则进入「未指定位置」）；删除任一处两处同时删除（A-ATT-017）。
        </p>
      </FormItem>

      <FormItem :label="dateLabel" required>
        <DatePicker
          v-model:value="reportDate"
          data-testid="report-date"
          style="width: 100%"
          value-format="YYYY-MM-DD"
        />
        <p v-if="showErrors && errors.reportDate" class="error">
          {{ errors.reportDate }}
        </p>
      </FormItem>

      <FormItem
        v-if="indicatorRows.length > 0"
        label="指标（按名称绑定的模板带出，超出参考范围自动标 ↑ / ↓）"
      >
        <Table
          :columns="indicatorColumns"
          :data-source="indicatorRows"
          :pagination="false"
          size="small"
          data-testid="indicator-table"
        >
          <template #bodyCell="{ column, record }">
            <template v-if="column.dataIndex === 'result'">
              <Input
                :data-testid="`indicator-result-${record.itemCode}`"
                :value="record.result"
                @update:value="
                  onResultInput(record as IndicatorRow, $event as string)
                "
              />
            </template>
            <template v-else-if="column.dataIndex === 'refRange'">
              {{ record.refRange ?? '—' }}
            </template>
            <template v-else-if="column.dataIndex === 'flag'">
              <span data-testid="indicator-flag">{{
                flagText(record.refRange, record.result)
              }}</span>
            </template>
          </template>
        </Table>
      </FormItem>

      <FormItem v-if="findingsLabel" :label="findingsLabel">
        <Input.TextArea
          v-model:value="findings"
          :rows="2"
          data-testid="report-findings"
        />
      </FormItem>
      <FormItem v-if="conclusionLabel" :label="conclusionLabel">
        <Input.TextArea
          v-model:value="conclusion"
          :rows="2"
          data-testid="report-conclusion"
        />
      </FormItem>

      <FormItem v-if="research" label="位置">
        <p class="hint" data-testid="research-fixed-location">
          报告固定归档到当前研究记录，位置不可修改。
        </p>
      </FormItem>
      <FormItem
        v-else
        label="位置"
        :required="locationRequired(typeCode, contactLogId)"
      >
        <LocationPicker
          :options="treeOptions"
          :patient-id="patientId"
          :preset="preset"
          :show-error="locationInvalid"
          :value="locations"
          @update:value="locations = $event"
        />
        <p v-if="treeLoading" class="hint">正在加载位置树…</p>
        <p v-else-if="treeOptions.length === 0" class="hint">
          该患者暂无可选位置（基线分类与随访记录随模板与记录生成）。
        </p>
      </FormItem>

      <FormItem label="附件">
        <!-- E24-T06 / NFR-RESP-003：拍照（capture=environment，可连拍多页）与相册多选；
             图片压缩后上传、显示进度、失败可重试 -->
        <div class="pick-actions">
          <input
            ref="captureInput"
            accept="image/*"
            capture="environment"
            data-testid="photo-capture-input"
            hidden
            type="file"
            @change="onPhotoChange"
          />
          <input
            ref="galleryInput"
            accept="image/*"
            data-testid="photo-gallery-input"
            hidden
            multiple
            type="file"
            @change="onPhotoChange"
          />
          <Button
            data-testid="photo-capture-button"
            @click="captureInput?.click()"
          >
            拍照
          </Button>
          <Button @click="galleryInput?.click()">从相册选择</Button>
          <Upload
            :before-upload="beforeUpload"
            :custom-request="customRequest"
            :file-list="[]"
            multiple
          >
            <Button :loading="uploading">选择文件（可多选）</Button>
          </Upload>
        </div>
        <ul
          v-if="photoQueue.length > 0"
          class="file-list"
          data-testid="photo-queue"
        >
          <li
            v-for="item in photoQueue"
            :key="item.id"
            data-testid="photo-queue-item"
          >
            {{ item.name }}
            <span
              :class="{ 'queue-failed': item.status === 'failed' }"
              class="queue-status"
            >
              {{ photoStatusText(item) }}
            </span>
            <!-- E22-T16 / 等保 D-01：病毒扫描类失败原因内联（病毒检出 / 扫描不可用原文） -->
            <span v-if="item.error" class="queue-reason">{{ item.error }}</span>
            <Progress
              v-if="item.status === 'uploading'"
              :percent="item.progress"
              size="small"
              status="active"
            />
            <template v-if="item.status === 'failed'">
              <Button size="small" type="link" @click="retryPhoto(item.id)">
                重试
              </Button>
              <Button
                danger
                size="small"
                type="link"
                @click="removePhoto(item.id)"
              >
                移除
              </Button>
            </template>
          </li>
        </ul>
        <ul
          v-if="files.length > 0"
          class="file-list"
          data-testid="report-files"
        >
          <li v-for="(item, index) in files" :key="item.fileId">
            {{ index + 1 }}. {{ item.name }}
            <!-- E16-T06 / C-SCAN-006：上传后即可全屏预览（缩放 / 旋转 / 翻转 / 水印） -->
            <Button size="small" type="link" @click="openFilePreview(index)">
              预览
            </Button>
            <Button
              :disabled="index === 0"
              size="small"
              type="link"
              @click="moveFile(item.fileId, -1)"
            >
              上移
            </Button>
            <Button
              :disabled="index === files.length - 1"
              size="small"
              type="link"
              @click="moveFile(item.fileId, 1)"
            >
              下移
            </Button>
            <Button
              danger
              size="small"
              type="link"
              @click="removeFile(item.fileId)"
            >
              移除
            </Button>
          </li>
        </ul>
        <p class="hint" data-testid="report-file-count">
          {{ fileCountHint }}；拍照与相册图片将压缩后上传（长边 ≤ 2560、转
          JPEG、去除位置信息）；格式与大小按租户配置（真实类型以后端检测为准）。
        </p>
      </FormItem>

      <FormItem :label="noteLabel">
        <Input v-model:value="note" data-testid="report-note" />
      </FormItem>

      <div class="footer">
        <Button @click="handleCancel">取消</Button>
        <Button
          data-testid="report-submit"
          :loading="submitting"
          type="primary"
          @click="handleSubmit"
        >
          保存
        </Button>
      </div>
    </Form>
    <!-- E16-T06 全屏查看器：上传后预览（含旋转，C-SCAN-006；水印不可关闭） -->
    <WatermarkPreview
      :can-download="canDownloadFile"
      :files="files"
      :index="previewIndex"
      :open="previewOpen"
      :viewer="watermarkViewer"
      @download="handlePreviewDownload"
      @update:index="previewIndex = $event"
      @update:open="previewOpen = $event"
    />
  </Modal>
</template>

<style scoped>
.footer {
  display: flex;
  gap: 8px;
  justify-content: flex-end;
}

.error {
  margin: 4px 0 0;
  font-size: 12px;
  color: #ff4d4f;
}

.hint {
  margin: 4px 0 0;
  font-size: 12px;
  color: #8c8c8c;
}

.file-list {
  padding-left: 16px;
  margin: 8px 0 0;
}

.file-list li {
  font-size: 13px;
}

/* E24-T06 拍照 / 相册 / 选择文件入口一排（手机自动换行，按钮触控 ≥ 40px 由全局样式保证） */
.pick-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.queue-status {
  margin-left: 4px;
  color: #8c8c8c;
}

.queue-failed {
  color: #ff4d4f;
}

/* E22-T16 / 等保 D-01：病毒扫描类失败原因（错误色 #FF4D4F，design-system §2） */
.queue-reason {
  margin-left: 4px;
  color: #ff4d4f;
}
</style>
