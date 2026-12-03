<script lang="ts" setup>
/**
 * RS-10 / RS-16：研究记录的「对照录入」（research-pages.md「研究记录里的报告与附件」）。
 * 选一份本记录的报告单 → 按配置计算对本记录固定表单版本的写入候选 → 勾选字段 → 确认写入
 * 本记录的草稿（确认后记录仍可编辑，提交前可继续修改）。左侧候选、右侧报告单带水印预览
 * （CompareReportPane；平板 / 手机不分屏，用全屏查看）。预览即所得：冲突项默认不勾选，
 * 勾选即覆盖；有转换错误的不能写入。
 */
import type { ResearchMappingPreview } from '@crdp/api';

import type { ResearchReportRow } from './research-report-logic';

import { computed, ref, watch } from 'vue';

import {
  Alert,
  Button,
  Checkbox,
  message,
  Modal,
  Select,
  Skeleton,
  Table,
  Tag,
} from 'ant-design-vue';

import {
  confirmResearchMapping,
  previewResearchMapping,
} from '#/api/core/research-report';
import CompareReportPane from '#/components/followup/compare-report-pane.vue';
import { downloadFileById } from '#/components/followup/file-download';
import WatermarkPreview from '#/components/followup/watermark-preview.vue';
import { useBreakpoint } from '#/reference/use-breakpoint';
import { usePermission } from '#/reference/use-permission';
import { useWatermarkViewer } from '#/reference/use-watermark-viewer';

import { isResearchDenied, researchError } from '../projects/logic';
import {
  defaultCheckedKeys,
  mappingConfirm,
  mappingOptions,
  mappingRows,
  mappingSourceText,
  mappingValueText,
  researchReportError,
} from './research-report-logic';

const props = defineProps<{
  enrollmentId: string;
  /** 本记录的报告单（已整理成表格行）。 */
  items: ResearchReportRow[];
  patientId: string;
  recordId: string;
}>();
const emit = defineEmits<{
  /** 已写入草稿：父级重新加载记录与报告列表。 */
  confirmed: [];
  /** 入组状态或权限已变化：父级重新加载。 */
  refresh: [];
}>();
const open = defineModel<boolean>('open', { default: false });

const { isMobile } = useBreakpoint();
const { hasPermission } = usePermission();
const watermarkViewer = useWatermarkViewer();
const canDownloadFile = computed(() => hasPermission('followup:scan:download'));

const reportId = ref<string>();
const preview = ref<null | ResearchMappingPreview>(null);
const loading = ref(false);
const error = ref('');
const mappingId = ref<string>();
const checked = ref<string[]>([]);
const submitting = ref(false);
let sequence = 0;

const report = computed(() => {
  const row = props.items.find((item) => item.id === reportId.value);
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
const reportOptions = computed(() =>
  props.items.map((row) => ({
    label: `${row.type} · ${row.name} · ${row.reportDate}`,
    value: row.id,
  })),
);
const options = computed(() =>
  preview.value ? mappingOptions(preview.value) : [],
);
const blocked = computed(() =>
  (preview.value?.mappings ?? []).filter((option) => option.blockedReason),
);
const rows = computed(() =>
  preview.value && mappingId.value
    ? mappingRows(preview.value, mappingId.value)
    : [],
);

async function loadPreview() {
  const token = ++sequence;
  const id = reportId.value;
  preview.value = null;
  error.value = '';
  if (!id) return;
  loading.value = true;
  try {
    const result = await previewResearchMapping(
      props.patientId,
      props.enrollmentId,
      props.recordId,
      id,
    );
    if (token !== sequence) return;
    preview.value = result;
    const first = mappingOptions(result)[0];
    mappingId.value = first?.mappingId;
    checked.value = first
      ? defaultCheckedKeys(mappingRows(result, first.mappingId))
      : [];
  } catch (error_) {
    if (token !== sequence) return;
    const failure = researchError(error_);
    if (isResearchDenied(failure.code)) emit('refresh');
    else error.value = researchReportError(failure.code, failure.message);
  } finally {
    if (token === sequence) loading.value = false;
  }
}

function selectMapping(id: unknown) {
  mappingId.value = typeof id === 'string' ? id : undefined;
  checked.value =
    preview.value && mappingId.value
      ? defaultCheckedKeys(mappingRows(preview.value, mappingId.value))
      : [];
}

function toggle(key: string) {
  checked.value = checked.value.includes(key)
    ? checked.value.filter((item) => item !== key)
    : [...checked.value, key];
}

async function confirm() {
  const mapping = preview.value?.mappings.find(
    (option) => option.mappingId === mappingId.value,
  );
  const id = reportId.value;
  const payload = mapping
    ? mappingConfirm(mapping, rows.value, checked.value)
    : null;
  if (!id || !payload || submitting.value) return;
  submitting.value = true;
  const token = sequence;
  try {
    await confirmResearchMapping(
      props.patientId,
      props.enrollmentId,
      props.recordId,
      id,
      payload,
    );
    if (token !== sequence) return;
    message.success(`已把 ${payload.fieldKeys.length} 个字段写入本记录草稿`);
    open.value = false;
    emit('confirmed');
  } catch (error_) {
    if (token !== sequence) return;
    const failure = researchError(error_);
    open.value = false;
    if (isResearchDenied(failure.code) || failure.code === 40_901) {
      message.warning(failure.message);
      emit('refresh');
    } else if (failure.code === 40_900) {
      message.warning(researchReportError(failure.code, failure.message));
      emit('confirmed');
    } else {
      message.error(failure.message);
    }
  } finally {
    submitting.value = false;
  }
}

// ---------------------------------------------------------------- 预览与下载

const viewerOpen = ref(false);
const viewerFiles = computed(() => {
  const current = report.value;
  const row = props.items.find((item) => item.id === reportId.value);
  if (!current || !row) return [];
  return row.files.map((file) => ({
    fileId: file.fileId,
    format: file.format,
    name: file.name,
  }));
});

async function handleDownload(fileId: number | string) {
  const ok = await downloadFileById(fileId);
  if (!ok) message.error('下载失败，请稍后重试');
}

watch(open, (value) => {
  if (!value) {
    sequence++;
    return;
  }
  reportId.value = props.items[0]?.id;
  void loadPreview();
});
watch(reportId, () => void loadPreview());

const columns = [
  { key: 'field', title: '字段', width: 180 },
  { key: 'source', title: '来源', width: 140 },
  { key: 'oldValue', title: '原值', width: 140 },
  { key: 'newValue', title: '新值', width: 140 },
  { key: 'hint', title: '提示' },
];
</script>

<template>
  <Modal
    :footer="null"
    :open="open"
    title="对照录入"
    :width="1120"
    @cancel="!submitting && (open = false)"
  >
    <div class="flex gap-4">
      <div class="min-w-0 flex-1">
        <Select
          v-model:value="reportId"
          class="w-full"
          :options="reportOptions"
          option-filter-prop="label"
          placeholder="选择本记录的报告单"
          show-search
        />
        <Skeleton v-if="loading" active class="mt-4" />
        <Alert
          v-else-if="error"
          :message="error"
          class="mt-4"
          show-icon
          type="error"
        />
        <template v-else-if="preview">
          <p class="mt-4">
            {{ preview.typeName
            }}<template v-if="preview.name"> · {{ preview.name }}</template> ·
            {{ preview.reportDate }} · 写入目标：当前研究记录
          </p>
          <Alert
            v-if="options.length === 0"
            class="mt-4"
            message="该报告类型没有可用的映射，或当前记录不是它的写入目标"
            show-icon
            type="info"
          />
          <template v-else>
            <Select
              v-if="options.length > 1"
              class="mt-4 w-full"
              :options="
                options.map((option) => ({
                  label: option.name,
                  value: option.mappingId,
                }))
              "
              :value="mappingId"
              @change="selectMapping"
            />
            <p
              v-for="option in blocked"
              :key="option.mappingId"
              class="hint mt-2"
            >
              {{ option.name }}：{{ option.blockedReason }}（不可写入）
            </p>
            <Table
              class="mt-4"
              :columns="columns"
              :data-source="rows"
              :pagination="false"
              row-key="write.fieldKey"
              size="small"
            >
              <template #emptyText>
                <p class="hint">没有可写入的字段</p>
              </template>
              <template #bodyCell="{ column, record }">
                <Checkbox
                  v-if="column.key === 'field'"
                  :checked="checked.includes(record.write.fieldKey)"
                  :disabled="Boolean(record.write.error)"
                  @update:checked="toggle(record.write.fieldKey)"
                >
                  {{ record.write.fieldLabel || record.write.fieldKey }}
                </Checkbox>
                <span v-else-if="column.key === 'source'">{{
                  mappingSourceText(record.write)
                }}</span>
                <span v-else-if="column.key === 'oldValue'">{{
                  mappingValueText(record.write.oldValue)
                }}</span>
                <span v-else-if="column.key === 'newValue'">{{
                  mappingValueText(record.write.newValue)
                }}</span>
                <template v-else-if="column.key === 'hint'">
                  <Tag v-if="record.write.error" color="error">
                    {{ record.write.error }}
                  </Tag>
                  <Tag v-else-if="record.write.conflict" color="warning">
                    与原值不同，勾选即覆盖
                  </Tag>
                </template>
              </template>
            </Table>
            <div class="mt-4 flex items-center justify-between gap-3">
              <span class="hint">只写入本记录草稿，提交前可继续修改</span>
              <Button
                :disabled="checked.length === 0"
                :loading="submitting"
                type="primary"
                @click="confirm"
              >
                写入{{ checked.length }} 个字段
              </Button>
            </div>
          </template>
        </template>
      </div>
      <CompareReportPane
        v-if="!isMobile && report"
        :can-download="canDownloadFile"
        :report="report"
        :viewer="watermarkViewer"
        @download="handleDownload"
        @fullscreen="viewerOpen = true"
      />
    </div>

    <WatermarkPreview
      :can-download="canDownloadFile"
      :files="viewerFiles"
      :open="viewerOpen"
      :report-id="reportId"
      :viewer="watermarkViewer"
      @download="handleDownload"
      @update:open="viewerOpen = $event"
    />
  </Modal>
</template>

<style scoped>
.hint {
  font-size: 12px;
  color: rgb(0 0 0 / 45%);
}
</style>
