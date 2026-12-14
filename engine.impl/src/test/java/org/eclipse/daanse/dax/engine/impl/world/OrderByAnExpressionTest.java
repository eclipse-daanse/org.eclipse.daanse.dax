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

import java.util.List;

import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.provider.memory.MemoryStore;
import org.eclipse.daanse.olap.testkit.world.World;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/**
 * {@code ORDER BY} sorts by an expression on each row of the result: a measure not shown, arithmetic of measures, a
 * condition on a column; the expression is no column of the result. The Hanseatic towns of the Altmark, by visitors
 * and beds.
 */
class OrderByAnExpressionTest {

    private static final World ALTMARK = World.of(Olap.catalog("Altmark Visitors").cube("Stays", c -> c
            .dimension("Town", d -> d.hierarchy(h -> h.allMember("All Towns").level("Town")))
            .measure("Visitors").measure("Beds")).build(), store -> {
                stayed(store, "Stendal", 5200, 400);
                stayed(store, "Tangermünde", 6100, 300);
                stayed(store, "Salzwedel", 3900, 260);
                stayed(store, "Gardelegen", 2100, 210);
                stayed(store, "Osterburg", 900, 30);
            });

    private static void stayed(MemoryStore store, String town, int visitors, int beds) {
        store.fact("Stays").at("Town", town).value("Visitors", visitors).value("Beds", beds).add();
    }

    private final Dax dax = new Dax();

    @AfterAll
    static void close() {
        ALTMARK.close();
    }

    private List<List<Object>> rows(String query) throws Exception {
        return dax.ask(ALTMARK.connection(), query).rows();
    }

    @Test
    void byAMeasureTheResultDoesNotShow() throws Exception {
        assertThat(rows("EVALUATE VALUES('Town'[Town]) ORDER BY [Visitors] DESC")).containsExactly(
                List.of("Tangermünde"), List.of("Stendal"), List.of("Salzwedel"), List.of("Gardelegen"),
                List.of("Osterburg"));
    }

    @Test
    void byArithmeticOfMeasures() throws Exception {
        // visitors per bed: Osterburg 30, Tangermünde 20.3, Salzwedel 15, Stendal 13, Gardelegen 10
        assertThat(rows("EVALUATE VALUES('Town'[Town]) ORDER BY DIVIDE([Visitors], [Beds]) DESC")).containsExactly(
                List.of("Osterburg"), List.of("Tangermünde"), List.of("Salzwedel"), List.of("Stendal"),
                List.of("Gardelegen"));
    }

    @Test
    void byAConditionOnAColumnThenTheColumn() throws Exception {
        assertThat(dax.ask(ALTMARK.connection(), """
                EVALUATE SUMMARIZECOLUMNS('Town'[Town], "beds", [Beds])
                ORDER BY IF('Town'[Town] = "Stendal", 0, 1), 'Town'[Town]
                """).columns()).hasSize(2);
        assertThat(rows("""
                EVALUATE SUMMARIZECOLUMNS('Town'[Town], "beds", [Beds])
                ORDER BY IF('Town'[Town] = "Stendal", 0, 1), 'Town'[Town]
                """)).extracting(r -> r.get(0)).containsExactly("Stendal", "Gardelegen", "Osterburg", "Salzwedel",
                "Tangermünde");
    }
}
