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
import org.eclipse.daanse.olap.testkit.world.World;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/**
 * {@code ROW} is a table of one row, also where its measures are BLANK; {@code SUMMARIZECOLUMNS} of measures alone
 * leaves such a row out. The ferries over the Elbe in Saxony: the one at Pirna does not run yet.
 */
class ARowIsOneRowTest {

    private static final World FERRIES = World.of(Olap.catalog("Elbe Ferries").cube("Crossings", c -> c
            .dimension("Ferry", d -> d.hierarchy(h -> h.allMember("All Ferries").level("Town").level("Ferry")))
            .measure("Passengers")).build(), store -> {
                store.members("Ferry").addPath(MemberSpec.of("Pirna"), MemberSpec.of("Fähre Pirna-Copitz"));
                store.fact("Crossings").at("Ferry", "Bad Schandau", "Fähre Bad Schandau").value("Passengers", 820)
                        .add();
                store.fact("Crossings").at("Ferry", "Meißen", "Fähre Meißen-Niederfähre").value("Passengers", 310)
                        .add();
            });

    private final Dax dax = new Dax();

    @AfterAll
    static void close() {
        FERRIES.close();
    }

    private static List<Object> numbers(List<Object> row) {
        return row.stream().map(v -> v instanceof Number n ? (Object) n.longValue() : v).toList();
    }

    @Test
    void aRowOfABlankMeasureIsOneRow() throws Exception {
        assertThat(dax.ask(FERRIES.connection(),
                "EVALUATE ROW(\"p\", CALCULATE([Passengers], 'Ferry'[Town] = \"Pirna\"))").rows())
                .containsExactly(Arrays.asList((Object) null));
        assertThat(dax.ask(FERRIES.connection(),
                "EVALUATE CALCULATETABLE(ROW(\"p\", [Passengers], \"q\", [Passengers]), 'Ferry'[Town] = \"Pirna\")")
                .rows()).containsExactly(Arrays.asList(null, null));
        assertThat(dax.ask(FERRIES.connection(),
                "EVALUATE ROW(\"p\", [Passengers] + 1, \"q\", CALCULATE([Passengers], 'Ferry'[Town] = \"Pirna\"))")
                .rows()).extracting(ARowIsOneRowTest::numbers).containsExactly(Arrays.asList(1131L, null));
    }

    @Test
    void aRowOfMeasuresWithValuesIsOneRowToo() throws Exception {
        assertThat(dax.ask(FERRIES.connection(), "EVALUATE ROW(\"p\", [Passengers])").rows())
                .extracting(row -> ((Number) row.get(0)).longValue()).containsExactly(1130L);
    }

    @Test
    void summarizeColumnsOfBlankMeasuresAloneHasNoRow() throws Exception {
        assertThat(dax.ask(FERRIES.connection(),
                "EVALUATE CALCULATETABLE(SUMMARIZECOLUMNS(\"p\", [Passengers]), 'Ferry'[Town] = \"Pirna\")").rows())
                .isEmpty();
    }
}
