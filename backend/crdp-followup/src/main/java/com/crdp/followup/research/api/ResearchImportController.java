package com.crdp.followup.research.api;

import com.crdp.followup.research.api.ResearchAccessController.Version;
import com.crdp.followup.research.app.ResearchAccessService.Page;
import com.crdp.followup.research.app.ResearchImportService;
import com.crdp.followup.research.app.ResearchImportService.View;
import com.crdp.framework.security.RequireModule;
import com.crdp.framework.security.RequiresPermission;
import com.crdp.framework.web.ApiException;
import com.crdp.framework.web.ApiResponse;
import jakarta.validation.Valid;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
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
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/hospital/research/projects/{project}/imports")
public class ResearchImportController {
    private final ResearchImportService service;

    public ResearchImportController(ResearchImportService service) {
        this.service = service;
    }

    @GetMapping("/template")
    @RequireModule("research")
    @RequiresPermission("research:import:manage")
    public ResponseEntity<byte[]> template(
            @PathVariable long project,
            @RequestParam long patientId,
            @RequestParam long enrollmentId,
            @RequestParam long nodeId,
            @RequestParam LocalDate visitDate) {
        byte[] content = service.template(project, patientId, enrollmentId, nodeId, visitDate);
        return ResponseEntity.ok()
                .contentType(
                        MediaType.parseMediaType(
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename("研究随访导入模板.xlsx", StandardCharsets.UTF_8)
                                .build()
                                .toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(content);
    }

    @GetMapping
    @RequireModule("research")
    @RequiresPermission("research:import:manage")
    public ApiResponse<Page<View>> list(
            @PathVariable long project,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ApiResponse.ok(service.page(project, pageNo, pageSize));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @RequireModule("research")
    @RequiresPermission("research:import:manage")
    public ApiResponse<View> stage(@PathVariable long project, @RequestParam MultipartFile file) {
        try (var input = file.getInputStream()) {
            return ApiResponse.ok(service.stage(project, input));
        } catch (IOException ex) {
            throw new ApiException(400, 40001, "无法读取 XLSX 工作簿");
        }
    }

    @GetMapping("/{job}")
    @RequireModule("research")
    @RequiresPermission("research:import:manage")
    public ApiResponse<View> view(@PathVariable long project, @PathVariable long job) {
        return ApiResponse.ok(service.view(project, job));
    }

    @PostMapping(value = "/{job}/retry", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @RequireModule("research")
    @RequiresPermission("research:import:manage")
    public ApiResponse<View> retry(
            @PathVariable long project,
            @PathVariable long job,
            @RequestParam int baseVersion,
            @RequestParam MultipartFile file) {
        try (var input = file.getInputStream()) {
            return ApiResponse.ok(service.retry(project, job, baseVersion, input));
        } catch (IOException ex) {
            throw new ApiException(400, 40001, "无法读取 XLSX 工作簿");
        }
    }

    @PostMapping("/{job}/confirm")
    @RequireModule("research")
    @RequiresPermission("research:import:manage")
    public ApiResponse<View> confirm(
            @PathVariable long project,
            @PathVariable long job,
            @Valid @RequestBody Version command) {
        return ApiResponse.ok(service.confirm(project, job, command.baseVersion()));
    }

    @PostMapping("/{job}/rollback")
    @RequireModule("research")
    @RequiresPermission("research:import:manage")
    public ApiResponse<View> rollback(
            @PathVariable long project,
            @PathVariable long job,
            @Valid @RequestBody Version command) {
        return ApiResponse.ok(service.rollback(project, job, command.baseVersion()));
    }
}
