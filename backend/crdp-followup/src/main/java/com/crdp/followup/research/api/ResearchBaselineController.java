package com.crdp.followup.research.api;

import com.crdp.followup.patient.app.BaselineLockService.LockView;
import com.crdp.followup.patient.app.BaselineSectionService.DraftCommand;
import com.crdp.followup.patient.app.BaselineSectionService.DraftSavedView;
import com.crdp.followup.patient.app.BaselineSectionService.SaveCommand;
import com.crdp.followup.patient.app.BaselineSectionService.SaveResultView;
import com.crdp.followup.research.app.ResearchBaselineService;
import com.crdp.framework.security.RequireModule;
import com.crdp.framework.security.RequiresPermission;
import com.crdp.framework.web.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/hospital/research/patients/{patient}/enrollments/{enrollment}/baseline")
public class ResearchBaselineController {
    private final ResearchBaselineService service;

    public ResearchBaselineController(ResearchBaselineService service) {
        this.service = service;
    }

    @GetMapping
    @RequireModule("research")
    @RequiresPermission("research:baseline:view")
    public ApiResponse<ResearchBaselineService.View> view(
            @PathVariable long patient, @PathVariable long enrollment) {
        return ApiResponse.ok(service.view(patient, enrollment));
    }

    @PutMapping("/sections/{category}/draft")
    @RequireModule("research")
    @RequiresPermission("research:baseline:edit")
    public ApiResponse<DraftSavedView> draft(
            @PathVariable long patient,
            @PathVariable long enrollment,
            @PathVariable String category,
            @RequestBody DraftCommand command) {
        return ApiResponse.ok(service.draft(patient, enrollment, category, command));
    }

    @PutMapping("/sections/{category}")
    @RequireModule("research")
    @RequiresPermission("research:baseline:edit")
    public ApiResponse<SaveResultView> save(
            @PathVariable long patient,
            @PathVariable long enrollment,
            @PathVariable String category,
            @RequestBody SaveCommand command) {
        return ApiResponse.ok(service.save(patient, enrollment, category, command));
    }

    public record ChangeLock(@NotNull Boolean locked, String reason) {}

    @PutMapping("/lock")
    @RequireModule("research")
    @RequiresPermission("research:baseline:lock")
    public ApiResponse<LockView> lock(
            @PathVariable long patient,
            @PathVariable long enrollment,
            @Valid @RequestBody ChangeLock command) {
        return ApiResponse.ok(
                service.changeLock(patient, enrollment, command.locked(), command.reason()));
    }
}
