package com.crdp.followup.stats.app;

import com.crdp.followup.research.app.ResearchAccessService;
import com.crdp.followup.research.infra.mapper.ResearchEnrollmentMapper;
import com.crdp.followup.stats.infra.mapper.ResearchStatsMapper;
import com.crdp.followup.stats.infra.mapper.ResearchStatsMapper.Counts;
import com.crdp.followup.stats.infra.mapper.ResearchStatsMapper.Filter;
import com.crdp.followup.stats.infra.mapper.ResearchStatsMapper.Item;
import com.crdp.followup.stats.infra.mapper.ResearchStatsMapper.Option;
import com.crdp.followup.stats.infra.mapper.ResearchStatsMapper.Workload;
import com.crdp.framework.audit.AuditEntry;
import com.crdp.framework.audit.AuditLogger;
import com.crdp.framework.crypto.CryptoService;
import com.crdp.framework.fieldpolicy.MaskedByPolicy;
import com.crdp.framework.security.CurrentSession;
import com.crdp.framework.security.SessionPrincipal;
import com.crdp.framework.web.ApiException;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ResearchStatsService {
    private final ResearchStatsMapper stats;
    private final ResearchEnrollmentMapper enrollments;
    private final AuditLogger audit;
    private final CryptoService crypto;

    public ResearchStatsService(
            ResearchStatsMapper stats,
            ResearchEnrollmentMapper enrollments,
            AuditLogger audit,
            CryptoService crypto) {
        this.stats = stats;
        this.enrollments = enrollments;
        this.audit = audit;
        this.crypto = crypto;
    }

    /** 明细行。患者姓名与病案号解密后交给 {@code @MaskedByPolicy}，按接收人当前的字段策略脱敏——与患者列表同一口径， 列表不提供逐行明文。 */
    public record DrillItem(
            String enrollmentId,
            String patientId,
            String protocolId,
            String itemId,
            String recordId,
            String status,
            LocalDate enrolledOn,
            LocalDate exitedOn,
            LocalDate visitDate,
            String source,
            String formCode,
            Integer formVersion,
            @MaskedByPolicy(resource = "patient", field = "name") String patientName,
            @MaskedByPolicy(resource = "patient", field = "medicalRecordNo") String mrn,
            String wardLabel,
            String doctorLabel,
            String protocolLabel) {}

    public enum Metric {
        PATIENTS,
        ENROLLMENTS,
        VISITS
    }

    public record Options(List<Option> protocols, List<Option> wards, List<Option> doctors) {}

    public static Filter filter(Long protocol, Long ward, Long doctor) {
        if ((protocol != null && protocol <= 0)
                || (ward != null && ward <= 0)
                || (doctor != null && doctor < 0)) {
            throw new ApiException(400, 40001, "统计筛选参数无效");
        }
        return new Filter(protocol, ward, doctor);
    }

    public static Metric metric(String value) {
        try {
            return Metric.valueOf(value);
        } catch (IllegalArgumentException | NullPointerException ex) {
            throw new ApiException(400, 40001, "统计指标无效");
        }
    }

    public SessionPrincipal authorize(long project) {
        SessionPrincipal session = CurrentSession.requireHospital();
        if (!session.hospital()) throw missing();
        if (!session.openedModules().containsAll(List.of("research", "followup"))) {
            throw new ApiException(403, 40301, "研究随访模块未开启");
        }
        requireMember(project, session.userId());
        return session;
    }

    public void requireMember(long project, long actor) {
        if (enrollments.member(project, actor) == null) throw missing();
    }

    @Transactional
    public Counts summary(long project, Filter filter) {
        var result = stats.counts(project, authorize(project).userId(), filter);
        access(project, "查询研究统计", result.enrollments());
        return result;
    }

    @Transactional
    public Options options(long project) {
        long user = authorize(project).userId();
        var filter = filter(null, null, null);
        var result =
                new Options(
                        stats.protocols(project, user, filter),
                        stats.wards(project, user, filter),
                        stats.doctors(project, user, filter));
        access(
                project,
                "查询研究统计筛选项",
                (long) result.protocols().size() + result.wards().size() + result.doctors().size());
        return result;
    }

    @Transactional
    public List<Workload> workload(long project, Filter filter) {
        var rows = stats.workload(project, authorize(project).userId(), filter);
        access(project, "查询研究责任医生统计", rows.size());
        return rows;
    }

    @Transactional
    public ResearchAccessService.Page<DrillItem> drill(
            long project, Filter filter, Metric metric, int page, int size) {
        long user = authorize(project).userId();
        long offset = ResearchAccessService.offset(page, size);
        long count = stats.count(project, user, filter, metric.name());
        var items =
                stats.list(project, user, filter, metric.name(), offset, size).stream()
                        .map(this::toDrillItem)
                        .toList();
        access(project, "查询研究统计明细", count);
        return new ResearchAccessService.Page<>(items, count, page, size);
    }

    private DrillItem toDrillItem(Item row) {
        return new DrillItem(
                row.enrollmentId(),
                row.patientId(),
                row.protocolId(),
                row.itemId(),
                row.recordId(),
                row.status(),
                row.enrolledOn(),
                row.exitedOn(),
                row.visitDate(),
                row.source(),
                row.formCode(),
                row.formVersion(),
                decrypt(row.nameCipher()),
                decrypt(row.mrnCipher()),
                row.wardLabel(),
                row.doctorLabel(),
                row.protocolLabel());
    }

    private String decrypt(String cipher) {
        return cipher == null ? null : crypto.decrypt(cipher);
    }

    private void access(long project, String description, long count) {
        audit.append(
                AuditEntry.dataAccess("research", "BATCH_QUERY")
                        .objectType("rs_project")
                        .objectId(String.valueOf(project))
                        .description(description)
                        .recordCount(count)
                        .build());
    }

    private static ApiException missing() {
        return new ApiException(404, 40400, "研究项目不存在或不可访问");
    }
}
