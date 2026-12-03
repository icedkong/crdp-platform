<script lang="ts" setup>
import type { FormSchema } from '@crdp/api';
import type { AutoSaveTrigger, FieldMetaValue } from '@crdp/form-engine';
import type { CategoryProgress } from '@crdp/rules';

import type { CompareReportPaneReport } from '#/components/followup/compare-report-pane.vue';

import {
  computed,
  onActivated,
  onBeforeUnmount,
  onMounted,
  ref,
  watch,
} from 'vue';
import { useRoute, useRouter } from 'vue-router';

import { useUserStore } from '@vben/stores';

import { baselineDraftRecordKey } from '@crdp/api';
import {
  asDraftConflictDetail,
  DraftConflictError,
  FormRenderer,
  useAutoSave,
} from '@crdp/form-engine';
import { useKeyboardSafeBottom } from '@crdp/responsive';
import { copyFormValue, sameFormValue } from '@crdp/rules';
import {
  Alert,
  Button,
  Card,
  message,
  Modal,
  Result,
  Space,
  Spin,
  Tooltip,
} from 'ant-design-vue';

import {
  fetchPatientBaseline,
  fetchResearchBaseline,
  saveBaselineSection,
  saveBaselineSectionDraft,
  setResearchBaselineLock,
} from '#/api/core/baseline';
import { fetchFormSchema } from '#/api/core/form';
import { fetchPatientReports } from '#/api/core/report';
import CategoryBar from '#/components/followup/category-bar.vue';
import {
  COMPARE_QUERY_KEY,
  compareReportIdOf,
} from '#/components/followup/compare-entry-logic';
import CompareReportPane from '#/components/followup/compare-report-pane.vue';
import ConflictBanner from '#/components/followup/conflict-banner.vue';
import { downloadFileById } from '#/components/followup/file-download';
import FormStatusBar from '#/components/followup/form-status-bar.vue';
import ReasonModal from '#/components/followup/reason-modal.vue';
import WatermarkPreview from '#/components/followup/watermark-preview.vue';
import { useBreakpoint } from '#/reference/use-breakpoint';
import { usePermission } from '#/reference/use-permission';
import { useWatermarkViewer } from '#/reference/use-watermark-viewer';

import {
  BASELINE_CONFLICT_SAVE_TEXT,
  BASELINE_LOCKED_SAVE_TEXT,
  pickSection,
  sectionSaveSuccessText,
} from './baseline-edit-logic';

defineOptions({ name: 'FollowupBaselineEdit' });

/**
 * E13-T02 / A-PAT-003、A-PAT-005 · 基线分节编辑整页（pages.md §4.3，新标签页）：
 * 左侧分类锚点（已填 / 应填）+ FormRenderer edit + 底部 取消 / 暂存 / 保存。
 *
 * - 按分类单独保存（PUT …/baseline/{patientId}/sections/{code}）：执行完整校验
 *   （42200 标红）、写字段级历史并清草稿；未填完的分类先「暂存」保留（A-PAT-003
 *   可分次补录）；病案号等敏感身份字段在患者主档（编辑不走分节 JSON）；
 * - 自动保存（E25-T02 useAutoSave，kind=baseline）：2 分钟服务器草稿 + 30 秒 /
 *   blur 本机草稿；40900 → ConflictBanner 二选一（不做字段级合并）；
 * - 锁定（A-PAT-006）：患者基线已锁定时整页只读兜底（详情页入口已置灰，
 *   直接打开 URL 也要只读）；Ctrl/⌘+S 暂存、Ctrl/⌘+Enter 保存、Enter 不提交。
 */
const route = useRoute();
const router = useRouter();
const userStore = useUserStore();
const { hasPermission } = usePermission();
const enrollmentId =
  route.name === 'ResearchBaselineEdit'
    ? String(route.params.enrollmentId ?? '')
    : undefined;
const canEdit = computed(() =>
  hasPermission(
    enrollmentId ? 'research:baseline:edit' : 'followup:patient:edit',
  ),
);
const { isDesktop, isMobile } = useBreakpoint();
const keyboardSafeBottom = useKeyboardSafeBottom();

const initialPatientId = String(route.params.id ?? '');
const patientId = computed(() =>
  enrollmentId ? initialPatientId : String(route.params.id ?? ''),
);
const researchActive = ref(true);
const unlockOpen = ref(false);
const canLockResearch = computed(
  () =>
    !!enrollmentId &&
    researchActive.value &&
    hasPermission('research:baseline:lock'),
);

const loading = ref(true);
const loadFailed = ref(false);
const schema = ref<FormSchema | null>(null);
const progressItems = ref<CategoryProgress[]>([]);
const locked = ref(false);
const sections = ref<Array<{ code: string; label: null | string }>>([]);
const activeKey = ref('');
const data = ref<Record<string, unknown>>({});
const meta = ref<Record<string, FieldMetaValue | undefined>>({});
/** 上次服务器版本的 data 快照（暂存差异与 dirty 判定的基准）。 */
const savedData = ref<Record<string, unknown>>({});
const version = ref(0);
const showErrors = ref(false);
const saving = ref(false);
const renderer = ref<InstanceType<typeof FormRenderer> | null>(null);

const readonly = computed(
  () =>
    !canEdit.value || locked.value || loadFailed.value || !researchActive.value,
);

// ---------------------------------------------------------------- 对照报告单分屏（E16-T11 / A-ATT-019）

/**
 * ?compare=<报告单 id>（报告单页签「对照录入」基线位置带入，路由同时带 cat=
 * 锚点分类）：右侧分屏显示该报告单，对照补录基线字段；平板 / 手机改为
 * 「对照报告单」按钮全屏切换（pages.md §5.1 同款）。
 */
const compareReportId = computed(() =>
  enrollmentId ? null : compareReportIdOf(route.query),
);
const compareReport = ref<CompareReportPaneReport | null>(null);
const compareViewerOpen = ref(false);
const watermarkViewer = useWatermarkViewer();
const canDownloadFile = computed(() => hasPermission('followup:scan:download'));
const compareViewerFiles = computed(() =>
  compareReport.value?.firstFile
    ? [
        {
          fileId: compareReport.value.firstFile.fileId,
          format: compareReport.value.firstFile.format,
          name: compareReport.value.name ?? compareReport.value.typeName,
        },
      ]
    : [],
);

async function loadCompareReport() {
  compareReport.value = null;
  const reportId = compareReportId.value;
  if (!reportId) return;
  try {
    const page = await fetchPatientReports(patientId.value, 'baseline');
    const row = page.items.find((item) => item.id === reportId);
    if (!row) {
      message.info('对照报告单不存在或已删除');
      return;
    }
    compareReport.value = {
      fileCount: row.fileCount,
      firstFile: row.firstFile,
      id: row.id,
      name: row.name,
      reportDate: row.reportDate,
      typeName: row.typeName,
    };
  } catch {
    message.error('对照报告单加载失败，请稍后重试');
  }
}

watch(compareReportId, () => void loadCompareReport());

/** 关闭对照：仅移除 compare 参数（当前分类 cat 与表单数据不受影响）。 */
function closeCompare() {
  const query = { ...route.query };
  delete query[COMPARE_QUERY_KEY];
  void router.replace({ query });
}

async function handleCompareDownload(fileId: number | string) {
  const ok = await downloadFileById(fileId);
  if (!ok) message.error('下载失败，请稍后重试');
}

/** 暂存差异（E25 契约：changes 只带与上次服务器版本相比有变化的键，null = 清空）。 */
function diffOf(): Record<string, unknown> {
  const changes: Record<string, unknown> = {};
  const base = savedData.value;
  const current = data.value;
  for (const key of new Set([...Object.keys(base), ...Object.keys(current)])) {
    const before = base[key];
    const after = current[key];
    if (!sameFormValue(before, after)) {
      changes[key] = after === undefined ? null : after;
    }
  }
  return changes;
}

const dirty = computed(() => Object.keys(diffOf()).length > 0);

/** 当前分节的模板切片（FormRenderer 只渲染当前分类，保存也只存它）。 */
const activeSchema = computed(() => {
  if (!schema.value || !activeKey.value) return null;
  const category = schema.value.categories.find(
    (item) => item.key === activeKey.value,
  );
  if (!category) return null;
  return { ...schema.value, categories: [category] };
});

const activeLabel = computed(
  () => sections.value.find((item) => item.code === activeKey.value)?.label,
);

// ---------------------------------------------------------------- 自动保存（E25-T02，kind=baseline）

const recordKey = computed(() =>
  baselineDraftRecordKey(
    userStore.userInfo?.tenantCode,
    userStore.userInfo?.userId,
    patientId.value,
    activeKey.value,
    enrollmentId,
  ),
);

async function saveDraftToServer(body: {
  baseVersion: number;
  changes: Record<string, unknown>;
  overwrite?: boolean;
}) {
  try {
    const result = await saveBaselineSectionDraft(
      patientId.value,
      activeKey.value,
      body,
      enrollmentId,
    );
    return { ...result, savedAt: result.savedAt ?? '' };
  } catch (error) {
    await handleResearchAccessError(error);
    const detail = asDraftConflictDetail(error);
    if (detail) throw new DraftConflictError(detail);
    throw error;
  }
}

const autosave = useAutoSave({
  enabled: computed(
    () => !readonly.value && !loading.value && !!activeKey.value,
  ),
  getBaseVersion: () => version.value,
  getChanges: () => diffOf(),
  getSnapshot: () => ({
    baseVersion: version.value,
    data: { ...data.value },
    meta: { ...meta.value },
    savedAt: '',
  }),
  isDirty: dirty,
  kind: 'baseline',
  async onSaved(result, trigger: AutoSaveTrigger, snapshot) {
    version.value = result.version;
    savedData.value = { ...snapshot.data };
    if (trigger === 'manual') {
      message.success('已暂存到服务器（草稿）');
    }
    if (trigger === 'keepMine') {
      message.success('已用你的版本覆盖服务器草稿，覆盖记入操作日志');
    }
  },
  recordKey,
  async restoreServer() {
    await load();
  },
  saveDraft: saveDraftToServer,
});

const resolving = ref<'keepMine' | 'loadServer' | null>(null);

async function handleKeepMine() {
  if (resolving.value) return;
  resolving.value = 'keepMine';
  try {
    await autosave.keepMine();
  } finally {
    resolving.value = null;
  }
}

async function handleLoadServer() {
  if (resolving.value) return;
  resolving.value = 'loadServer';
  try {
    await autosave.loadServer();
    message.info('已载入服务器最新草稿；你的改动另存一份本地副本，可对照');
  } finally {
    resolving.value = null;
  }
}

// ---------------------------------------------------------------- 加载

function applySection(
  code: string,
  baseline: {
    data: Record<string, unknown>;
    version: number;
  },
) {
  activeKey.value = code;
  data.value = { ...baseline.data };
  savedData.value = copyFormValue(baseline.data);
  meta.value = {};
  version.value = baseline.version;
  showErrors.value = false;
}

async function offerResearchDraft() {
  if (!enrollmentId || readonly.value || !(await autosave.hasLocalDraft()))
    return;
  const key = recordKey.value;
  Modal.confirm({
    title: '发现未提交的草稿',
    content: '本机有一份未同步到服务器的研究基线草稿。',
    okText: '恢复草稿',
    cancelText: '不恢复',
    onOk: async () => {
      try {
        const baseline = await refreshBaseline();
        locked.value = baseline.lock?.locked ?? false;
        if (key !== recordKey.value || readonly.value) return;
        const draft = await autosave.restoreLocalDraft();
        if (!draft || key !== recordKey.value || readonly.value) return;
        const keys = new Set(
          activeSchema.value?.categories[0]?.fields.map((field) => field.key),
        );
        data.value = Object.fromEntries(
          Object.entries(draft.data).filter(([field]) => keys.has(field)),
        );
        version.value = draft.baseVersion;
      } catch (error) {
        await handleResearchAccessError(error);
      }
    },
  });
}

async function refreshBaseline() {
  if (!enrollmentId) return fetchPatientBaseline(patientId.value);
  const result = await fetchResearchBaseline(patientId.value, enrollmentId);
  researchActive.value = result.active;
  return result.baseline;
}

async function handleResearchAccessError(error: unknown) {
  const code = (error as { code?: number })?.code;
  if (!enrollmentId || ![40_300, 40_301, 40_400].includes(code ?? 0)) return;
  loadFailed.value = true;
  await autosave.discardLocalDraft();
  schema.value = null;
  data.value = {};
  savedData.value = {};
}

async function changeResearchLock(shouldLock: boolean, reason?: string) {
  if (!enrollmentId || !canLockResearch.value) return;
  if (shouldLock && dirty.value && !(await autosave.saveNow())) return;
  try {
    const result = await setResearchBaselineLock(
      patientId.value,
      enrollmentId,
      { locked: shouldLock, reason },
    );
    locked.value = result.locked;
    unlockOpen.value = false;
  } catch (error) {
    await handleResearchAccessError(error);
    message.error(
      (error as { message?: string })?.message || '基线锁定状态更新失败',
    );
  }
}

async function load() {
  loading.value = true;
  try {
    const research = enrollmentId
      ? await fetchResearchBaseline(patientId.value, enrollmentId)
      : null;
    const baseline =
      research?.baseline ?? (await fetchPatientBaseline(patientId.value));
    researchActive.value = research?.active ?? true;
    schema.value =
      research?.schema ??
      (await fetchFormSchema(baseline.formCode, baseline.formVersion));
    locked.value = baseline.lock?.locked ?? false;
    sections.value = baseline.sections.map((section) => ({
      code: section.code,
      label:
        schema.value?.categories.find(
          (category) => category.key === section.code,
        )?.label ?? section.code,
    }));
    progressItems.value = baseline.progress as CategoryProgress[];
    const target = pickSection(baseline.sections, route.query.cat as string);
    if (!target) {
      loadFailed.value = true;
      return;
    }
    applySection(target.code, target);
    loadFailed.value = false;
  } catch (error) {
    await handleResearchAccessError(error);
    loadFailed.value = true;
  } finally {
    loading.value = false;
  }
}

onMounted(() => {
  void load().then(offerResearchDraft);
  // E16-T11：?compare= 报告单分屏（patientId 在路由参数，可直接取患者内清单）
  void loadCompareReport();
  window.addEventListener('keydown', handleKeydown);
});

onActivated(async () => {
  if (!enrollmentId || !schema.value) return;
  try {
    const baseline = await refreshBaseline();
    locked.value = baseline.lock?.locked ?? false;
  } catch (error) {
    await handleResearchAccessError(error);
  }
});

onBeforeUnmount(() => {
  window.removeEventListener('keydown', handleKeydown);
});

// ---------------------------------------------------------------- 切换分类（有改动先暂存，分节互不冲突）

async function switchCategory(key: string) {
  if (key === activeKey.value || (readonly.value && !enrollmentId)) return;
  if (!readonly.value && dirty.value && !(await handleSaveDraft())) return;
  const baseline = await refreshBaseline().catch(async (error) => {
    await handleResearchAccessError(error);
    return null;
  });
  const section = baseline?.sections.find((item) => item.code === key);
  if (!section) {
    message.error('分类不存在，请刷新后重试');
    return;
  }
  applySection(key, section);
  progressItems.value = (baseline?.progress ?? []) as CategoryProgress[];
  void router.replace({ query: { ...route.query, cat: key } });
  void offerResearchDraft();
}

watch(
  () => route.query.cat,
  (key) => {
    if (
      enrollmentId &&
      (route.name !== 'ResearchBaselineEdit' ||
        route.params.enrollmentId !== enrollmentId)
    )
      return;
    if (typeof key === 'string' && key !== activeKey.value && !loading.value) {
      void switchCategory(key);
    }
  },
);

// ---------------------------------------------------------------- 暂存与保存

async function handleSaveDraft(): Promise<boolean> {
  if (readonly.value) return false;
  if (!dirty.value) {
    return true;
  }
  try {
    return await autosave.saveNow();
  } catch {
    message.error('暂存失败，请稍后重试');
    return false;
  }
}

async function handleSave() {
  if (readonly.value || saving.value || autosave.conflict.value) return;
  const result = await renderer.value?.validate();
  if (result && !result.ok) {
    showErrors.value = true;
    message.warning('还有必填 / 硬校验未通过，请先补齐或改用「暂存」保留草稿');
    renderer.value?.focusFirstError();
    return;
  }
  saving.value = true;
  try {
    const saved = await saveBaselineSection(
      patientId.value,
      activeKey.value,
      {
        baseVersion: version.value,
        data: data.value,
        meta: meta.value,
      },
      enrollmentId,
    );
    version.value = saved.section.version;
    savedData.value = copyFormValue(saved.section.data);
    data.value = { ...saved.section.data };
    void autosave.discardLocalDraft();
    message.success(sectionSaveSuccessText(saved.warnings.length));
    // 保存后分类进度与锁定态可能变化，静默刷新
    const baseline = await refreshBaseline().catch(async (error) => {
      await handleResearchAccessError(error);
      return null;
    });
    if (baseline) {
      progressItems.value = baseline.progress as CategoryProgress[];
      locked.value = baseline.lock?.locked ?? false;
    }
  } catch (error) {
    await handleResearchAccessError(error);
    const body = error as { code?: number; message?: string };
    if (body?.code === 40_901) {
      message.warning(BASELINE_LOCKED_SAVE_TEXT);
      locked.value = true;
    } else if (body?.code === 40_900) {
      const conflict = enrollmentId ? asDraftConflictDetail(error) : null;
      if (conflict) {
        autosave.conflict.value = {
          fields: conflict.diffFields.map((field) => field.label ?? field.key),
          serverVersion: conflict.currentVersion,
          updatedAt: conflict.updatedAt,
          updatedBy: conflict.updatedBy ?? '',
        };
        autosave.status.value = 'conflict';
      } else {
        message.warning(BASELINE_CONFLICT_SAVE_TEXT);
        await load();
      }
    } else {
      message.error(body?.message || '保存失败，请稍后重试');
    }
  } finally {
    saving.value = false;
  }
}

// ---------------------------------------------------------------- 键盘（Enter 不提交；Ctrl/⌘+S 暂存；Ctrl/⌘+Enter 保存）

function handleKeydown(event: KeyboardEvent) {
  if (
    enrollmentId &&
    (route.name !== 'ResearchBaselineEdit' ||
      route.params.enrollmentId !== enrollmentId ||
      route.params.id !== initialPatientId)
  )
    return;

  if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 's') {
    event.preventDefault();
    void handleSaveDraft();
    return;
  }
  if ((event.metaKey || event.ctrlKey) && event.key === 'Enter') {
    event.preventDefault();
    void handleSave();
  }
}

function backToDetail() {
  void router.push(`/followup/patient/${patientId.value}`);
}
</script>

<template>
  <Result
    v-if="loadFailed"
    data-testid="baseline-edit-failed"
    status="404"
    title="患者不存在或无权查看"
  >
    <template #extra>
      <Button type="primary" @click="backToDetail">返回患者档案</Button>
    </template>
  </Result>

  <div
    v-else
    class="page"
    :class="{ 'page-mobile': isMobile }"
    data-testid="baseline-edit"
  >
    <Card :bordered="false" class="crdp-card">
      <div class="title-row">
        <div>
          <h1 class="crdp-page-title">
            基线分节编辑 · {{ activeLabel ?? '' }}
          </h1>
          <div class="sub-text">
            按分类单独保存；未填完的分类先「暂存」保留，字段修改保存后留痕（A-PAT-005）。
          </div>
        </div>
        <Button
          v-if="canLockResearch"
          @click="locked ? (unlockOpen = true) : changeResearchLock(true)"
        >
          {{ locked ? '解锁基线' : '锁定基线' }}
        </Button>
        <ReasonModal
          v-model:open="unlockOpen"
          confirm-text="解锁"
          label="研究基线"
          note="解锁原因必填，将记入操作日志。"
          @confirm="(reason) => changeResearchLock(false, reason)"
        />
        <!-- 平板 / 手机：对照报告单改为全屏切换（桌面走右侧分屏，pages.md §5.1） -->
        <Button
          v-if="!isDesktop && compareReport"
          data-testid="baseline-compare-open"
          size="small"
          @click="compareViewerOpen = true"
        >
          对照报告单
        </Button>
      </div>

      <FormStatusBar
        v-if="!readonly"
        :last-saved-at="autosave.lastSavedAt.value"
        :status="autosave.status.value"
      />

      <ConflictBanner
        v-if="autosave.conflict.value"
        :conflict="autosave.conflict.value"
        :pending="resolving"
        @keep-mine="handleKeepMine"
        @load-server="handleLoadServer"
      />

      <Alert
        v-if="locked"
        :message="BASELINE_LOCKED_SAVE_TEXT"
        show-icon
        :style="{ marginBottom: '8px' }"
        type="info"
      />
      <Alert
        v-else-if="!canEdit"
        message="只读角色：不能录入"
        show-icon
        :style="{ marginBottom: '8px' }"
        type="info"
      />

      <Spin :spinning="loading">
        <div v-if="schema" class="workbench" :class="{ stacked: !isDesktop }">
          <div v-if="isDesktop" class="anchors">
            <CategoryBar
              :active-key="activeKey"
              :items="progressItems"
              mode="bar"
              @jump="(key: string) => switchCategory(key)"
            />
          </div>
          <div class="form-area">
            <CategoryBar
              v-if="!isDesktop"
              :active-key="activeKey"
              :items="progressItems"
              :mode="isMobile ? 'select' : 'bar'"
              @jump="(key: string) => switchCategory(key)"
            />
            <FormRenderer
              v-if="activeSchema"
              ref="renderer"
              v-model="data"
              :meta="meta"
              :mode="readonly ? 'readonly' : 'edit'"
              :schema="activeSchema"
              :show-errors="showErrors"
              @field-blur="autosave.noteBlur()"
              @progress="progressItems = $event"
            />
          </div>
          <!-- E16-T11 / A-ATT-019：右侧对照报告单分屏（仅桌面；平板 / 手机用顶部
               「对照报告单」按钮全屏切换） -->
          <CompareReportPane
            v-if="isDesktop && compareReport"
            :can-download="canDownloadFile"
            :report="compareReport"
            :viewer="watermarkViewer"
            @close="closeCompare"
            @download="handleCompareDownload"
            @fullscreen="compareViewerOpen = true"
          />
        </div>
      </Spin>

      <div class="bottom-bar">
        <Space>
          <Button @click="backToDetail">取消</Button>
        </Space>
        <Space>
          <Tooltip
            v-if="readonly"
            :title="locked ? BASELINE_LOCKED_SAVE_TEXT : '只读角色：不能录入'"
          >
            <Button disabled>暂存</Button>
          </Tooltip>
          <Button v-else @click="handleSaveDraft">暂存</Button>
          <Tooltip
            v-if="readonly"
            :title="locked ? BASELINE_LOCKED_SAVE_TEXT : '只读角色：不能录入'"
          >
            <Button disabled type="primary">保存</Button>
          </Tooltip>
          <Button
            v-else
            :loading="saving"
            data-testid="baseline-save"
            type="primary"
            @click="handleSave"
          >
            保存
          </Button>
        </Space>
      </div>
    </Card>

    <!-- 手机底部固定操作栏随 visualViewport 跟随键盘（E24-T02 同款） -->
    <div
      v-if="isMobile && !readonly"
      class="mobile-footer"
      :style="{ bottom: `${keyboardSafeBottom}px` }"
      data-testid="baseline-mobile-footer"
    >
      <Button @click="handleSaveDraft">暂存</Button>
      <Button :loading="saving" type="primary" @click="handleSave">
        保存
      </Button>
    </div>

    <!-- E16-T11 / A-ATT-019：对照报告单全屏查看（缩放 / 旋转 / 翻转 / 水印，E16-T06） -->
    <WatermarkPreview
      :can-download="canDownloadFile"
      :files="compareViewerFiles"
      :open="compareViewerOpen"
      :report-id="compareReport?.id"
      :viewer="watermarkViewer"
      @download="handleCompareDownload"
      @update:open="compareViewerOpen = $event"
    />
  </div>
</template>

<style scoped>
.page {
  max-width: 1280px;
  padding: 16px;
  margin: 0 auto;
}

.page-mobile {
  padding: 8px;
}

.title-row {
  display: flex;
  gap: 12px;
  align-items: flex-start;
  justify-content: space-between;
  margin-bottom: 8px;
}

.sub-text {
  margin-top: 4px;
  font-size: 12px;
  color: #8c8c8c;
}

.workbench {
  display: flex;
  gap: 16px;
}

.workbench.stacked {
  flex-direction: column;
}

.anchors {
  flex-shrink: 0;
  width: 200px;
}

.form-area {
  flex: 1;
  min-width: 0;
}

.bottom-bar {
  display: flex;
  justify-content: space-between;
  padding-top: 12px;
  margin-top: 16px;
  border-top: 1px solid #f0f0f0;
}

.mobile-footer {
  position: fixed;
  right: 0;
  left: 0;
  z-index: 100;
  display: flex;
  gap: 8px;
  justify-content: flex-end;
  padding: 8px 12px;
  background: #fff;
  border-top: 1px solid #f0f0f0;
}
</style>
