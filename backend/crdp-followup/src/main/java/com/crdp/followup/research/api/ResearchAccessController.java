package com.crdp.followup.research.api;

import com.crdp.followup.research.app.ResearchAccessService;
import com.crdp.followup.research.app.ResearchAccessService.Page;
import com.crdp.followup.research.domain.ResearchMemberView;
import com.crdp.followup.research.domain.ResearchProjectView;
import com.crdp.framework.security.RequireModule;
import com.crdp.framework.security.RequiresPermission;
import com.crdp.framework.web.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/hospital/research/projects")
public class ResearchAccessController {
    private final ResearchAccessService service;

    public ResearchAccessController(ResearchAccessService service) {
        this.service = service;
    }

    @GetMapping
    @RequireModule("research")
    @RequiresPermission("research:project:view")
    public ApiResponse<Page<ResearchProjectView>> search(
            @RequestParam(defaultValue = "") String keyword,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ApiResponse.ok(service.search(keyword, pageNo, pageSize));
    }

    @GetMapping("/{project}")
    @RequireModule("research")
    @RequiresPermission("research:project:view")
    public ApiResponse<ResearchProjectView> detail(@PathVariable long project) {
        return ApiResponse.ok(service.detail(project));
    }

    @GetMapping("/{project}/members")
    @RequireModule("research")
    @RequiresPermission("research:member:manage")
    public ApiResponse<Page<ResearchMemberView>> members(
            @PathVariable long project,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ApiResponse.ok(service.members(project, pageNo, pageSize));
    }

    public record Version(@Positive @NotNull Integer baseVersion) {}

    @PutMapping("/{project}/members/{user}")
    @RequireModule("research")
    @RequiresPermission("research:member:manage")
    public ApiResponse<ResearchProjectView> add(
            @PathVariable long project, @PathVariable long user, @Valid @RequestBody Version body) {
        return ApiResponse.ok(service.changeMember(project, user, body.baseVersion(), true));
    }

    @DeleteMapping("/{project}/members/{user}")
    @RequireModule("research")
    @RequiresPermission("research:member:manage")
    public ApiResponse<ResearchProjectView> remove(
            @PathVariable long project, @PathVariable long user, @RequestParam int baseVersion) {
        return ApiResponse.ok(service.changeMember(project, user, baseVersion, false));
    }
}
