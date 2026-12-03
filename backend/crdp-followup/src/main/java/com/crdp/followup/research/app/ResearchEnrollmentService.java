package com.crdp.followup.research.app;

import com.crdp.followup.research.domain.ResearchEnrollmentView;
import com.crdp.followup.research.infra.mapper.ResearchEnrollmentMapper;
import com.crdp.followup.research.infra.mapper.ResearchProjectMapper;
import com.crdp.followup.task.app.FollowupTaskCreationService;
import com.crdp.followup.task.app.FollowupTaskTerminator;
import com.crdp.followup.task.app.ResearchTaskSchedulingService;
import com.crdp.framework.audit.AuditEntry;
import com.crdp.framework.audit.AuditLogger;
import com.crdp.framework.web.ApiException;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ResearchEnrollmentService {
    private final ResearchEnrollmentMapper enrollments;
    private final ResearchProjectMapper keys;
    private final FollowupTaskCreationService tasks;
    private final FollowupTaskTerminator terminator;
    private final AuditLogger audit;
    private final ResearchTaskSchedulingService scheduling;

    public ResearchEnrollmentService(
            ResearchEnrollmentMapper enrollments,
            ResearchProjectMapper keys,
            FollowupTaskCreationService tasks,
            FollowupTaskTerminator terminator,
            AuditLogger audit,
            ResearchTaskSchedulingService scheduling) {
        this.enrollments = enrollments;
        this.keys = keys;
        this.tasks = tasks;
        this.terminator = terminator;
        this.audit = audit;
        this.scheduling = scheduling;
    }

    @Transactional
    public ResearchEnrollmentView enroll(long project, long patient, long protocol) {
        long actor = member(project);
        String status = enrollments.lockScopedPatientStatus(patient);
        if (status == null) throw missing();
        if ("DEAD".equals(status) || "TERMINATED".equals(status))
            throw new ApiException(409, 40901, "患者已死亡或已终止随访，不能入组");
        var plan = enrollments.plan(project, protocol);
        if (plan == null) throw missing();
        if (!"PUBLISHED".equals(plan.status()))
            throw new ApiException(409, 40901, "请选择已发布方案和可入组的计划版本");
        try {
            enrollments.insert(project, patient, protocol, actor);
        } catch (DuplicateKeyException existing) {
            throw new ApiException(409, 40902, "患者已在本研究中");
        }
        long id = keys.insertedId();
        enrollments.attach(
                patient,
                plan.planId(),
                plan.planCode(),
                tasks.enrollmentStartDate(plan.planId(), patient),
                actor,
                id);
        scheduling.initialize(keys.insertedId());
        log(id, "RESEARCH_ENROLL", "患者加入研究");
        return enrollments.lock(project, id);
    }

    @Transactional
    public ResearchAccessService.Page<ResearchEnrollmentView> history(
            long patient, int page, int size) {
        long actor = ResearchAccessService.hospital().userId();
        long offset = ResearchAccessService.offset(page, size);
        requirePatient(patient);
        var rows = enrollments.history(patient, actor, offset, size);
        long total = enrollments.count(patient, actor);
        audit.append(
                AuditEntry.dataAccess("research", "BATCH_QUERY")
                        .objectType("rs_enrollment")
                        .recordCount(total)
                        .description("查看患者授权范围内的研究入组")
                        .build());
        return new ResearchAccessService.Page<>(rows, total, page, size);
    }

    /** 平台端关闭模块的影响评估用（RS-16a）：全院研究在组人数；调用方须处于租户上下文，只计数不读患者数据。 */
    public long activeEnrollmentCount() {
        return enrollments.countActive();
    }

    @Transactional
    public List<ResearchEnrollmentMapper.Candidate> candidates(long patient) {
        long actor = ResearchAccessService.hospital().userId();
        String status = requirePatient(patient);
        if ("DEAD".equals(status) || "TERMINATED".equals(status)) return List.of();
        var result = enrollments.candidates(patient, actor);
        audit.append(
                AuditEntry.dataAccess("research", "BATCH_QUERY")
                        .objectType("rs_enrollment")
                        .description("查询患者可加入的研究方案")
                        .recordCount((long) result.size())
                        .build());
        return result;
    }

    @Transactional
    public ResearchEnrollmentView exit(long project, long id, int version) {
        long actor = member(project);
        var row = enrollments.lock(project, id);
        if (row == null) throw missing();
        requirePatient(Long.parseLong(row.patientId()));
        if (row.version() != version)
            throw new ApiException(409, 40900, "入组状态已变更", Map.of("currentVersion", row.version()));
        if (!"ACTIVE".equals(row.status())) throw new ApiException(409, 40901, "该次研究入组已结束");
        for (long plan : enrollments.activePlans(id))
            terminator.terminateUnfinishedByEnrollment(plan, "退出研究", actor);
        enrollments.endPlans(id);
        enrollments.exit(project, id, actor);
        log(id, "RESEARCH_EXIT", "患者退出本次研究入组");
        return enrollments.lock(project, id);
    }

    private long member(long project) {
        long actor = ResearchAccessService.hospital().userId();
        if (enrollments.member(project, actor) == null) throw missing();
        return actor;
    }

    private String requirePatient(long patient) {
        String status = enrollments.scopedPatientStatus(patient);
        if (status == null) throw missing();
        return status;
    }

    private static ApiException missing() {
        return new ApiException(404, 40400, "资源不存在或不可访问");
    }

    private void log(long id, String action, String description) {
        audit.append(
                AuditEntry.operation("research", action)
                        .objectType("rs_enrollment")
                        .objectId(String.valueOf(id))
                        .description(description)
                        .build());
    }
}
