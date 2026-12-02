package com.crdp.server.web;

import com.crdp.followup.research.app.ResearchAccessService.Page;
import com.crdp.framework.security.RequireModule;
import com.crdp.framework.security.RequireReauth;
import com.crdp.framework.security.RequiresPermission;
import com.crdp.framework.web.ApiResponse;
import com.crdp.server.followup.export.ResearchStatsExportService;
import com.crdp.server.followup.export.ResearchStatsExportService.Command;
import com.crdp.server.followup.export.ResearchStatsExportService.View;
import com.crdp.server.system.audit.AuditViews.ApprovalAction;
import java.nio.charset.StandardCharsets;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/hospital/research/projects/{project}/statistics")
public class ResearchStatsExportController {
    private final ResearchStatsExportService exports;

    public ResearchStatsExportController(ResearchStatsExportService exports) {
        this.exports = exports;
    }

    @PostMapping("/exports")
    @RequireModule("research")
    @RequiresPermission("research:stats:export")
    @RequireReauth("申请研究统计导出")
    public ApiResponse<View> submit(@PathVariable long project, @RequestBody Command command) {
        return ApiResponse.ok(exports.submit(project, command));
    }

    @GetMapping("/exports")
    @RequireModule("research")
    @RequiresPermission("research:stats:export")
    public ApiResponse<Page<View>> mine(
            @PathVariable long project,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ApiResponse.ok(exports.list(project, false, pageNo, pageSize));
    }

    @GetMapping("/exports/{job}")
    @RequireModule("research")
    @RequiresPermission("research:stats:export")
    public ApiResponse<View> status(@PathVariable long project, @PathVariable long job) {
        return ApiResponse.ok(exports.status(project, job));
    }

    @GetMapping("/exports/{job}/download")
    @RequireModule("research")
    @RequiresPermission("research:stats:export")
    @RequireReauth("下载研究统计导出文件")
    public ResponseEntity<byte[]> download(@PathVariable long project, @PathVariable long job) {
        var file = exports.download(project, job);
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(file.fileName(), StandardCharsets.UTF_8)
                                .build()
                                .toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
                .body(file.body());
    }

    @GetMapping("/export-approvals")
    @RequireModule("research")
    @RequiresPermission("research:export:approve")
    public ApiResponse<Page<View>> pending(
            @PathVariable long project,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ApiResponse.ok(exports.list(project, true, pageNo, pageSize));
    }

    @PostMapping("/export-approvals/{job}/approve")
    @RequireModule("research")
    @RequiresPermission("research:export:approve")
    public ApiResponse<View> approve(
            @PathVariable long project,
            @PathVariable long job,
            @RequestBody(required = false) ApprovalAction action) {
        return ApiResponse.ok(
                exports.decide(project, job, true, action == null ? null : action.comment()));
    }

    @PostMapping("/export-approvals/{job}/reject")
    @RequireModule("research")
    @RequiresPermission("research:export:approve")
    public ApiResponse<View> reject(
            @PathVariable long project,
            @PathVariable long job,
            @RequestBody(required = false) ApprovalAction action) {
        return ApiResponse.ok(
                exports.decide(project, job, false, action == null ? null : action.comment()));
    }
}
