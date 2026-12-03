import type {
  PageView,
  ResearchEnrollmentCreate,
  ResearchEnrollmentOption,
  ResearchEnrollmentView,
  ResearchMemberView,
  ResearchProjectCreate,
  ResearchProjectView,
  ResearchProtocolDraft,
  ResearchProtocolOptions,
  ResearchProtocolPreview,
  ResearchProtocolView,
  ResearchRecordDetail,
  ResearchRecordDraftRequest,
  ResearchRecordSubmitRequest,
  ResearchRecordSubmitResult,
  ResearchRecordView,
  ResearchTaskView,
  ResearchWorkItem,
} from '@crdp/api';

import { apiPath, requestClient } from '#/api/request';

const projects = '/research/projects';

export function listResearchProjects(keyword: string, pageNo: number) {
  return requestClient.get<PageView<ResearchProjectView>>(apiPath(projects), {
    params: { keyword, pageNo, pageSize: 20 },
  });
}

export function createResearchProject(command: ResearchProjectCreate) {
  return requestClient.post<ResearchProjectView>(apiPath(projects), command);
}

export function fetchResearchProject(project: string) {
  return requestClient.get<ResearchProjectView>(
    apiPath(`${projects}/${project}`),
  );
}

export function listResearchMembers(project: string, pageNo: number) {
  return requestClient.get<PageView<ResearchMemberView>>(
    apiPath(`${projects}/${project}/members`),
    { params: { pageNo, pageSize: 20 } },
  );
}

export function addResearchMember(
  project: string,
  user: string,
  baseVersion: number,
) {
  return requestClient.put<ResearchProjectView>(
    apiPath(`${projects}/${project}/members/${user}`),
    { baseVersion },
  );
}

export function removeResearchMember(
  project: string,
  user: string,
  baseVersion: number,
) {
  return requestClient.delete<ResearchProjectView>(
    apiPath(`${projects}/${project}/members/${user}`),
    { params: { baseVersion } },
  );
}

function protocols(project: string) {
  return apiPath(`${projects}/${project}/protocols`);
}

export function listResearchProtocols(project: string, pageNo: number) {
  return requestClient.get<PageView<ResearchProtocolView>>(protocols(project), {
    params: { pageNo, pageSize: 20 },
  });
}

export function fetchResearchProtocolOptions(project: string) {
  return requestClient.get<ResearchProtocolOptions>(
    `${protocols(project)}/options`,
  );
}

export function previewResearchProtocol(project: string, id: string) {
  return requestClient.get<ResearchProtocolPreview>(
    `${protocols(project)}/${id}/preview`,
  );
}

export function createResearchProtocol(
  project: string,
  command: ResearchProtocolDraft,
) {
  return requestClient.post<ResearchProtocolView>(protocols(project), command);
}

export function saveResearchProtocol(
  project: string,
  id: string,
  command: ResearchProtocolDraft,
) {
  return requestClient.put<ResearchProtocolView>(
    `${protocols(project)}/${id}`,
    command,
  );
}

export function publishResearchProtocol(
  project: string,
  id: string,
  baseVersion: number,
) {
  return requestClient.post<ResearchProtocolView>(
    `${protocols(project)}/${id}/publish`,
    {
      baseVersion,
    },
  );
}

const patientPath = (patient: string) =>
  `/research/patients/${encodeURIComponent(patient)}`;

export function enrollmentPath(patient: string, enrollment: string) {
  return apiPath(
    `${patientPath(patient)}/enrollments/${encodeURIComponent(enrollment)}`,
  );
}

export function pagination(pageNo: number) {
  return { params: { pageNo, pageSize: 20 } };
}

export function listResearchEnrollments(patient: string, pageNo: number) {
  return requestClient.get<PageView<ResearchEnrollmentView>>(
    apiPath(`${patientPath(patient)}/enrollments`),
    pagination(pageNo),
  );
}

export function listResearchEnrollmentOptions(patient: string) {
  return requestClient.get<ResearchEnrollmentOption[]>(
    apiPath(`${patientPath(patient)}/enrollment-options`),
  );
}

export function enrollInResearch(
  project: string,
  command: ResearchEnrollmentCreate,
) {
  return requestClient.post<ResearchEnrollmentView>(
    apiPath(`${projects}/${project}/enrollments`),
    command,
  );
}

export function exitResearchEnrollment(
  project: string,
  enrollment: string,
  baseVersion: number,
) {
  return requestClient.post<ResearchEnrollmentView>(
    apiPath(`${projects}/${project}/enrollments/${enrollment}/exit`),
    { baseVersion },
  );
}

export function listResearchTasks(
  patient: string,
  enrollment: string,
  pageNo: number,
) {
  return requestClient.get<PageView<ResearchTaskView>>(
    `${enrollmentPath(patient, enrollment)}/tasks`,
    pagination(pageNo),
  );
}

export function listResearchWork(project: string, pageNo: number) {
  return requestClient.get<PageView<ResearchWorkItem>>(
    apiPath(`${projects}/${project}/dashboard/tasks`),
    pagination(pageNo),
  );
}

/** 研究任务定位（站内信 RESEARCH_TASK 落点，RS-12）：返回当前用户可访问的任务及其患者、入组；越项目、越患者范围或不存在均为 40400。 */
export function locateResearchTask(task: string) {
  return requestClient.get<ResearchWorkItem>(
    apiPath(`/research/tasks/${encodeURIComponent(task)}`),
  );
}

export function listResearchRecords(
  patient: string,
  enrollment: string,
  pageNo: number,
) {
  return requestClient.get<PageView<ResearchRecordView>>(
    `${enrollmentPath(patient, enrollment)}/records`,
    pagination(pageNo),
  );
}

export function openResearchTask(
  patient: string,
  enrollment: string,
  task: string,
) {
  return requestClient.post<ResearchRecordView>(
    `${enrollmentPath(patient, enrollment)}/tasks/${task}/record`,
  );
}

function researchRecord(patient: string, enrollment: string, record: string) {
  return `${enrollmentPath(patient, enrollment)}/records/${encodeURIComponent(record)}`;
}

export function fetchResearchRecord(
  patient: string,
  enrollment: string,
  record: string,
) {
  return requestClient.get<ResearchRecordDetail>(
    researchRecord(patient, enrollment, record),
  );
}

export function saveResearchRecord(
  patient: string,
  enrollment: string,
  record: string,
  command: ResearchRecordDraftRequest,
) {
  return requestClient.put<{ savedAt: string; version: number }>(
    `${researchRecord(patient, enrollment, record)}/draft`,
    command,
  );
}

export function submitResearchRecord(
  patient: string,
  enrollment: string,
  record: string,
  command: ResearchRecordSubmitRequest,
) {
  return requestClient.post<ResearchRecordSubmitResult>(
    `${researchRecord(patient, enrollment, record)}/submit`,
    command,
  );
}
