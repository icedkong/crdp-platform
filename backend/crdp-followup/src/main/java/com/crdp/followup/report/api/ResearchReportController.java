package com.crdp.followup.report.api;

import com.crdp.followup.file.app.FileUploadService.FileUploadView;
import com.crdp.followup.report.app.MobileUploadService;
import com.crdp.followup.report.app.ReportMappingService;
import com.crdp.followup.report.app.ReportService;
import com.crdp.followup.report.app.ResearchReportService;
import com.crdp.followup.research.app.ResearchRecordService.DraftResult;
import com.crdp.framework.security.RequireModule;
import com.crdp.framework.security.RequiresPermission;
import com.crdp.framework.web.ApiResponse;
import java.io.IOException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/hospital/research")
public class ResearchReportController {
    private static final String TARGET =
            "/patients/{patient}/enrollments/{enrollment}/records/{record}";
    private final ResearchReportService reports;
    private final MobileUploadService mobile;

    public ResearchReportController(ResearchReportService reports, MobileUploadService mobile) {
        this.reports = reports;
        this.mobile = mobile;
    }

    @GetMapping(TARGET + "/reports")
    @RequireModule("research")
    @RequiresPermission("research:report:view")
    public ApiResponse<ResearchReportService.Page> list(
            @PathVariable long patient,
            @PathVariable long enrollment,
            @PathVariable long record,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ApiResponse.ok(reports.list(patient, enrollment, record, pageNo, pageSize));
    }

    @PostMapping(TARGET + "/files")
    @RequireModule("research")
    @RequiresPermission("research:report:upload")
    public ApiResponse<FileUploadView> upload(
            @PathVariable long patient,
            @PathVariable long enrollment,
            @PathVariable long record,
            @RequestParam("file") MultipartFile file)
            throws IOException {
        return ApiResponse.ok(
                reports.upload(
                        patient, enrollment, record, file.getOriginalFilename(), file.getBytes()));
    }

    @PostMapping(TARGET + "/reports")
    @RequireModule("research")
    @RequiresPermission("research:report:upload")
    public ApiResponse<ReportService.CreatedView> create(
            @PathVariable long patient,
            @PathVariable long enrollment,
            @PathVariable long record,
            @RequestBody ReportService.CreateRequest request) {
        return ApiResponse.ok(reports.create(patient, enrollment, record, request, null));
    }

    @GetMapping(TARGET + "/reports/{report}/mapping/preview")
    @RequireModule("research")
    @RequiresPermission("research:report:map")
    public ApiResponse<ReportMappingService.PreviewView> preview(
            @PathVariable long patient,
            @PathVariable long enrollment,
            @PathVariable long record,
            @PathVariable long report) {
        return ApiResponse.ok(reports.preview(patient, enrollment, record, report));
    }

    @PostMapping(TARGET + "/reports/{report}/mapping/confirm")
    @RequireModule("research")
    @RequiresPermission("research:report:map")
    public ApiResponse<DraftResult> confirm(
            @PathVariable long patient,
            @PathVariable long enrollment,
            @PathVariable long record,
            @PathVariable long report,
            @RequestBody ReportMappingService.ConfirmCommand command) {
        return ApiResponse.ok(reports.confirm(patient, enrollment, record, report, command));
    }

    @PostMapping(TARGET + "/upload-tokens")
    @RequireModule("research")
    @RequiresPermission("research:report:upload")
    public ApiResponse<MobileUploadService.IssueView> issue(
            @PathVariable long patient, @PathVariable long enrollment, @PathVariable long record) {
        return ApiResponse.ok(mobile.issueResearch(patient, enrollment, record));
    }

    @GetMapping("/upload-tokens/{token}")
    @RequireModule("research")
    @RequiresPermission("research:report:upload")
    public ApiResponse<MobileUploadService.StatusView> status(@PathVariable String token) {
        return ApiResponse.ok(mobile.status(token));
    }
}
