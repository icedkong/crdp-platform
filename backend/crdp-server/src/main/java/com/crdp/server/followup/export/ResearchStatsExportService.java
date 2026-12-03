package com.crdp.server.followup.export;

import static com.crdp.server.system.audit.AuditExportStore.STATUS_FAILED;
import static com.crdp.server.system.audit.AuditExportStore.STATUS_GENERATING;
import static com.crdp.server.system.audit.AuditExportStore.STATUS_PENDING;
import static com.crdp.server.system.audit.AuditExportStore.STATUS_READY;
import static com.crdp.server.system.audit.AuditExportStore.STATUS_REJECTED;

import com.crdp.followup.research.app.ResearchAccessService;
import com.crdp.followup.stats.app.ResearchStatsService;
import com.crdp.followup.stats.app.ResearchStatsService.Metric;
import com.crdp.followup.stats.infra.mapper.ResearchStatsMapper;
import com.crdp.followup.stats.infra.mapper.ResearchStatsMapper.ExportItem;
import com.crdp.followup.stats.infra.mapper.ResearchStatsMapper.Filter;
import com.crdp.followup.stats.infra.mapper.ResearchStatsMapper.Job;
import com.crdp.form.record.app.FormService;
import com.crdp.framework.audit.AuditEntry;
import com.crdp.framework.audit.AuditLogger;
import com.crdp.framework.crypto.DigestService;
import com.crdp.framework.security.CurrentSession;
import com.crdp.framework.tenant.TenantContext;
import com.crdp.framework.web.ApiException;
import com.crdp.server.auth.EffectivePermissionService;
import com.crdp.server.system.audit.AuditExportCsv;
import com.crdp.server.system.audit.AuditExportRunner;
import com.crdp.server.system.audit.AuditExportStore;
import com.crdp.server.system.audit.HospitalAuditExportService.DownloadFile;
import com.crdp.system.user.HospitalDirectory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ResearchStatsExportService {
    private static final String BIZ_TYPE = "RESEARCH_STATS";
    private static final String EXPORT_PERMISSION = "research:stats:export";
    private static final String OBJECT = "RESEARCH_STATS_EXPORT";
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final int MAX_ROWS = 10_000;
    private static final int MAX_FIELD_BYTES = 20 * 1024 * 1024;

    private final ResearchStatsMapper repo;
    private final ResearchStatsService stats;
    private final HospitalDirectory accounts;
    private final EffectivePermissionService permissions;
    private final AuditExportStore store;
    private final AuditExportRunner runner;
    private final TransactionTemplate transactions;
    private final AuditLogger audit;
    private final DigestService digest;
    private final FormService forms;
    private final ObjectMapper json;

    public ResearchStatsExportService(
            ResearchStatsMapper repo,
            ResearchStatsService stats,
            HospitalDirectory accounts,
            EffectivePermissionService permissions,
            AuditExportStore store,
            AuditExportRunner runner,
            TransactionTemplate transactions,
            AuditLogger audit,
            DigestService digest,
            FormService forms,
            ObjectMapper json) {
        this.repo = repo;
        this.stats = stats;
        this.accounts = accounts;
        this.permissions = permissions;
        this.store = store;
        this.runner = runner;
        this.transactions = transactions;
        this.audit = audit;
        this.digest = digest;
        this.forms = forms;
        this.json = json;
    }

    public record Command(
            String metric, Long protocolId, Long wardId, Long doctorId, String reason) {}

    /** 作业视图。filter 是申请时固化的筛选（审批人核对用）；approveComment 为审批意见，仅已驳回的作业返回。 */
    public record View(
            String id,
            String metric,
            String status,
            String applicantId,
            Long rowCount,
            String reason,
            String fileName,
            String failReason,
            OffsetDateTime createdAt,
            OffsetDateTime expiresAt,
            String applicantName,
            Filter filter,
            String approveComment) {}

    private record FieldValue(
            String code, String unit, JsonNode value, List<Choice> selectedOptions) {}

    private record Choice(Object code, String label) {}

    private record FormVersion(String code, int version) {}

    public View submit(long project, Command input) {
        Metric metric = ResearchStatsService.metric(input.metric());
        Filter filter =
                ResearchStatsService.filter(input.protocolId(), input.wardId(), input.doctorId());
        String reason = shortText(input.reason());
        var session = CurrentSession.requireHospital();
        Job job =
                transactions.execute(
                        transaction -> {
                            var actor = stats.authorize(project);
                            boolean direct = actor.roles().contains("TENANT_ADMIN");
                            long id =
                                    store.insertJob(
                                            AuditExportStore.Schema.TENANT,
                                            null,
                                            BIZ_TYPE,
                                            metric.name(),
                                            encode(filter),
                                            reason,
                                            actor.userId(),
                                            actor.username(),
                                            direct ? STATUS_GENERATING : STATUS_PENDING);
                            repo.attach(id, project);
                            int rows =
                                    repo.snapshot(
                                            id,
                                            project,
                                            actor.userId(),
                                            filter,
                                            metric.name(),
                                            MAX_ROWS + 1);
                            if (rows > MAX_ROWS) throw invalid("单次导出最多 10000 行，请缩小筛选范围");
                            repo.recordSnapshotSize(id, rows);
                            audit.append(
                                    AuditEntry.dataAccess("research", "EXPORT")
                                            .objectType(OBJECT)
                                            .objectId(String.valueOf(id))
                                            .description("申请导出研究统计")
                                            .recordCount((long) rows)
                                            .build());
                            return requireJob(project, id);
                        });
        if (STATUS_GENERATING.equals(job.status())) dispatch(project, job, session.tenantName());
        return view(job);
    }

    @Transactional
    public View status(long project, long jobId) {
        long actor = stats.authorize(project).userId();
        Job job = requireJob(project, jobId);
        if (job.applicantId() != actor) throw missing();
        requireVisible(project, jobId, actor);
        return view(job);
    }

    @Transactional
    public ResearchAccessService.Page<View> list(
            long project, boolean pending, int page, int size) {
        long actor = stats.authorize(project).userId();
        long offset = ResearchAccessService.offset(page, size);
        long count = repo.jobCount(project, actor, pending);
        var rows =
                repo.jobs(project, actor, pending, offset, size).stream().map(this::view).toList();
        audit.append(
                AuditEntry.dataAccess("research", "BATCH_QUERY")
                        .objectType("rs_project")
                        .objectId(String.valueOf(project))
                        .description("查询研究统计导出作业")
                        .recordCount(count)
                        .build());
        return new ResearchAccessService.Page<>(rows, count, page, size);
    }

    public View decide(long project, long jobId, boolean approve, String comment) {
        String note = shortText(comment);
        var session = CurrentSession.requireHospital();
        Job job =
                transactions.execute(
                        transaction -> {
                            var actor = stats.authorize(project);
                            var current = requireJob(project, jobId);
                            requireVisible(project, jobId, actor.userId());
                            if (current.applicantId() == actor.userId())
                                throw state("申请人不能审批自己的研究导出");
                            String target = approve ? STATUS_GENERATING : STATUS_REJECTED;
                            if (!store.decide(
                                    jobId,
                                    STATUS_PENDING,
                                    target,
                                    actor.userId(),
                                    actor.username(),
                                    note)) {
                                throw state("该申请已处理");
                            }
                            audit.append(
                                    AuditEntry.operation(
                                                    "research",
                                                    approve
                                                            ? "RESEARCH_EXPORT_APPROVE"
                                                            : "RESEARCH_EXPORT_REJECT")
                                            .objectType(OBJECT)
                                            .objectId(String.valueOf(jobId))
                                            .description("处理研究统计导出审批")
                                            .beforeJson(encode(Map.of("status", STATUS_PENDING)))
                                            .afterJson(encode(Map.of("status", target)))
                                            .build());
                            return requireJob(project, jobId);
                        });
        if (approve) dispatch(project, job, session.tenantName());
        return view(job);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DownloadFile download(long project, long jobId) {
        long actor = stats.authorize(project).userId();
        Job job = requireJob(project, jobId);
        if (job.applicantId() != actor) throw missing();
        requireVisible(project, jobId, actor);
        if (!STATUS_READY.equals(job.status())
                || job.expiresAt() == null
                || !job.expiresAt().isAfter(now())) {
            throw state("导出文件尚未生成或已不可下载");
        }
        var file = repo.file(project, jobId, actor);
        if (file == null || file.body() == null) throw missing();
        requireVisible(project, jobId, actor);
        audit.append(
                AuditEntry.dataAccess("research", "DOWNLOAD")
                        .objectType(OBJECT)
                        .objectId(String.valueOf(jobId))
                        .description("下载研究统计导出文件")
                        .recordCount(job.rowCount())
                        .fileHash(job.fileHash())
                        .build());
        return new DownloadFile(job.fileName(), file.body());
    }

    private void dispatch(long project, Job job, String hospitalName) {
        long id = Long.parseLong(job.id());
        try {
            runner.generate(id, jobId -> generate(project, jobId, hospitalName));
        } catch (TaskRejectedException ex) {
            store.markFailed(id, "导出队列繁忙，请重新申请");
        }
    }

    private void generate(long project, long id, String hospitalName) {
        try {
            Job job = requireJob(project, id);
            if (!STATUS_GENERATING.equals(job.status())) return;
            var owner =
                    accounts.findById(job.applicantId())
                            .filter(account -> "ENABLED".equals(account.status()))
                            .orElseThrow(ResearchStatsExportService::missing);
            var grants = permissions.hospitalGrants(TenantContext.require().tenantId(), owner);
            if (!grants.openedModules().containsAll(List.of("followup", "research"))
                    || !grants.permissionCodes().contains(EXPORT_PERMISSION)) throw missing();
            transactions.executeWithoutResult(
                    transaction -> {
                        stats.requireMember(project, owner.id());
                        requireVisible(project, id, owner.id());
                        Metric metric = ResearchStatsService.metric(job.metric());
                        if (metric == Metric.VISITS && repo.exportDataBytes(id) > MAX_FIELD_BYTES) {
                            throw invalid("导出内容过大，请缩小筛选范围");
                        }
                        List<ExportItem> rows =
                                repo.export(
                                        id, project, owner.id(), filterFrom(job), metric.name());
                        if (rows.size() != repo.snapshotSize(id)) throw missing();
                        LocalDateTime generatedAt = now();
                        String watermark =
                                AuditExportCsv.watermark(
                                        owner.displayName(),
                                        owner.username(),
                                        hospitalName,
                                        generatedAt);
                        byte[] body = render(metric, rows, safeCell(watermark));
                        store.markReady(
                                id,
                                rows.size(),
                                "研究统计-" + id + ".csv",
                                digest.hashHex(new String(body, StandardCharsets.UTF_8)),
                                body,
                                generatedAt.plusHours(AuditExportStore.DOWNLOAD_HOURS));
                    });
        } catch (ApiException ex) {
            store.markFailed(id, ex.code() == 40001 ? ex.getMessage() : "研究范围或记录已变化，请重新申请");
        } catch (RuntimeException ex) {
            store.markFailed(id, "研究统计导出失败，请重新申请");
        }
    }

    private byte[] render(Metric metric, List<ExportItem> rows, String watermark) {
        List<String> columns =
                switch (metric) {
                    case PATIENTS -> List.of("患者编号");
                    case ENROLLMENTS -> List.of("患者编号", "入组编号", "方案编号", "入组状态", "入组日期", "退出日期");
                    case VISITS ->
                            List.of(
                                    "患者编号", "入组编号", "方案编号", "访视记录编号", "访视日期", "记录来源", "表单编码",
                                    "表单版本", "字段值和单位");
                };
        var output = new ArrayList<Map<String, Object>>(rows.size());
        var schemas = new LinkedHashMap<FormVersion, List<FormService.FieldView>>();
        long bytes = 0;
        for (ExportItem item : rows) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("患者编号", item.patientId());
            if (metric != Metric.PATIENTS) {
                row.put("入组编号", item.enrollmentId());
                row.put("方案编号", item.protocolId());
            }
            if (metric == Metric.ENROLLMENTS) {
                row.put("入组状态", item.status());
                row.put("入组日期", item.enrolledOn());
                row.put("退出日期", item.exitedOn());
            }
            if (metric == Metric.VISITS) {
                row.put("访视记录编号", item.recordId());
                row.put("访视日期", item.visitDate());
                row.put("记录来源", item.source());
                row.put("表单编码", safeCell(item.formCode()));
                row.put("表单版本", item.formVersion());
                String fields = encode(fields(item, schemas));
                bytes += fields.getBytes(StandardCharsets.UTF_8).length;
                if (bytes > MAX_FIELD_BYTES) throw invalid("导出内容过大，请缩小筛选范围");
                row.put("字段值和单位", fields);
            }
            output.add(row);
        }
        return AuditExportCsv.render(columns, output, watermark, "研究统计导出 · " + metric.name());
    }

    private List<FieldValue> fields(
            ExportItem item, Map<FormVersion, List<FormService.FieldView>> schemas) {
        JsonNode values;
        try {
            values = json.readTree(item.data());
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("研究访视数据格式无效", ex);
        }
        var version = new FormVersion(item.formCode(), item.formVersion());
        var fields =
                schemas.computeIfAbsent(
                        version,
                        v ->
                                forms.researchSchema(v.code(), v.version()).categories().stream()
                                        .flatMap(category -> category.fields().stream())
                                        .toList());
        return fields.stream()
                .filter(field -> values.hasNonNull(field.key()))
                .map(field -> fieldValue(field, values.get(field.key())))
                .toList();
    }

    private static FieldValue fieldValue(FormService.FieldView field, JsonNode value) {
        List<Choice> choices = new ArrayList<>();
        if (field.optionSet() != null) {
            for (var option : field.optionSet()) {
                String code = String.valueOf(option.code());
                boolean selected = value.isValueNode() && code.equals(value.asText());
                if (value.isArray()) {
                    for (JsonNode item : value) selected |= code.equals(item.asText());
                }
                if (selected) choices.add(new Choice(option.code(), option.label()));
            }
        }
        return new FieldValue(field.code(), field.unit(), value, choices);
    }

    private Job requireJob(long project, long id) {
        Job job = repo.job(project, id);
        if (job == null) throw missing();
        return job;
    }

    private void requireVisible(long project, long id, long actor) {
        if (repo.rejected(id, project, actor) > 0) throw missing();
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("研究导出数据序列化失败", ex);
        }
    }

    private Filter filterFrom(Job job) {
        try {
            return json.readValue(job.conditionJson(), Filter.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("研究导出条件损坏", ex);
        }
    }

    private View view(Job job) {
        Filter filter;
        try {
            filter = filterFrom(job);
        } catch (RuntimeException ex) {
            filter = new Filter(null, null, null);
        }
        return new View(
                job.id(),
                job.metric(),
                job.status(),
                Long.toString(job.applicantId()),
                job.rowCount(),
                job.reason(),
                job.fileName(),
                STATUS_FAILED.equals(job.status()) ? job.failReason() : null,
                offset(job.createdAt()),
                offset(job.expiresAt()),
                job.applicantName(),
                filter,
                STATUS_REJECTED.equals(job.status()) ? job.approveComment() : null);
    }

    private static String shortText(String value) {
        if (value == null || value.isBlank()) return null;
        String text = value.strip();
        if (text.length() > 200) throw invalid("说明不能超过 200 字");
        return text;
    }

    private static String safeCell(String value) {
        if (value != null && !value.isEmpty() && "=+-@\t\r\n".indexOf(value.charAt(0)) >= 0)
            return "'" + value;
        return value;
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZONE);
    }

    private static OffsetDateTime offset(LocalDateTime time) {
        return time == null ? null : time.atZone(ZONE).toOffsetDateTime();
    }

    private static ApiException missing() {
        return new ApiException(404, 40400, "研究导出作业不存在或不可访问");
    }

    private static ApiException invalid(String message) {
        return new ApiException(400, 40001, message);
    }

    private static ApiException state(String message) {
        return new ApiException(409, 40901, message);
    }
}
