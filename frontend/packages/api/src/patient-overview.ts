/**
 * E13-T05 / A-PAT-004、A-PAT-013、C-PAT-010：档案概览与患者时间轴的类型与纯逻辑
 * （接口契约 docs/api/patient.md §2 / §7，后端 `com.crdp.followup.patient.api.PatientOverviewController`）。
 *
 * 概览三块（验收「概览显示基线、计划、最近随访」）：基线 = 登记实体列 + 基线资料
 * 完整度（E13-T02 写入）；计划 = 下次随访窗口（E14 写入）；最近随访 = 关键指标
 * （E15 写入）。写入方未落地前列为 null，页面显示占位而不是猜测。
 * 姓名 / 病案号只含后端脱敏值（AGENTS.md §5.3，明文走 E07-T05 专用接口）。
 */
import { PATIENT_STATUS_TEXT, survivalStatusText } from './enums';

/** 下次随访（计划窗口；E14 写入前整体 null）。 */
export interface PatientNextVisit {
  planDate?: null | string;
  windowEnd?: null | string;
  windowStart?: null | string;
}

/** 最近一次随访关键指标（A-PAT-004：生存状态、EF、终点事件；E15 写入前整体 null）。 */
export interface PatientLatestFollowup {
  date: string;
  endpointEvents?: null | Record<string, string>;
  keyIndicators?: null | Record<string, unknown>;
  survivalStatus?: null | string;
}

/**
 * C 当前器械卡片（E21-T22 / C-PAT-010；components.md §4 器械行）：implant 开关开启且有在用器械时
 * 下发；eri_cycle 关闭时 eri 为 null（前端只隐藏 ERI 段，器械行照常）。
 */
export interface PatientDeviceCard {
  /** ERI 标记：'正常' | '接近ERI' | '已达ERI(EOI)'；eri_cycle 关闭为 null。 */
  eri?: null | string;
  /** 植入时长文案（如「1 年 5 个月」「不足 1 个月」），后端按北京业务日计算。 */
  implantDuration?: null | string;
  /** 起搏器类型显示名（业务字典 pacemaker_type）。 */
  typeLabel: string;
}

/** 患者概览（PatientHeader 数据，components.md §4）：name / patientNo 为脱敏值。 */
export interface PatientResearchOverview {
  latest: null | { nodeName: null | string; visitDate: null | string };
  /** 同一项目多次入组只列一次，状态取最近一次入组。 */
  projects: Array<{ projectId: string; projectName: string; status: string }>;
}

export interface PatientOverview {
  actions: string[];
  admissionDate?: null | string;
  age?: null | number;
  baselineCompleteness?: null | number;
  /** 科室归属 id（E21-T21 / C-WARD-002：患者归属一个科室和一个病区；转科室弹窗排除当前科室）。 */
  deptId?: null | number;
  deptName?: null | string;
  /** C 当前器械卡片（E21-T22 / C-PAT-010）：implant 开关关闭（A / B 租户）为 null。 */
  device?: null | PatientDeviceCard;
  dischargeDate?: null | string;
  dischargeStatus?: null | number;
  followupCompleteness?: null | number;
  gender?: null | string;
  id: string;
  latestFollowup?: null | PatientLatestFollowup;
  legacyNo?: null | string;
  name: string;
  nextVisit?: null | PatientNextVisit;
  patientNo: string;
  patientType?: null | string;
  /** 本患者待录入扫描件数（E21-T22 / C-PAT-010、C-SCAN-011）：scan_progress 关闭为 null。 */
  pendingScanCount?: null | number;
  /**
   * RS-REQ-02：项目标签与最近研究活动，只从获授权入组计算（当前用户是项目成员且患者在本人数据范围内）。
   * 无授权时 projects 为空、latest 为 null——不能据此推断患者的参与情况。
   */
  research?: null | PatientResearchOverview;
  responsibleName?: null | string;
  status: string;
  surgeryDate?: null | string;
  terminated: boolean;
  visitNo?: null | string;
  wardId?: null | number;
  wardName?: null | string;
}

/**
 * 患者改为失访结果（S5 / A-FU-012、A-PAT-011，POST /patients/{id}/status action=LOST）：
 * terminatedTasks = 本次终止的未开始 / 未完成任务数；失访后不再创建任务。
 */
export interface PatientLostView {
  patientId: string;
  status: string;
  terminatedTasks: number;
}

/**
 * 时间轴节点类型（A-PAT-013、A-FU-023 / C-FU-023）：DISCHARGE 出院 / STATUS 状态变更（含死亡）/
 * FOLLOWUP 每年随访（任务节点，E15-T07）/ BACKFILL 历史补录（无任务的补录记录，A-FU-014、C-FU-013）/
 * PLANNED 下次计划日期（「计划中 / 待开始」，实时计算不落库，A-FU-001）/ UNPLANNED 计划外随访
 * （E15-T06）；REMOTE 远程监测记录（E21-T12 / C-FU-025：与门诊程控记录区分，同一表单人工录入）；
 * IMPLANT C 器械事件（E21-T23：首次植入 / 升级 / 更换 / 电极修正 / 其他，菱形 ◆，
 * `implant` 开关关闭不下发）；EVENT 终点事件随 E17 接入。
 */
export type PatientTimelineKind =
  | 'BACKFILL'
  | 'DISCHARGE'
  | 'EVENT'
  | 'FOLLOWUP'
  | 'IMPLANT'
  | 'PLANNED'
  | 'REMOTE'
  | 'STATUS'
  | 'UNPLANNED';

/**
 * 时间轴节点（E15-T07 起随访节点带任务列）：status 对 FOLLOWUP = 任务状态、BACKFILL = COMPLETED /
 * IN_PROGRESS、PLANNED = PLANNED（前端映射「计划中」）；progressDone / progressTotal 为该子计划次数的
 * 完成进度 x / y（A-FU-023「完成进度 x/y」）；canOpen = false 时节点置灰（计划中，任务开启日才创建）。
 */
export interface PatientTimelineEntry {
  canOpen?: boolean | null;
  completeKind?: null | string;
  createType?: null | string;
  date: string;
  doneDate?: null | string;
  highlightCount?: null | number;
  kind: PatientTimelineKind;
  label?: null | string;
  note?: null | string;
  planDate?: null | string;
  progressDone?: null | number;
  progressTotal?: null | number;
  recordId?: null | string;
  status?: null | string;
  taskId?: null | string;
  taskType?: null | string;
  windowEnd?: null | string;
  windowStart?: null | string;
}

export interface PatientTimeline {
  items: PatientTimelineEntry[];
  patientId: string;
}

/** 时间轴节点名（components.md §9）：STATUS / PLANNED 按状态码映射文案，其余用后端数据名。 */
export function timelineEntryLabel(entry: PatientTimelineEntry): string {
  if (entry.kind === 'STATUS') {
    const status = entry.status ?? '';
    return PATIENT_STATUS_TEXT[status] ?? status ?? '状态变更';
  }
  if (entry.kind === 'PLANNED') return '下次随访';
  return entry.label ?? '';
}

/** PLANNED 节点的显示状态（A-FU-001「计划中 / 待开始」，不对应实际任务）。 */
export const TIMELINE_PLANNED_TEXT = '计划中';

/**
 * 随访节点的完成进度文案（A-FU-023「完成进度 x/y」）：「进度 0/1」；无进度列的节点（出院 /
 * 状态 / 无任务信息）返回空串。
 */
export function timelineProgressText(entry: PatientTimelineEntry): string {
  if (entry.progressDone === null || entry.progressDone === undefined)
    return '';
  if (entry.progressTotal === null || entry.progressTotal === undefined)
    return '';
  return `进度 ${entry.progressDone}/${entry.progressTotal}`;
}

/**
 * 下次随访显示（PatientHeader 元信息行）：已终止显示「—（已终止）」（pages.md §4.10）；
 * E14 写入前无计划显示「未安排」。
 */
export function nextVisitText(overview: PatientOverview): string {
  if (overview.terminated) return '—（已终止）';
  const planDate = overview.nextVisit?.planDate;
  if (!planDate) return '未安排';
  const { windowEnd, windowStart } = overview.nextVisit ?? {};
  if (windowStart && windowEnd) {
    return `计划 ${planDate}（窗口 ${windowStart} ~ ${windowEnd}）`;
  }
  return `计划 ${planDate}`;
}

/** 最近随访显示：E15 写入前显示「暂无随访记录」，否则日期 + 生存状态。 */
export function latestFollowupText(overview: PatientOverview): string {
  const latest = overview.latestFollowup;
  if (!latest) return '暂无随访记录';
  return `${latest.date} · 生存状态 ${survivalStatusText(latest.survivalStatus)}`;
}

/** 完整度显示（A-PAT-019）：null →「—」（写入方 E13-T02 / E15 未落地），不显示 0%。 */
export function completenessText(value: null | number | undefined): string {
  if (value === null || value === undefined) return '—';
  return `${value}%`;
}

/**
 * C 器械行文案（E21-T22 / C-PAT-010，components.md §4「当前器械 CRT-D · 植入 1 年 5 个月」）：
 * device 为 null（implant 开关关闭的 A / B 租户、无在用器械）返回空串——整行不显示。
 */
export function deviceText(overview: PatientOverview): string {
  const device = overview.device;
  if (!device) return '';
  const parts = [`当前器械 ${device.typeLabel}`];
  if (device.implantDuration) parts.push(`植入 ${device.implantDuration}`);
  return parts.join(' · ');
}

/**
 * 器械行 ERI 段文案（C-PAT-010 ERI 标记；components.md §4「ERI：正常」）：eri_cycle 关闭
 * （eri 为 null）返回空串——只隐藏 ERI 段，器械行照常。
 */
export function deviceEriText(overview: PatientOverview): string {
  const eri = overview.device?.eri;
  return eri ? `ERI：${eri}` : '';
}

/**
 * 研究行文案（RS-REQ-02）：「参与研究：课题甲（在组） · 最近研究活动 1 年随访 2026-11-20」。
 * 后端没有返回获授权的项目（无授权、模块未开通）时返回空串——整行不显示，不提示「还有未授权项目」。
 */
export function researchLineText(overview: PatientOverview): string {
  const research = overview.research;
  if (!research || research.projects.length === 0) return '';
  const tags = research.projects
    .map(
      (item) =>
        `${item.projectName}（${item.status === 'ACTIVE' ? '在组' : '已退出'}）`,
    )
    .join('、');
  const latest = research.latest;
  const activity = latest?.visitDate
    ? ` · 最近研究活动 ${latest.nodeName ?? '随访'} ${latest.visitDate}`
    : '';
  return `参与研究：${tags}${activity}`;
}

/**
 * 待录入扫描件数文案（C-PAT-010、C-SCAN-011）：scan_progress 开关关闭（null）返回空串。
 * 开启时计数 0 也显示（顶部固定显示该段，0 表示无待录入）。
 */
export function pendingScanText(overview: PatientOverview): string {
  const count = overview.pendingScanCount;
  if (count === null || count === undefined) return '';
  return `待录入扫描件 ${count}`;
}

/** 性别显示（pt_patient.gender M / F，patient.md §1 口径）。 */
export function genderText(gender: null | string | undefined): string {
  if (gender === 'M') return '男';
  if (gender === 'F') return '女';
  return '—';
}

// ---------------------------------------------------------------- 联系方式与变更记录（A-PAT-004「从概览进入」）

/** 联系方式版本（E13-T03 pt_contact：换号保留历史，当前版本 = 槽位内最大 version）。 */
export interface PatientContactVersion {
  current: boolean;
  effectiveDate: string;
  id: string;
  phoneMasked: string;
  remark?: null | string;
  slot: string;
  source: string;
  sourceRefId?: null | number;
  version: number;
  wechatAdded?: boolean | null;
}

export interface PatientContactInfo {
  items: PatientContactVersion[];
}

/** 号码槽位（A 规格 §2：电话1、电话2）。 */
export const CONTACT_SLOT_TEXT: Record<string, string> = {
  PHONE_1: '电话1',
  PHONE_2: '电话2',
};

export function contactSlotText(slot: string): string {
  return CONTACT_SLOT_TEXT[slot] ?? slot;
}

/** 版本来源（pt_contact.source）。 */
export const CONTACT_SOURCE_TEXT: Record<string, string> = {
  REGISTRATION: '登记时',
  FOLLOWUP: '随访中',
  IMPORT: '历史导入',
  MANUAL: '页面维护',
};

export function contactSourceText(source: string): string {
  return CONTACT_SOURCE_TEXT[source] ?? source;
}

/** 状态变更历史行（E13-T03 pt_status_history：只追加，登记初始行 source=REGISTRATION）。 */
export interface PatientStatusHistoryRow {
  createdAt: string;
  createdBy?: null | number;
  effectiveDate: string;
  id: string;
  reason?: null | string;
  source: string;
  status: string;
}

/** 状态来源（pt_status_history.source）。 */
export const STATUS_SOURCE_TEXT: Record<string, string> = {
  REGISTRATION: '登记',
  MANUAL: '人工流转',
  PLAN: '计划联动',
  SYSTEM: '系统判定',
};

export function statusSourceText(source: string): string {
  return STATUS_SOURCE_TEXT[source] ?? source;
}
