package com.crdp.followup.dashboard.api;

import com.crdp.followup.notice.app.ResearchNoticeService;
import com.crdp.followup.notice.infra.mapper.ResearchNoticeMapper;
import com.crdp.followup.research.app.ResearchAccessService.Page;
import com.crdp.framework.security.RequireModule;
import com.crdp.framework.security.RequiresPermission;
import com.crdp.framework.web.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ResearchDashboardController {
    private final ResearchNoticeService service;

    public ResearchDashboardController(ResearchNoticeService service) {
        this.service = service;
    }

    @GetMapping("/api/hospital/research/tasks/{task}")
    @RequireModule("research")
    @RequiresPermission("research:record:view")
    public ApiResponse<ResearchNoticeMapper.Task> task(@PathVariable long task) {
        return ApiResponse.ok(service.task(task));
    }

    @GetMapping("/api/hospital/research/projects/{project}/dashboard/tasks")
    @RequireModule("research")
    @RequiresPermission("research:record:view")
    public ApiResponse<Page<ResearchNoticeMapper.Task>> work(
            @PathVariable long project,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ApiResponse.ok(service.work(project, pageNo, pageSize));
    }
}
