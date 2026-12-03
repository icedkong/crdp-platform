package com.crdp.followup.stats.api;

import com.crdp.followup.research.app.ResearchAccessService.Page;
import com.crdp.followup.stats.app.ResearchStatsService;
import com.crdp.followup.stats.app.ResearchStatsService.DrillItem;
import com.crdp.followup.stats.app.ResearchStatsService.Options;
import com.crdp.followup.stats.infra.mapper.ResearchStatsMapper.Counts;
import com.crdp.followup.stats.infra.mapper.ResearchStatsMapper.Workload;
import com.crdp.framework.security.RequireModule;
import com.crdp.framework.security.RequiresPermission;
import com.crdp.framework.web.ApiResponse;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/hospital/research/projects/{project}/statistics")
public class ResearchStatsController {
    private final ResearchStatsService stats;

    public ResearchStatsController(ResearchStatsService stats) {
        this.stats = stats;
    }

    @GetMapping
    @RequireModule("research")
    @RequiresPermission("research:stats:view")
    public ApiResponse<Counts> summary(
            @PathVariable long project,
            @RequestParam(required = false) Long protocolId,
            @RequestParam(required = false) Long wardId,
            @RequestParam(required = false) Long doctorId) {
        return ApiResponse.ok(
                stats.summary(project, ResearchStatsService.filter(protocolId, wardId, doctorId)));
    }

    @GetMapping("/filters")
    @RequireModule("research")
    @RequiresPermission("research:stats:view")
    public ApiResponse<Options> options(@PathVariable long project) {
        return ApiResponse.ok(stats.options(project));
    }

    @GetMapping("/doctor-workload")
    @RequireModule("research")
    @RequiresPermission("research:stats:view")
    public ApiResponse<List<Workload>> workload(
            @PathVariable long project,
            @RequestParam(required = false) Long protocolId,
            @RequestParam(required = false) Long wardId,
            @RequestParam(required = false) Long doctorId) {
        return ApiResponse.ok(
                stats.workload(project, ResearchStatsService.filter(protocolId, wardId, doctorId)));
    }

    @GetMapping("/drill")
    @RequireModule("research")
    @RequiresPermission("research:stats:view")
    public ApiResponse<Page<DrillItem>> drill(
            @PathVariable long project,
            @RequestParam String metric,
            @RequestParam(required = false) Long protocolId,
            @RequestParam(required = false) Long wardId,
            @RequestParam(required = false) Long doctorId,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ApiResponse.ok(
                stats.drill(
                        project,
                        ResearchStatsService.filter(protocolId, wardId, doctorId),
                        ResearchStatsService.metric(metric),
                        pageNo,
                        pageSize));
    }
}
