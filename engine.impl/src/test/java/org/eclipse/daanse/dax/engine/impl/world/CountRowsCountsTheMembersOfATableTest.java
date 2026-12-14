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

import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.provider.api.spi.MemberSpec;
import org.eclipse.daanse.olap.provider.memory.MemoryStore;
import org.eclipse.daanse.olap.testkit.world.World;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/**
 * {@code COUNTROWS} of {@code VALUES}, {@code DISTINCT} or {@code SUMMARIZE} of the members of one hierarchy counts
 * the members of its deepest level the filters leave: the mountain huts of Saxon Switzerland, one not yet open.
 */
class CountRowsCountsTheMembersOfATableTest {

    private static final World HUTS = World.of(Olap.catalog("Saxon Switzerland").cube("Overnights", c -> c
            .dimension("Hut", d -> d.hierarchy(h -> h.allMember("All Huts").level("Area").level("Hut")))
            .measure("Guests")).build(), store -> {
                store.members("Hut").addPath(MemberSpec.of("Schrammsteine"), MemberSpec.of("Falkensteinhütte"));
                stay(store, "Schrammsteine", "Schrammsteinbaude", 40);
                stay(store, "Bastei", "Basteibaude", 90);
                stay(store, "Bastei", "Rathener Hütte", 25);
            });

    private static void stay(MemoryStore store, String area, String hut,
            int guests) {
        store.fact("Overnights").at("Hut", area, hut).value("Guests", guests).add();
    }

    private final Dax dax = new Dax();

    @AfterAll
    static void close() {
        HUTS.close();
    }

    private long count(String expression) throws Exception {
        return ((Number) dax.ask(HUTS.connection(), "EVALUATE ROW(\"c\", " + expression + ")").rows().get(0).get(0))
                .longValue();
    }

    @Test
    void theMembersOfTheDeepestLevelAreCounted() throws Exception {
        assertThat(count("COUNTROWS(VALUES('Hut'[Area]))")).isEqualTo(2L);
        assertThat(count("COUNTROWS(DISTINCT('Hut'[Hut]))")).isEqualTo(4L);
        assertThat(count("COUNTROWS(SUMMARIZE('Hut', 'Hut'[Area], 'Hut'[Hut]))")).isEqualTo(4L);
        assertThat(count("COUNTROWS(VALUES('Hut'))")).isEqualTo(4L);
    }

    @Test
    void theFiltersLeaveTheirMembers() throws Exception {
        assertThat(((Number) dax.ask(HUTS.connection(), "EVALUATE CALCULATETABLE(ROW(\"c\", "
                + "COUNTROWS(VALUES('Hut'[Hut]))), 'Hut'[Area] = \"Bastei\")").rows().get(0).get(0)).longValue())
                .isEqualTo(2L);
    }
}
