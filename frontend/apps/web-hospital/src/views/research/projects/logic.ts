import type {
  ResearchFormRef,
  ResearchNodeOption,
  ResearchProtocolDraft,
} from '@crdp/api';

export function researchError(error: unknown) {
  const failure = error as null | {
    code?: number;
    data?: { code?: number; message?: string };
    message?: string;
    response?: { data?: { code?: number; message?: string } };
  };
  const body = failure?.response?.data ?? failure?.data ?? failure;
  return {
    code: body?.code,
    message: body?.message ?? failure?.message ?? '操作失败，请重试',
  };
}

export function isResearchDenied(code?: number) {
  return code === 40_300 || code === 40_301 || code === 40_400;
}

export function formKey(form?: ResearchFormRef) {
  return form ? JSON.stringify([form.formCode, form.formVersion]) : undefined;
}

export function missingNodes(
  nodes: ResearchNodeOption[],
  bindings: Record<string, ResearchFormRef | undefined>,
) {
  return nodes.filter((node) => node.taskType === 'FORM' && !bindings[node.id]);
}

export function protocolDraft(
  planId: string,
  baseline: ResearchFormRef,
  nodes: ResearchNodeOption[],
  bindings: Record<string, ResearchFormRef | undefined>,
  baseVersion: number,
): ResearchProtocolDraft {
  return {
    baseline: {
      formCode: baseline.formCode,
      formVersion: baseline.formVersion,
    },
    baseVersion,
    nodes: nodes.flatMap(({ id, planId: nodePlan, taskType }) => {
      const form = bindings[id];
      return nodePlan === planId && taskType === 'FORM' && form
        ? [
            {
              form: { formCode: form.formCode, formVersion: form.formVersion },
              nodeId: id,
            },
          ]
        : [];
    }),
    planId,
  };
}

export type ProtocolAction =
  | { id: string; mode: 'copy' | 'edit' | 'preview' | 'publish' }
  | { mode: 'create' };
