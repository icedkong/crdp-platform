# 科研试点用例回归矩阵（RS-17）

> 任务 RS-17（测试；依赖 RS-16 ✅；验收：CI 收集新增单测和集成用例；隔离、数据归属、版本及原流程断言均通过）。本文件把[开发计划](../tasks/research-development-plan.md)「双研究验收数据与断言」的六个场景逐项对应到自动化用例，并列出仍靠结构保证、没有单独断言的观察点。真实医院环境上的验收（RS-19）由人按同一组场景执行，本文件只管机器侧。
> 数据全部是带「示例」标记的虚构值：两个演示租户（甲、乙），甲院同一患者参加两个项目，账号分别拥有仅 A、仅 B、两者、均无四种项目范围；乙院建同名项目。

## 1. 口径

- **场景 n**：`backend/crdp-server/src/test/java/com/crdp/server/PlatformTenantModuleMySqlIT.java` 研究场景链的第 n 个场景（方法 `researchNN_*`）。一条链按固定顺序跑完 20 个场景，两个租户各走一遍；门控 `CRDP_IT_MYSQL_PORT`，CI 的后端作业与本地同口径。
- **走链路**：经医院端 / 平台端 HTTP 接口操作，再用 SQL 直查租户库核对落库结果。
- **靠结构保证**：只有 SQL 文本、装配或纯函数的断言，没有走 HTTP 链路。
- 标「RS-17 新增」的是本任务补的用例；其余是 RS-01～RS-16a 已有、本任务逐项核对后引用的。只写了类名的用例在 `backend/*/src/test/java` 下，前端用例在 `frontend/apps/web-hospital/src` 下。

## 2. 场景链

| 场景 | 方法 | 覆盖 |
| --- | --- | --- |
| 1 | `research01_openModuleAndCreateProject` | 开通前 40301、菜单不含科研项目；开通后可见；建项校验与首位负责人 |
| 2 | `research02_memberGrantedCanReadProject` | 成员授权后可读；授权前 40300；非成员 40400 |
| 3 | `research03_protocolVersions` | 方案草稿、发布、新版；成员只看到已发布的 |
| 4 | `research04_enrollIntoTwoProjects` | 两项目入组；双击入组；越范围 40400；普通计划入组并存 |
| 5 | `research05_baseline` | 两入组同一分类的草稿、锁定、正式保存互不影响 |
| 6 | `research06_enrollmentSchedulingAndScope` | 排期、数据范围、退出、再入组、调度重试 |
| 7 | `research07_candidateTasksAndNotices` | 候选任务、站内信、撤权后消失 |
| 8 | `research08_records` | 记录草稿、版本校验、提交、补录、临时任务；普通接口 40400 |
| 9 | `research09_contacts` | 研究联系记录 |
| 10 | `research10_imports` | 研究记录导入（`wide_import` 关闭） |
| 11 | `research11_comparison` | 两个项目的前次访视值互不可见 |
| 12 | `research12_statisticsAndExport` | 统计口径、钻取、导出（敏感权限） |
| 12b | `research12b_differentPlansAreScheduledIndependently` | **RS-17 新增**：不同方案排期、并发提交、普通批量入口看不到研究数据 |
| 12c | `research12c_otherTenantsObjectsAreInvisible` | **RS-17 新增**：跨租户不混读 |
| 12d | `research12d_closeAndReopenKeepsResearchData` | **RS-18 新增**：停用后数据仍在，重新开通后可读；排期作业的闸门 |
| 13 | `research13_reports` | 研究报告与附件按研究隔离 |
| 14 | `research14_protocolBaselineGuard` | 方案基线的用途校验 |
| 15 | `research15_memberRevokedAccessShrinks` | 移除成员后访问收窄 |
| 16 | `research16_moduleCloseImpactCountsActiveEnrollments` | 关闭影响评估带在组人数（RS-16a） |
| 16b | `research16b_closedModuleRejectsHospitalAccess` | **RS-17 新增**：关闭模块后 40301、菜单收回、闸门关闭 |

场景按依赖排序：12b、12c、12d 用到入组层的夹具（第一名患者、第二研究、方案夹具的表单），须排在清理它们的场景 13、14 之前；15 移除成员、16b 关闭模块之后其余场景都不能再跑，排在最后。

## 3. 六个验收场景的对应

### 3.1 不同方案

> A 做年度随访，B 按术后 30/90 天排期，两次采集题目不同；检查日期、模板版本、实际落库入组和答案。

| 观察点 | 用例 | 断言 |
| --- | --- | --- |
| A 年度、B 术后 30 / 90 天；题目不同 | 场景 12b（RS-17 新增） | 两份已发布计划：A 的节点偏移 1 YEAR，B 的为 30 DAY、90 DAY；各建方案并绑定不同表单（A 采第 2 版表单，字段 `f902`；B 采程控表单 `C_PROGRAM_FU` 与第 1 版表单，字段 `f901`） |
| 日期、模板版本 | 场景 12b | 第二名患者（手术日 = 今天 − 400 天）入组两项目后，`fu_task` 逐行等于手术日 +30 / +90 / +1 年，`form_version` 为 1 / 1 / 2；入组前已过窗口的次数建为 `BACKFILL` |
| 实际落库入组 | 场景 12b | 任务分别挂在各自的研究入组上；`rs_enrollment` 两条 `ACTIVE`；`fu_legacy_task`、`fu_legacy_enrollment` 里该患者为 0 行 |
| 答案 | 场景 8 | 旧版记录提交新版字段 `f902` → 40001，提交 `f901` → version 1；同一提交重复一次返回同一条记录；详情里的答案等于提交值 |

### 3.2 相同方案

> 两项目引用同一计划族和同名分类；两个任务并存，锁基线、暂存、完成或退出 A 对 B 的任务和历史无影响。

| 观察点 | 用例 | 断言 |
| --- | --- | --- |
| 两项目引用同一计划族 | 场景 4 | 项目 B 的方案用与项目 A 相同的方案草稿（同一 `planId`）创建并发布 |
| 同名分类各自暂存 | 场景 5（`verifyResearchBaseline`） | 两条入组用同一分类代码分别暂存，值不同；旧 `baseVersion` 再存 40900 |
| 锁基线只影响自己 | 场景 5 | 锁定 A 的基线后 A 的草稿保存 40901，B 的草稿照常保存（version 2） |
| 两个任务并存 | 场景 6、7 | 研究任务 A、B 各 3 条；A、B 的补录候选各 1 条且不是同一任务 |
| 退出 A 不影响 B | 场景 6 | 退出 A 的入组后，`fu_task` 为 B 的 3 条 `PENDING` 与 A 的 3 条 `TERMINATED`；B 的基线值不变 |

### 3.3 再入组与并发

> A 退出再加入产生独立入组，第一次入组历史仍可读；双击入组、并发提交与调度重试不产生重复有效关系或任务。

| 观察点 | 用例 | 断言 |
| --- | --- | --- |
| 再入组产生独立入组 | 场景 6 | 再入组的入组编号不同于第一次；可入组方案里不再有项目 A |
| 第一次入组历史仍可读 | 场景 6、12 | 入组历史含 `EXITED` 的第一次入组（共 3 条）；统计钻取的状态集合为 `EXITED`、`ACTIVE` |
| 双击入组 | 场景 4 | 同一请求并发两次，结果为 {0, 40902}，只产生一条有效入组 |
| 并发提交 | 场景 12b（RS-17 新增）、场景 8 | 同一条补录记录被两个请求同时提交：结果只有 0 或 40901，至少一次成功，成功的返回同一条记录；库里只有一条 `SUBMITTED` 记录、一条字段历史，任务 `COMPLETED`。场景 8 另核对同一提交顺序重复时幂等 |
| 调度重试 | 场景 6 | 排期作业连跑两轮，A、B 的研究任务仍各 3 条（按计划日期逐一匹配），不重复 |

### 3.4 版本变化

> 发布新版前已有任务和草稿仍能读取、校验、提交；新方案对指定的新入组生效；导出可复核采集时单位和选项。

| 观察点 | 用例 | 断言 |
| --- | --- | --- |
| 旧任务、旧草稿仍可读取、校验、提交 | 场景 8 | 旧记录按旧版校验（`f902` → 40001）、旧 `baseVersion` → 40900、提交后详情保留旧版答案，任务 `COMPLETED` |
| 新方案只对指定的新入组生效 | 场景 3、6 | 表单升到第 2 版后成员只看到已发布的旧方案；发布第二份方案后，早先的入组仍用第 1 版、新入组用第 2 版（任务的 `form_version` 依次为 1、2） |
| 导出可复核采集时单位和选项 | 场景 12 | 导出文件含「表单版本」「字段值和单位」、`f901` 与旧版答案；不含另一项目的答案，不含明文姓名、病案号 |
| 前端 | `views/research/projects/protocol-editor.spec.ts` | 已发布方案锁定；缺绑定的节点不能确认发布 |

### 3.5 访问变化

> 收回 A 授权后，从详情、旧链接、通知标题、计数、导出和附件均不能得知参与事实。单对象越范围 40400，空范围列表为空；缺操作权限 40300，开关关闭 40301。

| 观察点 | 用例 | 断言 |
| --- | --- | --- |
| 详情 | 场景 15 | 移除成员后项目详情 40400 |
| 旧链接 | 场景 7、13 | 撤权后站内信已读 40400、研究任务 40400、项目工作台任务 40400；报告列表、预览与下载地址 40400，待用的手机上传码 40101 |
| 通知 | 场景 7 | 撤权后属于 A 项目任务的站内信整条从收件箱消失（标题随之不可见），B 项目的仍在；发送日志同理 |
| 计数 | 场景 7；`NotifyDigestServiceTest` | 撤权后分页总数、未读数都变小；短信与持久化汇总不含被撤权的研究任务 |
| 导出、附件 | 场景 12、13 | 撤权后统计 40400、导出下载 40400；B 项目仍可见。`rpt_legacy_report` 不含研究报告 |
| 单对象越范围 40400 | 场景 2、6、8 | 非成员访问项目、成员管理 40400；只有 A 范围的医生访问 B 的基线、记录 40400；普通接口 `GET /followup/records/{研究记录}` 40400 |
| 空范围列表为空 | 场景 15、6 | 撤权后按项目编码检索 total 0；范围医生的入组历史只含项目 A |
| 缺操作权限 40300 | 场景 2、6、12 | 授权前 40300；无权限的医生访问可入组方案、入组历史、联系记录、导入 40300；统计与未放开的导出 40300 |
| 开关关闭 40301 | 场景 1；场景 16b（RS-17 新增）；场景 12d（RS-18 新增） | 开通前 40301；平台端关闭模块后项目检索、详情、方案列表、入组历史一律 40301，菜单收回「科研项目」，数据行数不变；重新开通后原样可读 |
| 前端 | `components/notify/notice-bell-logic.spec.ts`、`views/research/record/record-editor.spec.ts`、`views/research/participation/logic.spec.ts` | 40400 统一提示「任务不存在或无权访问」；记录页收到 40400 后清空标题与表单；模块关闭时页签与直达参数失效 |

### 3.6 跨租户与回归

> 乙院同名项目、类似编号不混读；异步作业执行后清理上下文。旧租户未启用时既有登录、动态菜单、随访及报告流程通过原测试。

| 观察点 | 用例 | 断言 |
| --- | --- | --- |
| 乙院同名项目、类似编号不混读 | 场景 12c（RS-17 新增） | 两个租户的项目编码相同、数字编号也相同。给本院的两个项目名加租户标记后，用本院会话按对方租户的项目、患者、入组编号去取：项目详情与入组历史里的名字都带本院标记（不是对方的），方案、成员、任务、记录四个列表的条数等于本院库里的条数；按这个相同的项目编码检索，结果只含本院的项目 |
| 异步作业执行后清理上下文 | `JdbcTenantJobSchedulerTest`、`TenantContextTaskDecoratorTest`（靠结构保证）；场景 6 | 作业按租户逐个在自己的上下文里执行，执行后上下文为空；场景 6 核对研究排期作业在两个租户都成功 |
| 旧租户未启用时既有流程通过原测试 | 第 4 节 | — |

## 4. 原流程回归（未开通科研的租户）

这些用例都在科研模块未开通的租户上运行，随 CI 每次构建执行；它们通过即「原测试继续通过」。

| 面 | 用例 |
| --- | --- |
| 登录、动态菜单 | `M1FoundationRegressionIT`（`item2_hospitalAndPlatformLoginWork`、`item3_roleMenusAndPermissionCodesDifferByRole`）、`GoliveSmokeIT`（`s3_roleLoginsAndRoleScopedMenus`） |
| A / B 随访 | `GoliveSmokeIT`（上线冒烟全链 S-2～S-12）、`BRegressionAUnaffectedIT`（B 上线形态下 A 的计划、首页与隔离保持基线）、`BAcceptanceBackfillNodeRateIT`、`TaskStatusFlowIT`、`TaskAssignmentIT`、`RecordDraftIT`、`DashboardTaskCardsIT`、`DashboardRateCardsIT` |
| C 器械排期与纸质补录 | `CFullChainAcceptanceIT`（登记 → 自动入组 → 任务 → 记录）、`PlanSwitchIT`、`DoctorNextDateIT`、`CNextVisitBackfillAcceptanceIT`、`CSwitchAcceptanceIT`、`CPaperArchiveImportRehearsalIT` |
| 报告单 | `ReportInboxIT`、`ReportViewerIT`、`GoliveSmokeIT` |
| 既有权限与脱敏 | `DataScopeGuardTest`、`DataScopeRuntimeChainTest`、`EffectivePermissionIT`、`PermissionScopeMaskingIT`、`PatientPlaintextIT`、`PolicyMaskedSerializerTest`、`SensitiveValueMaskerTest` |
| 租户隔离 | `TenantRoutingDataSourceTest`、`TenantContextChainTest`、`TenantContextTaskDecoratorTest` |
| 存量库与新开通的租户 | `TenantExistingDatabaseUpgradeMySqlIT`（升级后 legacy 视图的行、列不变，`rs_*` 表为 0 行）、`ResearchUpgradeRecoveryMySqlIT`（存量库升级、升级中途失败后的恢复、恢复出来的旧库再升级；见[升级与恢复演练](research-upgrade-recovery-rehearsal.md)）、`TenantBOnboardingMySqlIT`、`PlatformModuleRegistryMySqlIT` |

普通随访读写不直接查基表的约束由 `python3 scripts/check_legacy_view_usage.py` 在 CI 拦截；逐个入口的核对结论见[科研需求](../requirements/research-saas.md)「入口核对结果」。

## 5. 仍靠结构保证或没有单独断言的观察点

1. **异步作业后的上下文清理**：单测断言执行后上下文为空；场景链里只核对作业成功，没有在集成测试里再断言一次。
2. **旧租户「未启用科研」是隐含前提**：第 4 节的用例不显式断言科研模块未开通；显式的 40301 断言在场景 1（开通前）与场景 16b（关闭后）。科研的表会随全量迁移进入每个租户库（OQ-160）。
3. **通知标题**：核对的是撤权后整条消息从收件箱消失，没有对标题文字单独断言。
4. **「同名分类」**：两条入组用同一分类代码，没有单独断言分类的显示名相同。
5. **普通入口看不到研究数据**：任务批量分派与计划批量入组预检已由场景 12b 走链路；批量指定责任医生、患者检索 / 更正 / 明文接口只读写主档表，靠上面的防漂移校验保证。
6. **统计归属**：`ResearchStatsAttributionTest` 断言统计 SQL 取患者主档当前的病区 / 责任医生；是否改为入组时快照见 OQ-164。
7. **平台租户视角**：`ResearchStatsServiceTest.tenantViewCannotUseMatchingHospitalUserIdToReadResearch` 是服务级断言，没有 HTTP 链路用例。
8. **界面**：本文件对应后端链路与前端的逻辑单测；浏览器与真机走查没有做（OQ-161）。

## 6. 运行

- CI：后端作业设置 `CRDP_IT_MYSQL_PORT` 后执行 `mvn test`，场景链与第 4 节的用例随之运行。
- 本地：按 `AGENTS.md` 第 4 节先起依赖并完成迁移，再设置 `CRDP_IT_MYSQL_PORT` 运行上述类；核对 `target/surefire-reports` 没有整类跳过。
- 场景之间有先后依赖，只在同一个类里按顺序执行；不要单独挑其中一个场景当独立用例跑。改场景链时同步更新第 2 节与第 3 节。
