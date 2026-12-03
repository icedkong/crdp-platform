package com.crdp.followup.research.api;

import com.crdp.followup.research.app.ResearchAccessService.Page;
import com.crdp.followup.research.app.ResearchEnrollmentService;
import com.crdp.followup.research.domain.ResearchEnrollmentView;
import com.crdp.followup.research.infra.mapper.ResearchEnrollmentMapper;
import com.crdp.framework.security.RequireModule;
import com.crdp.framework.security.RequiresPermission;
import com.crdp.framework.web.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/hospital/research")
public class ResearchEnrollmentController {
    private final ResearchEnrollmentService service;

    public ResearchEnrollmentController(ResearchEnrollmentService service) {
        this.service = service;
    }

    public record Create(@NotNull @Positive Long patientId, @NotNull @Positive Long protocolId) {}

    @PostMapping("/projects/{project}/enrollments")
    @RequireModule("research")
    @RequiresPermission("research:enrollment:create")
    public ApiResponse<ResearchEnrollmentView> enroll(
            @PathVariable long project, @Valid @RequestBody Create body) {
        return ApiResponse.ok(service.enroll(project, body.patientId(), body.protocolId()));
    }

    @GetMapping("/patients/{patient}/enrollments")
    @RequireModule("research")
    @RequiresPermission("research:enrollment:view")
    public ApiResponse<Page<ResearchEnrollmentView>> history(
            @PathVariable long patient,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ApiResponse.ok(service.history(patient, pageNo, pageSize));
    }

    @GetMapping("/patients/{patient}/enrollment-options")
    @RequireModule("research")
    @RequiresPermission("research:enrollment:create")
    public ApiResponse<List<ResearchEnrollmentMapper.Candidate>> candidates(
            @PathVariable long patient) {
        return ApiResponse.ok(service.candidates(patient));
    }

    @PostMapping("/projects/{project}/enrollments/{id}/exit")
    @RequireModule("research")
    @RequiresPermission("research:enrollment:exit")
    public ApiResponse<ResearchEnrollmentView> exit(
            @PathVariable long project,
            @PathVariable long id,
            @Valid @RequestBody ResearchAccessController.Version version) {
        return ApiResponse.ok(service.exit(project, id, version.baseVersion()));
    }
}
