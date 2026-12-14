/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *   SmartCity Jena - initial
 */
package org.eclipse.daanse.dax.engine.impl.world;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;

import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.provider.api.spi.MemberSpec;
import org.eclipse.daanse.olap.provider.memory.MemoryStore;
import org.eclipse.daanse.olap.testkit.world.World;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/**
 * {@code SUMMARIZE} with arithmetic of measures computes them as {@code ADDCOLUMNS} of its groups would, keeping every
 * group: climbs and falls on the summits of Saxon Switzerland; nobody climbed in the Affensteine yet, nobody fell at
 * Rathen.
 */
class SummarizeComputesArithmeticOfMeasuresTest {

    private static final World SANDSTONE = World.of(Olap.catalog("Saxon Switzerland Climbing").cube("Climbing", c -> c
            .dimension("Summit", d -> d.hierarchy(h -> h.allMember("All Summits").level("Area").level("Summit")))
            .measure("Climbs").measure("Falls")).build(), store -> {
                store.members("Summit").addPath(MemberSpec.of("Affensteine"), MemberSpec.of("Bloßstock"));
                climbed(store, "Schrammsteine", "Falkenstein", 120, 6);
                climbed(store, "Schrammsteine", "Hoher Torstein", 80, 2);
                climbed(store, "Bielatal", "Herkuleskopf", 60, 3);
                store.fact("Climbing").at("Summit", "Rathen", "Mönch").value("Climbs", 40).add();
            });

    private static void climbed(MemoryStore store, String area, String summit, int climbs, int falls) {
        store.fact("Climbing").at("Summit", area, summit).value("Climbs", climbs).value("Falls", falls).add();
    }

    private final Dax dax = new Dax();

    @AfterAll
    static void close() {
        SANDSTONE.close();
    }

    private static List<Object> numbers(List<Object> row) {
        return row.stream().map(v -> v instanceof Number n
                ? (n.doubleValue() == Math.rint(n.doubleValue()) ? (Object) n.longValue() : (Object) n.doubleValue())
                : v).toList();
    }

    @Test
    void theGroupsKeepTheirRowsWithTheArithmetic() throws Exception {
        assertThat(dax.ask(SANDSTONE.connection(), """
                EVALUATE SUMMARIZE('Summit', 'Summit'[Area], "climbs", [Climbs], "rate", DIVIDE([Falls], [Climbs]),
                    "more", [Climbs] + 1)
                ORDER BY 'Summit'[Area]
                """).rows()).extracting(SummarizeComputesArithmeticOfMeasuresTest::numbers).containsExactly(
                Arrays.asList("Affensteine", null, null, 1L), Arrays.asList("Bielatal", 60L, 0.05, 61L),
                Arrays.asList("Rathen", 40L, null, 41L), Arrays.asList("Schrammsteine", 200L, 0.04, 201L));
    }
}
