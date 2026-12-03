package com.crdp.followup.task.app;

import com.crdp.followup.plan.domain.PlanDateCalculator;
import com.crdp.followup.plan.infra.mapper.PlanMapper;
import com.crdp.followup.task.domain.TaskCreationPlanner;
import com.crdp.followup.task.domain.TaskCreationPlanner.NodeDef;
import com.crdp.followup.task.domain.TaskCreationPlanner.PlanResult;
import com.crdp.followup.task.domain.TaskCreationPlanner.PlannedTask;
import com.crdp.followup.task.infra.mapper.FollowupTaskInsertRow;
import com.crdp.followup.task.infra.mapper.FollowupTaskMapper;
import com.crdp.framework.audit.AuditEntry;
import com.crdp.framework.audit.AuditLogger;
import com.crdp.framework.audit.AuditResult;
import com.crdp.framework.job.JobScheduler;
import com.crdp.framework.job.TenantJobResult;
import com.crdp.framework.outbox.OutboxPublisher;
import com.crdp.framework.tenant.TenantContext;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 每日 00:10 的任务按需创建作业体（E14-T04 / A-FU-001、C-FU-004、A-NFR-006、C-NFR-007；验收：任务在提醒开始日与 窗口开始日较早一天创建）、
 * 入组即建入口（E14-T05 / Q44，验收：已结束窗口照常建任务并标补录）与恢复补偿入口（E14-T06 / A 的 Q32、A-FU-008）。
 *
 * <p>结构（tech-plan §8「每日调度」流程图；E15-T01 起创建循环后并做逾期刷新）：
 *
 * <ul>
 *   <li>扇出、执行记录与补跑区间（上次成功日 + 1 至逻辑日）由 E02-T06 的 {@link JobScheduler} 承担（job_tenant_run， jobCode =
 *       {@value #JOB_CODE}）；单租户失败不影响其他租户；
 *   <li>followup 模块未开通的租户跳过（OQ-46②：E14 起模块作业按 openedModules 扇出过滤）；
 *   <li>每逻辑日遍历「已启动」入组（暂停 / 移除的不建，恢复补偿由 {@link #initializeForResumedEnrollment} 在恢复当天同步补建； 计划 PAUSED
 *       不建、被顶替 DISABLED 版本在组沿用继续建，OQ-76①；患者死亡 / 终止不再建，A-FU-007）， 用 {@link TaskCreationPlanner} 排期，
 *       逐次创建 PENDING 任务——幂等由 uk（入组 + 节点 + 第 N 次）保证，重复执行与停机补跑重放不重复创建；
 *   <li>停用补偿（E14-T06 / PLT-TEN-017、tech-plan §8）：补跑时窗口已在本次运行目标逻辑日前结束、 又未被按时创建的次数（租户停用 /
 *       作业未执行期间本应执行）补建为「停用期间未执行」（DISABLED_SKIPPED + SKIPPED_SUSPENDED）， 不发通知，由人工选择补做或关闭；
 *   <li>逾期刷新（E15-T01 / A-FU-010，tech-plan §8 步骤 W「刷新状态：逾期」）：创建循环结束后按本次运行目标逻辑日调 {@link
 *       FollowupTaskStatusService#refreshOverdue}——窗口结束日次日仍未完成（待随访 / 进行中，补录豁免）的任务置 OVERDUE 并写
 *       TASK_OVERDUE 事件（通知规则引擎 E09-T04 消费）；
 *   <li>新建任务写 {@code TaskOpened} 事件到租户库 outbox（消费方随 E15 通知落地，无人订阅保持 PENDING，OQ-60③）；
 *   <li>刷新入组的下次计划日期 / 开启日缓存（fu_enrollment.next_plan_date / next_open_date，V46 预留）；
 *   <li>滚动循环节点（basis = LAST_VISIT，E21-T07 / C-FU-006）：排期基准 = max（上次实际随访日期快照
 *       fu_enrollment.last_visit_date，该节点已排最新一次计划日期）+ 节点偏移——ERI 期随访每 1–3 个月（默认 1 个月）从 eri_since
 *       那次随访起循环，更换器械后入组结束、循环随之结束；常规随访同理按上次随访滚动，无随访时首次回落起算日期且与固定节点计划日重合时抑制（OQ-139②）；
 *   <li>医生指定下次随访日期（E21-T08 / C-FU-005，OQ-141）：fu_enrollment.doctor_next_date（E21-T06 随记录提交登记）
 *       作为「下一次任务」的计划日期，窗口按目标节点的宽度围绕该日期展开、开启日照常创建；优先级 医生指定 → ERI 期循环 → 计划默认， 只影响紧接着的下一次——任务创建或既有
 *       PENDING 任务重排后清理已用值（OQ-138③），滚动循环随后从医生日期起继续； 目标次数已按默认日期建过时重排而非跳过（非 PENDING /
 *       已联系或上下文变化时冲突，原指令保留）。
 * </ul>
 *
 * <p>{@link #initializeForNewEnrollment}（E14-T05）：入组当天同步创建补录（BACKFILL）与当期（NORMAL）任务，
 * 与入组同一事务（建不出来就整个入组回滚，不留「在组无任务」的半状态）；补录任务<b>不写</b> {@code TaskOpened} 事件（不进即将逾期 / 已逾期 / 失访候选通知，A
 * 规格第 5 章；状态流转侧 E15-T01 按 create_type 同样豁免）。
 *
 * <p>单条入组失败只记 WARN 并继续（起算日期不可解析等配置问题不应拖垮整院当日调度）； 全租户汇总创建数写一条 OPERATION 审计（任务行本身即业务记录，不逐条写审计）。负责人解析按
 * A-FU-009 回落链： 责任医生 → 病区默认负责人 （OQ-60）→ NULL 进病区待认领池。
 */
@Service
public class FollowupTaskCreationService {

    /** job_tenant_run 作业编码（按日幂等键成分）。 */
    static final String JOB_CODE = "fu-task-create";

    /** 任务开启 outbox 事件类型（E15 通知规则引擎消费，OQ-60②）。 */
    static final String EVENT_TASK_OPENED = "TaskOpened";

    /** 任务状态：停用 / 暂停期间未执行（PLT-TEN-017、A 的 Q32；补做或关闭的流转随 E15-T01）。 */
    static final String STATUS_SKIPPED_SUSPENDED = "SKIPPED_SUSPENDED";

    /** 入组即建结果（E14-T05）：补录（已结束窗口）与当期（窗口已开启未结束）任务数，供入组审计并入。 */
    public record EnrollmentInitSummary(int backfill, int normal) {}

    /** 恢复补偿结果（E14-T06）：「暂停期间未执行」与当期（窗口未结束）任务数，供恢复审计并入。 */
    public record ResumeInitSummary(int pausedSkipped, int normal) {}

    private static final Logger log = LoggerFactory.getLogger(FollowupTaskCreationService.class);

    private final JobScheduler jobScheduler;
    private final FollowupTaskMapper taskMapper;
    private final PlanMapper planMapper;
    private final OutboxPublisher outbox;
    private final AuditLogger audit;
    private final JdbcTemplate jdbc;
    private final FollowupTaskStatusService statusService;
    private final com.crdp.followup.plan.app.CurrentDeviceScheduleService schedule;

    public FollowupTaskCreationService(
            JobScheduler jobScheduler,
            FollowupTaskMapper taskMapper,
            PlanMapper planMapper,
            OutboxPublisher outbox,
            AuditLogger audit,
            JdbcTemplate jdbc,
            FollowupTaskStatusService statusService,
            com.crdp.followup.plan.app.CurrentDeviceScheduleService schedule) {
        this.schedule = schedule;
        this.jobScheduler = jobScheduler;
        this.taskMapper = taskMapper;
        this.planMapper = planMapper;
        this.outbox = outbox;
        this.audit = audit;
        this.jdbc = jdbc;
        this.statusService = statusService;
    }

    // ---------------------------------------------------------------- 作业入口（定时注册在 crdp-server）

    /** 对全部启用 / 试用 / 宽限期租户执行到逻辑日（含补跑：每租户从上次成功日 + 1 逐日推进到逻辑日）。 单租户失败不影响其他租户（框架保证）。 */
    public List<TenantJobResult> runForDate(LocalDate logicalDate) {
        List<TenantJobResult> results =
                jobScheduler.runForEachTenant(JOB_CODE, logicalDate, this::runForCurrentTenant);
        long failed = results.stream().filter(result -> !result.success()).count();
        if (failed > 0) {
            log.warn("任务创建作业有失败租户 count={} 详情={}", failed, results);
        }
        return results;
    }

    /** 租户上下文内的作业体：模块闸门 → 补跑区间逐日创建 → 汇总审计。 */
    private void runForCurrentTenant(LocalDate logicalDate) {
        TenantContext.State tenant = TenantContext.require();
        if (!followupModuleOpen(tenant.tenantId())) {
            log.info("followup 模块未开通，本租户跳过任务创建 tenant={}", tenant.tenantCode());
            return;
        }
        // job_tenant_run 属租户库（ADR 0003），lastSuccessDate 须在租户上下文里读；当天已写 RUNNING 不影响取上次成功日
        LocalDate from =
                jobScheduler
                        .lastSuccessDate(JOB_CODE)
                        .map(lastSuccess -> lastSuccess.plusDays(1))
                        .orElse(logicalDate);
        int created = 0;
        for (LocalDate date = from; !date.isAfter(logicalDate); date = date.plusDays(1)) {
            created += createForDate(date);
        }
        // 逾期刷新（E15-T01 / A-FU-010，tech-plan §8 步骤 W）：按本次运行目标逻辑日一次刷完（补跑逐日推进后统一按最终日判定，
        // 晚标记同样只发一次 TASK_OVERDUE 事件——状态守卫幂等）
        int overdueMarked = statusService.refreshOverdue(logicalDate);
        // 失访候选刷新（E15-T05 / A-FU-012，tech-plan §8 步骤 W「刷新状态：逾期 · 失访候选 · 跟进任务 · 统计事实表」）：
        // 窗口内不同日期连续 N 次「未联系到 / 号码错误」且窗口已结束 → 失访候选 + LOST_CANDIDATE 事件（状态守卫幂等）
        int lostMarked = statusService.refreshLostCandidates(logicalDate);
        log.info(
                "任务创建完成 tenant={} from={} to={} created={} overdueMarked={} lostMarked={}",
                tenant.tenantCode(),
                from,
                logicalDate,
                created,
                overdueMarked,
                lostMarked);
        if (created > 0) {
            audit.append(
                    AuditEntry.operation("followup", "TASK_CREATE")
                            .objectType("TASK")
                            .description(
                                    "每日调度按需创建随访任务 "
                                            + created
                                            + " 条（补跑区间 "
                                            + from
                                            + " 至 "
                                            + logicalDate
                                            + "，自动）")
                            .afterJson("{\"created\":" + created + ",\"from\":\"" + from + "\"}")
                            .result(AuditResult.SUCCESS)
                            .build());
        }
    }

    /** 一个逻辑日：遍历可调入组，单条失败记 WARN 继续（返回新建数）。 停用补偿按本逻辑日判定「窗口在本次运行时点已结束」（E14-T06；S6 起不用整次运行的目标日）。 */
    private int createForDate(LocalDate logicalDate) {
        int created = 0;
        for (FollowupTaskMapper.EnrollmentRow enrollment :
                taskMapper.findSchedulableEnrollments()) {
            try {
                created += processEnrollment(enrollment, logicalDate);
            } catch (RuntimeException ex) {
                log.warn(
                        "入组任务创建失败，跳过该入组继续 enrollment={} plan={} 原因={}",
                        enrollment.id(),
                        enrollment.planId(),
                        ex.getMessage());
            }
        }
        return created;
    }

    // ---------------------------------------------------------------- 单入组处理

    /** 每日调度口径（入组前已过窗口不建，OQ-78③）；返回新建任务数（含停用补偿，E14-T06）。 */
    private int processEnrollment(
            FollowupTaskMapper.EnrollmentRow enrollment, LocalDate logicalDate) {
        CreationCounts counts = initializeInternal(enrollment, logicalDate, null, false);
        return counts.total();
    }

    // ---------------------------------------------------------------- 入组即建（E14-T05 / Q44）

    /**
     * 入组当天同步创建任务（与入组同一事务，由 {@code PlanEnrollmentService.enroll} 调用）：
     *
     * <ul>
     *   <li>窗口在入组日前已结束的次数：按节点 passed_window_action 补建为「补录」任务（create_type = BACKFILL， Q44）或跳过（SKIP /
     *       未配置，医院 C 的 Q14）；补录任务不写 TaskOpened 事件（不发通知）；
     *   <li>窗口已开启未结束的次数：当天正常创建（NORMAL）并写 TaskOpened（A 规格第 5 章「窗口已开启未结束的节点当天正常创建」）；
     *   <li>未来次数不预生成，只刷新下次计划日期 / 开启日缓存；起算日期快照为空时解析并回填（与每日调度同口径）。
     * </ul>
     *
     * <p>历史导入（E18）不走本入口（导入按自身规则生成历史记录，不建补录任务）。任务创建失败直接抛出：整个入组回滚，
     * 避免留下「在组但缺补录任务」的半状态（每日调度不补入组前已过窗口，OQ-78③）。
     */
    public EnrollmentInitSummary initializeForNewEnrollment(
            long enrollmentId, long patientId, long planId, String mode) {
        LocalDate today = PlanDateCalculator.businessToday(Instant.now());
        CreationCounts counts =
                initializeInternal(
                        new FollowupTaskMapper.EnrollmentRow(
                                enrollmentId,
                                patientId,
                                planId,
                                null,
                                mode,
                                today,
                                null,
                                null,
                                null),
                        today,
                        null,
                        true);
        return new EnrollmentInitSummary(counts.backfill(), counts.normal());
    }

    // ---------------------------------------------------------------- 恢复补偿（E14-T06 / A 的
    // Q32、A-FU-008）

    /**
     * 恢复当天同步创建任务（与恢复同一事务，由 {@code PlanEnrollmentService.resume} 调用）：
     *
     * <ul>
     *   <li>暂停区间 [pausedFrom, 今天] 内本应开启且窗口已结束的次数：补建为「暂停期间未执行」（create_type = PAUSED_SKIPPED、状态
     *       SKIPPED_SUSPENDED，由医生选择补做或关闭，Q32），不写 TaskOpened 事件；
     *   <li>窗口已开启未结束的次数：当天正常创建（NORMAL，「恢复后剩余子计划重新开启」）并照常写 TaskOpened；
     *   <li>未来次数不预生成，只刷新下次计划日期 / 开启日缓存；开启日早于暂停起始且窗口已结束的次数按停用补偿口径 （DISABLED_SKIPPED）兜底，不属本次暂停。
     * </ul>
     *
     * <p>幂等由 uk（入组 + 节点 + 第 N 次）保证：恢复补偿与之后的每日调度重放不重复创建。
     */
    public ResumeInitSummary initializeForResumedEnrollment(
            long enrollmentId, long patientId, long planId, String mode, LocalDate pausedFrom) {
        LocalDate today = PlanDateCalculator.businessToday(Instant.now());
        FollowupTaskMapper.EnrollmentRow row =
                new FollowupTaskMapper.EnrollmentRow(
                        enrollmentId,
                        patientId,
                        planId,
                        null,
                        mode,
                        today,
                        pausedFrom,
                        today,
                        null);
        CreationCounts counts = initializeInternal(row, today, pausedFrom, false);
        return new ResumeInitSummary(counts.skipped(), counts.normal());
    }

    /**
     * 单入组的排期与建任务（各同步入口与每日调度共用；停用补偿按 logicalDate 判定——补跑逐日推进时即「正在补的那个逻辑日」，S6； atEnrollment =
     * 入组即建口径；resumePausedFrom 非空 = 恢复补偿口径）。
     */
    private CreationCounts initializeInternal(
            FollowupTaskMapper.EnrollmentRow enrollment,
            LocalDate logicalDate,
            LocalDate resumePausedFrom,
            boolean atEnrollment) {
        return schedule.inEnrollmentTransaction(
                enrollment.id(),
                enrollment.patientId(),
                () -> initializeLocked(enrollment, logicalDate, resumePausedFrom, atEnrollment));
    }

    private CreationCounts initializeLocked(
            FollowupTaskMapper.EnrollmentRow enrollment,
            LocalDate logicalDate,
            LocalDate resumePausedFrom,
            boolean atEnrollment) {
        // 每次排期前校正派生事实，旧单调快照也能在部署后自然修正，不猜测历史日期。
        schedule.refresh(enrollment.patientId());
        enrollment = schedule.currentEnrollment(enrollment);
        if (enrollment == null) return new CreationCounts(0, 0, 0);
        LocalDate startDate =
                enrollment.startDate() != null
                        ? enrollment.startDate()
                        : resolveAndBackfillStartDate(enrollment);
        if (startDate == null) {
            log.debug(
                    "起算日期不可解析（CUSTOM 未定义、字段值为空或 IMPLANT_DATE 无在用器械），入组暂不建任务 enrollment={}",
                    enrollment.id());
            return new CreationCounts(0, 0, 0);
        }
        PlanMapper.PlanRow plan = planMapper.findById(enrollment.planId());
        List<PlanMapper.NodeRow> rows =
                plan == null ? List.of() : planMapper.findNodesByPlanId(enrollment.planId());
        if (rows.isEmpty()) {
            return new CreationCounts(0, 0, 0); // 已发布计划必有节点（发布前置），防御跳过
        }
        LocalDate planEnd =
                "YEARS".equals(plan.cycleType()) && plan.cycleYears() != null
                        ? startDate.plusYears(plan.cycleYears())
                        : null;
        List<TaskCreationPlanner.NodeDef> defs = nodeDefs(rows);
        TaskCreationPlanner.LoopBasis loopBasis = loopBasisOf(enrollment.id(), defs);
        PlanResult result;
        if (resumePausedFrom != null) {
            result =
                    TaskCreationPlanner.planForResume(
                            defs,
                            enrollment.mode(),
                            startDate,
                            logicalDate,
                            resumePausedFrom,
                            planEnd,
                            loopBasis,
                            null);
        } else if (atEnrollment) {
            result =
                    TaskCreationPlanner.planForEnrollment(
                            defs, enrollment.mode(), startDate, logicalDate, planEnd, loopBasis);
        } else {
            result =
                    TaskCreationPlanner.plan(
                            defs,
                            enrollment.mode(),
                            startDate,
                            logicalDate,
                            enrollment.enrolledOn(),
                            planEnd,
                            loopBasis,
                            null);
        }
        result = schedule.apply(enrollment.id(), result, defs, logicalDate, true);
        return createPlannedTasks(enrollment, result, rows, logicalDate);
    }

    /**
     * 滚动循环（basis = LAST_VISIT）节点的排期输入（E21-T07 / C-FU-006）：入组的上次实际随访日期快照 + 各滚动节点 已排任务的推进状态（下次次数 =
     * 已排最大次数 + 1、最新一次计划日期——错过未执行的次数同样按周期前移，OQ-140①）。 无滚动节点的计划（A / B）返回 {@link
     * TaskCreationPlanner.LoopBasis#none()}，不产生额外查询。
     */
    private TaskCreationPlanner.LoopBasis loopBasisOf(
            long enrollmentId, List<TaskCreationPlanner.NodeDef> defs) {
        List<Long> rollingNodeIds =
                defs.stream()
                        .filter(
                                node ->
                                        "NODE".equals(node.nodeType())
                                                && "LAST_VISIT".equalsIgnoreCase(node.basis()))
                        .map(TaskCreationPlanner.NodeDef::id)
                        .toList();
        if (rollingNodeIds.isEmpty()) {
            return TaskCreationPlanner.LoopBasis.none();
        }
        return loopBasis(
                taskMapper.findLastVisitDate(enrollmentId),
                taskMapper.findTaskOccurrences(enrollmentId),
                rollingNodeIds);
    }

    /**
     * 同上（纯装配，供 {@code StartDateRecalculationService} 的 next 缓存重算共用）：occurrenceRows 按次数升序，
     * 取每节点最后一行为「最新一次」。
     */
    public static TaskCreationPlanner.LoopBasis loopBasis(
            LocalDate lastVisitDate,
            List<FollowupTaskMapper.TaskOccurrenceRow> occurrenceRows,
            List<Long> rollingNodeIds) {
        Map<Long, TaskCreationPlanner.LoopBasis.NodeLoopState> states = new HashMap<>();
        for (FollowupTaskMapper.TaskOccurrenceRow row : occurrenceRows) {
            if (!rollingNodeIds.contains(row.nodeId())) {
                continue;
            }
            TaskCreationPlanner.LoopBasis.NodeLoopState previous = states.get(row.nodeId());
            if (previous == null || row.occurrence() >= previous.nextOccurrence()) {
                states.put(
                        row.nodeId(),
                        new TaskCreationPlanner.LoopBasis.NodeLoopState(
                                row.occurrence() + 1, row.planDate()));
            }
        }
        return new TaskCreationPlanner.LoopBasis(lastVisitDate, Map.copyOf(states));
    }

    /**
     * 按排期结果落任务行（各入口共用）：
     *
     * <ul>
     *   <li>幂等：已存在（重复执行 / 补跑重放）跳过；并发撞 uk 按已存在处理；
     *   <li>停用补偿改判（E14-T06 / PLT-TEN-017）：排期为 NORMAL 但窗口在<b>正在补的那个逻辑日</b>前已结束的次数
     *       ——本应在开启日创建而未创建（租户停用 / 作业未执行期间）——改建为「停用期间未执行」（DISABLED_SKIPPED +
     *       SKIPPED_SUSPENDED）；窗口结束日落在此前暂停区间内的归「暂停期间未执行」（PAUSED_SKIPPED）。 S6（M3
     *       审查）：改判按逐日推进的逻辑日，不用整次运行的目标日——停机跨过窗口结束日再补跑时，开启日当天的补建仍为 NORMAL， 窗口结束后由逾期刷新标
     *       OVERDUE（患者仍应被随访），不再误标「停用 / 暂停期间未执行」；
     *   <li>只有 NORMAL 写 TaskOpened 事件（补录 / 暂停期间未执行 / 停用期间未执行不进通知，A 规格第 5 章）。
     * </ul>
     */
    private CreationCounts createPlannedTasks(
            FollowupTaskMapper.EnrollmentRow enrollment,
            PlanResult result,
            List<PlanMapper.NodeRow> rows,
            LocalDate logicalDate) {
        FollowupTaskMapper.PatientOwnerRow owner =
                taskMapper.findOwnerContext(enrollment.patientId());
        Map<Long, PlanMapper.NodeRow> templates =
                rows.stream()
                        .collect(Collectors.toMap(PlanMapper.NodeRow::id, Function.identity()));
        int normal = 0;
        int backfill = 0;
        int skipped = 0;
        for (PlannedTask task : result.due()) {
            // 幂等：已存在（重复执行 / 补跑重放）直接跳过；并发撞 uk 由唯一键兜底转已存在。
            // 例外（E21-T08 / C-FU-005）：医生指定覆盖的目标次数已按默认日期建过（PENDING）时不跳过——
            // 按医生日期重排窗口（E14-T07 rescheduleTask 同款 PENDING 守卫）并清理登记，医生日期才算生效
            if (taskMapper.findTaskId(enrollment.id(), task.nodeId(), task.occurrence()) != null) {
                if (task.doctorOverride()) {
                    rescheduleExistingForDoctor(enrollment, task);
                }
                continue;
            }
            PlanMapper.NodeRow template = templates.get(task.nodeId());
            if (template == null) {
                continue;
            }
            // S6（M3 审查）：改判按**正在补的那个逻辑日**判定，不用整次运行的目标日——停机跨过窗口结束日再补跑时，
            // 开启日当天的补建窗口当时未结束，仍应是 NORMAL（窗口结束后由逾期刷新标 OVERDUE）；
            // 只有连被补逻辑日都晚于窗口结束日（作业从未记录成功 / 上次成功日晚于窗口）才改建「未执行」。
            String createType = effectiveCreateType(enrollment, task, logicalDate);
            String status =
                    TaskCreationPlanner.CREATE_NORMAL.equals(createType)
                            ? "PENDING"
                            : TaskCreationPlanner.CREATE_BACKFILL.equals(createType)
                                    ? "PENDING"
                                    : STATUS_SKIPPED_SUSPENDED;
            FollowupTaskInsertRow row =
                    new FollowupTaskInsertRow(
                            enrollment.id(),
                            enrollment.patientId(),
                            enrollment.planId(),
                            task.nodeId(),
                            task.occurrence(),
                            template.taskType(),
                            template.formCode(),
                            template.ownerType(),
                            resolveAssignee(template.ownerType(), owner),
                            task.planDate(),
                            task.remindStart(),
                            task.windowStart(),
                            task.windowEnd(),
                            task.openDate(),
                            createType,
                            status,
                            0, // followup_seq：调度创建的都是常规任务（未联系到跟进随 E15-T05 写沟通记录时创建）
                            logicalDate);
            try {
                taskMapper.insertTask(row);
            } catch (DuplicateKeyException race) {
                // 并发重复（同一逻辑日重入执行）：uk 兜底，按已存在处理
                log.debug(
                        "任务并发重复创建，按已存在处理 enrollment={} node={} occurrence={}",
                        enrollment.id(),
                        task.nodeId(),
                        task.occurrence());
                continue;
            }
            if (task.doctorOverride()) {
                // 医生指定已生效（OQ-138③ 清理已用值——只影响下一次；清完滚动循环从医生日期起继续）
                schedule.consume(enrollment.id(), task);
                log.info(
                        "医生指定下次随访日期已建任务（E21-T08）：enrollment={} node={} occurrence={}"
                                + " 计划日期={} 窗口={}~{}",
                        enrollment.id(),
                        task.nodeId(),
                        task.occurrence(),
                        task.planDate(),
                        task.windowStart(),
                        task.windowEnd());
            }
            switch (createType) {
                case TaskCreationPlanner.CREATE_NORMAL -> {
                    normal++;
                    publishTaskOpened(enrollment, task, row.getId());
                }
                case TaskCreationPlanner.CREATE_BACKFILL -> backfill++;
                default -> skipped++; // 暂停 / 停用期间未执行：不发 TaskOpened（不进通知）
            }
        }
        taskMapper.updateNextCache(
                enrollment.id(),
                result.next() != null ? result.next().planDate() : null,
                result.next() != null ? result.next().openDate() : null);
        return new CreationCounts(normal, backfill, skipped);
    }

    /**
     * 医生指定覆盖的目标次数已存在（按默认日期创建过）时的重排（E21-T08 / C-FU-005）：PENDING（尚无联系记录）→ 五列日期组按医生日期整体重排（E14-T07
     * rescheduleTask 同款守卫，窗口围绕医生日期展开）； 非 PENDING（已联系 / 已完成 / 已终态）重排失败明确冲突，原指令保留供医生重新确认。
     * 任务行本身即业务记录，不逐条写审计（与创建同口径）。
     */
    private void rescheduleExistingForDoctor(
            FollowupTaskMapper.EnrollmentRow enrollment, PlannedTask task) {
        Long existingId = taskMapper.findTaskId(enrollment.id(), task.nodeId(), task.occurrence());
        if (existingId == null) {
            return; // 并发下已被移除（撤回）：走下面的正常创建路径
        }
        int moved =
                taskMapper.rescheduleTask(
                        existingId,
                        task.planDate(),
                        task.remindStart(),
                        task.windowStart(),
                        task.windowEnd(),
                        task.openDate());
        if (moved != 1) throw com.crdp.followup.plan.app.CurrentDeviceScheduleService.conflict();
        schedule.consume(enrollment.id(), task);
        log.info(
                "医生指定下次随访日期重排既有任务（E21-T08）：taskId={} enrollment={} 计划日期={}" + " 窗口={}~{} moved={}",
                existingId,
                enrollment.id(),
                task.planDate(),
                task.windowStart(),
                task.windowEnd(),
                moved);
    }

    /**
     * 停用 / 暂停补偿的改判（E14-T06）：排期为 NORMAL 但窗口已在 asOf 逻辑日前结束 → 「未执行」补偿任务； 窗口结束日落在此前暂停区间内归
     * PAUSED_SKIPPED（患者暂停），否则 DISABLED_SKIPPED（租户停用 / 作业未执行，PLT-TEN-017）。 排期已给出的补偿 / 补录类型不改。
     *
     * <p>S6（M3 审查）：asOf = **正在补的那个逻辑日**（补跑逐日推进的当日），不是整次运行的目标日—— 停机跨过窗口结束日再补跑时，开启日当天的补建窗口当时未结束，仍是
     * NORMAL，窗口结束后由逾期刷新标 OVERDUE； 只有连被补逻辑日都晚于窗口结束日（作业从未记录成功 / 上次成功日已晚于窗口）才改判「未执行」。
     */
    private static String effectiveCreateType(
            FollowupTaskMapper.EnrollmentRow enrollment, PlannedTask task, LocalDate asOf) {
        if (!TaskCreationPlanner.CREATE_NORMAL.equals(task.createType())) {
            return task.createType();
        }
        if (asOf == null || !task.windowEnd().isBefore(asOf)) {
            return task.createType();
        }
        return pauseCoversWindowEnd(enrollment, task.windowEnd())
                ? TaskCreationPlanner.CREATE_PAUSED_SKIPPED
                : TaskCreationPlanner.CREATE_DISABLED_SKIPPED;
    }

    /** 窗口结束日是否落在此前暂停区间 [pause_from, pause_to] 内（最近一次区间，V46 单区间口径；未暂停恒 false）。 */
    private static boolean pauseCoversWindowEnd(
            FollowupTaskMapper.EnrollmentRow enrollment, LocalDate windowEnd) {
        return enrollment.pauseFrom() != null
                && !windowEnd.isBefore(enrollment.pauseFrom())
                && (enrollment.pauseTo() == null || !windowEnd.isAfter(enrollment.pauseTo()));
    }

    /** 一次排期落库的分类计数（normal 当期 / backfill 补录 / skipped 暂停或停用期间未执行）。 */
    record CreationCounts(int normal, int backfill, int skipped) {

        int total() {
            return normal + backfill + skipped;
        }
    }

    /** 调用方已校验患者范围与所选计划；入组快照和后续排期使用相同起算规则。 */
    public LocalDate enrollmentStartDate(long planId, long patientId) {
        return taskMapper.resolveStartDate(planId, patientId);
    }

    /** 起算日期快照为空：按计划起算字段解析并回填（只补空值；解析不到返回 null 跳过该入组）。 */
    private LocalDate resolveAndBackfillStartDate(FollowupTaskMapper.EnrollmentRow enrollment) {
        LocalDate resolved = enrollmentStartDate(enrollment.planId(), enrollment.patientId());
        if (resolved != null) {
            taskMapper.backfillStartDate(enrollment.id(), resolved);
        }
        return resolved;
    }

    /** A-FU-009 回落链：责任医生 → 病区默认负责人（OQ-60）→ NULL（病区待认领池）。 */
    public static Long resolveAssignee(String ownerType, FollowupTaskMapper.PatientOwnerRow owner) {
        if (owner == null) {
            return null;
        }
        if ("DOCTOR".equals(ownerType)) {
            return owner.responsibleUserId() != null
                    ? owner.responsibleUserId()
                    : owner.wardDefaultOwnerId();
        }
        return owner.wardDefaultOwnerId();
    }

    private void publishTaskOpened(
            FollowupTaskMapper.EnrollmentRow enrollment, PlannedTask task, long taskId) {
        // 消费方（E15 通知规则引擎）落地前事件保持 PENDING（OQ-60③：无人订阅不消费、不丢失）
        outbox.publish(
                EVENT_TASK_OPENED,
                "{\"taskId\":"
                        + taskId
                        + ",\"enrollmentId\":"
                        + enrollment.id()
                        + ",\"patientId\":"
                        + enrollment.patientId()
                        + ",\"planId\":"
                        + enrollment.planId()
                        + ",\"nodeId\":"
                        + task.nodeId()
                        + ",\"occurrence\":"
                        + task.occurrence()
                        + ",\"openDate\":\""
                        + task.openDate()
                        + "\",\"windowStart\":\""
                        + task.windowStart()
                        + "\",\"windowEnd\":\""
                        + task.windowEnd()
                        + "\"}");
    }

    /** followup 模块是否对该租户开通（plt_tenant_module，平台库；OQ-46② 扇出过滤）。 */
    private boolean followupModuleOpen(long tenantId) {
        Integer open =
                TenantContext.callAsPlatform(
                        () ->
                                jdbc.queryForObject(
                                        "SELECT COUNT(*) FROM plt_tenant_module"
                                                + " WHERE tenant_id = ? AND module_code = 'followup'"
                                                + " AND status = 'OPEN'",
                                        Integer.class,
                                        tenantId));
        return open != null && open > 0;
    }

    /**
     * 存储行 → 排期输入（null 列回落 PlanNodeRule 的默认值：基准起算、单位 YEAR/DAY、数值 0）； E14-T07
     * 重算入口（同包）与历史导入年度排期（E18-T05 importer app）共用。
     */
    public static List<NodeDef> nodeDefs(List<PlanMapper.NodeRow> rows) {
        return rows.stream()
                .map(
                        row ->
                                new NodeDef(
                                        row.id(),
                                        row.parentId(),
                                        row.nodeType(),
                                        row.repeatMode(),
                                        row.repeatCount(),
                                        row.cycleValue(),
                                        row.cycleUnit(),
                                        defaultIfBlank(row.basis(), "PLAN_START"),
                                        row.enrollMode(),
                                        row.passedWindowAction(),
                                        orZero(row.offsetValue()),
                                        defaultIfBlank(row.offsetUnit(), "YEAR"),
                                        orZero(row.remindValue()),
                                        defaultIfBlank(row.remindUnit(), "DAY"),
                                        orZero(row.windowBeforeValue()),
                                        defaultIfBlank(row.windowBeforeUnit(), "DAY"),
                                        orZero(row.windowAfterValue()),
                                        defaultIfBlank(row.windowAfterUnit(), "DAY")))
                .toList();
    }

    private static String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static int orZero(Integer value) {
        return value != null ? value : 0;
    }
}
