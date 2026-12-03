package com.crdp.followup.research.app;

import com.crdp.followup.importer.app.ImportJobService;
import com.crdp.followup.research.app.ResearchAccessService.Page;
import com.crdp.followup.research.infra.mapper.ResearchEnrollmentMapper;
import com.crdp.followup.research.infra.mapper.ResearchImportMapper;
import com.crdp.followup.research.infra.mapper.ResearchImportMapper.Job;
import com.crdp.followup.research.infra.mapper.ResearchImportMapper.Row;
import com.crdp.followup.research.infra.mapper.ResearchProjectMapper;
import com.crdp.framework.audit.AuditEntry;
import com.crdp.framework.audit.AuditLogger;
import com.crdp.framework.web.ApiException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ResearchImportService {
    private final ResearchBaselineGateway scope;
    private final ResearchEnrollmentMapper enrollments;
    private final ResearchImportMapper imports;
    private final ResearchProjectMapper keys;
    private final ResearchRecordService records;
    private final ResearchImportWorkbook workbook;
    private final ImportJobService legacyImport;
    private final AuditLogger audit;
    private final ObjectMapper json;

    public ResearchImportService(
            ResearchBaselineGateway scope,
            ResearchEnrollmentMapper enrollments,
            ResearchImportMapper imports,
            ResearchProjectMapper keys,
            ResearchRecordService records,
            ResearchImportWorkbook workbook,
            ImportJobService legacyImport,
            AuditLogger audit,
            ObjectMapper json) {
        this.scope = scope;
        this.enrollments = enrollments;
        this.imports = imports;
        this.keys = keys;
        this.records = records;
        this.workbook = workbook;
        this.legacyImport = legacyImport;
        this.audit = audit;
        this.json = json;
    }

    public record Issue(int rowNo, String code) {}

    /** 作业视图。createdAt 是北京时间（Asia/Shanghai）带时区的时间。 */
    public record View(
            String id,
            String status,
            int version,
            int total,
            List<Issue> issues,
            OffsetDateTime createdAt) {}

    @Transactional
    public byte[] template(long project, long patient, long enrollment, long node, LocalDate date) {
        authorize(project);
        var content = workbook.template(project, patient, enrollment, node, date);
        audit.append(
                AuditEntry.dataAccess("research", "EXPORT")
                        .objectType("rs_enrollment")
                        .objectId(String.valueOf(enrollment))
                        .description("下载研究导入空白模板")
                        .build());
        return content;
    }

    @Transactional
    public View stage(long project, InputStream input) {
        long actor = authorize(project);
        imports.create(project, actor);
        long job = keys.insertedId();
        return replace(project, job, actor, input);
    }

    @Transactional
    public View retry(long project, long id, int version, InputStream input) {
        long actor = authorize(project);
        Job job = requireJob(project, id, actor);
        checkVersion(job, version);
        if (!"INVALID".equals(job.status()) && !"READY".equals(job.status()))
            throw state("当前导入不能重试");
        visibleRows(project, actor, imports.rows(id));
        imports.clear(id);
        return replace(project, id, actor, input);
    }

    /** 本人在本项目创建的作业，按 id 倒序。各有效行的患者已不在本人数据范围内的作业不返回，与单个作业的查询同口径。 */
    @Transactional
    public Page<View> page(long project, int pageNo, int pageSize) {
        long actor = authorize(project);
        long offset = ResearchAccessService.offset(pageNo, pageSize);
        long count = imports.count(project, actor);
        List<View> items = new ArrayList<>();
        for (Job job : imports.list(project, actor, offset, pageSize)) {
            var rows = imports.rows(Long.parseLong(job.id()));
            if (rows.stream().allMatch(row -> visible(project, actor, row))) {
                items.add(view(job, rows));
            }
        }
        audit.append(
                AuditEntry.dataAccess("research", "BATCH_QUERY")
                        .objectType("rs_import_job")
                        .objectId(String.valueOf(project))
                        .description("查询研究导入作业")
                        .recordCount((long) items.size())
                        .build());
        return new Page<>(items, count, pageNo, pageSize);
    }

    @Transactional
    public View view(long project, long id) {
        long actor = authorize(project);
        Job job = requireJob(project, id, actor);
        var rows = imports.rows(id);
        visibleRows(project, actor, rows);
        audit.append(
                AuditEntry.dataAccess("research", "BATCH_QUERY")
                        .objectType("rs_import_job")
                        .objectId(job.id())
                        .description("查看研究导入预检结果")
                        .recordCount((long) rows.size())
                        .build());
        return view(job, rows);
    }

    @Transactional
    public View confirm(long project, long id, int version) {
        long actor = authorize(project);
        Job job = requireJob(project, id, actor);
        var rows = imports.rows(id);
        visibleRows(project, actor, rows);
        if ("COMMITTED".equals(job.status()) && version == job.version() - 1)
            return view(job, rows);
        checkVersion(job, version);
        if (!"READY".equals(job.status())) throw state("存在校验问题，请修正后重试");
        for (Row row : rows) {
            var record =
                    records.importRecord(
                            project,
                            row.patientId(),
                            row.enrollmentId(),
                            row.nodeId(),
                            row.visitDate(),
                            answers(row));
            imports.link(id, row.rowNo(), Long.parseLong(record.id()));
        }
        imports.state(id, "COMMITTED");
        log(id, "RESEARCH_IMPORT_CONFIRM", rows.size());
        return view(requireJob(project, id, actor), imports.rows(id));
    }

    @Transactional
    public View rollback(long project, long id, int version) {
        long actor = authorize(project);
        Job job = requireJob(project, id, actor);
        var rows = imports.rows(id);
        visibleRows(project, actor, rows);
        if ("ROLLED_BACK".equals(job.status()) && version == job.version() - 1)
            return view(job, rows);
        checkVersion(job, version);
        if (!"COMMITTED".equals(job.status())) throw state("只有已提交的导入可以撤回");
        for (Row row : rows) {
            if (!"ACTIVE".equals(scope.lockEnrollment(row.enrollmentId())))
                throw state("导入作业包含已结束的研究入组，无法整批撤回");
            if (row.recordId() == null
                    || imports.rollback(project, row.enrollmentId(), row.recordId(), actor) != 1)
                throw state("本次导入记录已变更或有关联资料，无法整批撤回");
        }
        imports.state(id, "ROLLED_BACK");
        log(id, "RESEARCH_IMPORT_ROLLBACK", rows.size());
        return view(requireJob(project, id, actor), rows);
    }

    private View replace(long project, long id, long actor, InputStream input) {
        workbook.read(project, input, row -> imports.insert(id, row));
        var rows = imports.rows(id);
        imports.state(id, rows.stream().anyMatch(row -> row.issue() != null) ? "INVALID" : "READY");
        log(id, "RESEARCH_IMPORT_STAGE", rows.size());
        return view(requireJob(project, id, actor), rows);
    }

    private long authorize(long project) {
        long actor = ResearchAccessService.hospital().userId();
        legacyImport.requireFeatureEnabled();
        if (enrollments.member(project, actor) == null) throw missing();
        return actor;
    }

    private Job requireJob(long project, long id, long actor) {
        Job job = imports.lock(project, id, actor);
        if (job == null) throw missing();
        return job;
    }

    private void visibleRows(long project, long actor, List<Row> rows) {
        for (Row row : rows) {
            if (!visible(project, actor, row)) throw missing();
        }
    }

    /** 预检有问题的行没有有效目标，不参与范围判断；有效行的入组必须仍属于本项目且在本人数据范围内。 */
    private boolean visible(long project, long actor, Row row) {
        if (row.issue() != null) return true;
        var target =
                scope.visible(row.patientId())
                        ? scope.context(row.enrollmentId(), row.patientId(), actor)
                        : null;
        return target != null && target.projectId() == project;
    }

    private Map<String, Object> answers(Row row) {
        try {
            return json.readValue(row.answers(), new TypeReference<Map<String, Object>>() {});
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("研究导入暂存格式无效", ex);
        }
    }

    private static View view(Job job, List<Row> rows) {
        var issues =
                rows.stream()
                        .filter(row -> row.issue() != null)
                        .map(row -> new Issue(row.rowNo(), row.issue()))
                        .sorted(java.util.Comparator.comparingInt(Issue::rowNo))
                        .toList();
        return new View(
                job.id(),
                job.status(),
                job.version(),
                rows.size(),
                issues,
                job.createdAt() == null
                        ? null
                        : job.createdAt().atZone(ZoneId.of("Asia/Shanghai")).toOffsetDateTime());
    }

    private void log(long id, String event, int count) {
        audit.append(
                AuditEntry.operation("research", event)
                        .objectType("rs_import_job")
                        .objectId(String.valueOf(id))
                        .description("变更研究导入作业")
                        .recordCount((long) count)
                        .build());
    }

    private static void checkVersion(Job job, int expected) {
        if (job.version() != expected)
            throw new ApiException(
                    409, 40900, "研究导入作业已变化", Map.of("currentVersion", job.version()));
    }

    private static ApiException missing() {
        return new ApiException(404, 40400, "研究导入作业不存在或不可访问");
    }

    private static ApiException state(String message) {
        return new ApiException(409, 40901, message);
    }
}
