package com.crdp.followup.research.app;

import com.crdp.followup.patient.app.BaselineLockService.LockView;
import com.crdp.followup.patient.app.BaselineSectionService.BaselineView;
import com.crdp.followup.patient.app.BaselineSectionService.DiffFieldView;
import com.crdp.followup.patient.app.BaselineSectionService.DraftCommand;
import com.crdp.followup.patient.app.BaselineSectionService.DraftConflictView;
import com.crdp.followup.patient.app.BaselineSectionService.DraftSavedView;
import com.crdp.followup.patient.app.BaselineSectionService.SaveCommand;
import com.crdp.followup.patient.app.BaselineSectionService.SaveResultView;
import com.crdp.followup.patient.app.BaselineSectionService.SectionView;
import com.crdp.followup.patient.app.BaselineSectionService.WarningView;
import com.crdp.followup.research.infra.mapper.ResearchBaselineMapper;
import com.crdp.followup.research.infra.mapper.ResearchBaselineMapper.Context;
import com.crdp.followup.research.infra.mapper.ResearchBaselineMapper.Section;
import com.crdp.form.history.app.FieldHistoryService;
import com.crdp.form.history.domain.ChangeSource;
import com.crdp.form.record.app.FormService;
import com.crdp.form.record.app.FormService.FieldView;
import com.crdp.form.record.app.FormService.SchemaView;
import com.crdp.framework.audit.AuditEntry;
import com.crdp.framework.audit.AuditLogger;
import com.crdp.framework.web.ApiException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ResearchBaselineService {
    private static final String TYPE = "RS_BASELINE_SECTION";
    private final ResearchBaselineMapper baseline;
    private final ResearchBaselineGateway gateway;
    private final FormService forms;
    private final FieldHistoryService history;
    private final AuditLogger audit;
    private final ObjectMapper json;

    public ResearchBaselineService(
            ResearchBaselineMapper baseline,
            ResearchBaselineGateway gateway,
            FormService forms,
            FieldHistoryService history,
            AuditLogger audit,
            ObjectMapper json) {
        this.baseline = baseline;
        this.gateway = gateway;
        this.forms = forms;
        this.history = history;
        this.audit = audit;
        this.json = json;
    }

    public record View(BaselineView baseline, SchemaView schema, boolean active) {}

    @Transactional
    public View view(long patient, long id) {
        Context context = context(patient, id);
        SchemaView schema = schema(context);
        var rows = byCategory(id);
        var values = merged(rows);
        var progress =
                forms.progress(context.formCode(), context.formVersion(), values, Map.of())
                        .categories();
        var sections =
                schema.categories().stream()
                        .map(c -> sectionView(c.key(), rows.get(c.key())))
                        .toList();
        return new View(
                new BaselineView(
                        context.formCode(),
                        context.formVersion(),
                        lockView(id),
                        sections,
                        progress),
                schema,
                "ACTIVE".equals(context.status()));
    }

    @Transactional
    public DraftSavedView draft(long patient, long id, String category, DraftCommand command) {
        if (command.baseVersion() == null
                || command.changes() == null
                || command.changes().isEmpty()) throw invalid("草稿须携带版本及变更字段");
        Context context = writable(patient, id);
        var keys = keys(schema(context), category);
        checkKeys(command.changes(), keys);
        Section current = byCategory(id).get(category);
        checkVersion(current, command.baseVersion(), context, command.changes());
        Map<String, Object> values = read(current == null ? null : current.data());
        command.changes()
                .forEach(
                        (key, value) -> {
                            if (value == null) values.remove(key);
                            else values.put(key, value);
                        });
        Map<String, Object> gated =
                forms.writeGateData(context.formCode(), context.formVersion(), values);
        baseline.write(
                id,
                category,
                encode(select(gated, keys)),
                current == null ? null : current.savedData(),
                true,
                actor());
        log(
                id,
                Boolean.TRUE.equals(command.overwrite())
                        ? "BASELINE_DRAFT_OVERWRITE"
                        : "BASELINE_DRAFT_SAVE",
                "暂存研究基线");
        Section saved = byCategory(id).get(category);
        return new DraftSavedView(saved.version(), time(saved.updatedAt()));
    }

    @Transactional
    public SaveResultView save(long patient, long id, String category, SaveCommand command) {
        if (command.baseVersion() == null || command.data() == null) throw invalid("保存须携带版本及表单数据");
        Context context = writable(patient, id);
        var keys = keys(schema(context), category);
        checkKeys(command.data(), keys);
        var rows = byCategory(id);
        Section current = rows.get(category);
        checkVersion(current, command.baseVersion(), context, command.data());
        rows.remove(category);
        var values = merged(rows);
        values.putAll(command.data());
        var gated = forms.writeGateData(context.formCode(), context.formVersion(), values);
        var warnings =
                forms.validateResearchFields(
                        context.formCode(), context.formVersion(), gated, keys, category);
        var stripped =
                forms.stripHiddenFields(context.formCode(), context.formVersion(), gated, Map.of());
        var saved = select(stripped.data(), keys);
        String encoded = encode(saved);
        baseline.write(id, category, encoded, encoded, false, actor());
        Section updated = byCategory(id).get(category);
        history.logChanges(
                TYPE,
                updated.id(),
                context.formCode(),
                context.formVersion(),
                read(current == null ? null : current.savedData()),
                saved,
                ChangeSource.USER,
                "保存研究基线分节");
        log(id, "BASELINE_SECTION_SAVE", "保存研究基线分节");
        return new SaveResultView(
                sectionView(category, updated),
                warnings.stream().map(w -> new WarningView(w.key(), w.message())).toList());
    }

    @Transactional
    public LockView changeLock(long patient, long id, boolean locked, String reason) {
        context(patient, id);
        requireActive(id);
        String normalized = reason == null ? "" : reason.strip();
        if (normalized.length() > 255 || (!locked && normalized.isEmpty()))
            throw invalid("解锁需填写原因，原因不超过 255 字");
        baseline.changeLock(id, locked, normalized.isEmpty() ? null : normalized, actor());
        log(id, locked ? "BASELINE_LOCK" : "BASELINE_UNLOCK", "变更研究基线锁定状态");
        return lockView(id);
    }

    private Context writable(long patient, long id) {
        Context result = context(patient, id);
        requireActive(id);
        if (lockView(id).locked()) throw new ApiException(409, 40901, "研究基线已锁定");
        return result;
    }

    private void requireActive(long id) {
        if (!"ACTIVE".equals(gateway.lockEnrollment(id)))
            throw new ApiException(409, 40901, "本次研究入组已结束");
    }

    private Context context(long patient, long id) {
        long actor = actor();
        Context entry = gateway.visible(patient) ? gateway.context(id, patient, actor) : null;
        if (entry == null) throw new ApiException(404, 40400, "研究入组不存在或不可访问");
        return entry;
    }

    private static long actor() {
        return ResearchAccessService.hospital().userId();
    }

    private SchemaView schema(Context context) {
        return forms.researchSchema(context.formCode(), context.formVersion());
    }

    private static Set<String> keys(SchemaView schema, String category) {
        return schema.categories().stream()
                .filter(c -> c.key().equals(category))
                .findFirst()
                .orElseThrow(() -> new ApiException(404, 40400, "研究基线分类不存在"))
                .fields()
                .stream()
                .map(FieldView::key)
                .collect(Collectors.toSet());
    }

    private static void checkKeys(Map<String, Object> data, Set<String> keys) {
        if (!keys.containsAll(data.keySet())) throw invalid("分节包含不属于本分类或不可录入的字段");
    }

    private static Map<String, Object> select(Map<String, Object> data, Set<String> keys) {
        Map<String, Object> result = new LinkedHashMap<>(data);
        result.keySet().retainAll(keys);
        return result;
    }

    private Map<String, Section> byCategory(long id) {
        return gateway.sections(id).stream()
                .collect(Collectors.toMap(Section::categoryKey, Function.identity()));
    }

    private Map<String, Object> merged(Map<String, Section> rows) {
        Map<String, Object> values = new LinkedHashMap<>();
        rows.values().forEach(section -> values.putAll(read(section.data())));
        return values;
    }

    private SectionView sectionView(String category, Section row) {
        if (row == null)
            return new SectionView(
                    category, null, 0, "EMPTY", Map.of(), Map.of(), null, null, false);
        var values = read(row.data());
        String status = values.isEmpty() ? "EMPTY" : row.hasDraft() ? "PARTIAL" : "DONE";
        return new SectionView(
                category,
                String.valueOf(row.id()),
                row.version(),
                status,
                values,
                Map.of(),
                row.updatedBy(),
                time(row.updatedAt()),
                row.hasDraft());
    }

    private LockView lockView(long id) {
        var lock = gateway.lockState(id);
        if (lock == null) return new LockView(false, null, null, null, null, null, null);
        String at = time(lock.changedAt());
        return lock.locked()
                ? new LockView(true, lock.reason(), lock.operator(), at, null, null, null)
                : new LockView(false, null, null, null, lock.reason(), lock.operator(), at);
    }

    private void checkVersion(
            Section row, int expected, Context context, Map<String, Object> mine) {
        int version = row == null ? 0 : row.version();
        if (version == expected) return;
        var data = read(row == null ? null : row.data());
        var labels = forms.fieldLabels(context.formCode(), context.formVersion());
        var diff =
                mine.entrySet().stream()
                        .filter(e -> !java.util.Objects.equals(e.getValue(), data.get(e.getKey())))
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
                "该记录已被他人更新",
                new DraftConflictView(
                        version,
                        row == null ? null : row.updatedBy(),
                        row == null ? null : time(row.updatedAt()),
                        diff));
    }

    private void log(long id, String event, String description) {
        audit.append(
                AuditEntry.operation("research", event)
                        .objectType("rs_enrollment")
                        .objectId(String.valueOf(id))
                        .description(description)
                        .build());
    }

    private Map<String, Object> read(String encoded) {
        if (encoded == null) return new LinkedHashMap<>();
        try {
            return json.readValue(encoded, new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("研究基线数据格式无效", ex);
        }
    }

    private String encode(Map<String, Object> data) {
        try {
            return json.writeValueAsString(data);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("研究基线数据无法序列化", ex);
        }
    }

    private static String time(LocalDateTime time) {
        return time.atZone(ZoneId.of("Asia/Shanghai")).toOffsetDateTime().toString();
    }

    private static ApiException invalid(String message) {
        return new ApiException(400, 40001, message);
    }
}
