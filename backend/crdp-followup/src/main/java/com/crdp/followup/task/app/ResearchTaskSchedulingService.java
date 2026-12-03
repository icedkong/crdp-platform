package com.crdp.followup.task.app;

import com.crdp.followup.notice.app.ResearchNoticeService;
import com.crdp.followup.plan.domain.PlanDateCalculator;
import com.crdp.followup.plan.infra.mapper.PlanMapper;
import com.crdp.followup.research.domain.ResearchProtocol.NodeBinding;
import com.crdp.followup.task.domain.TaskCreationPlanner;
import com.crdp.followup.task.domain.TaskCreationPlanner.NodeDef;
import com.crdp.followup.task.infra.mapper.FollowupTaskInsertRow;
import com.crdp.followup.task.infra.mapper.FollowupTaskMapper;
import com.crdp.followup.task.infra.mapper.ResearchTaskSchedulingMapper;
import com.crdp.framework.audit.AuditEntry;
import com.crdp.framework.audit.AuditLogger;
import com.crdp.framework.job.JobScheduler;
import com.crdp.framework.job.TenantJobResult;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ResearchTaskSchedulingService {
    private static final String JOB = "research-task-create";
    private final JobScheduler jobs;
    private final ResearchTaskSchedulingMapper scheduling;
    private final FollowupTaskMapper tasks;
    private final PlanMapper plans;
    private final AuditLogger audit;
    private final ResearchNoticeService notices;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;

    public ResearchTaskSchedulingService(
            JobScheduler jobs,
            ResearchTaskSchedulingMapper scheduling,
            FollowupTaskMapper tasks,
            PlanMapper plans,
            AuditLogger audit,
            ResearchNoticeService notices,
            TransactionTemplate transactions,
            ObjectMapper json) {
        this.jobs = jobs;
        this.scheduling = scheduling;
        this.tasks = tasks;
        this.plans = plans;
        this.audit = audit;
        this.notices = notices;
        this.transactions = transactions;
        this.json = json;
    }

    public List<TenantJobResult> runForDate(LocalDate date) {
        return jobs.runForEachTenant(
                JOB,
                date,
                target -> {
                    if (!notices.openForJob()) return;
                    LocalDate from =
                            jobs.lastSuccessDate(JOB).map(d -> d.plusDays(1)).orElse(target);
                    for (LocalDate day = from; !day.isAfter(target); day = day.plusDays(1)) {
                        LocalDate logicalDay = day;
                        for (long id : scheduling.candidates()) {
                            transactions.executeWithoutResult(
                                    status -> schedule(id, logicalDay, false));
                        }
                    }
                });
    }

    /** 加入研究和入组当天建任务共用调用方事务。 */
    public void initialize(long enrollmentId) {
        schedule(enrollmentId, PlanDateCalculator.businessToday(Instant.now()), true);
    }

    private void schedule(long id, LocalDate day, boolean initial) {
        var enrollment = scheduling.lock(id);
        if (enrollment == null) return;
        LocalDate start = tasks.resolveStartDate(enrollment.planId(), enrollment.patientId());
        if (start == null) return;

        var plan = plans.findById(enrollment.planId());
        var rows = plans.findNodesByPlanId(enrollment.planId());
        List<NodeDef> nodes = FollowupTaskCreationService.nodeDefs(rows);
        int changed = 0;
        if (!start.equals(enrollment.startDate())) {
            for (var task : scheduling.unstarted(id)) {
                var dates =
                        TaskCreationPlanner.occurrenceScheduleOf(
                                nodes, task.nodeId(), task.occurrence(), start);
                if (dates == null) continue;
                changed +=
                        dates.openDate().isAfter(day)
                                ? scheduling.withdraw(task.id())
                                : scheduling.reschedule(task.id(), dates, day);
            }
        }
        var occurrences = scheduling.occurrences(id);
        var rolling =
                nodes.stream()
                        .filter(n -> "LAST_VISIT".equals(n.basis()))
                        .map(NodeDef::id)
                        .toList();
        var basis =
                FollowupTaskCreationService.loopBasis(
                        enrollment.lastVisitDate(), occurrences, rolling);
        LocalDate end =
                "YEARS".equals(plan.cycleType()) && plan.cycleYears() != null
                        ? start.plusYears(plan.cycleYears())
                        : null;
        var result =
                initial
                        ? TaskCreationPlanner.planForEnrollment(
                                nodes, enrollment.mode(), start, day, end, basis)
                        : TaskCreationPlanner.plan(
                                nodes,
                                enrollment.mode(),
                                start,
                                day,
                                enrollment.enrolledOn(),
                                end,
                                basis);
        var existing =
                new HashSet<>(
                        occurrences.stream()
                                .map(r -> new Occurrence(r.nodeId(), r.occurrence()))
                                .toList());
        var bindings =
                bindings(enrollment.forms()).stream()
                        .collect(
                                Collectors.toMap(
                                        n -> Long.parseLong(n.nodeId()), NodeBinding::form));
        var templates =
                rows.stream()
                        .collect(Collectors.toMap(PlanMapper.NodeRow::id, Function.identity()));
        var owner = tasks.findOwnerContext(enrollment.patientId());
        int created = 0;
        for (var due : result.due()) {
            if (!existing.add(new Occurrence(due.nodeId(), due.occurrence()))) continue;
            var template = templates.get(due.nodeId());
            var form = bindings.get(due.nodeId());
            if ("FORM".equals(template.taskType()) && form == null)
                throw new IllegalStateException("研究方案缺少采集节点表单版本");
            if ("REMINDER".equals(template.taskType())) form = null;
            String type = due.createType();
            String status =
                    TaskCreationPlanner.CREATE_NORMAL.equals(type)
                                    || TaskCreationPlanner.CREATE_BACKFILL.equals(type)
                            ? "PENDING"
                            : "SKIPPED_SUSPENDED";
            var row =
                    new FollowupTaskInsertRow(
                            id,
                            enrollment.patientId(),
                            enrollment.planId(),
                            due.nodeId(),
                            due.occurrence(),
                            template.taskType(),
                            form == null ? null : form.formCode(),
                            template.ownerType(),
                            FollowupTaskCreationService.resolveAssignee(
                                    template.ownerType(), owner),
                            due.planDate(),
                            due.remindStart(),
                            due.windowStart(),
                            due.windowEnd(),
                            due.openDate(),
                            type,
                            status,
                            0,
                            day);
            row.bindResearch(
                    enrollment.projectId(),
                    enrollment.researchId(),
                    form == null ? null : form.formVersion());
            tasks.insertTask(row);
            if (TaskCreationPlanner.CREATE_NORMAL.equals(type)) {
                notices.publish(ResearchNoticeService.OPENED, row.getId());
            }
            created++;
        }
        int overdue = 0;
        for (long task : scheduling.overdueCandidates(id, day)) {
            if (scheduling.markOverdue(task) == 1) {
                notices.publish(ResearchNoticeService.OVERDUE, task);
                overdue++;
            }
        }
        var next = result.next();
        scheduling.dates(
                id,
                start,
                next == null ? null : next.planDate(),
                next == null ? null : next.openDate());
        if (created + changed + overdue > 0) {
            audit.append(
                    AuditEntry.operation("research", "RESEARCH_TASK_SCHEDULE")
                            .objectType("rs_enrollment")
                            .objectId(String.valueOf(enrollment.researchId()))
                            .description("生成或重算研究随访任务")
                            .afterJson(
                                    "{\"created\":"
                                            + created
                                            + ",\"rescheduled\":"
                                            + changed
                                            + ",\"overdue\":"
                                            + overdue
                                            + "}")
                            .build());
        }
    }

    private List<NodeBinding> bindings(String snapshot) {
        try {
            return json.readValue(snapshot, new TypeReference<List<NodeBinding>>() {});
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("研究方案表单快照无效", ex);
        }
    }

    private record Occurrence(long nodeId, int number) {}
}
