<script lang="ts" setup>
import type { ResearchComparison, ResearchRecordDetail } from '@crdp/api';
import type { PreviousRecord } from '@crdp/form-engine';

import {
  computed,
  onActivated,
  onDeactivated,
  onMounted,
  onUnmounted,
  ref,
  watch,
} from 'vue';
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router';

import { Page } from '@vben/common-ui';
import { useUserStore } from '@vben/stores';

import {
  asDraftConflictDetail,
  DraftConflictError,
  FormRenderer,
  useAutoSave,
} from '@crdp/form-engine';
import { useKeyboardSafeBottom } from '@crdp/responsive';
import { copyFormValue } from '@crdp/rules';
import {
  Alert,
  Button,
  Card,
  Input,
  message,
  Modal,
  Result,
  Skeleton,
  Space,
  Tag,
} from 'ant-design-vue';

import {
  fetchResearchRecord,
  saveResearchRecord,
  submitResearchRecord,
} from '#/api/core/research';
import { fetchResearchComparison } from '#/api/core/research-contact';
import ConflictBanner from '#/components/followup/conflict-banner.vue';
import FormStatusBar from '#/components/followup/form-status-bar.vue';
import { usePermission } from '#/reference/use-permission';
import { useTenantViewStore } from '#/store';
import { diffChanges } from '#/views/followup/record/logic';

import { researchDraftKey } from '../participation/logic';
import { isResearchDenied, researchError } from '../projects/logic';
import ResearchReports from './research-reports.vue';

const props = defineProps<{
  enrollmentId: string;
  patientId: string;
  recordId: string;
}>();
const router = useRouter();
const keyboardBottom = useKeyboardSafeBottom();
const route = useRoute();
const user = useUserStore();
const view = useTenantViewStore();
const { hasPermission } = usePermission();
const today = () =>
  new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' }).format(
    new Date(),
  );
const draftKey = computed(() =>
  researchDraftKey(
    user.userInfo?.tenantCode,
    user.userInfo?.userId,
    props.patientId,
    props.enrollmentId,
    props.recordId,
  ),
);
const permissionVersion = computed(
  () =>
    (user.userInfo as null | { permissionVersion?: number })?.permissionVersion,
);
const canRead = computed(
  () =>
    Boolean(draftKey.value) &&
    !view.active &&
    hasPermission('research:record:view'),
);
const detail = ref<ResearchRecordDetail>();
/** 同一研究的前次访视值与启用规则（RS-16）：rules 并入渲染器模板，previous 供「上次：值（日期）」与标红。 */
const comparison = ref<null | ResearchComparison>(null);
const data = ref<Record<string, unknown>>({});
const saved = ref<Record<string, unknown>>({});
const version = ref(0);
const initialVisitDate = ref(today());
const visitDate = ref(initialVisitDate.value);
const valid = ref(false);
const loading = ref(false);
const failed = ref('');
const denied = ref(false);
const busy = ref(false);
const submitting = ref(false);
const warnings = ref<string[]>([]);
const errors = ref<string[]>([]);
const showErrors = ref(false);
const renderer = ref<InstanceType<typeof FormRenderer>>();
const restoring = ref(false);
const inView = ref(true);
let restoreDialog: ReturnType<typeof Modal.confirm> | undefined;
const currentRecord = () =>
  route.name === 'ResearchRecordForm' &&
  route.params.id === props.patientId &&
  route.params.enrollmentId === props.enrollmentId &&
  route.params.recordId === props.recordId;
let sequence = 0;
let mounted = true;

const compareRules = computed(() => comparison.value?.rules ?? null);
const previousRecord = computed<null | PreviousRecord>(() => {
  const previous = comparison.value?.previous;
  return previous
    ? {
        date: previous.visitDate ?? null,
        kind: previous.kind,
        recordId: previous.recordId ?? null,
        values: previous.values,
      }
    : null;
});
const rendererSchema = computed(() =>
  detail.value
    ? { ...detail.value.schema, compareRules: compareRules.value }
    : undefined,
);
/** 对比口径文案：前次值只取同一研究的前次访视；没有前次记录即首次采集。 */
const comparisonText = computed(() => {
  if (!detail.value || (comparison.value?.rules.length ?? 0) === 0) return '';
  const previous = comparison.value?.previous;
  if (!previous) return '首次采集';
  return `${previous.kind === 'BASELINE' ? '研究基线' : '上次随访'} ${previous.visitDate ?? ''}`.trim();
});

const readonly = computed(
  () =>
    !inView.value ||
    !valid.value ||
    !detail.value?.active ||
    detail.value.record.status !== 'DRAFT' ||
    !hasPermission('research:record:edit'),
);
const changedAnswers = computed(() => diffChanges(saved.value, data.value));
const answersDirty = computed(
  () => Object.keys(changedAnswers.value).length > 0,
);
const dirty = computed(
  () => answersDirty.value || visitDate.value !== initialVisitDate.value,
);

function clear() {
  valid.value = false;
  detail.value = undefined;
  comparison.value = null;
  data.value = {};
  saved.value = {};
  errors.value = [];
  warnings.value = [];
  version.value = 0;
  initialVisitDate.value = today();
  visitDate.value = initialVisitDate.value;
  showErrors.value = false;
  restoring.value = false;
  restoreDialog?.destroy();
  restoreDialog = undefined;
}

function revoke() {
  sequence++;
  clear();
  loading.value = false;
  denied.value = true;
  void autosave.discardLocalDraft();
}

function fail(problem: unknown) {
  const failure = researchError(problem);
  if (
    isResearchDenied(failure.code) ||
    failure.code === 40_100 ||
    failure.code === 40_101
  ) {
    revoke();
  } else {
    errors.value = [failure.message];
    if (failure.code === 40_901) void load();
  }
}

function apply(result: ResearchRecordDetail) {
  detail.value = result;
  data.value = copyFormValue(result.data);
  saved.value = copyFormValue(result.data);
  version.value = result.record.version;
  initialVisitDate.value = result.record.visitDate ?? today();
  visitDate.value = initialVisitDate.value;
  valid.value = true;
}

async function load(preserve = false) {
  const token = ++sequence;
  const identity = draftKey.value;
  if (!canRead.value) {
    revoke();
    return false;
  }
  const keep = preserve && dirty.value && !readonly.value;
  if (keep) {
    valid.value = false;
  } else {
    clear();
  }
  loading.value = !keep;
  denied.value = false;
  failed.value = '';
  try {
    const result = await fetchResearchRecord(
      props.patientId,
      props.enrollmentId,
      props.recordId,
    );
    if (!mounted || sequence !== token || identity !== draftKey.value)
      return false;
    if (
      keep &&
      result.active &&
      result.record.status === 'DRAFT' &&
      hasPermission('research:record:edit')
    ) {
      detail.value = result;
      valid.value = true;
    } else {
      apply(result);
      void loadComparison(token);
    }
    return true;
  } catch (error) {
    if (!mounted || sequence !== token) return false;
    const failure = researchError(error);
    if (
      isResearchDenied(failure.code) ||
      failure.code === 40_100 ||
      failure.code === 40_101
    )
      revoke();
    else {
      clear();
      failed.value = failure.message;
    }
    return false;
  } finally {
    if (sequence === token) loading.value = false;
  }
}

/**
 * 对照录入了草稿：表单要换成服务端最新数据。有未暂存的修改时先暂存再重载，避免丢掉用户正在填写的内容；
 * 暂存失败（离线等）时仍以服务端为准重载，本机草稿在下一次打开时仍可恢复。
 */
async function afterMapping() {
  if (dirty.value && !readonly.value && !busy.value) {
    busy.value = true;
    try {
      await autosave.saveNow();
    } catch {
      // 暂存失败：本机草稿仍在，直接重载
    } finally {
      busy.value = false;
    }
  }
  await load();
}

/** 前次对比读取失败不影响记录本身（访问权限已由记录详情校验），按没有对比处理。 */
async function loadComparison(token: number) {
  comparison.value = null;
  try {
    const result = await fetchResearchComparison(
      props.patientId,
      props.enrollmentId,
      props.recordId,
    );
    if (mounted && sequence === token) comparison.value = result;
  } catch {
    // 无对比规则或读取失败：不显示对比，不提示
  }
}

const autosave = useAutoSave({
  enabled: computed(
    () => !readonly.value && !restoring.value && !submitting.value,
  ),
  getBaseVersion: () => version.value,
  getChanges: () => changedAnswers.value,
  getSnapshot: () => ({
    baseVersion: version.value,
    data: copyFormValue(data.value),
    meta: { visitDate: visitDate.value },
    savedAt: new Date().toISOString(),
  }),
  isDirty: dirty,
  kind: 'followup',
  onSaved(result, trigger, snapshot) {
    version.value = result.version;
    saved.value = copyFormValue(snapshot.data);
    if (trigger === 'manual') message.success('已暂存到服务器（草稿）');
  },
  recordKey: draftKey,
  async restoreServer() {
    await load();
  },
  async saveDraft(command) {
    try {
      return await saveResearchRecord(
        props.patientId,
        props.enrollmentId,
        props.recordId,
        command,
      );
    } catch (error) {
      const conflict = asDraftConflictDetail(error);
      if (conflict) throw new DraftConflictError(conflict);
      fail(error);
      throw error;
    }
  },
});

async function offerDraft() {
  if (readonly.value) return;
  const token = sequence;
  const previous = await autosave.restoreLocalDraft().catch(() => null);
  if (!previous || token !== sequence || readonly.value || !mounted) return;
  const keys = new Set(
    detail.value?.schema.categories.flatMap((category) =>
      category.fields.map((field) => field.key),
    ),
  );
  restoring.value = true;
  restoreDialog = Modal.confirm({
    title: '发现未提交的草稿，是否恢复？',
    okText: '恢复草稿',
    cancelText: '取消',
    onCancel() {
      restoring.value = false;
    },
    onOk() {
      restoring.value = false;
      if (!mounted || token !== sequence || readonly.value) return;
      version.value = previous.baseVersion;
      data.value = Object.fromEntries(
        Object.entries(previous.data).filter(([key]) => keys.has(key)),
      );
      if (
        detail.value?.record.source !== 'BACKFILL' &&
        typeof previous.meta?.visitDate === 'string'
      ) {
        visitDate.value = previous.meta.visitDate;
      }
    },
  });
}

async function submit() {
  if (
    readonly.value ||
    restoring.value ||
    busy.value ||
    autosave.conflict.value ||
    autosave.status.value === 'saving' ||
    autosave.status.value === 'offline'
  )
    return;
  errors.value = [];
  warnings.value = [];
  if (!visitDate.value || visitDate.value > today()) {
    errors.value = ['请选择有效的实际随访日期'];
    return;
  }
  const token = sequence;
  busy.value = true;
  submitting.value = true;
  try {
    showErrors.value = true;
    const validation = await renderer.value?.validate();
    if (token !== sequence || !validation?.ok) {
      renderer.value?.focusFirstError();
      return;
    }
    const result = await submitResearchRecord(
      props.patientId,
      props.enrollmentId,
      props.recordId,
      {
        baseVersion: version.value,
        data: copyFormValue(data.value),
        visitDate: visitDate.value,
      },
    );
    if (token !== sequence || !detail.value) return;
    detail.value = { ...detail.value, record: result.record };
    await autosave.discardLocalDraft();
    await load();
    if (denied.value) return;
    warnings.value = result.warnings.map((warning) => warning.message);
    message.success('研究随访记录已提交');
  } catch (error) {
    submitting.value = false;
    if (token !== sequence) return;
    const conflict = asDraftConflictDetail(error);
    if (conflict) await autosave.reportConflict(conflict);
    else fail(error);
  } finally {
    submitting.value = false;
    busy.value = false;
  }
}

async function resolve(mine: boolean) {
  if (busy.value) return;
  busy.value = true;
  try {
    if (mine && answersDirty.value) await autosave.keepMine();
    else {
      const date = visitDate.value;
      await autosave.loadServer();
      if (mine && !readonly.value && detail.value?.record.source !== 'BACKFILL')
        visitDate.value = date;
    }
  } finally {
    busy.value = false;
  }
}

function shortcuts(event: KeyboardEvent) {
  if (
    !currentRecord() ||
    document.hidden ||
    readonly.value ||
    restoring.value ||
    !(event.ctrlKey || event.metaKey)
  )
    return;
  if (event.key.toLowerCase() === 's') {
    event.preventDefault();
    if (!busy.value) void autosave.saveNow();
  } else if (event.key === 'Enter') {
    event.preventDefault();
    void submit();
  }
}

function visibility() {
  if (!currentRecord()) return;
  if (document.hidden) autosave.noteBlur();
  else if (canRead.value) void load(true);
}

watch([canRead, permissionVersion, draftKey], (current, previous) => {
  if (!current[0]) revoke();
  else if (current[2] === previous[2]) {
    void load(true);
  } else {
    void load().then((ok) => {
      if (ok) void offerDraft();
    });
  }
});
onBeforeRouteLeave(() => autosave.noteBlur());
onDeactivated(() => {
  autosave.noteBlur();
  inView.value = false;
  restoreDialog?.destroy();
  restoring.value = false;
});
onActivated(() => {
  if (inView.value) return;
  inView.value = true;
  void load(true);
});
onMounted(() => {
  window.addEventListener('keydown', shortcuts);
  document.addEventListener('visibilitychange', visibility);
  void load().then((ok) => {
    if (ok) void offerDraft();
  });
});
onUnmounted(() => {
  mounted = false;
  sequence++;
  restoreDialog?.destroy();
  window.removeEventListener('keydown', shortcuts);
  document.removeEventListener('visibilitychange', visibility);
});
</script>

<template>
  <Page>
    <Card
      :title="
        detail && valid
          ? `${detail.projectName} · ${detail.record.nodeName ?? '随访录入'}`
          : '研究随访'
      "
    >
      <template #extra>
        <Button
          @click="
            router.push({
              path: `/followup/patient/${patientId}`,
              query: { tab: 'research' },
            })
          "
        >
          返回患者详情
        </Button>
      </template>
      <Skeleton v-if="loading" active />
      <Result v-else-if="denied" status="403" title="研究记录不可访问" />
      <Alert v-else-if="failed" :message="failed" show-icon type="error">
        <template #action>
          <Button size="small" @click="load()">重试</Button>
        </template>
      </Alert>
      <template v-else-if="detail && valid">
        <div class="mb-4 flex flex-wrap items-center justify-between gap-4">
          <span>
            {{ detail.schema.name }} · v{{ detail.record.formVersion }} · 入组
            #{{ enrollmentId }}
            <Tag v-if="comparisonText" data-testid="research-comparison-text">
              {{ comparisonText }}
            </Tag>
          </span>
          <FormStatusBar
            v-if="!readonly"
            :status="autosave.status.value"
            :last-saved-at="autosave.lastSavedAt.value"
          />
        </div>
        <Alert
          v-if="readonly"
          :message="
            detail.record.status === 'SUBMITTED'
              ? '记录已提交'
              : detail.active
                ? '当前记录只读'
                : '本次入组已结束，仅可查阅记录'
          "
          class="mb-4"
          show-icon
          type="info"
        />
        <Alert
          v-if="errors.length > 0"
          :message="errors.join('；')"
          class="mb-4"
          show-icon
          type="error"
        />
        <Alert
          v-if="warnings.length > 0"
          :message="warnings.join('；')"
          class="mb-4"
          show-icon
          type="warning"
        />
        <ConflictBanner
          v-if="autosave.conflict.value && !readonly"
          :conflict="autosave.conflict.value"
          class="mb-4"
          @keep-mine="resolve(true)"
          @load-server="resolve(false)"
        />
        <form @submit.prevent>
          <label class="mb-4 flex flex-wrap items-center gap-4">
            <span>实际随访日期</span>
            <Input
              v-model:value="visitDate"
              type="date"
              :max="today()"
              :disabled="
                readonly || busy || detail.record.source === 'BACKFILL'
              "
              class="max-w-xs"
              @blur="autosave.noteBlur()"
            />
          </label>
          <FormRenderer
            ref="renderer"
            v-model="data"
            :highlight-enabled="(compareRules?.length ?? 0) > 0"
            :mode="readonly || busy ? 'readonly' : 'edit'"
            :previous="previousRecord"
            :schema="rendererSchema!"
            :show-errors="showErrors"
            @field-blur="autosave.noteBlur()"
          />
        </form>
        <ResearchReports
          v-if="hasPermission('research:report:view')"
          :active="detail.active"
          :enrollment-id="enrollmentId"
          :location-text="`${detail.record.nodeName ?? '随访记录'} · ${detail.record.visitDate ?? visitDate}`"
          :patient-id="patientId"
          :record-id="recordId"
          :submitted="detail.record.status !== 'DRAFT'"
          @mapped="afterMapping"
          @refresh="load()"
        />
        <div
          v-if="!readonly"
          class="sticky mt-4 flex justify-end bg-card py-4"
          :style="{ bottom: `${keyboardBottom}px` }"
        >
          <Space wrap>
            <Button
              :disabled="busy || restoring || !!autosave.conflict.value"
              @click="autosave.saveNow()"
            >
              暂存草稿
            </Button>
            <Button
              type="primary"
              :loading="busy"
              :disabled="
                restoring ||
                !!autosave.conflict.value ||
                autosave.status.value === 'offline' ||
                autosave.status.value === 'saving'
              "
              @click="submit"
            >
              提交随访
            </Button>
          </Space>
        </div>
      </template>
    </Card>
  </Page>
</template>
