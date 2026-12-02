package com.crdp.followup.research.api;

import com.crdp.followup.research.app.ResearchAccessService.Page;
import com.crdp.followup.research.app.ResearchContactService;
import com.crdp.followup.research.app.ResearchContactService.View;
import com.crdp.followup.research.app.ResearchContactService.Write;
import com.crdp.framework.security.RequireModule;
import com.crdp.framework.security.RequiresPermission;
import com.crdp.framework.web.ApiResponse;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/hospital/research/patients/{patient}/enrollments/{enrollment}/contacts")
public class ResearchContactController {
    private final ResearchContactService service;

    public ResearchContactController(ResearchContactService service) {
        this.service = service;
    }

    @GetMapping
    @RequireModule("research")
    @RequiresPermission("research:contact:view")
    public ApiResponse<Page<View>> list(
            @PathVariable long patient,
            @PathVariable long enrollment,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ApiResponse.ok(service.list(patient, enrollment, pageNo, pageSize));
    }

    @PostMapping
    @RequireModule("research")
    @RequiresPermission("research:contact:edit")
    public ApiResponse<View> create(
            @PathVariable long patient, @PathVariable long enrollment, @RequestBody Write input) {
        return ApiResponse.ok(service.create(patient, enrollment, input));
    }

    @PutMapping("/{contact}")
    @RequireModule("research")
    @RequiresPermission("research:contact:edit")
    public ApiResponse<View> update(
            @PathVariable long patient,
            @PathVariable long enrollment,
            @PathVariable long contact,
            @RequestBody Write input) {
        return ApiResponse.ok(service.update(patient, enrollment, contact, input));
    }

    @DeleteMapping("/{contact}")
    @RequireModule("research")
    @RequiresPermission("research:contact:edit")
    public ApiResponse<Void> delete(
            @PathVariable long patient,
            @PathVariable long enrollment,
            @PathVariable long contact,
            @RequestParam int baseVersion) {
        service.delete(patient, enrollment, contact, baseVersion);
        return ApiResponse.ok(null);
    }
}
