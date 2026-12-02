package com.crdp.followup.research.app;

import com.crdp.followup.contact.domain.ContactMethod;
import com.crdp.followup.contact.domain.ContactResult;
import com.crdp.followup.research.infra.mapper.ResearchContactMapper;
import com.crdp.followup.research.infra.mapper.ResearchProjectMapper;
import com.crdp.framework.audit.AuditEntry;
import com.crdp.framework.audit.AuditLogger;
import com.crdp.framework.web.ApiException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ResearchContactService {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private final ResearchBaselineGateway scope;
    private final ResearchContactMapper contacts;
    private final ResearchProjectMapper keys;
    private final AuditLogger audit;

    public ResearchContactService(
            ResearchBaselineGateway scope,
            ResearchContactMapper contacts,
            ResearchProjectMapper keys,
            AuditLogger audit) {
        this.scope = scope;
        this.contacts = contacts;
        this.keys = keys;
        this.audit = audit;
    }

    public record Write(
            Long taskId,
            String method,
            String result,
            OffsetDateTime contactTime,
            OffsetDateTime nextContactTime,
            String note,
            Integer baseVersion) {}

    public record View(
            String id,
            String taskId,
            String method,
            String result,
            OffsetDateTime contactTime,
            OffsetDateTime nextContactTime,
            String note,
            int version,
            String createdBy,
            OffsetDateTime updatedAt) {}

    @Transactional
    public ResearchAccessService.Page<View> list(
            long patient, long enrollment, int page, int size) {
        requireScope(patient, enrollment, false);
        var items =
                contacts.list(enrollment, ResearchAccessService.offset(page, size), size).stream()
                        .map(ResearchContactService::view)
                        .toList();
        long count = contacts.count(enrollment);
        audit.append(
                AuditEntry.dataAccess("research", "BATCH_QUERY")
                        .objectType("rs_enrollment")
                        .objectId(String.valueOf(enrollment))
                        .description("查询研究联系记录")
                        .recordCount(count)
                        .build());
        return new ResearchAccessService.Page<>(items, count, page, size);
    }

    @Transactional
    public View create(long patient, long enrollment, Write input) {
        long actor = requireScope(patient, enrollment, true);
        contacts.insert(patient, enrollment, validated(enrollment, input, null), actor);
        long id = keys.insertedId();
        log("RESEARCH_CONTACT_CREATE", id);
        return view(requireRow(enrollment, id));
    }

    @Transactional
    public View update(long patient, long enrollment, long id, Write input) {
        requireScope(patient, enrollment, true);
        var current = requireRow(enrollment, id);
        version(current, input.baseVersion());
        contacts.update(enrollment, id, validated(enrollment, input, current));
        log("RESEARCH_CONTACT_UPDATE", id);
        return view(requireRow(enrollment, id));
    }

    @Transactional
    public void delete(long patient, long enrollment, long id, int expected) {
        requireScope(patient, enrollment, true);
        var current = requireRow(enrollment, id);
        version(current, expected);
        contacts.delete(enrollment, id, expected);
        log("RESEARCH_CONTACT_DELETE", id);
    }

    private long requireScope(long patient, long enrollment, boolean write) {
        long actor = ResearchAccessService.hospital().userId();
        if (!scope.visible(patient) || scope.context(enrollment, patient, actor) == null)
            throw missing();
        if (write && !"ACTIVE".equals(scope.lockEnrollment(enrollment)))
            throw new ApiException(409, 40901, "本次研究入组已结束");
        return actor;
    }

    private ResearchContactMapper.Row validated(
            long enrollment, Write input, ResearchContactMapper.Row current) {
        var method = ContactMethod.of(input.method()).orElseThrow(() -> bad("请选择有效的沟通方式"));
        var result = ContactResult.of(input.result()).orElseThrow(() -> bad("请选择有效的联系结果"));
        Long task = input.taskId();
        if (task != null && contacts.task(enrollment, task) == null) throw missing();
        LocalDateTime at = local(input.contactTime());
        if (at == null) at = current == null ? LocalDateTime.now(ZONE) : current.contactTime();
        LocalDateTime next = local(input.nextContactTime());
        if (next != null && !next.isAfter(at)) throw bad("下次联系时间必须晚于本次联系时间");
        String note = input.note() == null ? null : input.note().strip();
        if (note != null && note.length() > 2000) throw bad("联系说明不能超过 2000 字");
        return new ResearchContactMapper.Row(
                null,
                task == null ? null : task.toString(),
                method.code(),
                result.code(),
                at,
                next,
                note,
                current == null ? 0 : current.version(),
                null,
                null);
    }

    private ResearchContactMapper.Row requireRow(long enrollment, long id) {
        var row = contacts.row(enrollment, id);
        if (row == null) throw missing();
        return row;
    }

    private static void version(ResearchContactMapper.Row row, Integer expected) {
        if (expected == null || expected < 0) throw bad("需携带有效的 baseVersion");
        if (row.version() != expected)
            throw new ApiException(409, 40900, "联系记录已变化", Map.of("currentVersion", row.version()));
    }

    private void log(String event, long id) {
        audit.append(
                AuditEntry.operation("research", event)
                        .objectType("rs_contact_log")
                        .objectId(String.valueOf(id))
                        .description("变更研究联系记录")
                        .build());
    }

    private static View view(ResearchContactMapper.Row row) {
        return new View(
                row.id(),
                row.taskId(),
                row.method(),
                row.result(),
                offset(row.contactTime()),
                offset(row.nextContactTime()),
                row.note(),
                row.version(),
                row.createdBy(),
                offset(row.updatedAt()));
    }

    private static LocalDateTime local(OffsetDateTime value) {
        return value == null ? null : value.atZoneSameInstant(ZONE).toLocalDateTime();
    }

    private static OffsetDateTime offset(LocalDateTime value) {
        return value == null ? null : value.atZone(ZONE).toOffsetDateTime();
    }

    private static ApiException missing() {
        return new ApiException(404, 40400, "研究入组或联系记录不存在或不可访问");
    }

    private static ApiException bad(String message) {
        return new ApiException(400, 40001, message);
    }
}
