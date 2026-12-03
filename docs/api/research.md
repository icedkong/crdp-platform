# RS-02 医院端科研契约

状态：RS-03 已实现 POST /projects、平台模块目录和按院开通。RS-04 已实现项目列表、详情和成员查询、添加及移除。RS-05 已实现方案草稿、发布和版本列表；RS-06 已实现研究入组、分页历史及退出。前缀为 `/api/hospital/research`，租户仅取令牌，模块码为 `research`。开通项目与指派首位负责人的事务须同时成功。负责人是显式项目成员；项目关系、操作权限和患者范围分别校验。租户管理员创建项目无需也不会因该操作自动取得成员身份。以下权限码随相应实现 PR 通过迁移登记。

## 管理与成员

表中类型均由 `@crdp/api` 导出。响应统一包裹 ApiResponse。分页使用 pageNo、pageSize（默认 1、20）和 PageView。项目列表项仅含项目元数据，无参与人数或患者摘要。

| 方法与路径 | 请求 → data | 权限和范围 |
| --- | --- | --- |
| POST /projects | ResearchProjectCreate → ResearchProjectView | research:project:create，仅本院租户管理员。校验负责人为本院有效用户，编码院内唯一 |
| GET /projects | 分页、可选 keyword → PageView<ResearchProjectView> | research:project:view，按当前成员关系筛选；关键字过滤在计数前完成 |
| GET /projects/{p} | → ResearchProjectView | research:project:view，限本项目成员 |
| GET /projects/{p}/members | 分页 → PageView<ResearchMemberView> | research:member:manage，限本项目负责人 |
| PUT /projects/{p}/members/{userId} | ResearchVersionCheck → ResearchProjectView | research:member:manage，负责人添加本院有效普通成员，成员变更递增项目 version |
| DELETE /projects/{p}/members/{userId}?baseVersion=… | → ResearchProjectView | 同上，移除普通成员。通用移除接口不得移除负责人；成员权限不能超出其院内角色和数据范围 |

项目和成员分页每页最多 100 条。相同版本下重复添加已有普通成员或移除缺席成员返回当前项目版本。尝试通过普通成员接口变更负责人返回 40901。项目列表与成员列表写 BATCH_QUERY 审计，仅记录授权结果数量。

成员变更在事务内校验项目版本和负责人身份，提交时刷新受影响用户的授权状态，记录操作者、项目和操作类型。普通成员有功能权限码时，仍不能通过其他项目的标识操作其成员。平台账号不直接访问医院接口。

## 研究方案与入组

| 方法与路径 | 请求 → data | 权限和校验 |
| --- | --- | --- |
| GET /projects/{p}/protocols | 分页 → PageView<ResearchProtocolView> | research:protocol:view，成员可选已发布版本；管理者可查看草稿 |
| GET /projects/{p}/protocols/options | → ResearchProtocolOptions | research:protocol:edit，限本项目负责人；返回已发布计划版本、对应节点和已发布基线及随访表单版本 |
| GET /projects/{p}/protocols/{id}/preview | → ResearchProtocolPreview | research:protocol:view，与方案列表使用相同的项目和草稿可见规则；返回方案、原计划版本与节点 |
| POST /projects/{p}/protocols | ResearchProtocolDraft，baseVersion=0 → ResearchProtocolView | research:protocol:edit，负责人建立独立草稿 |
| PUT /projects/{p}/protocols/{v} | ResearchProtocolDraft → ResearchProtocolView | 同上，仅编辑本项目草稿 |
| POST /projects/{p}/protocols/{v}/publish | ResearchVersionCheck → ResearchProtocolView | research:protocol:publish，负责人；每个 FORM 节点恰好一个已发布表单版本，提醒节点无绑定，基线已发布 |
| POST /projects/{p}/enrollments | ResearchEnrollmentCreate → ResearchEnrollmentView | research:enrollment:create，成员且患者在范围内；只引用本项目已发布方案 |
| GET /patients/{patientId}/enrollment-options | → ResearchEnrollmentOption[] | research:enrollment:create，仅返回获授权项目中可加入的已发布方案，当前有活动入组的项目从候选中排除 |
| GET /patients/{patientId}/enrollments | 分页 → PageView<ResearchEnrollmentView> | research:enrollment:view，校验患者范围后只返回获授权的入组，包含已退出历史 |
| POST /projects/{p}/enrollments/{e}/exit | ResearchVersionCheck → ResearchEnrollmentView | research:enrollment:exit，校验项目、患者和该次入组；退出后再加入生成新 ID |

草稿可暂存尚未配齐的节点。发布在同一事务中重新校验计划状态、基线和随访表单用途、指定的已发布表单版本及完整的采集节点集合。失败返回 40001 并保留原草稿。普通成员的列表和计数只包含已发布版本；负责人拥有编辑或发布权限时可同时查看草稿。列表按方案 id 倒序。

方案 id 指向一份独立草稿或不可变发布版本；version 是乐观锁。新版本另建草稿。成员操作或记录写入遇到 40900 时，仅在重新校验权限后展示当前版本并执行冲突交互。患者级读写继续使用原接口；新项目任务由服务端沿任务、入组、项目、患者关联加载表单。旧客户查询患者总览、报告、通知、导出或直接请求对象时同样执行项目过滤。省略研究上下文不会选取最早研究入组。模块关闭时旧入口不可暴露项目记录。

## 接口验收矩阵

| 前置与动作 | 期望 |
| --- | --- |
| 租户管理员建项并指派负责人，管理员本人未入组为成员 | 原子创建项目和负责人关系；管理员无权读取该项目的患者参与事实 |
| 负责人维护本项目的普通成员，两个窗口使用同一 baseVersion | 一次变更成功，过期写入 40900；刷新后的成员列表、版本及审计一致 |
| 有患者范围但无项目授权，或来自不同租户 | 患者范围内的研究列表为空或仅含授权项目；项目级单对象越范围返回 40400，无真实对象摘要 |
| 有项目授权但无患者数据范围 | 患者集合不返回相应患者；访问越范围患者单对象返回 40400 |
| 缺功能权限、研究模块关闭、输入字段无效 | 分别为 40300、40301、40001；不得通过错误细节透露研究参与信息 |
| 同一有效入组重复创建、已发布方案被编辑 | 分别为 40902、40901；重复提示也受项目与患者授权限制 |
| 移除成员后刷新旧页、访问旧通知、草稿、报告及下载链接 | 当前授权立即重验，丢弃客户端失效的研究视图和明文缓存；列表数量、标题、文件均不透露参与事实 |
| 平台租户视角、原医院客户端 | 沿用只读及脱敏限制；旧路径无法绕过项目授权；无研究数据的原医院保持原流程 |


### 入组兼容与状态

新入组同时校验项目成员、患者范围及发布版本。沿用已有计划准入规则：底层计划须处于 PUBLISHED，暂停或停用返回 40901；草稿与不属于该项目的方案返回 40400。已死亡或已终止随访患者不能新入组。普通计划、不同研究都可引用同一计划族。在同一项目并发入组时至多一条活动关系，重复返回 40902。

历史列表只计入当前用户可见的研究；已退出记录保留。退出仅结束该次研究入组的活动计划及其未完成任务，保留已完成任务、其他研究和患者主档。研究入组时同步创建到期任务，后续由独立的逐院作业排期和补跑。任务保存研究、研究入组、计划节点及表单版本。提醒节点的表单字段为空。起算日期更正在下一次研究排期时生效，按节点规则重排未开始的任务，保留已结束入组的任务历史。


### 研究基线与草稿（RS-08）

前缀为 `/api/hospital/research/patients/{patientId}/enrollments/{enrollmentId}/baseline`。每次请求同时校验入组与患者的匹配关系、项目成员和患者数据范围。越范围、非成员或归属不匹配均返回 40400。退出后授权成员可查历史，编辑与锁定操作返回 40901。

| 方法与路径 | 契约与权限 |
| --- | --- |
| GET 基线路径 | `research:baseline:view`。返回 ResearchBaselineView，包含 baseline（分类数据、进度及锁定）、schema（方案固定版本）和 active（入组是否在组） |
| PUT /sections/{category}/draft | `research:baseline:edit`。BaselineDraftPayload → BaselineDraftSavedView；仅合并本分类变更，null 清空字段 |
| PUT /sections/{category} | `research:baseline:edit`。BaselineSectionSavePayload → BaselineSectionSaveResult；本分类按模板校验，其他分类的值参与关联规则。正式保存清除草稿标志并写字段历史 |
| PUT /lock | `research:baseline:lock`。BaselineLockPayload → BaselineLockInfo；解锁须提供不超过 255 字的原因 |

项目基线只采集模板中的非敏感 JSON 字段。身份资料由患者主档维护。分节版本冲突返回 40900 及现有基线冲突结构，锁定后写入返回 40901。首次写入携带 baseVersion=0。各次入组拥有各自的锁及草稿，包括患者退出后再次加入同一项目的情况。


### 研究随访任务与记录（RS-09）

前缀为 `/api/hospital/research/patients/{patientId}/enrollments/{enrollmentId}`。所有入口校验当前项目成员、患者数据范围与路径中的入组归属。跨入组任务或记录返回 40400。退出后只保留授权读取，编辑返回 40901。

| 方法与路径 | 权限与返回 |
| --- | --- |
| GET /tasks | `research:record:view`。返回本入组任务分页，含节点编号及名称、计划日期、窗口、任务状态及固定表单版本 |
| POST /tasks/temporary | `research:task:create`。提交 nodeId、planDate 和可选 windowDays（默认 7，范围 0～365）。沿用该入组方案的节点类型与表单版本，临时次数使用负序号 |
| POST /tasks/{id}/record | `research:record:edit`。采集任务打开或恢复同一条草稿，返回 ResearchRecordView |
| GET /records | `research:record:view`。返回本入组记录分页 |
| GET /records/backfill-candidates | `research:record:edit`。提交 nodeId 和 visitDate，仅返回本入组同节点、同表单版本、窗口内且未关联记录的常规任务 |
| POST /records/backfill | `research:record:edit`。提交 nodeId、visitDate 和可选 taskId。省略 taskId 创建独立补录草稿，显式提供时校验归属、版本和窗口 |
| GET /records/{id} | `research:record:view`。返回记录、实际保存的表单版本、研究字段数据、项目名称和当前入组是否有效 |
| GET /records/{id}/previous | `research:record:view`。按患者、项目、同表单及访视日期查上一份已提交记录，无结果时 data 为 null |
| PUT /records/{id}/draft | `research:record:edit`。提交 baseVersion、changes 和可选 overwrite，按变更键暂存，null 清空；返回 version 与 savedAt |
| POST /records/{id}/submit | `research:record:edit`。提交 baseVersion、data 和实际 visitDate，补录沿用创建时日期。提交与关联任务完成同事务，原请求重试返回已保存记录 |

草稿写入使用固定版本的键、类型与硬校验。提交校验后清理隐藏字段，写字段历史和审计。过期版本返回 40900 及冲突字段，任务或记录状态不允许时返回 40901。研究录入字段沿用非敏感 JSON 字段口径。计划内任务提交推进本入组的实际访视日期，临时任务使用独立次数。研究通知和报表入口按各自开发任务接入。


### 研究报告归档、映射与文件授权（RS-10）

前缀为 `/api/hospital/research/patients/{patientId}/enrollments/{enrollmentId}/records/{recordId}`。报告与附件始终归档到路径指向的整条随访记录。服务端核验当前项目成员、患者范围和记录归属。退出后仅允许授权读取。各次入组及各条记录的附件不能混用。

| 方法与路径 | 权限及行为 |
| --- | --- |
| GET /reports | `research:report:view`。分页返回报告元数据（含上传人显示名 creatorName、上传时间 createdAt）、附件 ID（fileIds）与附件信息（files：fileId、format、name，供预览与下载；RS-16） |
| POST /files | `research:report:upload`。multipart file 上传，沿用真实类型、限额及扫描检查，文件绑定该记录与上传人 |
| POST /reports | `research:report:upload`。沿用报告类型、名称、日期、指标及附件契约。位置由路径确定，提交 locations 时每项必须与该记录及固定版本一致 |
| GET /reports/{id}/mapping/preview | `research:report:map`。按配置计算对该记录固定表单版本的写入候选 |
| POST /reports/{id}/mapping/confirm | `research:report:map`。沿用 mappingId、targetVersion 与 fieldKeys，仅写入该记录的草稿；提交后只读。记录字段来源为报告单 |
| POST /upload-tokens | `research:report:upload`。签发绑定该记录和签发会话的二维码 |
| GET /api/hospital/research/upload-tokens/{token} | `research:report:upload`。签发会话查询进度和归档结果 |

H5 沿用 `/api/h5/upload/{token}` 系列接口。研究二维码信息的 fixedLocation 为 true，手机仅显示绑定的位置。上下文、页面信息、上传和提交均复核授权。提交成功后令牌消费，重复请求不得重复归档。原件下载仍要求 `followup:scan:download`，研究附件还要求 `research:report:view`。研究下载短链返回 sessionRequired=true，取流须携带签发会话，读取对象前后均复核授权。预览沿用签发会话、扫描状态和服务器水印路径，项目撤权后已签发的预览和原件短链也不可兑换。

### 研究导入、联系记录与前次对比（RS-11）

导入前缀为 `/api/hospital/research/projects/{projectId}/imports`。所有入口需要 `research:import:manage`、已开启的研究模块，以及有效项目成员身份；不随普通历史数据导入的开关 `wide_import`（RS-16a 解绑：两者是不同的功能，科研导入由研究模块开关与权限码控制）。查询和操作作业需要当前操作者是创建者，且各有效行的患者仍在本人数据范围内。越范围的目标作业返回 40400。

| 方法与路径 | 请求和返回 |
| --- | --- |
| GET /template | 传 patientId、enrollmentId、nodeId、visitDate。按目标入组锁定的模板生成空白 XLSX |
| POST / | multipart 字段 file。暂存并逐行预检，返回作业状态和问题 |
| GET /{jobId} | 读取作业状态和预检问题 |
| GET / | 分页查看本人在本项目创建的作业（id 倒序）；各有效行的患者已不在本人数据范围内的作业不返回，与单个作业的查询同口径（RS-16） |
| POST /{jobId}/retry | multipart 字段 file，查询参数 baseVersion。使用新工作簿替换待提交数据并重新预检 |
| POST /{jobId}/confirm | JSON {baseVersion}。在同一事务中复核目标并写入全部随访记录 |
| POST /{jobId}/rollback | JSON {baseVersion}。整批撤回该作业创建的随访记录 |

工作簿只有一个工作表，前四列为 `patientId`、`enrollmentId`、`nodeId`、`visitDate`。ID 和 ISO 日期建议以文本填写，避免 Excel 修改长 ID 或日期格式。其余列使用表单字段编码，展示名称相同的字段仍按各行固定版本映射。每行只接收目标研究表单中的非敏感 JSON 字段。工作簿最多 5000 行数据和 1024 列。

作业返回 id、status、version、total、issues 和创建时间 createdAt（北京时间，带时区）。状态为 INVALID、READY、COMMITTED、ROLLED_BACK。issues 只含行号 rowNo 和原因 code，例如 INVALID_ID_OR_DATE、TARGET_UNAVAILABLE、FIELD_NOT_IN_TEMPLATE、FIELD_VALIDATION。随访记录按独立补录写入，字段历史记为导入。确认失败后可重试，原版本重复确认或撤回返回已有结果。版本冲突返回 40900。存在预检问题、记录已修改、已有有效报告或附件、或者目标入组已结束时，对应提交或整批撤回返回 40901。

联系和对比前缀为 `/api/hospital/research/patients/{patientId}/enrollments/{enrollmentId}`，读取需当前项目成员身份及患者范围。联系写入还要求入组处于 ACTIVE。

| 方法与路径 | 权限与行为 |
| --- | --- |
| GET /contacts | `research:contact:view`。分页读取本次入组的沟通记录 |
| POST /contacts | `research:contact:edit`。提交 method、result 和可选 taskId、contactTime、nextContactTime、note |
| PUT /contacts/{contactId} | `research:contact:edit`。填写完整联系内容及 baseVersion |
| DELETE /contacts/{contactId} | `research:contact:edit`。查询参数 baseVersion，软删除 |
| GET /records/{recordId}/comparison | `research:record:view`。返回当前模板字段可用的 rules 和同一研究前次访视的 previous，空值时为 null |

联系记录可关联本次入组任务，时间带时区，省略 contactTime 时新建采用当前时间，更新保留原时间。联系记录与患者主档联系人独立维护，联系结果仅记录本次沟通。对比仅返回启用规则所引用的研究表单字段值，其他项目和患者级基线均不参与取值。

### 研究待办、通知与跳转（RS-12）

| 方法与路径 | 权限与行为 |
| --- | --- |
| GET /api/hospital/research/projects/{projectId}/dashboard/tasks | `research:record:view`。分页返回该项目处于在组状态且仍待处理的任务，先按患者数据范围过滤再计数。无项目成员权限返回 40400 |
| GET /api/hospital/research/tasks/{taskId} | `research:record:view`。返回当前用户可访问的研究任务及 patientId、enrollmentId。越项目或患者范围、目标不存在返回 40400 |

待办和跳转需要随访、研究模块均已开通。任务 ID、患者 ID 和入组 ID 返回字符串。待办按窗口结束日、任务 ID 排序。研究站内信沿用收件箱接口，研究任务落点使用 `{type: "RESEARCH_TASK", id}`，先调用任务定位接口，再进入本次研究入组任务。

研究任务正常开启、临时任务创建和任务逾期写入租户 outbox。调度逐租户运行，补录任务不触发通知。重排后已恢复待随访的任务不会继续发送旧逾期提醒。投递前通过源任务重读当前负责人、患者病区和研究归属，接收人须为启用用户、当前项目成员且在患者数据范围内。撤权后，已有通知及其标题从列表、分页总数和未读计数消失，标记已读和旧链接按不存在处理。发送记录查询与重试执行同等的查询者授权检查。

短信汇总在发送时再次逐任务校验接收人，未获授权的研究行从统计中排除并标记跳过。短信包含合计数字。持久化的每日汇总站内信只统计普通待办。研究站内信按任务保存，可在后续读取时单独检查授权。

### 研究统计与导出（RS-13）

下列路径以 `/api/hospital/research/projects/{projectId}/statistics` 为前缀。所有入口只接受医院账号，并校验当前项目成员身份与患者数据范围。研究和随访模块均须开通。无项目授权返回 40400，患者范围为空时返回零计数或空列表。

| 方法与路径 | 权限与行为 |
| --- | --- |
| GET / | `research:stats:view`。返回 patients、enrollments、visits 三项指标 |
| GET /filters | `research:stats:view`。仅返回可见入组对应的方案、病区和责任医生选项 |
| GET /doctor-workload | `research:stats:view`。按患者当前责任医生分组返回同样的三项指标 |
| GET /drill | `research:stats:view`。传 metric（PATIENTS、ENROLLMENTS 或 VISITS），返回对应明细分页与总数；明细行带患者姓名与病案号（按接收人字段策略脱敏，与患者列表同口径）及病区、责任医生、方案标签（RS-16） |
| POST /exports | `research:stats:export`，二次认证。JSON 包含 metric、可选筛选和 reason，固化已授权的导出行 |
| GET /exports | `research:stats:export`。分页查看仍有权访问的本人导出作业 |
| GET /exports/{jobId} | `research:stats:export`。读取本人作业状态 |
| GET /exports/{jobId}/download | `research:stats:export`，二次认证。仅申请人可下载授权仍覆盖完整文件的 READY 作业 |
| GET /export-approvals | `research:export:approve`。分页查看当前有权审批的待审批作业 |
| POST /export-approvals/{jobId}/approve 或 /reject | `research:export:approve`。可传 comment，申请人不能自审 |

汇总、责任医生分组、钻取和导出支持相同的可选筛选 protocolId、wardId、doctorId。doctorId=0 表示未分配责任医生。钻取和作业列表采用 pageNo、pageSize 分页。患者数在选择范围内按患者主档去重。入组次数含已退出的历史入组，重新加入增加一次。完成访视数按已提交、已登记实际日期且未删除的研究随访记录计数，包含已提交补录。提醒任务确认、草稿及已撤回记录不计入访视。

导出权限 `research:stats:export` 是敏感权限（平台库 V124）：默认不在可分配范围、也不授给任何角色，须平台端按租户放开（原因必填）后再授予角色；未放开时导出接口返回 40300。取得该权限的租户管理员可直接进入异步生成，其他申请由具备审批权限及完整数据范围的项目成员处理。作业状态为 PENDING_APPROVAL、GENERATING、READY、REJECTED、FAILED。作业视图带申请人账号 applicantName、申请时固化的筛选 filter；已驳回的作业带审批意见 approveComment（RS-16）。生成时复核申请人权限和申请快照中的每一行。下载再次复核项目成员、申请人和整个文件的数据范围。生成后 24 小时内可下载，文件按带水印的 UTF-8 CSV 交付，单次最多 10000 行。访视明细保留表单编码、固定表单版本、非敏感字段编码、单位及原始选项编码。可解析的选项显示名按生成时模板关联的字典提供。
