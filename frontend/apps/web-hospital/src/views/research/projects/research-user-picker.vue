<script lang="ts" setup>
import type { UserOptionView } from '@crdp/api';

import { onMounted, onUnmounted, ref } from 'vue';

import { userOptionLabel } from '@crdp/api';
import { Select } from 'ant-design-vue';

import { userOptions } from '#/api/core/user';

const props = defineProps<{ value?: string }>();
const emit = defineEmits<{ change: [value?: string] }>();

const options = ref<UserOptionView[]>([]);
const loading = ref(false);
let request = 0;
let timer: ReturnType<typeof setTimeout> | undefined;

async function load(keyword?: string) {
  const id = ++request;
  loading.value = true;
  try {
    const rows = await userOptions({ keyword: keyword?.trim() || undefined });
    if (id !== request) return;
    const selected = options.value.find(
      (item) => String(item.id) === props.value,
    );
    options.value =
      selected && !rows.some((item) => item.id === selected.id)
        ? [selected, ...rows]
        : rows;
  } catch {
    if (id === request) options.value = [];
  } finally {
    if (id === request) loading.value = false;
  }
}

function search(keyword: string) {
  clearTimeout(timer);
  request++;
  timer = setTimeout(() => void load(keyword), 300);
}

function changed(value: unknown) {
  emit('change', typeof value === 'string' ? value : undefined);
}
onMounted(() => void load());
onUnmounted(() => {
  request++;
  clearTimeout(timer);
});
</script>

<template>
  <Select
    :allow-clear="true"
    :filter-option="false"
    :loading="loading"
    :options="
      options.map((user) => ({
        label: userOptionLabel(user),
        value: String(user.id),
      }))
    "
    :value="value"
    class="w-full"
    placeholder="输入姓名、账号或工号搜索本院用户"
    show-search
    @change="changed"
    @search="search"
  />
</template>
