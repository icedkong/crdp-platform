package com.crdp.followup.research.api;

import com.crdp.followup.research.app.ResearchProjectService;
import com.crdp.followup.research.domain.ResearchProjectView;
import com.crdp.framework.security.RequireModule;
import com.crdp.framework.security.RequiresPermission;
import com.crdp.framework.web.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/hospital/research/projects")
public class ResearchProjectController {
    private final ResearchProjectService service;

    public ResearchProjectController(ResearchProjectService service) {
        this.service = service;
    }

    public record CreateRequest(
            @NotBlank @Size(max = 64) String code,
            @NotBlank @Size(max = 128) String name,
            @NotNull @Positive Long leadUserId) {}

    @PostMapping
    @RequireModule("research")
    @RequiresPermission("research:project:create")
    public ApiResponse<ResearchProjectView> create(@Valid @RequestBody CreateRequest body) {
        return ApiResponse.ok(service.create(body.code(), body.name(), body.leadUserId()));
    }
}
