import type { ResearchEnrollmentOption, ResearchTaskView } from '@crdp/api';

const editableTaskStates = new Set([
  'IN_PROGRESS',
  'LOST_CANDIDATE',
  'OVERDUE',
  'PENDING',
]);

export function canOpenResearchTask(
  task: ResearchTaskView,
  active: boolean,
  editable: boolean,
) {
  return (
    Boolean(task.recordId) ||
    (active &&
      editable &&
      task.taskType === 'FORM' &&
      editableTaskStates.has(task.status))
  );
}

export function enrollmentChoices(
  options: ResearchEnrollmentOption[],
  project?: string,
) {
  return options
    .filter((option) => !project || project === option.projectId)
    .map((option) => ({
      label: `${option.projectName} · ${option.planName} v${option.planVersion} · 方案 #${option.protocolId}`,
      value: option.protocolId,
    }));
}

export function researchRecordRoute(
  patient: string,
  enrollment: string,
  record: string,
) {
  return {
    name: 'ResearchRecordForm',
    params: { enrollmentId: enrollment, id: patient, recordId: record },
  };
}

export function researchDraftKey(
  tenant: unknown,
  user: unknown,
  patient: string,
  enrollment: string,
  record: string,
) {
  if (!tenant || !user) return '';
  return `${tenant}:${user}:research-followup:${patient}:${enrollment}:${record}`;
}
