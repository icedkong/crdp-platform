package com.crdp.platform.feature;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** RS-27：功能开关目录——编码唯一、依赖指向已登记项且不成环、名称与说明齐全。 */
class FeatureCatalogTest {

    private final FeatureCatalog catalog = new FeatureCatalog();

    @Test
    void codesAreUniqueAndDescribed() {
        Set<String> codes = new HashSet<>();
        for (FeatureDefinition definition : catalog.definitions()) {
            assertTrue(codes.add(definition.code()), "开关编码重复：" + definition.code());
            assertFalse(definition.name().isBlank(), definition.code() + " 缺名称");
            assertFalse(definition.description().isBlank(), definition.code() + " 缺说明");
            assertFalse(definition.moduleCode().isBlank(), definition.code() + " 缺所属模块");
        }
        assertEquals(13, catalog.definitions().size());
    }

    @Test
    void dependenciesPointToRegisteredSwitchesWithoutCycles() {
        for (FeatureDefinition definition : catalog.definitions()) {
            for (String dependency : definition.dependsOn()) {
                assertTrue(
                        catalog.find(dependency).isPresent(),
                        definition.code() + " 依赖未登记的开关：" + dependency);
                assertFalse(
                        reaches(dependency, definition.code()),
                        "开关依赖成环：" + definition.code() + " → " + dependency);
            }
        }
        assertEquals(List.of("implant"), catalog.find("eri_cycle").orElseThrow().dependsOn());
        assertEquals(
                List.of("eri_cycle"),
                catalog.dependentsOf("implant").stream().map(FeatureDefinition::code).toList());
        assertTrue(catalog.dependentsOf("report").isEmpty());
    }

    /** 从 {@code from} 沿依赖能否走到 {@code target}。 */
    private boolean reaches(String from, String target) {
        return catalog.find(from).orElseThrow().dependsOn().stream()
                .anyMatch(dependency -> dependency.equals(target) || reaches(dependency, target));
    }
}
