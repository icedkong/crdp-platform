package com.crdp.followup.research.domain;

public record ResearchProjectView(
        String id, String code, String name, String leadUserId, int version) {}
