package com.crdp.followup.report.app;

import com.crdp.followup.file.app.FileUploadService;
import com.crdp.followup.file.infra.mapper.SysFileMapper;
import com.crdp.followup.report.infra.mapper.ResearchReportMapper;
import com.crdp.followup.research.app.ResearchBaselineGateway;
import com.crdp.followup.research.app.ResearchRecordService;
import com.crdp.framework.audit.AuditEntry;
import com.crdp.framework.audit.AuditLogger;
import com.crdp.framework.security.CurrentSession;
import com.crdp.framework.security.SessionPrincipal;
import com.crdp.framework.web.ApiException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ResearchReportService {
    private final ResearchBaselineGateway access;
    private final ResearchRecordService records;
    private final ResearchReportMapper mapper;
    private final ReportService reports;
    private final ReportMappingService mappings;
    private final FileUploadService uploads;
    private final SysFileMapper files;
    private final AuditLogger audit;

    public ResearchReportService(
            ResearchBaselineGateway access,
            ResearchRecordService records,
            ResearchReportMapper mapper,
            ReportService reports,
            ReportMappingService mappings,
            FileUploadService uploads,
            SysFileMapper files,
            AuditLogger audit) {
        this.access = access;
        this.records = records;
        this.mapper = mapper;
        this.reports = reports;
        this.mappings = mappings;
        this.uploads = uploads;
        this.files = files;
        this.audit = audit;
    }

    /** 报告摘要视图；creatorName 是上传人显示名，createdAt 是北京时间（Asia/Shanghai）带时区的时间。 */
    public record ReportView(
            String id,
            String typeCode,
            String typeName,
            String nameSnapshot,
            LocalDate reportDate,
            String creatorName,
            OffsetDateTime createdAt) {}

    /** 列表项：报告摘要与附件。files 供预览与下载（格式、名称），fileIds 保留给既有调用方。 */
    public record Item(
            ReportView report, List<String> fileIds, List<ResearchReportMapper.FileView> files) {}

    private static ReportView view(ResearchReportMapper.Summary row) {
        return new ReportView(
                row.id(),
                row.typeCode(),
                row.typeName(),
                row.nameSnapshot(),
                row.reportDate(),
                row.creatorName(),
                row.createdAt() == null
                        ? null
                        : row.createdAt().atZone(ZoneId.of("Asia/Shanghai")).toOffsetDateTime());
    }

    public record Page(List<Item> items, long total, int pageNo, int pageSize) {}

    @Transactional
    public ResearchReportTarget target(long patient, long enrollment, long record, boolean write) {
        SessionPrincipal actor = CurrentSession.requireHospital();
        if (!actor.hospital()
                || !access.visible(patient)
                || access.context(enrollment, patient, actor.userId()) == null) throw missing();
        if (write && !"ACTIVE".equals(access.lockEnrollment(enrollment)))
            throw new ApiException(409, 40901, "本次研究入组已结束");
        var detail = records.detail(patient, enrollment, record);
        return new ResearchReportTarget(enrollment, record, detail.record().formVersion());
    }

    @Transactional
    public Page list(long patient, long enrollment, long record, int page, int size) {
        target(patient, enrollment, record, false);
        if (page < 1 || size < 1 || size > 100) throw bad("分页参数无效");
        var items =
                mapper.list(enrollment, record, (long) (page - 1) * size, size).stream()
                        .map(
                                row ->
                                        new Item(
                                                view(row),
                                                mapper.files(Long.parseLong(row.id())),
                                                mapper.filesOf(Long.parseLong(row.id()))))
                        .toList();
        long total = mapper.count(enrollment, record);
        audit.append(
                AuditEntry.dataAccess("research", "BATCH_QUERY")
                        .objectType("FU_RECORD")
                        .objectId(String.valueOf(record))
                        .description("查询研究报告")
                        .recordCount(total)
                        .build());
        return new Page(items, total, page, size);
    }

    @Transactional
    public FileUploadService.FileUploadView upload(
            long patient, long enrollment, long record, String name, byte[] bytes) {
        target(patient, enrollment, record, true);
        var uploaded = uploads.upload(name, bytes);
        if (files.bindResearch(
                        Long.parseLong(uploaded.fileId()),
                        CurrentSession.requireHospital().userId(),
                        enrollment,
                        record)
                != 1) throw missing();
        return uploaded;
    }

    @Transactional
    public ReportService.CreatedView create(
            long patient,
            long enrollment,
            long record,
            ReportService.CreateRequest request,
            String digest) {
        var target = target(patient, enrollment, record, true);
        if (request == null) throw bad("请填写报告信息");
        var locations = request.locations();
        if (locations != null
                && locations.stream().anyMatch(location -> !matches(location, target)))
            throw missing();
        if (digest != null) {
            var existing = mapper.uploaded(enrollment, record, digest);
            if (existing != null)
                return new ReportService.CreatedView(
                        String.valueOf(existing.id()),
                        existing.typeCode(),
                        existing.typeName(),
                        existing.nameSnapshot(),
                        existing.reportDate(),
                        1,
                        mapper.files(existing.id()).size());
        }
        return reports.createResearch(patient, request, target, digest);
    }

    /** 手机端和电脑端都使用相同的整条记录锚点，不接受重新选择目标。 */
    static boolean matches(ReportService.LocationInput location, ResearchReportTarget target) {
        return location != null
                && ReportService.LINK_FOLLOWUP_RECORD.equals(location.linkType())
                && location.linkRecordId() != null
                && location.linkRecordId() == target.recordId()
                && location.anchorType() == null
                && location.anchorKey() == null
                && (location.anchorTemplateVersion() == null
                        || location.anchorTemplateVersion() == target.formVersion());
    }

    @Transactional
    public ReportMappingService.PreviewView preview(
            long patient, long enrollment, long record, long report) {
        var detail = records.detail(patient, enrollment, record);
        var head = mapper.head(enrollment, record, report);
        if (head == null || head.patientId() != patient) throw missing();
        return mappings.researchPreview(head, mapper.indicators(report), detail);
    }

    @Transactional
    public ResearchRecordService.DraftResult confirm(
            long patient,
            long enrollment,
            long record,
            long report,
            ReportMappingService.ConfirmCommand cmd) {
        target(patient, enrollment, record, true);
        if (cmd == null
                || cmd.targetVersion() == null
                || cmd.fieldKeys() == null
                || cmd.fieldKeys().isEmpty()) throw bad("请选择映射字段并携带目标版本");
        if (cmd.linkRecordId() != null && !String.valueOf(record).equals(cmd.linkRecordId()))
            throw missing();
        var choice =
                preview(patient, enrollment, record, report).mappings().stream()
                        .filter(m -> m.mappingId().equals(cmd.mappingId()))
                        .findFirst()
                        .orElseThrow(ResearchReportService::missing);
        if (choice.blockedReason() != null)
            throw new ApiException(409, 40901, choice.blockedReason());
        var selected = Set.copyOf(cmd.fieldKeys());
        var changes = new LinkedHashMap<String, Object>();
        for (var write : choice.candidates().getFirst().writes()) {
            if (!selected.contains(write.fieldKey())) continue;
            if (write.error() != null) throw bad(write.error());
            changes.put(write.fieldKey(), write.newValue());
        }
        if (!changes.keySet().equals(selected)) throw bad("字段不在映射写入清单中");
        return records.applyReport(patient, enrollment, record, cmd.targetVersion(), changes);
    }

    private static ApiException missing() {
        return new ApiException(404, 40400, "研究报告或目标不存在或不可访问");
    }

    private static ApiException bad(String msg) {
        return new ApiException(400, 40001, msg);
    }
}
