<script lang="ts" setup>
import type { TenantFeaturesView, TenantFeatureSwitch } from '@crdp/api';

import { computed, onMounted, ref } from 'vue';

import {
  Alert,
  Button,
  Form,
  FormItem,
  message,
  Modal,
  Skeleton,
  Space,
  Switch,
  Table,
  Textarea,
} from 'ant-design-vue';

import {
  listTenantFeatures,
  switchTenantFeature,
} from '#/api/core/tenant-feature';

import {
  closedModuleBanner,
  closedModuleNames,
  confirmActionText,
  confirmTitle,
  dependsOnText,
  failureText,
  impactLines,
  SWITCH_REASON_MAX,
  switchDisabledReason,
  switchSuccessText,
  toSwitchRequest,
  validateSwitchReason,
} from './tenant-features';

/**
 * 租户详情 · 功能开关页签（RS-27，pages.md §11.1）：平台登记的全部开关与该院取值；
 * 点开关先二次确认（原因选填），依赖未满足 / 被依赖方开启 / 模块未开通时置灰。
 */
defineOptions({ name: 'PlatformTenantFeaturesTab' });

const props = defineProps<{ tenantId: number }>();

const view = ref<null | TenantFeaturesView>(null);
const loading = ref(false);
const errorMessage = ref('');

// 确认框：目标开关与要改成的状态
const target = ref<null | TenantFeatureSwitch>(null);
const targetEnabled = ref(false);
const reason = ref('');
const reasonError = computed(() => validateSwitchReason(reason.value));
const saving = ref(false);
const saveError = ref('');

const closedModules = computed(() => closedModuleNames(view.value));

const columns = [
  { title: '功能', key: 'name' },
  { title: '说明', key: 'description' },
  { title: '所属模块', key: 'moduleName' },
  { title: '状态', key: 'enabled' },
  { title: '依赖', key: 'dependsOn' },
];

async function load() {
  loading.value = true;
  errorMessage.value = '';
  try {
    view.value = await listTenantFeatures(props.tenantId);
  } catch (error) {
    errorMessage.value = failureText(error);
  } finally {
    loading.value = false;
  }
}

/** 点开关不直接生效：记下目标状态，交给确认框。 */
function startSwitch(item: TenantFeatureSwitch, checked: boolean) {
  if (!item.modifiable) return;
  target.value = item;
  targetEnabled.value = checked;
  reason.value = '';
  saveError.value = '';
}

async function submit() {
  const item = target.value;
  if (!item || reasonError.value) return;
  saving.value = true;
  saveError.value = '';
  try {
    await switchTenantFeature(
      props.tenantId,
      item.featureCode,
      toSwitchRequest(targetEnabled.value, reason.value),
    );
    message.success(switchSuccessText(item, targetEnabled.value));
    target.value = null;
  } catch (error) {
    saveError.value = failureText(error);
  } finally {
    saving.value = false;
    // 成功后刷新取值；失败时列表可能已过期（依赖被别人改动），同样刷新
    await load();
  }
}

/** 表格插槽里的 record 类型宽泛；行数据来自 view.features，按行类型使用。 */
function row(record: Record<string, unknown>): TenantFeatureSwitch {
  return record as unknown as TenantFeatureSwitch;
}

onMounted(load);
</script>

<template>
  <div data-testid="tenant-features">
    <Alert
      v-if="errorMessage"
      :message="`加载失败：${errorMessage}`"
      show-icon
      type="error"
      class="mb-4"
    >
      <template #action>
        <Button size="small" @click="load">重试</Button>
      </template>
    </Alert>
    <Skeleton v-else-if="loading && !view" active />
    <template v-else>
      <Alert
        v-for="name in closedModules"
        :key="name"
        :message="closedModuleBanner(name)"
        show-icon
        type="warning"
        class="mb-4"
      />
      <Table
        :columns="columns"
        :data-source="view?.features ?? []"
        :loading="loading"
        :pagination="false"
        row-key="featureCode"
        size="middle"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'name'">
            <div>{{ record.name }}</div>
            <div class="code-hint">{{ record.featureCode }}</div>
          </template>
          <template v-else-if="column.key === 'enabled'">
            <Space>
              <Switch
                :checked="record.enabled"
                :checked-children="confirmActionText(true)"
                :disabled="!record.modifiable"
                :un-checked-children="confirmActionText(false)"
                data-testid="feature-switch"
                size="small"
                @change="
                  (checked) => startSwitch(row(record), Boolean(checked))
                "
              />
              <span
                v-if="switchDisabledReason(row(record), view)"
                class="reason-hint"
              >
                {{ switchDisabledReason(row(record), view) }}
              </span>
            </Space>
          </template>
          <template v-else-if="column.key === 'dependsOn'">
            {{ dependsOnText(row(record), view) }}
          </template>
        </template>
      </Table>
    </template>

    <!-- 二次确认：影响说明 + 原因（选填，留痕） -->
    <Modal
      :open="target !== null"
      :confirm-loading="saving"
      :ok-button-props="{ disabled: Boolean(reasonError) }"
      :title="confirmTitle(target, targetEnabled)"
      :width="520"
      :ok-text="confirmActionText(targetEnabled)"
      cancel-text="取消"
      @ok="submit"
      @cancel="target = null"
    >
      <Alert
        v-if="saveError"
        :message="`操作失败：${saveError}`"
        show-icon
        type="error"
        class="mb-4"
      />
      <p
        v-for="line in impactLines(targetEnabled)"
        :key="line"
        class="hint mb-2"
      >
        {{ line }}
      </p>
      <Form layout="vertical" class="crdp-form">
        <FormItem
          label="原因（选填，留痕）"
          :validate-status="reasonError ? 'error' : undefined"
          :help="reasonError"
        >
          <Textarea
            v-model:value="reason"
            :maxlength="SWITCH_REASON_MAX"
            :rows="2"
            placeholder="如：合同约定开通（示例）"
            show-count
          />
        </FormItem>
      </Form>
    </Modal>
  </div>
</template>

<style scoped>
.hint {
  color: #4e5969;
}

.code-hint,
.reason-hint {
  font-size: 12px;
  color: #86909c;
}
</style>
