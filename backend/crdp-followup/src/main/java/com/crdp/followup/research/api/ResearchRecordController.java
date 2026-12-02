package com.crdp.followup.research.api;

import com.crdp.followup.research.app.ResearchAccessService.Page;
import com.crdp.followup.research.app.ResearchRecordService;
import com.crdp.followup.research.app.ResearchRecordService.Comparison;
import com.crdp.followup.research.app.ResearchRecordService.Detail;
import com.crdp.followup.research.app.ResearchRecordService.DraftResult;
import com.crdp.followup.research.app.ResearchRecordService.RecordView;
import com.crdp.followup.research.app.ResearchRecordService.SubmitResult;
import com.crdp.followup.research.app.ResearchRecordService.TaskView;
import com.crdp.framework.security.RequireModule;
import com.crdp.framework.security.RequiresPermission;
import com.crdp.framework.web.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/hospital/research/patients/{patient}/enrollments/{enrollment}")
public class ResearchRecordController {
    private final ResearchRecordService service;

    public ResearchRecordController(ResearchRecordService service) {
        this.service = service;
    }

    public record Temporary(
            @NotNull @Positive Long nodeId, @NotNull LocalDate planDate, Integer windowDays) {}

    public record Backfill(
            @NotNull @Positive Long nodeId, @NotNull LocalDate visitDate, @Positive Long taskId) {}

    public record Draft(
            @NotNull @PositiveOrZero Integer baseVersion,
            @NotNull Map<String, Object> changes,
            Boolean overwrite) {}

    public record Submit(
            @NotNull @PositiveOrZero Integer baseVersion,
            LocalDate visitDate,
            @NotNull Map<String, Object> data) {}

    @GetMapping("/tasks")
    @RequireModule("research")
    @RequiresPermission("research:record:view")
    public ApiResponse<Page<TaskView>> tasks(
            @PathVariable long patient,
            @PathVariable long enrollment,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ApiResponse.ok(service.taskList(patient, enrollment, pageNo, pageSize));
    }

    @PostMapping("/tasks/temporary")
    @RequireModule("research")
    @RequiresPermission("research:task:create")
    public ApiResponse<TaskView> temporary(
            @PathVariable long patient,
            @PathVariable long enrollment,
            @Valid @RequestBody Temporary command) {
        return ApiResponse.ok(
                service.temporary(
                        patient,
                        enrollment,
                        command.nodeId(),
                        command.planDate(),
                        command.windowDays() == null ? 7 : command.windowDays()));
    }

    @PostMapping("/tasks/{task}/record")
    @RequireModule("research")
    @RequiresPermission("research:record:edit")
    public ApiResponse<RecordView> open(
            @PathVariable long patient, @PathVariable long enrollment, @PathVariable long task) {
        return ApiResponse.ok(service.open(patient, enrollment, task));
    }

    @GetMapping("/records")
    @RequireModule("research")
    @RequiresPermission("research:record:view")
    public ApiResponse<Page<RecordView>> records(
            @PathVariable long patient,
            @PathVariable long enrollment,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ApiResponse.ok(service.list(patient, enrollment, pageNo, pageSize));
    }

    @GetMapping("/records/backfill-candidates")
    @RequireModule("research")
    @RequiresPermission("research:record:edit")
    public ApiResponse<List<TaskView>> candidates(
            @PathVariable long patient,
            @PathVariable long enrollment,
            @RequestParam long nodeId,
            @RequestParam LocalDate visitDate) {
        return ApiResponse.ok(service.candidates(patient, enrollment, nodeId, visitDate));
    }

    @PostMapping("/records/backfill")
    @RequireModule("research")
    @RequiresPermission("research:record:edit")
    public ApiResponse<RecordView> backfill(
            @PathVariable long patient,
            @PathVariable long enrollment,
            @Valid @RequestBody Backfill command) {
        return ApiResponse.ok(
                service.backfill(
                        patient,
                        enrollment,
                        command.nodeId(),
                        command.visitDate(),
                        command.taskId()));
    }

    @GetMapping("/records/{record}")
    @RequireModule("research")
    @RequiresPermission("research:record:view")
    public ApiResponse<Detail> detail(
            @PathVariable long patient, @PathVariable long enrollment, @PathVariable long record) {
        return ApiResponse.ok(service.detail(patient, enrollment, record));
    }

    @GetMapping("/records/{record}/previous")
    @RequireModule("research")
    @RequiresPermission("research:record:view")
    public ApiResponse<Detail> previous(
            @PathVariable long patient, @PathVariable long enrollment, @PathVariable long record) {
        return ApiResponse.ok(service.previous(patient, enrollment, record));
    }

    @GetMapping("/records/{record}/comparison")
    @RequireModule("research")
    @RequiresPermission("research:record:view")
    public ApiResponse<Comparison> comparison(
            @PathVariable long patient, @PathVariable long enrollment, @PathVariable long record) {
        return ApiResponse.ok(service.comparison(patient, enrollment, record));
    }

    @PutMapping("/records/{record}/draft")
    @RequireModule("research")
    @RequiresPermission("research:record:edit")
    public ApiResponse<DraftResult> draft(
            @PathVariable long patient,
            @PathVariable long enrollment,
            @PathVariable long record,
            @Valid @RequestBody Draft command) {
        return ApiResponse.ok(
                service.draft(
                        patient,
                        enrollment,
                        record,
                        command.baseVersion(),
                        command.changes(),
                        Boolean.TRUE.equals(command.overwrite())));
    }

    @PostMapping("/records/{record}/submit")
    @RequireModule("research")
    @RequiresPermission("research:record:edit")
    public ApiResponse<SubmitResult> submit(
            @PathVariable long patient,
            @PathVariable long enrollment,
            @PathVariable long record,
            @Valid @RequestBody Submit command) {
        return ApiResponse.ok(
                service.submit(
                        patient,
                        enrollment,
                        record,
                        command.baseVersion(),
                        command.visitDate(),
                        command.data()));
    }
}
