package com.crdp.followup.notice.app;

import com.crdp.followup.notice.infra.mapper.ResearchNoticeMapper;
import com.crdp.followup.research.app.ResearchAccessService;
import com.crdp.followup.research.infra.mapper.ResearchEnrollmentMapper;
import com.crdp.framework.audit.AuditEntry;
import com.crdp.framework.audit.AuditLogger;
import com.crdp.framework.outbox.OutboxPublisher;
import com.crdp.framework.security.CurrentSession;
import com.crdp.framework.tenant.TenantContext;
import com.crdp.framework.web.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ResearchNoticeService {
    public static final String OPENED = "ResearchTaskOpened";
    public static final String OVERDUE = "ResearchTaskOverdue";

    private final ResearchNoticeMapper mapper;
    private final ResearchEnrollmentMapper enrollments;
    private final OutboxPublisher outbox;
    private final JdbcTemplate jdbc;
    private final AuditLogger audit;

    public ResearchNoticeService(
            ResearchNoticeMapper mapper,
            ResearchEnrollmentMapper enrollments,
            OutboxPublisher outbox,
            JdbcTemplate jdbc,
            AuditLogger audit) {
        this.mapper = mapper;
        this.enrollments = enrollments;
        this.outbox = outbox;
        this.jdbc = jdbc;
        this.audit = audit;
    }

    public static boolean openInSession() {
        return CurrentSession.requireHospital()
                .openedModules()
                .containsAll(java.util.List.of("research", "followup"));
    }

    public boolean openForJob() {
        long tenant = TenantContext.require().tenantId();
        return TenantContext.callAsPlatform(
                () ->
                        Boolean.TRUE.equals(
                                jdbc.queryForObject(
                                        "SELECT COUNT(*)=2 FROM plt_tenant_module WHERE tenant_id=? AND module_code IN ('research','followup') AND status='OPEN'",
                                        Boolean.class,
                                        tenant)));
    }

    public boolean canDeliver(long task, long user, String eventType) {
        return mapper.deliveryUser(task, user, eventType) != null;
    }

    public void publish(String event, long task) {
        outbox.publish(event, "{\"taskId\":" + task + "}");
    }

    public ResearchNoticeMapper.Task task(long task) {
        requireOpen();
        var result = mapper.detail(task, CurrentSession.requireHospital().userId());
        if (result == null) throw new ApiException(404, 40400, "研究任务不存在或不可访问");
        return result;
    }

    private static void requireOpen() {
        if (!openInSession()) throw new ApiException(403, 40301, "研究随访模块未开启");
    }

    @Transactional
    public ResearchAccessService.Page<ResearchNoticeMapper.Task> work(
            long project, int page, int size) {
        requireOpen();
        long actor = CurrentSession.requireHospital().userId();
        if (enrollments.member(project, actor) == null) {
            throw new ApiException(404, 40400, "研究项目不存在或不可访问");
        }
        long offset = ResearchAccessService.offset(page, size);
        long count = mapper.count(project, actor);
        var items = mapper.work(project, actor, offset, size);
        audit.append(
                AuditEntry.dataAccess("research", "BATCH_QUERY")
                        .objectType("rs_project")
                        .objectId(String.valueOf(project))
                        .description("查询研究待办")
                        .recordCount(count)
                        .build());
        return new ResearchAccessService.Page<>(items, count, page, size);
    }
}
