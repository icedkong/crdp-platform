package com.crdp.followup.research.api;

import com.crdp.followup.research.app.ResearchAccessService.Page;
import com.crdp.followup.research.app.ResearchProtocolService;
import com.crdp.followup.research.domain.ResearchProtocol;
import com.crdp.framework.security.RequireModule;
import com.crdp.framework.security.RequiresPermission;
import com.crdp.framework.web.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/hospital/research/projects/{project}/protocols")
public class ResearchProtocolController {
    private final ResearchProtocolService service;

    public ResearchProtocolController(ResearchProtocolService service) {
        this.service = service;
    }

    @GetMapping
    @RequireModule("research")
    @RequiresPermission("research:protocol:view")
    public ApiResponse<Page<ResearchProtocol>> list(
            @PathVariable long project,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ApiResponse.ok(service.list(project, pageNo, pageSize));
    }

    @GetMapping("/options")
    @RequireModule("research")
    @RequiresPermission("research:protocol:edit")
    public ApiResponse<ResearchProtocolService.DraftOptions> options(@PathVariable long project) {
        return ApiResponse.ok(service.draftOptions(project));
    }

    @GetMapping("/{id}/preview")
    @RequireModule("research")
    @RequiresPermission("research:protocol:view")
    public ApiResponse<ResearchProtocolService.Preview> preview(
            @PathVariable long project, @PathVariable long id) {
        return ApiResponse.ok(service.preview(project, id));
    }

    @PostMapping
    @RequireModule("research")
    @RequiresPermission("research:protocol:edit")
    public ApiResponse<ResearchProtocol> create(
            @PathVariable long project, @Valid @RequestBody ResearchProtocol.Draft draft) {
        return ApiResponse.ok(service.create(project, draft));
    }

    @PutMapping("/{id}")
    @RequireModule("research")
    @RequiresPermission("research:protocol:edit")
    public ApiResponse<ResearchProtocol> save(
            @PathVariable long project,
            @PathVariable long id,
            @Valid @RequestBody ResearchProtocol.Draft draft) {
        return ApiResponse.ok(service.save(project, id, draft));
    }

    @PostMapping("/{id}/publish")
    @RequireModule("research")
    @RequiresPermission("research:protocol:publish")
    public ApiResponse<ResearchProtocol> publish(
            @PathVariable long project,
            @PathVariable long id,
            @Valid @RequestBody ResearchAccessController.Version version) {
        return ApiResponse.ok(service.publish(project, id, version.baseVersion()));
    }
}
