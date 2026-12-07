# 科研升级、失败恢复与停用重启演练（RS-18）

> 任务 RS-18（运维及测试；依赖 RS-17 ✅；验收：示例环境恢复后可重新升级；保留患者和其他既有对象，旧基线和报告无需归属回填；停用后已写研究数据仍可恢复）。本文件记录在示例环境上做过的演练——空库与存量库升级、升级中途失败后的恢复、停用后重新开通——每个验收点由哪个自动化用例承载、观察到什么、操作口径是什么，以及仍靠结构保证、没有实测的部分。
> 示例环境是 CI 与本地共用的 MySQL（`docker compose`，或按同样参数手工起的实例）加两个演示租户，全部是带「示例」标记的虚构数据。真实云环境的恢复（RDS 时间点恢复）、发布批次与回滚手册由 RS-37 和 `docs/ops/` 覆盖，由持账号的运维执行（`AGENTS.md` 第 9 节）；本文件只管机器侧。

## 1. 验收口径

| 验收点 | 演练方式 | 承载用例 |
| --- | --- | --- |
| 空库 | CI 每次构建先在空库上启动应用完成迁移，再跑全量测试；升级用例同时断言科研的表在库里都已建好且为空 | CI 的「预迁移平台库与演示租户库」步骤；`ResearchUpgradeRecoveryMySqlIT` |
| 存量库升级 | 临时库先迁到科研之前的最后一个版本（V147），写入一条普通随访链路，再走应用启动时的同一个入口升级 | `ResearchUpgradeRecoveryMySqlIT`、`TenantExistingDatabaseUpgradeMySqlIT` |
| 失败恢复 | 人为让科研的一个脚本建表失败，按恢复步骤处理后重跑 | `ResearchUpgradeRecoveryMySqlIT` |
| 恢复后可重新升级 | 升级前做的备份（结构与迁移历史都停在旧版本）恢复到新库，再用同一个入口升级 | `ResearchUpgradeRecoveryMySqlIT`、`check_restore_script.py --drill` |
| 保留患者和其他既有对象 | 升级前后逐表比对行数，夹具行原有的列值逐列比对；恢复演练比对表数与行数 | 同上 |
| 旧基线和报告无需归属回填 | 升级后患者级基线行数不变、`rs_baseline_*` 为空；报告单仍经 legacy 视图读得到，`rpt_report` 上没有研究归属 | `ResearchUpgradeRecoveryMySqlIT`；场景 12b |
| 停用后已写研究数据仍可恢复 | 关闭模块 → 接口 40301、数据行数不变 → 重新开通 → 项目成员看到的内容与关闭前一致；恢复演练里恢复点之前写入的科研项目随库恢复 | `PlatformTenantModuleMySqlIT` 场景 12d、16b；`check_restore_script.py --drill` |
| 开关关闭路径 | 接口 40301、菜单收回、排期作业的闸门关闭 | 场景 12d、16b；`ResearchPatientOverviewServiceTest` |
| 旧客户端 | 靠结构保证，没有拿旧前端包实测（第 4 节） | — |

「场景 n」指 `PlatformTenantModuleMySqlIT` 研究场景链的场景，六个试点验收场景与用例的对应见[科研试点用例回归矩阵](research-pilot-matrix.md)。标 `--drill` 的用例只在 CI 的 Docker 环境里执行，本地没有 Docker 时跑不了。

## 2. 演练内容与观察

### 2.1 空库

空库的路径是每个租户库都走过的：应用启动时 `TenantSchemaMigrator.migrateTenant` 按底座 + 全部已登记模块的目录（不按租户裁剪）加种子目录迁移，CI 每次构建都从空库开始。科研的表进入每个租户库，包括没有开通科研的医院；未开通只是没有数据、接口不开放（OQ-160）。生产环境不带种子目录，新建租户的功能开关全部为关（RS-27 的结论）。

### 2.2 存量库升级

`existingDatabaseUpgradesKeepingEveryObject`：临时库停在 V147，写入患者、已锁定的患者级基线、计划、入组、任务、记录、报告单，然后调用应用启动时的同一个入口。观察到的结果：

- 升级成功，迁移历史没有失败记录，版本追平模块登记的全部脚本；
- 升级前有的表一行不少（配置表会因新菜单多出行，不允许少行），夹具行原有的列值逐列不变；
- 旧基线仍是患者级数据：`pt_baseline_section` 行数不变，`rs_baseline_section` 为空；报告单经 `rpt_legacy_report` 读得到，`rpt_report` 上没有研究归属；
- 科研的表都已建好且为空，`fu_task`、`fu_record`、`fu_enrollment` 上没有带研究归属的行——普通数据不会被当成研究数据，不需要回填归属；
- 之后再跑一次全量迁移（应用重启）和开通时的按模块迁移都通过。

### 2.3 升级中途失败

`failedMigrationIsRecoveredThenUpgraded`：升级前先在库里建一张同名的 `rs_protocol`，科研的第二个脚本（V154）建表时失败。观察到的结果：

- MySQL 的 DDL 不能回滚：V153 已应用、V154 之后没有执行，`flyway_schema_history` 留下一行 `success = 0`；失败之前的脚本已经生效（legacy 视图已建好），既有数据原样可读；
- 只排除原因（删掉那张表）不清失败记录，重跑仍被校验拦下：`Detected failed migration to version 154`；
- 删掉失败记录后重跑，升级成功，结果与原地升级一致。

另一个用例 `repairWithoutTheSeedLocationRerunsTheSeedOnNextStart` 固定演练中踩到的一个坑：用 Flyway 的 repair 清失败记录时，如果传入的目录与应用不一致，已应用、不在这些目录里、且版本号不高于这些目录里最高版本的脚本会被标成「已删除」（历史表里多出一行 `type = 'DELETE'`，原来的行还在）；应用下次启动把这些版本重跑一遍，撞上已经存在的数据或对象。演练里漏掉种子目录后，种子脚本 V100 被重跑并因唯一键冲突失败。

### 2.4 恢复出来的旧库

`restoredPreReleaseDatabaseUpgradesAgain`：升级前做的备份，库里的结构和迁移历史都停在旧版本；恢复到新库后再用同一个入口升级，结果与 2.2 一致。

备份与恢复本身由单院恢复演练承载（`check_restore_script.py --drill`，runbook 见 [tenant-restore](../ops/tenant-restore.md)）：演练前在生产库副本里写入一个虚构的科研项目，它随快照进入恢复点，再随恢复进入新库；新库的视图（名称、`SQL SECURITY`、定义摘要）与恢复点快照逐个一致，其中包含 7 个 legacy 视图。行数比对只数基表，视图是 RS-18 起另行核对的——legacy 视图丢了，普通随访入口会直接查不到普通数据。

### 2.5 停用与重新开通

场景 12d `research12d_closeAndReopenKeepsResearchData` 排在清掉入组层夹具的场景之前，所以关闭时库里有项目、成员、方案、入组、研究任务、记录与站内信。观察到的结果：

- 平台端关闭模块后：医院端科研接口一律 40301；科研相关的行数一条不变；排期作业照常执行并记成功（闸门关着，作业体直接返回），没有新增研究任务；
- 平台端重新开通后：返回 `previousStatus = CLOSED`、`status = OPEN`；行数不变（没有补录、没有改数据）；项目成员看到的入组历史、任务、记录、基线、项目与方案与关闭前逐项一致；菜单恢复「科研项目」。

场景 16b 在场景链最后再关闭一次，核对接口、菜单、闸门，以及此时还留着的项目与成员行数不变（入组层的数据已被前面的场景清掉，所以 16b 不再断言入组行）。

### 2.6 开关关闭路径

| 观察 | 用例 |
| --- | --- |
| 接口 40301（开通前、关闭后） | 场景 1、12d、16b |
| 菜单收回「科研项目」 | 场景 12d（重新开通后恢复）、16b |
| 排期作业的闸门：`ResearchNoticeService.openForJob` 要求科研与随访两个模块都是 OPEN；作业体在租户上下文里读它 | 场景 12d、16b（关闭时为 false，开通时为 true）；作业体里的调用靠结构保证 |
| 数据不出现在列表：普通入口只经 legacy 视图读基表 | 场景 12b（任务批量分派、计划批量入组预检）；`check_legacy_view_usage.py` 在 CI 拦截直接查基表 |
| 患者总览不带研究信息 | `ResearchPatientOverviewServiceTest` |

## 3. 配置与恢复步骤

### 3.1 升级前

- 备份：按 [tenant-restore](../ops/tenant-restore.md) 的口径确认各租户库的可恢复点（RDS 自动备份 + Binlog，IaC 见 `iac/rds-prod/`）。
- 配置核对：平台端逐租户记下模块开通状态（`plt_tenant_module`）与功能开关取值（租户详情「功能开关」页签）；生产环境不带种子，新开通的租户开关默认全关，升级不改变这些取值。
- 迁移脚本：只新增、不改旧脚本，版本号不重复（`python3 scripts/check_flyway_versions.py`）；给基表加列必须在同一脚本里重建对应的 legacy 视图（`python3 scripts/check_legacy_view_usage.py`）。

### 3.2 升级中途失败时

迁移在三个入口执行，用的是同一个 `TenantSchemaMigrator.migrateTenant`：应用启动（`DataSourceConfig`，逐个租户）、租户数据源注册、平台端的升级批次。开通模块时的按模块迁移（`migrateTenantModule`）失败只影响这次开通：状态置 `OPEN_FAILED`、写审计告警、返回 40901。

1. **判断现象**。启动或升级批次报 Flyway 错误；对应租户库里 `SELECT version, script FROM flyway_schema_history WHERE success = 0` 有结果。应用启动时任一租户迁移失败，整个应用起不来（OQ-165）；升级批次只把这个租户记为 FAILED 并停下批次。
2. **定位原因**。看失败行的版本与脚本、报错的语句；常见是库里已有同名对象（表、列、视图）或数据不满足新约束。
3. **排除原因**。删掉或修正撞上的对象和数据。失败的脚本可能只执行了一部分，按脚本内容把半套改动清干净，让它可以从头重跑。
4. **清掉失败记录**：`DELETE FROM flyway_schema_history WHERE success = 0;` 不在这一步用 Flyway 的 repair：目录与应用不一致时会把已应用的版本标成已删除，下次启动重跑（2.3）。
5. **重跑**：重启应用（全量迁移，带完整校验），或在平台端重试升级批次，或重新点开通。
6. **核对**：迁移历史没有失败行、版本追平模块登记；数据表的行数与升级前一致；`fu_legacy_*`、`rpt_legacy_*` 视图都在。

### 3.3 停用与重新开通

- 停用：平台端关闭科研模块，确认框里的影响评估带研究在组人数（RS-16a）。关闭只收回菜单与接口、关掉排期作业的闸门，数据与角色授权保留。
- 重新开通：平台端重新开通，数据原样可用（2.5），不需要补录。
- 停用期间的备份照常包含科研的数据；恢复演练已核对恢复点之前写入的科研项目随库恢复（2.4）。

### 3.4 约束

[ADR 0009](../adr/0009-research-enrollment-ownership.md)：升级与回退都必须保留 legacy 视图和基表上的研究归属列；一旦写入研究数据，不能直接回退到不认识研究归属的旧版本（旧版本会把研究数据当成普通数据）。回滚手册与发布批次在 RS-37。

## 4. 仍靠结构保证或没有实测的部分

1. **真实云环境的恢复**：演练用的是本地 MySQL 上的快照库，RDS 时间点恢复由运维按 runbook 执行。
2. **旧客户端**：仓库没有接口版本机制。旧前端包对新后端的兼容靠两点——旧入口只经 legacy 视图读到普通数据（`check_legacy_view_usage.py` 在 CI 拦截直接查基表），科研之前的接口契约没有改动（原流程回归类继续通过，见回归矩阵第 4 节）。没有拿旧的前端构建产物对新后端实测；菜单由后端下发，旧包收到「科研项目」菜单时没有对应路由，会落到 404 页。发布时是否要求用户刷新页面，在 RS-37 的发布手册里定。
3. **升级批次**：`TenantUpgradeBatchService` 的失败与重试只有单测（`TenantUpgradeBatchServiceTest`），没有连库的演练；它与应用启动走的是同一个迁移入口。
4. **排期作业的闸门**：场景里直接断言闸门的取值（`openForJob`）并在关闭状态下跑了一次作业；作业体「读到闸门关闭就返回」这行调用本身没有单独的用例。
5. **备份恢复的模拟**：本地演练用 `mysqldump` 的逻辑拷贝模拟快照与恢复，不是 RDS 的物理备份。

## 5. 执行记录

| 日期 | 环境 | 内容 | 结果 |
| --- | --- | --- | --- |
| 2026-12-07 | 本地，与 CI 同口径的 MySQL 与 Redis | 后端全量按字母序、逆字母序各跑一遍（495 个测试类、3649 个用例），含 `ResearchUpgradeRecoveryMySqlIT` 4 个用例与 `PlatformTenantModuleMySqlIT` 场景链 20 个场景 | 通过 |
| CI | CI（Docker 环境） | 同上，另加 `check_restore_script.py --drill`（视图与科研项目行） | 见开发计划 RS-18 行登记的 PR |
