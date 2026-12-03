<script lang="ts" setup>
import type { ResearchProjectView } from '@crdp/api';

import { computed, onMounted, onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';

import { Page } from '@vben/common-ui';
import { useUserStore } from '@vben/stores';

import {
  Alert,
  Button,
  Card,
  Empty,
  Form,
  FormItem,
  Input,
  message,
  Modal,
  Pagination,
  Result,
  Skeleton,
  Space,
  Table,
} from 'ant-design-vue';

import {
  createResearchProject,
  fetchResearchProject,
  listResearchProjects,
} from '#/api/core/research';
import { useBreakpoint } from '#/reference/use-breakpoint';
import { usePermission } from '#/reference/use-permission';
import { useAuthStore, useTenantViewStore } from '#/store';

import { isResearchDenied, researchError } from './logic';
import ProjectImports from './project-imports.vue';
import ProjectMembers from './project-members.vue';
import ProjectProtocols from './project-protocols.vue';
import ProjectStatistics from './project-statistics.vue';
import ProjectWork from './project-work.vue';
import ResearchUserPicker from './research-user-picker.vue';

defineOptions({ name: 'ResearchProjects' });

const route = useRoute();
const router = useRouter();
const users = useUserStore();
const auth = useAuthStore();
const tenantView = useTenantViewStore();
const { hasPermission } = usePermission();
const { isDesktop, isMobile } = useBreakpoint();

const projectId = computed(() => route.query.project);
const permissionVersion = computed(
  () =>
    (users.userInfo as null | { permissionVersion?: number })
      ?.permissionVersion,
);
const canView = computed(
  () => !tenantView.active && hasPermission('research:project:view'),
);
const canCreate = computed(
  () =>
    canView.value &&
    hasPermission('research:project:create') &&
    users.userInfo?.roles?.includes('TENANT_ADMIN'),
);
const project = ref<ResearchProjectView>();
const isLead = computed(
  () =>
    project.value &&
    project.value.leadUserId === String(users.userInfo?.userId),
);
const canManage = computed(
  () => isLead.value && hasPermission('research:member:manage'),
);
const canViewProtocols = computed(() =>
  hasPermission('research:protocol:view'),
);
const canViewWork = computed(() => hasPermission('research:record:view'));
/** 导入分段仅桌面；统计分段桌面与平板可用（research-pages.md）。 */
const canImport = computed(
  () => isDesktop.value && hasPermission('research:import:manage'),
);
const canViewStatistics = computed(
  () => !isMobile.value && hasPermission('research:stats:view'),
);
const section = computed(() => {
  if (route.query.section === 'work' && canViewWork.value) return 'work';
  if (route.query.section === 'imports' && canImport.value) return 'imports';
  if (route.query.section === 'statistics' && canViewStatistics.value)
    return 'statistics';
  if (
    canManage.value &&
    (route.query.section === 'members' || !canViewProtocols.value)
  )
    return 'members';
  if (canViewProtocols.value) return 'protocols';
  return canViewWork.value ? 'work' : undefined;
});

const projects = ref<ResearchProjectView[]>([]);
const total = ref(0);
const keyword = ref('');
const query = ref('');
const page = ref(1);
const loading = ref(false);
const loadError = ref('');
const denied = ref(false);
let generation = 0;

const columns = [
  { dataIndex: 'name', title: '项目名称' },
  { dataIndex: 'code', title: '项目编码' },
  { key: 'actions', title: '操作' },
];

const creating = ref(false);
const createOpen = ref(false);
const createError = ref('');
const code = ref('');
const name = ref('');
const lead = ref<string>();

async function load() {
  const current = ++generation;
  project.value = undefined;
  projects.value = [];
  total.value = 0;
  loadError.value = '';
  denied.value = false;
  loading.value = false;
  if (!canView.value) return;
  loading.value = true;
  try {
    const id = projectId.value;
    if (id === undefined) {
      const result = await listResearchProjects(query.value, page.value);
      if (current === generation) {
        projects.value = result.items;
        total.value = result.total;
      }
    } else if (typeof id === 'string' && /^[1-9]\d*$/.test(id)) {
      const result = await fetchResearchProject(id);
      if (current === generation) project.value = result;
    } else {
      denied.value = true;
    }
  } catch (error) {
    if (current !== generation) return;
    const failure = researchError(error);
    denied.value = isResearchDenied(failure.code);
    loadError.value = denied.value ? '' : failure.message;
  } finally {
    if (current === generation) loading.value = false;
  }
}

function go(id?: string, tab?: string) {
  void router.push({
    name: 'ResearchProjects',
    query: id ? { project: id, section: tab } : {},
  });
}

function setQuery() {
  page.value = 1;
  query.value = keyword.value.trim();
  void load();
}

function changePage(value: number) {
  page.value = value;
  void load();
}

function openCreate() {
  code.value = '';
  name.value = '';
  lead.value = undefined;
  createError.value = '';
  createOpen.value = true;
}

async function submit() {
  if (!canCreate.value || creating.value) return;
  createError.value = '';
  if (!code.value.trim() || !name.value.trim() || !lead.value) {
    createError.value = '请填写项目编码、名称并选择首位负责人';
    return;
  }
  creating.value = true;
  try {
    await createResearchProject({
      code: code.value.trim(),
      leadUserId: lead.value,
      name: name.value.trim(),
    });
    if (!canCreate.value) return;
    createOpen.value = false;
    message.success('项目已创建');
    page.value = 1;
    void load();
  } catch (error) {
    if (!canCreate.value) return;
    const failure = researchError(error);
    if (isResearchDenied(failure.code)) {
      createOpen.value = false;
      void load();
    } else {
      createError.value = failure.message;
    }
  } finally {
    creating.value = false;
  }
}

function refreshPermissions() {
  if (!document.hidden && route.name === 'ResearchProjects' && canView.value) {
    void auth.fetchUserInfo().catch(() => {});
  }
}

watch(
  [projectId, canView, permissionVersion],
  () => {
    createOpen.value = false;
    void load();
  },
  { immediate: true },
);
watch(canCreate, (allowed) => {
  if (!allowed) createOpen.value = false;
});
onMounted(() =>
  document.addEventListener('visibilitychange', refreshPermissions),
);
onUnmounted(() => {
  generation++;
  document.removeEventListener('visibilitychange', refreshPermissions);
});
</script>

<template>
  <Page>
    <Card title="科研项目">
      <Result
        v-if="!canView || denied"
        status="403"
        title="无权访问或项目不可用"
      >
        <template v-if="projectId !== undefined && canView" #extra>
          <Button @click="go()">返回项目列表</Button>
        </template>
      </Result>
      <Skeleton v-else-if="loading" active />
      <Alert v-else-if="loadError" :message="loadError" show-icon type="error">
        <template #action>
          <Button size="small" @click="load">重试</Button>
        </template>
      </Alert>
      <template v-else-if="projectId === undefined">
        <div class="mb-4 flex flex-wrap items-center justify-between gap-4">
          <Input.Search
            v-model:value="keyword"
            allow-clear
            class="max-w-sm"
            placeholder="搜索项目名称或编码"
            @search="setQuery"
          />
          <Button v-if="canCreate" type="primary" @click="openCreate">
            新建项目
          </Button>
        </div>
        <Table
          v-if="projects.length > 0"
          :columns="columns"
          :data-source="projects"
          :pagination="false"
          row-key="id"
        >
          <template #bodyCell="{ column, record }">
            <Button
              v-if="column.key === 'actions'"
              type="link"
              @click="go(record.id)"
            >
              查看项目
            </Button>
          </template>
        </Table>
        <Empty v-else description="暂无可访问的项目" />
        <Pagination
          v-if="total > 20"
          :current="page"
          :page-size="20"
          :show-size-changer="false"
          :total="total"
          class="mt-4 text-right"
          @change="changePage"
        />
      </template>
      <template v-else-if="project">
        <div class="mb-4 flex flex-wrap items-center justify-between gap-4">
          <div>
            <h2 class="text-lg font-semibold">{{ project.name }}</h2>
            <span>{{ project.code }}</span>
          </div>
          <Button @click="go()">返回项目列表</Button>
        </div>
        <Space
          v-if="
            canViewWork ||
            (canManage && canViewProtocols) ||
            canImport ||
            canViewStatistics
          "
          class="mb-4"
        >
          <Button
            v-if="canViewProtocols"
            :type="section === 'protocols' ? 'primary' : 'default'"
            @click="go(project.id, 'protocols')"
          >
            方案
          </Button>
          <Button
            v-if="canManage"
            :type="section === 'members' ? 'primary' : 'default'"
            @click="go(project.id, 'members')"
          >
            成员
          </Button>
          <Button
            v-if="canViewWork"
            :type="section === 'work' ? 'primary' : 'default'"
            @click="go(project.id, 'work')"
          >
            研究待办
          </Button>
          <Button
            v-if="canViewStatistics"
            data-testid="research-section-statistics"
            :type="section === 'statistics' ? 'primary' : 'default'"
            @click="go(project.id, 'statistics')"
          >
            统计
          </Button>
          <Button
            v-if="canImport"
            data-testid="research-section-imports"
            :type="section === 'imports' ? 'primary' : 'default'"
            @click="go(project.id, 'imports')"
          >
            导入
          </Button>
        </Space>
        <ProjectMembers
          v-if="section === 'members'"
          :key="project.id"
          :project="project"
          @denied="load"
          @updated="project = $event"
        />
        <ProjectWork
          v-if="section === 'work'"
          :key="project.id"
          :project-id="project.id"
          @denied="load"
        />
        <ProjectStatistics
          v-if="section === 'statistics'"
          :key="project.id"
          :project-id="project.id"
          @denied="load"
        />
        <ProjectImports
          v-if="section === 'imports'"
          :key="project.id"
          :project-id="project.id"
          @denied="load"
        />
        <ProjectProtocols
          v-if="section === 'protocols'"
          :key="project.id"
          :can-edit="Boolean(isLead && hasPermission('research:protocol:edit'))"
          :can-publish="
            Boolean(isLead && hasPermission('research:protocol:publish'))
          "
          :project-id="project.id"
          @denied="load"
        />
      </template>
    </Card>

    <Modal
      v-if="canCreate"
      v-model:open="createOpen"
      :confirm-loading="creating"
      :mask-closable="false"
      destroy-on-close
      ok-text="创建"
      title="新建项目"
      @ok="submit"
    >
      <Alert
        v-if="createError"
        :message="createError"
        class="mb-4"
        show-icon
        type="error"
      />
      <Form layout="vertical" @submit.prevent>
        <FormItem label="项目编码" required>
          <Input v-model:value="code" :maxlength="64" />
        </FormItem>
        <FormItem label="项目名称" required>
          <Input v-model:value="name" :maxlength="128" />
        </FormItem>
        <FormItem label="首位负责人" required>
          <ResearchUserPicker
            v-if="createOpen"
            :value="lead"
            @change="lead = $event"
          />
        </FormItem>
      </Form>
    </Modal>
  </Page>
</template>
