package com.crdp.followup.research.domain;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.List;

public record ResearchProtocol(
        String id,
        String projectId,
        String planId,
        FormRef baseline,
        List<NodeBinding> nodes,
        String status,
        int version) {
    public record FormRef(@NotBlank @Size(max = 64) String formCode, @Positive int formVersion) {}

    public record NodeBinding(
            @NotNull @Pattern(regexp = "[1-9][0-9]{0,18}") String nodeId,
            @NotNull @Valid FormRef form) {}

    public record Draft(
            @NotNull @PositiveOrZero Integer baseVersion,
            @NotNull @Positive Long planId,
            @NotNull @Valid FormRef baseline,
            @NotNull List<@NotNull @Valid NodeBinding> nodes) {}
}
