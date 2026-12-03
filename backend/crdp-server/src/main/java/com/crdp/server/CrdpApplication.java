package com.crdp.server;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication(scanBasePackages = "com.crdp")
@ConfigurationPropertiesScan("com.crdp")
@MapperScan({
    "com.crdp.platform.infra.mapper",
    "com.crdp.system.infra.mapper",
    "com.crdp.form.field.infra.mapper",
    "com.crdp.form.record.infra.mapper",
    "com.crdp.form.rule.infra.mapper",
    "com.crdp.form.history.infra.mapper",
    "com.crdp.followup.notice.infra.mapper",
    "com.crdp.followup.file.infra.mapper",
    "com.crdp.followup.contact.infra.mapper",
    "com.crdp.followup.record.infra.mapper",
    "com.crdp.followup.research.infra.mapper",
    "com.crdp.followup.patient.infra.mapper",
    "com.crdp.followup.plan.infra.mapper",
    "com.crdp.followup.task.infra.mapper",
    "com.crdp.followup.ward.infra.mapper",
    "com.crdp.followup.report.infra.mapper",
    "com.crdp.followup.compare.infra.mapper",
    "com.crdp.followup.importer.infra.mapper",
    "com.crdp.followup.implant.infra.mapper",
    "com.crdp.followup.stats.infra.mapper",
    "com.crdp.followup.dashboard.infra.mapper"
})
public class CrdpApplication {

    public static void main(String[] args) {
        SpringApplication.run(CrdpApplication.class, args);
    }
}
