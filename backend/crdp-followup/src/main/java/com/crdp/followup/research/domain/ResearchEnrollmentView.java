package com.crdp.followup.research.domain;

public record ResearchEnrollmentView(
        String id,
        String projectId,
        String patientId,
        String protocolId,
        String status,
        int version,
        String projectName) {}
