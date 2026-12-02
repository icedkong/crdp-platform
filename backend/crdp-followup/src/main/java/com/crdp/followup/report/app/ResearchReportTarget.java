package com.crdp.followup.report.app;

/** 报告单绑定的研究入组和采集记录，由应用服务校验。 */
public record ResearchReportTarget(long enrollmentId, long recordId, int formVersion) {}
