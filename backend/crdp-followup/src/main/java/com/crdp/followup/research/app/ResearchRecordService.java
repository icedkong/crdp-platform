package com.crdp.followup.research.app;

import com.crdp.followup.compare.app.CompareRuleService;
import com.crdp.followup.compare.app.CompareRuleService.RuleView;
import com.crdp.followup.compare.app.CompareSourceService.PreviousView;
import com.crdp.followup.notice.app.ResearchNoticeService;
import com.crdp.followup.patient.app.BaselineSectionService.DiffFieldView;
import com.crdp.followup.patient.app.BaselineSectionService.DraftConflictView;
import com.crdp.followup.plan.domain.PlanDateCalculator;
import com.crdp.followup.research.infra.mapper.ResearchBaselineMapper.Context;
import com.crdp.followup.research.infra.mapper.ResearchProjectMapper;
import com.crdp.followup.research.infra.mapper.ResearchRecordMapper;
import com.crdp.followup.research.infra.mapper.ResearchRecordMapper.PlanNode;
import com.crdp.followup.research.infra.mapper.ResearchRecordMapper.Row;
import com.crdp.followup.research.infra.mapper.ResearchRecordMapper.Task;
import com.crdp.followup.task.app.FollowupTaskCreationService;
import com.crdp.followup.task.domain.TaskStatusFlow;
import com.crdp.followup.task.infra.mapper.FollowupTaskInsertRow;
import com.crdp.followup.task.infra.mapper.FollowupTaskMapper;
import com.crdp.form.history.app.FieldHistoryService;
import com.crdp.form.history.domain.ChangeSource;
import com.crdp.form.record.app.FormService;
import com.crdp.form.record.app.FormService.SchemaView;
import com.crdp.form.rule.app.FieldIssue;
import com.crdp.framework.audit.AuditEntry;
import com.crdp.framework.audit.AuditLogger;
import com.crdp.framework.crypto.DigestService;
import com.crdp.framework.web.ApiException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ResearchRecordService {
    private static final Set<String> OPEN =
            Set.of("PENDING", "IN_PROGRESS", "OVERDUE", "LOST_CANDIDATE");
    private final ResearchBaselineGateway access;
    private final ResearchRecordMapper records;
    private final ResearchProjectMapper keys;
    private final FollowupTaskMapper tasks;
    private final FormService forms;
    private final FieldHistoryService history;
    private final AuditLogger audit;
    private final ObjectMapper json;
    private final DigestService digest;
    private final CompareRuleService compare;
    private final ResearchNoticeService notices;

    public ResearchRecordService(
            ResearchBaselineGateway access,
            ResearchRecordMapper records,
            ResearchProjectMapper keys,
            FollowupTaskMapper tasks,
            FormService forms,
            FieldHistoryService history,
            AuditLogger audit,
            ObjectMapper json,
            DigestService digest,
            CompareRuleService compare,
            ResearchNoticeService notices) {
        this.access = access;
        this.records = records;
        this.keys = keys;
        this.tasks = tasks;
        this.forms = forms;
        this.history = history;
        this.audit = audit;
        this.json = json;
        this.digest = digest;
        this.compare = compare;
        this.notices = notices;
    }

    public record RecordView(
            String id,
            String taskId,
            String source,
            LocalDate visitDate,
            String formCode,
            int formVersion,
            String status,
            int version,
            String updatedAt,
            String nodeName) {}

    public record Comparison(PreviousView previous, List<RuleView> rules) {}

    public record Detail(
            RecordView record,
            SchemaView schema,
            Map<String, Object> data,
            boolean active,
            String projectName) {}

    public record TaskView(
            String id,
            String nodeId,
            String taskType,
            String formCode,
            Integer formVersion,
            String status,
            LocalDate planDate,
            LocalDate windowStart,
            LocalDate windowEnd,
            String recordId,
            String nodeName) {}

    public record DraftResult(int version, String savedAt) {}

    public record SubmitResult(RecordView record, List<FieldIssue> warnings) {}

    @Transactional
    public ResearchAccessService.Page<TaskView> taskList(
            long patient, long enrollment, int page, int size) {
        context(patient, enrollment);
        var items =
                records.tasks(enrollment, ResearchAccessService.offset(page, size), size).stream()
                        .map(ResearchRecordService::view)
                        .toList();
        long count = records.taskCount(enrollment);
        batch(enrollment, count);
        return new ResearchAccessService.Page<>(items, count, page, size);
    }

    @Transactional
    public ResearchAccessService.Page<RecordView> list(
            long patient, long enrollment, int page, int size) {
        context(patient, enrollment);
        var items =
                records.history(enrollment, ResearchAccessService.offset(page, size), size).stream()
                        .map(ResearchRecordService::view)
                        .toList();
        long count = records.recordCount(enrollment);
        batch(enrollment, count);
        return new ResearchAccessService.Page<>(items, count, page, size);
    }

    @Transactional
    public Detail detail(long patient, long enrollment, long id) {
        var entry = context(patient, enrollment);
        return detail(record(enrollment, id), entry);
    }

    @Transactional
    public Detail previous(long patient, long enrollment, long id) {
        var entry = context(patient, enrollment);
        Row current = record(enrollment, id);
        LocalDate date = current.visitDate() == null ? today() : current.visitDate();
        Row previous = records.previous(entry.projectId(), patient, current.formCode(), id, date);
        return previous == null ? null : detail(previous, entry);
    }

    @Transactional
    public Comparison comparison(long patient, long enrollment, long id) {
        var entry = context(patient, enrollment);
        Row current = record(enrollment, id);
        Set<String> allowed = keys(forms.researchSchema(current.formCode(), current.formVersion()));
        var rules =
                compare.evaluationRules(current.formCode()).stream()
                        .filter(rule -> allowed.contains(rule.targetField()))
                        .toList();
        if (rules.isEmpty()) return new Comparison(null, rules);
        LocalDate date = current.visitDate() == null ? today() : current.visitDate();
        Row previous = records.previous(entry.projectId(), patient, current.formCode(), id, date);
        if (previous == null) return new Comparison(null, rules);
        Set<String> references =
                rules.stream().map(RuleView::targetField).collect(Collectors.toSet());
        var values = select(detail(previous, entry).data(), references);
        if (values.isEmpty()) return new Comparison(null, rules);
        return new Comparison(
                PreviousView.followup(
                        previous.id(), previous.visitDate(), previous.source(), values),
                rules);
    }

    @Transactional
    public RecordView open(long patient, long enrollment, long taskId) {
        var entry = context(patient, enrollment);
        active(enrollment);
        Task task = task(enrollment, taskId);
        if (!"FORM".equals(task.taskType()) || task.formVersion() == null)
            throw invalid("所选任务没有采集表单");
        Row existing = records.taskRecord(enrollment, taskId);
        if (existing != null) return view(existing);
        requireOpen(task);
        return create(
                entry, task, task.nodeId(), task.formCode(), task.formVersion(), "TASK", null);
    }

    @Transactional
    public List<TaskView> candidates(
            long patient, long enrollment, long node, LocalDate visitDate) {
        context(patient, enrollment);
        requireVisitDate(visitDate);
        var form = formNode(enrollment, node);
        var items =
                records
                        .candidates(
                                enrollment, node, form.formCode(), form.formVersion(), visitDate)
                        .stream()
                        .map(ResearchRecordService::view)
                        .toList();
        batch(enrollment, items.size());
        return items;
    }

    @Transactional
    public RecordView backfill(
            long patient, long enrollment, long node, LocalDate visitDate, Long taskId) {
        var entry = context(patient, enrollment);
        active(enrollment);
        requireVisitDate(visitDate);
        var form = formNode(enrollment, node);
        Task task = taskId == null ? null : task(enrollment, taskId);
        if (task != null) {
            if (task.occurrence() <= 0
                    || task.nodeId() != node
                    || !Objects.equals(task.formVersion(), form.formVersion())
                    || !Objects.equals(task.formCode(), form.formCode())
                    || visitDate.isBefore(task.windowStart())
                    || visitDate.isAfter(task.windowEnd())) throw invalid("补录日期或表单与所选任务不匹配");
            requireOpen(task);
            Row existing = records.taskRecord(enrollment, task.id());
            if (existing != null) {
                if ("BACKFILL".equals(existing.source()) && visitDate.equals(existing.visitDate()))
                    return view(existing);
                throw state("该任务已有录入记录");
            }
        }
        return create(
                entry, task, node, form.formCode(), form.formVersion(), "BACKFILL", visitDate);
    }

    @Transactional
    public TaskView temporary(
            long patient, long enrollment, long node, LocalDate date, int windowDays) {
        var entry = context(patient, enrollment);
        active(enrollment);
        var plan = records.node(enrollment, node);
        if (plan == null) throw missing();
        if ("FORM".equals(plan.taskType()) && plan.formVersion() == null)
            throw state("采集节点缺少固定表单版本");
        if (date == null || windowDays < 0 || windowDays > 365)
            throw invalid("请填写计划日期和 0 至 365 天的窗口宽度");
        LocalDate start = date.minusDays(windowDays);
        int occurrence = records.tempFloor(enrollment, node) - 1;
        var row =
                new FollowupTaskInsertRow(
                        plan.planEnrollmentId(),
                        patient,
                        plan.planId(),
                        node,
                        occurrence,
                        plan.taskType(),
                        plan.formCode(),
                        plan.ownerType(),
                        FollowupTaskCreationService.resolveAssignee(
                                plan.ownerType(), tasks.findOwnerContext(patient)),
                        date,
                        start,
                        start,
                        date.plusDays(windowDays),
                        start,
                        "TEMP",
                        "PENDING",
                        0,
                        today(),
                        actor());
        row.bindResearch(entry.projectId(), enrollment, plan.formVersion());
        tasks.insertTask(row);
        notices.publish(ResearchNoticeService.OPENED, row.getId());
        log("RESEARCH_TEMP_TASK", enrollment, row.getId());
        return view(task(enrollment, row.getId()));
    }

    @Transactional
    public DraftResult draft(
            long patient,
            long enrollment,
            long id,
            int baseVersion,
            Map<String, Object> changes,
            boolean overwrite) {
        context(patient, enrollment);
        active(enrollment);
        if (changes == null || changes.isEmpty()) throw invalid("暂存须提供变更字段");
        Row current = record(enrollment, id);
        draftState(current);
        var schema = forms.researchSchema(current.formCode(), current.formVersion());
        Set<String> allowed = keys(schema);
        checkFields(changes, allowed);
        checkVersion(current, baseVersion, changes);
        Map<String, Object> values = read(current.data());
        changes.forEach(
                (key, value) -> {
                    if (value == null) values.remove(key);
                    else values.put(key, value);
                });
        var clean = gate(current, values, allowed);
        records.draft(enrollment, id, encode(clean), actor());
        log(overwrite ? "RESEARCH_DRAFT_OVERWRITE" : "RESEARCH_DRAFT_SAVE", enrollment, id);
        Row saved = record(enrollment, id);
        return new DraftResult(saved.version(), time(saved.updatedAt()));
    }

    /** 报告映射写入草稿并按报告来源登记字段变化。 */
    @Transactional
    public DraftResult applyReport(
            long patient, long enrollment, long id, int version, Map<String, Object> changes) {
        context(patient, enrollment);
        active(enrollment);
        Row before = record(enrollment, id);
        var result = draft(patient, enrollment, id, version, changes, false);
        Row after = record(enrollment, id);
        history.logChanges(
                FieldHistoryService.FU_RECORD,
                id,
                before.formCode(),
                before.formVersion(),
                read(before.data()),
                read(after.data()),
                ChangeSource.REPORT,
                "研究报告映射写入");
        log("RESEARCH_REPORT_MAP", enrollment, id);
        return result;
    }

    @Transactional
    public SubmitResult submit(
            long patient,
            long enrollment,
            long id,
            int baseVersion,
            LocalDate visitDate,
            Map<String, Object> data) {
        return submitRecord(
                patient, enrollment, id, baseVersion, visitDate, data, ChangeSource.USER);
    }

    private SubmitResult submitRecord(
            long patient,
            long enrollment,
            long id,
            int baseVersion,
            LocalDate visitDate,
            Map<String, Object> data,
            ChangeSource source) {
        context(patient, enrollment);
        active(enrollment);
        if (data == null) throw invalid("提交须提供表单数据");
        Row current = record(enrollment, id);
        LocalDate date = "BACKFILL".equals(current.source()) ? current.visitDate() : visitDate;
        if ("BACKFILL".equals(current.source()) && visitDate != null && !visitDate.equals(date))
            throw invalid("补录日期须与创建补录时一致");
        requireVisitDate(date);
        String fingerprint =
                digest.hashHex(
                        encode(
                                Map.of(
                                        "version",
                                        baseVersion,
                                        "date",
                                        date.toString(),
                                        "data",
                                        data)));
        if ("SUBMITTED".equals(current.status()) && fingerprint.equals(current.submitDigest()))
            return new SubmitResult(view(current), List.of());
        draftState(current);
        var schema = forms.researchSchema(current.formCode(), current.formVersion());
        Set<String> allowed = keys(schema);
        checkFields(data, allowed);
        checkVersion(current, baseVersion, data);
        var validated = gate(current, data, allowed);
        var warnings =
                forms.validateResearchFields(
                        current.formCode(), current.formVersion(), validated, allowed, null);
        var clean =
                select(
                        forms.stripHiddenFields(
                                        current.formCode(),
                                        current.formVersion(),
                                        validated,
                                        Map.of())
                                .data(),
                        allowed);
        if (current.taskId() != null) {
            var task = task(enrollment, current.taskId());
            String kind = TaskStatusFlow.completeKindOf(task.windowStart(), task.windowEnd(), date);
            if (records.complete(enrollment, task.id(), id, actor(), kind) != 1)
                throw state("任务状态已变化，不能提交");
            if (task.occurrence() > 0) records.recordVisit(enrollment, date);
        }
        records.submit(enrollment, id, encode(clean), date, actor(), fingerprint);
        history.logChanges(
                FieldHistoryService.FU_RECORD,
                id,
                current.formCode(),
                current.formVersion(),
                read(current.data()),
                clean,
                source,
                "提交研究随访记录");
        log("RESEARCH_RECORD_SUBMIT", enrollment, id);
        return new SubmitResult(view(record(enrollment, id)), warnings);
    }

    /** 导入只解析已授权项目中明确指定的入组和节点。 */
    SchemaView importSchema(
            long project, long patient, long enrollment, long node, LocalDate date) {
        var target = context(patient, enrollment);
        if (target.projectId() != project) throw missing();
        if (!"ACTIVE".equals(target.status())) throw state("本次研究入组已结束");
        requireVisitDate(date);
        var form = formNode(enrollment, node);
        return forms.researchSchema(form.formCode(), form.formVersion());
    }

    @Transactional
    public RecordView importRecord(
            long project,
            long patient,
            long enrollment,
            long node,
            LocalDate date,
            Map<String, Object> answers) {
        importSchema(project, patient, enrollment, node, date);
        var row = backfill(patient, enrollment, node, date, null);
        return submitRecord(
                        patient,
                        enrollment,
                        Long.parseLong(row.id()),
                        0,
                        date,
                        answers,
                        ChangeSource.IMPORT)
                .record();
    }

    private RecordView create(
            Context entry,
            Task task,
            long node,
            String code,
            int version,
            String source,
            LocalDate date) {
        Long taskId = task == null ? null : task.id();
        records.create(
                entry.patientId(),
                taskId,
                source,
                date,
                code,
                version,
                actor(),
                entry.id(),
                entry.projectId(),
                node);
        long id = keys.insertedId();
        if (task != null && records.link(entry.id(), taskId, id) != 1) throw state("任务已有录入记录");
        log("RESEARCH_RECORD_CREATE", entry.id(), id);
        return view(record(entry.id(), id));
    }

    private Context context(long patient, long enrollment) {
        long actor = actor();
        Context entry = access.visible(patient) ? access.context(enrollment, patient, actor) : null;
        if (entry == null) throw missing();
        return entry;
    }

    private void active(long enrollment) {
        if (!"ACTIVE".equals(access.lockEnrollment(enrollment))) throw state("本次研究入组已结束");
    }

    private PlanNode formNode(long enrollment, long node) {
        var result = records.node(enrollment, node);
        if (result == null) throw missing();
        if (!"FORM".equals(result.taskType()) || result.formVersion() == null)
            throw invalid("所选节点没有采集表单");
        return result;
    }

    private Task task(long enrollment, long id) {
        Task task = records.task(enrollment, id);
        if (task == null) throw missing();
        return task;
    }

    private Row record(long enrollment, long id) {
        Row row = records.record(enrollment, id);
        if (row == null) throw missing();
        return row;
    }

    private Detail detail(Row row, Context entry) {
        var schema = forms.researchSchema(row.formCode(), row.formVersion());
        return new Detail(
                view(row),
                schema,
                select(read(row.data()), keys(schema)),
                "ACTIVE".equals(entry.status()),
                entry.projectName());
    }

    private Map<String, Object> gate(Row row, Map<String, Object> data, Set<String> keys) {
        return select(forms.writeGateData(row.formCode(), row.formVersion(), data), keys);
    }

    private static Set<String> keys(SchemaView schema) {
        return schema.categories().stream()
                .flatMap(c -> c.fields().stream())
                .map(FormService.FieldView::key)
                .collect(Collectors.toSet());
    }

    private static Map<String, Object> select(Map<String, Object> data, Set<String> allowed) {
        var selected = new LinkedHashMap<>(data);
        selected.keySet().retainAll(allowed);
        return selected;
    }

    private static void checkFields(Map<String, Object> changes, Set<String> allowed) {
        if (!allowed.containsAll(changes.keySet())) throw invalid("包含不属于本研究表单或不可采集的字段");
    }

    private void checkVersion(Row row, int expected, Map<String, Object> changes) {
        if (row.version() == expected) return;
        var data = read(row.data());
        var labels = forms.fieldLabels(row.formCode(), row.formVersion());
        var diff =
                changes.entrySet().stream()
                        .filter(e -> !Objects.equals(e.getValue(), data.get(e.getKey())))
                        .map(
                                e ->
                                        new DiffFieldView(
                                                e.getKey(),
                                                labels.getOrDefault(e.getKey(), e.getKey()),
                                                e.getValue(),
                                                data.get(e.getKey())))
                        .toList();
        throw new ApiException(
                409,
                40900,
                "随访记录版本已变更",
                new DraftConflictView(row.version(), null, time(row.updatedAt()), diff));
    }

    private static void draftState(Row row) {
        if (!"DRAFT".equals(row.status())) throw state("记录已提交");
    }

    private static void requireOpen(Task task) {
        if (!OPEN.contains(task.status())) throw state("任务状态不允许录入");
    }

    private Map<String, Object> read(String value) {
        if (value == null) return new LinkedHashMap<>();
        try {
            return json.readValue(value, new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("研究随访记录数据无效", ex);
        }
    }

    private String encode(Object data) {
        try {
            return json.writer()
                    .with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                    .writeValueAsString(data);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("研究随访记录无法序列化", ex);
        }
    }

    private void batch(long enrollment, long count) {
        audit.append(
                AuditEntry.dataAccess("research", "BATCH_QUERY")
                        .objectType("rs_enrollment")
                        .objectId(String.valueOf(enrollment))
                        .description("查询研究随访任务或记录")
                        .recordCount(count)
                        .build());
    }

    private void log(String event, long enrollment, long id) {
        audit.append(
                AuditEntry.operation("research", event)
                        .objectType("rs_enrollment")
                        .objectId(String.valueOf(enrollment))
                        .description("变更研究随访任务或记录")
                        .afterJson("{\"id\":" + id + "}")
                        .build());
    }

    private static long actor() {
        return ResearchAccessService.hospital().userId();
    }

    private static LocalDate today() {
        return PlanDateCalculator.businessToday(Instant.now());
    }

    private static void requireVisitDate(LocalDate date) {
        if (date == null || date.isAfter(today())) throw invalid("请选择有效的实际随访日期");
    }

    private static String time(LocalDateTime time) {
        return time.atZone(ZoneId.of("Asia/Shanghai")).toOffsetDateTime().toString();
    }

    private static String id(Long value) {
        return value == null ? null : value.toString();
    }

    private static RecordView view(Row row) {
        return new RecordView(
                id(row.id()),
                id(row.taskId()),
                row.source(),
                row.visitDate(),
                row.formCode(),
                row.formVersion(),
                row.status(),
                row.version(),
                time(row.updatedAt()),
                row.nodeName());
    }

    private static TaskView view(Task task) {
        return new TaskView(
                id(task.id()),
                id(task.nodeId()),
                task.taskType(),
                task.formCode(),
                task.formVersion(),
                task.status(),
                task.planDate(),
                task.windowStart(),
                task.windowEnd(),
                id(task.recordId()),
                task.nodeName());
    }

    private static ApiException invalid(String msg) {
        return new ApiException(400, 40001, msg);
    }

    private static ApiException state(String msg) {
        return new ApiException(409, 40901, msg);
    }

    private static ApiException missing() {
        return new ApiException(404, 40400, "研究入组或记录不存在或不可访问");
    }
}
