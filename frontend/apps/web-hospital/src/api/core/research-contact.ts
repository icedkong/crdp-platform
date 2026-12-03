/**
 * RS-11 / RS-16：研究联系记录与前次对比。前缀 `/research/patients/{p}/enrollments/{e}`；
 * 契约见 docs/api/research.md「研究导入、联系记录与前次对比」。
 */
import type {
  ResearchComparison,
  ResearchContactView,
  ResearchContactWrite,
} from '@crdp/api';

import { PageView } from '@crdp/api';

import { requestClient } from '#/api/request';

import { enrollmentPath, pagination } from './research';

export function listResearchContacts(
  patient: string,
  enrollment: string,
  pageNo: number,
) {
  return requestClient.get<PageView<ResearchContactView>>(
    `${enrollmentPath(patient, enrollment)}/contacts`,
    pagination(pageNo),
  );
}

export function createResearchContact(
  patient: string,
  enrollment: string,
  body: ResearchContactWrite,
) {
  return requestClient.post<ResearchContactView>(
    `${enrollmentPath(patient, enrollment)}/contacts`,
    body,
  );
}

export function updateResearchContact(
  patient: string,
  enrollment: string,
  contact: string,
  body: ResearchContactWrite,
) {
  return requestClient.put<ResearchContactView>(
    `${enrollmentPath(patient, enrollment)}/contacts/${encodeURIComponent(contact)}`,
    body,
  );
}

export function deleteResearchContact(
  patient: string,
  enrollment: string,
  contact: string,
  baseVersion: number,
) {
  return requestClient.delete(
    `${enrollmentPath(patient, enrollment)}/contacts/${encodeURIComponent(contact)}`,
    { params: { baseVersion } },
  );
}

/** 同一研究的前次访视值与启用规则（记录页打开时调用）。 */
export function fetchResearchComparison(
  patient: string,
  enrollment: string,
  record: string,
) {
  return requestClient.get<ResearchComparison>(
    `${enrollmentPath(patient, enrollment)}/records/${encodeURIComponent(record)}/comparison`,
  );
}
