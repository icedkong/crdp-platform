<script setup lang="ts">
import { useRoute } from 'vue-router';

import ResearchRecordEditor from './record-editor.vue';

defineOptions({ name: 'ResearchRecordForm' });
const route = useRoute();
const { enrollmentId, id, recordId } = route.params;
const context =
  typeof enrollmentId === 'string' &&
  typeof id === 'string' &&
  typeof recordId === 'string'
    ? { enrollmentId, patientId: id, recordId }
    : undefined;
</script>

<template>
  <ResearchRecordEditor
    v-if="context"
    :enrollment-id="context.enrollmentId"
    :patient-id="context.patientId"
    :record-id="context.recordId"
  />
</template>
