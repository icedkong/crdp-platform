<script lang="ts" setup>
/**
 * RS-10 / RS-16：研究记录页的「报告与附件」分段（research-pages.md「研究记录里的报告与附件」）。
 * 列表、添加报告单、手机拍照上传、对照录入、预览与下载。报告始终归档到路径指向的那条研究记录，
 * 位置固定（服务端 fixedLocation），不提供「修改位置」。查看 research:report:view，上传归档
 * research:report:upload，映射 research:report:map，预览与原件下载另需 followup:scan:download。
 * 另一项目、另一条记录的报告与附件不出现在列表、预览和下载里；入组退出后只读。
 */
import type { ResearchReportItem } from '@crdp/api';

import type { ResearchReportRow } from './research-report-logic';

import { computed, ref, watch } from 'vue';

import {
  Alert,
  Button,
  Empty,
  message,
  Pagination,
  Skeleton,
  Space,
  Table,
} from 'ant-design-vue';

import { listResearchReports } from '#/api/core/research-report';
import CompareReportPane from '#/components/followup/compare-report-pane.vue';
import { downloadFileById } from '#/components/followup/file-download';
import MobileUploadQrModal from '#/components/followup/mobile-upload-qr.vue';
import UploadReportDialog from '#/components/followup/upload-report-dialog.vue';
import WatermarkPreview from '#/components/followup/watermark-preview.vue';
import { useBreakpoint } from '#/reference/use-breakpoint';
import { usePermission } from '#/reference/use-permission';
import { useWatermarkViewer } from '#/reference/use-watermark-viewer';

import { isResearchDenied, researchError } from '../projects/logic';
import ResearchMappingModal from './research-mapping-modal.vue';
import {
  researchReportError,
  researchReportRows,
} from './research-report-logic';

const props = defineProps<{
  /** 入组是否在组；退出后只读（上传、归档、映射返回 40901，按钮隐藏）。 */
  active: boolean;
  enrollmentId: string;
  /** 位置文案：本记录的节点与访视日期。 */
  locationText: string;
  patientId: string;
  recordId: string;
  /** 记录是否已提交；已提交时映射只读。 */
  submitted: boolean;
}>();
const emit = defineEmits<{
  /** 对照录入写入了草稿：父级重新加载记录。 */
  mapped: [];
  /** 入组状态或权限已变化：父级重新加载。 */
  refresh: [];
}>();
const { hasPermission } = usePermission();
const { isDesktop, isMobile } = useBreakpoint();
const watermarkViewer = useWatermarkViewer();
const target = computed(() => ({
  enrollmentId: props.enrollmentId,
  recordId: props.recordId,
}));
const writable = computed(
  () => props.active && hasPermission('research:report:upload'),
);
const canMap = computed(() => hasPermission('research:report:map'));
const mappable = computed(
  () => writable.value && canMap.value && !props.submitted,
);
const canDownload = computed(() => hasPermission('followup:scan:download'));

const items = ref<ResearchReportItem[]>([]);
const rows = computed(() => researchReportRows(items.value));
const page = ref(1);
const total = ref(0);
const loading = ref(false);
const error = ref('');
let sequence = 0;

async function load() {
  const token = ++sequence;
  loading.value = true;
  error.value = '';
  try {
    const result = await listResearchReports(
      props.patientId,
      props.enrollmentId,
      props.recordId,
      page.value,
    );
    if (token !== sequence) return;
    items.value = result.items;
    total.value = result.total;
  } catch (error_) {
    if (token !== sequence) return;
    const failure = researchError(error_);
    if (isResearchDenied(failure.code)) emit('refresh');
    else error.value = researchReportError(failure.code, failure.message);
  } finally {
    if (token === sequence) loading.value = false;
  }
}

// ---------------------------------------------------------------- 上传与扫码

const uploadOpen = ref(false);
const qrOpen = ref(false);
const mappingOpen = ref(false);

function uploaded() {
  page.value = 1;
  void load();
}

// ---------------------------------------------------------------- 预览与下载

const selectedId = ref<string>();
const selected = computed(
  () => rows.value.find((row) => row.id === selectedId.value) ?? null,
);
const paneReport = computed(() => {
  const row = selected.value;
  if (!row) return null;
  const first = row.files[0];
  return {
    fileCount: row.fileCount,
    firstFile: first
      ? { fileId: first.fileId, format: first.format ?? '' }
      : null,
    id: row.id,
    name: row.name,
    reportDate: row.reportDate,
    typeName: row.type,
  };
});
const viewerOpen = ref(false);
const viewerFiles = computed(() =>
  (selected.value?.files ?? []).map((file) => ({
    fileId: file.fileId,
    format: file.format,
    name: file.name,
  })),
);

/** 桌面 / 平板在右侧预览；手机直接开全屏查看器（pages.md §4.6）。 */
function preview(row: ResearchReportRow) {
  selectedId.value = row.id;
  if (isMobile.value) viewerOpen.value = true;
}

async function handleDownload(fileId: number | string) {
  const ok = await downloadFileById(fileId);
  if (!ok) message.error('下载失败，请稍后重试');
}

function rowAttrs(record: ResearchReportRow) {
  return { onClick: () => preview(record) };
}

function rowClass(record: ResearchReportRow) {
  return record.id === selectedId.value ? 'ant-table-row-selected' : '';
}

function openMapping() {
  if (rows.value.length === 0) {
    message.info('请先添加报告单，再进行对照录入');
    return;
  }
  mappingOpen.value = true;
}

watch([() => props.recordId, page], () => void load(), { immediate: true });

const columns = [
  { key: 'type', title: '类型', width: 120 },
  { dataIndex: 'name', title: '名称', width: 180 },
  { dataIndex: 'reportDate', title: '报告日期', width: 110 },
  { key: 'location', title: '位置', width: 200 },
  { key: 'creator', title: '上传人', width: 100 },
  { key: 'createdAt', title: '上传时间', width: 150 },
  { key: 'actions', title: '操作', width: 130 },
];
</script>

<template>
  <section class="mt-4" data-testid="research-reports">
    <div class="mb-3 flex flex-wrap items-center justify-between gap-3">
      <h3 class="m-0 text-base font-semibold">报告与附件</h3>
      <Space wrap>
        <Button
          v-if="canMap && writable"
          data-testid="research-report-map"
          :disabled="!mappable"
          :title="submitted ? '记录已提交' : ''"
          @click="openMapping"
        >
          {{ submitted ? '已提交，不能映射' : '对照录入' }}
        </Button>
        <Button
          v-if="writable"
          data-testid="research-report-qr"
          @click="qrOpen = true"
        >
          手机拍照上传
        </Button>
        <Button
          v-if="writable"
          data-testid="research-report-add"
          type="primary"
          @click="uploadOpen = true"
        >
          添加报告单
        </Button>
      </Space>
    </div>
    <p class="hint mb-3">
      报告与附件只属于本研究记录（{{ locationText }}）{{
        active ? '' : '；本次入组已退出，只读'
      }}
    </p>
    <Skeleton v-if="loading" active />
    <Alert v-else-if="error" :message="error" show-icon type="error">
      <template #action>
        <Button size="small" @click="load">重试</Button>
      </template>
    </Alert>
    <div v-else class="flex gap-4">
      <div class="min-w-0 flex-1">
        <Table
          :columns="columns"
          :data-source="rows"
          :pagination="false"
          :custom-row="rowAttrs"
          :row-class-name="rowClass"
          :scroll="{ x: 760 }"
          row-key="id"
          size="small"
        >
          <template #emptyText>
            <Empty
              :description="
                writable ? '暂无报告与附件，点击右上角添加' : '暂无报告与附件'
              "
            />
          </template>
          <template #bodyCell="{ column, record }">
            <span v-if="column.key === 'type'">{{ record.type }}</span>
            <span v-else-if="column.key === 'location'">{{
              locationText
            }}</span>
            <span v-else-if="column.key === 'creator'">{{
              record.creator ?? '—'
            }}</span>
            <span v-else-if="column.key === 'createdAt'">
              {{ record.createdAt?.slice(0, 16).replaceAll('T', ' ') ?? '—' }}
            </span>
            <template v-else-if="column.key === 'actions'">
              <Button
                size="small"
                type="link"
                @click.stop="preview(record as ResearchReportRow)"
              >
                预览
              </Button>
              <Button
                v-if="
                  canDownload && (record as ResearchReportRow).files.length > 0
                "
                size="small"
                type="link"
                @click.stop="
                  handleDownload((record as ResearchReportRow).files[0]!.fileId)
                "
              >
                下载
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
          @change="(value) => (page = value)"
        />
      </div>
      <CompareReportPane
        v-if="isDesktop && paneReport"
        :can-download="canDownload"
        :report="paneReport"
        :viewer="watermarkViewer"
        @download="handleDownload"
        @fullscreen="viewerOpen = true"
        @close="selectedId = undefined"
      />
    </div>

    <UploadReportDialog
      v-model:open="uploadOpen"
      :patient-id="patientId"
      :research="target"
      @created="uploaded"
    />
    <MobileUploadQrModal
      v-model:open="qrOpen"
      :patient-id="patientId"
      :research="target"
      @created="uploaded"
    />
    <ResearchMappingModal
      v-model:open="mappingOpen"
      :enrollment-id="enrollmentId"
      :items="rows"
      :patient-id="patientId"
      :record-id="recordId"
      @confirmed="emit('mapped')"
      @refresh="emit('refresh')"
    />
    <WatermarkPreview
      :can-download="canDownload"
      :files="viewerFiles"
      :open="viewerOpen"
      :report-id="selectedId"
      :viewer="watermarkViewer"
      @download="handleDownload"
      @update:open="viewerOpen = $event"
    />
  </section>
</template>

<style scoped>
.hint {
  font-size: 12px;
  color: rgb(0 0 0 / 45%);
}
</style>
