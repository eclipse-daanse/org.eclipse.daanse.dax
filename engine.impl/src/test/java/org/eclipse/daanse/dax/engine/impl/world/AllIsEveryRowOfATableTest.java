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
 * {@code ALL} of a table or of columns is a table: the rows {@code VALUES} or {@code DISTINCT} give without filters,
 * whatever filters the query sets. The ferry crossings of Rügen's ports, by region and port.
 */
class AllIsEveryRowOfATableTest {

    private static final World RUEGEN = World.of(Olap.catalog("Ruegen Ferries").cube("Ferries", c -> c
            .dimension("Port", d -> d.hierarchy(h -> h.allMember("All Ports").level("Region").level("Port")))
            .measure("Crossings")).build(), store -> {
                crossed(store, "Jasmund", "Sassnitz", 420);
                crossed(store, "Wittow", "Wiek", 60);
                crossed(store, "Wittow", "Schaprode", 310);
                crossed(store, "Mönchgut", "Thiessow", 45);
            });

    private static void crossed(MemoryStore store, String region, String port, int crossings) {
        store.fact("Ferries").at("Port", region, port).value("Crossings", crossings).add();
    }

    private final Dax dax = new Dax();

    @AfterAll
    static void close() {
        RUEGEN.close();
    }

    private List<List<Object>> rows(String query) throws Exception {
        return dax.ask(RUEGEN.connection(), query).rows();
    }

    @Test
    void allOfATableOrAColumnIsWhatValuesGives() throws Exception {
        assertThat(rows("EVALUATE ALL('Port') ORDER BY 'Port'[Port]"))
                .isEqualTo(rows("EVALUATE VALUES('Port') ORDER BY 'Port'[Port]")).hasSize(4);
        assertThat(rows("EVALUATE ALL('Port'[Region]) ORDER BY 'Port'[Region]")).isEqualTo(
                rows("EVALUATE DISTINCT('Port'[Region]) ORDER BY 'Port'[Region]")).containsExactly(List.of("Jasmund"),
                        List.of("Mönchgut"), List.of("Wittow"));
        assertThat(rows("EVALUATE ALL('Port'[Region], 'Port'[Port]) ORDER BY 'Port'[Port]")).containsExactly(
                List.of("Jasmund", "Sassnitz"), List.of("Wittow", "Schaprode"), List.of("Mönchgut", "Thiessow"),
                List.of("Wittow", "Wiek"));
    }

    @Test
    void allIgnoresTheFiltersValuesKeeps() throws Exception {
        assertThat(rows("""
                EVALUATE CALCULATETABLE(VALUES('Port'[Port]), 'Port'[Region] = "Wittow") ORDER BY 'Port'[Port]
                """)).containsExactly(List.of("Schaprode"), List.of("Wiek"));
        assertThat(rows("""
                EVALUATE CALCULATETABLE(ALL('Port'[Port]), 'Port'[Region] = "Wittow") ORDER BY 'Port'[Port]
                """)).hasSize(4);
    }

    @Test
    void allIsATableToIterate() throws Exception {
        assertThat(rows("""
                EVALUATE FILTER(ALL('Port'[Port]), [Crossings] > 100) ORDER BY 'Port'[Port]
                """)).containsExactly(List.of("Sassnitz"), List.of("Schaprode"));
        assertThat(dax.ask(RUEGEN.connection(), """
                EVALUATE ADDCOLUMNS(ALL('Port'[Region]), "crossings", [Crossings]) ORDER BY 'Port'[Region]
                """).rows()).extracting(r -> ((Number) r.get(1)).longValue()).containsExactly(420L, 45L, 370L);
    }
}
