# 科研平台增量需求与入口核对表

依据 OQ-156～158、[ADR 0009](../adr/0009-research-enrollment-ownership.md) 和[开发计划](../tasks/research-development-plan.md)。表中类名为仓库检索入口；场景为后续实现的验收要求。

| 需求 | 范围与归属来源 | 实施任务与回归位置 |
| --- | --- | --- |
| RS-REQ-01 项目与成员 | 项目管理走院级管理权限，研究数据必须同时满足项目授权和原有患者范围。成员变更审计，撤权对旧链接生效 | RS-02～04、14；新增项目 API 集成测试，参考 DataScopeTypesIT、DataScopeStartupScanIT |
| RS-REQ-02 患者主档 | PatientRegistrationController、PatientCorrectionController、PatientSearchController 和 PatientOverviewController 保留院内主档；项目标签、最近研究活动、筛选与计数从获授权入组计算。批量、明文、转科、状态变更和删档维持原安全要求 | RS-04、06、15、16；患者详情和查询集成测试，断言不可从摘要或数量推断参与 |
| RS-REQ-03 入组与排期 | PlanController、PlanEnrollmentService、DevicePlanMappingService、FollowupTaskScheduler 从研究入组定位计划；模板可共享，排期与退出在入组内执行 | RS-05～07；PlanEnrollmentLifecycleTest、FollowupTaskSchedulerIT，增加退出与调度竞争用例 |
| RS-REQ-04 基线与草稿 | BaselineSectionController、BaselineLockController、前端 baselineDraftRecordKey 按研究入组隔离；患者级既有入口保留原范围 | RS-08、15；后端基线锁集成测试、前端草稿键及冲突测试 |
| RS-REQ-05 任务与记录 | FollowupTaskController、RecordEntryController、RecordDraftController 由任务解析入组；PatientRecordController、BackfillTaskLinkService 接收并验证获授权目标。研究间同日同表单也不能交叉匹配 | RS-09、15；TaskStatusFlowIT、BackfillTaskLinkIT；两标签与版本升级用例 |
| RS-REQ-06 资料 | ReportController、ReportInboxController、ReportSearchController、FilePreviewController、FileDownloadController、MobileUploadController 均校验资料归属；扫描收件箱、映射、上传凭证和水印访问沿用同一目标身份 | RS-10、16；ReportInboxIT、ReportViewerIT、ReportMappingIT，撤权后兑换旧凭证 |
| RS-REQ-07 导入与对比 | ImportJobController 从已授权项目解析目标入组，暂存、确认、回滚沿同一归属。PatientContactController 的主档联系人与 ContactLogController 的研究联系记录区分；对比项从当前研究取前次值 | RS-11、16；ImportClaimConcurrencyIT、TaskContactAcceptanceIT 及跨研究前次值测试 |
| RS-REQ-08 通知与工作台 | NoticeInboxController、OutboxDispatchScheduler、NotifyDigestScheduler、DashboardCardController 从事件源任务关联项目；列表、发送日志、收件人和聚合均约束参与事实 | RS-12、16；NoticeInboxIT、DashboardTaskCardsIT，增加撤权后消息和标题回归 |
| RS-REQ-09 统计及导出 | StatsDrillController、DoctorWorkloadStatsController、PatientExportService、TenantViewProxyService 以当前项目范围生成集合。患者去重数、入组次数与完成访视数分别计算；交付文件前重验权限。「导出研究统计」（`research:stats:export`）是敏感权限：默认不进可分配范围、不向角色补授，须平台按租户放开（ADR 0010） | RS-13、16；DashboardRateCardsIT、PatientExportDeleteIT，测试数字、钻取与下载一致 |
| RS-REQ-10 兼容与上线 | Flyway 仅新增迁移，研究开关仅控制新功能。保留旧模式的入组、通知、设备计划切换和报告行为；停用研究功能后仍保护已产生资料 | RS-17～19；双演示租户、旧库升级、备份恢复及权限回归 |
| RS-REQ-11 配置交付 | ConfigPackage、TenantConfigReader 复用配置导入与版本差异逻辑，按授权在目标院形成实例 | RS-20～23；ConfigTemplateImportMySqlIT、ConfigTemplateExportMySqlIT 及重复导入 |
| RS-REQ-12 功能扩展 | 平台发布、医院开通、项目选用；扩展上下文从当前业务对象解析。按 [ADR 0010](../adr/0010-requirement-delivery-config-switch-extension.md)：随平台发版、功能开关控制，扩展点只有记录提交、排期、统计与导出三处，不做运行时安装的插件包。按真实需求在 RS-24 确定调用点 | RS-24～26；扩展点契约、两院三种启用组合与停用演练 |

OQ-159 已确定由租户管理员建项并指定首位负责人，负责人管理本项目成员。权限矩阵见[科研接口契约](../api/research.md)。

## 入口核对结果（RS-16，2026-12-03）

下表逐项标注 RS-REQ-02～09 的接入情况与验证用例。「场景 n」指 `PlatformTenantModuleMySqlIT` 的研究场景链（双租户）；前端用例为 Vitest。核对结论：普通随访的读写只经主档表和 `fu_legacy_*` / `rpt_legacy_*` 视图，研究数据只能经研究接口、按「项目成员 ∩ 院内患者范围」读取；没有发现可以从普通入口推断研究参与的路径。

| 需求 | 接入情况 | 验证用例 |
| --- | --- | --- |
| RS-REQ-02 患者主档 | 患者、检索、总览只读主档表与 legacy 视图（`PatientOverviewMapper` 读 `fu_legacy_record` / `rpt_legacy_report`），`patient` 包不引用 `rs_*`。总览的 `research` 块由 `ResearchPatientOverviewService` 计算：项目标签与最近研究活动只取当前用户是成员且患者在本人范围内的入组；模块未开通、无 `research:enrollment:view` 或没有获授权入组时为空（RS-16 补） | 场景 8：项目成员的概览带项目标签和最近活动；有患者范围但不是成员的医生 `projects` 为空、`latest` 为 null，普通时间轴不含研究记录。`ResearchPatientOverviewServiceTest`（模块未开通 / 无权限 / 无入组均为空）；`patient-overview.spec.ts`、`patient-header.spec.ts` 的研究行 |
| RS-REQ-03 入组与排期 | `PlanMapper`、`PlanEnrollmentMapper`、`CurrentDeviceScheduleMapper` 只读 legacy 视图；普通写入 `fu_task` 时研究归属列为空，自动落在视图内。`FollowupTaskScheduler` 分普通与研究两路，研究排期在 `ResearchTaskSchedulingService`（已登记 `check_legacy_view_usage.py` 的 ALLOWLIST） | `PlanEnrollmentLifecycleTest`、`FollowupTaskSchedulerIT`；场景 6（研究任务只落 `fu_task`，`fu_legacy_task` / `fu_legacy_enrollment` 为 0；跨项目 40400、版本冲突 40900） |
| RS-REQ-04 基线与草稿 | 患者基线用 `pt_baseline_section` / `pt_baseline_lock`，研究基线用 `rs_baseline_*`（按研究入组键）；前端 `baselineDraftRecordKey`、`researchDraftKey` 都带入组 | `BaselineSectionServiceTest`、`BaselineLockServiceTest`；`baseline.spec.ts`（同患者同分类在不同入组用不同草稿键）；场景 5、14 |
| RS-REQ-05 任务与记录 | `FollowupTaskQueryMapper`、`FollowupTaskAssignMapper`、`FollowupRecordMapper`、`BackfillTaskLinkMapper` 只读 legacy 视图；补录候选只可能是普通任务，研究任务 ID 返回 40400 或按 `TASK_NOT_FOUND` 跳过 | `TaskStatusFlowIT`、`BackfillTaskLinkIT`、`RecordDraftIT`、`TaskAssignmentIT`；场景 8（`GET /followup/records/{研究记录}` 40400） |
| RS-REQ-06 资料 | `ReportMapper` 只读 `rpt_legacy_*`；扫描收件箱拒绝研究附件；预览与下载经 `ReportFileScopeGuard.isResearchFile` 复核研究授权，研究下载短链须签发会话；H5 凭证 `issueResearch` / `requirePending`，撤权后不可兑换。医院端：研究记录页「报告与附件」分段（列表、添加报告单、手机拍照、对照录入映射、预览、下载），上传与扫码弹窗按研究记录归档 | `ReportInboxIT`、`ReportViewerIT`、`ReportMappingIT`、`MobileUploadServiceTest`；场景 13（跨入组 / 跨记录归档与预览 40400，撤权后旧凭证 40400，`rpt_legacy_report` 不含研究报告）；`upload-report-dialog.spec.ts` 的研究口径、`research-report-logic.spec.ts`、`record-editor.spec.ts` |
| RS-REQ-07 导入与对比 | 普通导入 `ImportCommitMapper` 只经 `fu_legacy_*`；研究导入是独立的接口与表（`rs_import_job` / `rs_import_row`）。主档联系人与研究联系记录分表（`fu_contact_log` / `rs_contact_log`），普通联系记录拒绝研究录音。前次对比接口（`GET …/records/{id}/comparison`）只取同一研究的前次访视。医院端：联系记录、项目页「导入」分段、记录页对比 | `ImportJobControllerTest`、`ImportClaimConcurrencyIT`、`ContactLogIT`、`TaskContactAcceptanceIT`；场景 9～11；`research-contacts-logic.spec.ts`、`project-imports-logic.spec.ts` |
| RS-REQ-08 通知与工作台 | `NoticeInboxService`、`NotifySendLogMapper`、`NotifyDigestService` 的列表、计数、未读、标记已读、发送日志都按 `rs_notice_task_access` 过滤；工作台卡片只读 legacy 视图，不新增研究卡片。医院端：站内信 `RESEARCH_TASK` 落点先定位再打开研究记录 | `NoticeInboxIT`、`NotifySendLogsIT`、`NotifyDigestServiceTest.excludesRevokedResearchTasksFromSmsAndKeepsPersistentDigestFreeOfResearchCounts`、`DashboardTaskCardsIT`、`DashboardRateCardsIT`；场景 7 与场景 15（撤权后消息、分页总数、未读数消失，旧链接 40400）；`notice-bell-logic.spec.ts` |
| RS-REQ-09 统计及导出 | 普通统计、责任医生分组、患者导出只读 legacy 视图与主档；研究统计与导出是独立鉴权链路，下载前两次复核，导出权限为敏感权限。医院端：项目页「统计」分段（指标卡、筛选、责任医生分组、明细抽屉）与导出弹窗（提交二次认证、我的导出、待审批、24 小时下载、不能自审） | `StatsDrillIT`、`DoctorWorkloadIT`、`PatientExportDeleteIT`、`TenantViewProxyServiceTest`、`ResearchStatsServiceTest.tenantViewCannotUseMatchingHospitalUserIdToReadResearch`；场景 12；`project-statistics-logic.spec.ts` |

其余入口：

- 旧 `TASK` / `RECORD` 通知链接指向研究任务时，服务端按当前授权返回 40400 或不含研究信息的内容（场景 7、15）。
- 平台租户视角：科研数据默认不可见（[ADR 0010](../adr/0010-requirement-delivery-config-switch-extension.md) 的差异表；平台支持人员不是项目成员，见 OQ-157）。前端不显示「参与研究」页签与研究入口，研究记录页显示不可访问；普通随访页面保持只读与 `TenantViewBanner`。服务端研究写接口由租户视角的只读规则拦截（`TenantViewGuardFilter`），`ResearchStatsServiceTest` 覆盖租户视角不能借同号医院用户读取研究数据。

没有单独写用例、靠结构保证的两处（RS-17 起第一处已固化为回归用例，对应关系见[科研试点用例回归矩阵](../testing/research-pilot-matrix.md)）：

- 批量接口：任务批量分派传入研究任务 ID、计划批量入组预检传入只有研究入组的患者，由场景 12b 固化（分派逐条 `TASK_NOT_FOUND` 跳过且负责人不变；预检结果为将加入）。批量指定责任医生只读写主档表，仍靠结构保证。
- 患者检索、更正、明文等接口只读写主档表，没有逐一补带研究行的用例；本次只在总览与时间轴上补了断言。

