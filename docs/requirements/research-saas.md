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
