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
import org.eclipse.daanse.olap.provider.memory.MemoryStore;
import org.eclipse.daanse.olap.testkit.world.World;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/**
 * A filter of {@code CALCULATE} replaces only the filter on its own column: the row's filter on another level of the
 * same hierarchy stays, so a village outside the district filtered is BLANK and one inside keeps its value;
 * {@code KEEPFILTERS} keeps the row's filter on the filtered column too. Punts rented out in the Spreewald, by district
 * and village.
 */
class CalculateKeepsTheRowsOtherColumnsTest {

    private static final World SPREEWALD = World.of(Olap.catalog("Spreewald Punts").cube("Punts", c -> c
            .dimension("Place", d -> d.hierarchy(h -> h.allMember("All Places").level("District").level("Village")))
            .measure("Boats")).build(), store -> {
                rented(store, "Dahme-Spreewald", "Lübben", 30);
                rented(store, "Dahme-Spreewald", "Schlepzig", 12);
                rented(store, "Dahme-Spreewald", "Straupitz", 8);
                rented(store, "Oberspreewald-Lausitz", "Lübbenau", 50);
                rented(store, "Oberspreewald-Lausitz", "Lehde", 20);
                rented(store, "Spree-Neiße", "Burg (Spreewald)", 25);
            });

    private static void rented(MemoryStore store, String district, String village, int boats) {
        store.fact("Punts").at("Place", district, village).value("Boats", boats).add();
    }

    private final Dax dax = new Dax();

    @AfterAll
    static void close() {
        SPREEWALD.close();
    }

    private static List<Object> numbers(List<Object> row) {
        return row.stream().map(v -> v instanceof Number n ? (Object) n.longValue() : v).toList();
    }

    private List<List<Object>> rows(String query) throws Exception {
        return dax.ask(SPREEWALD.connection(), query).rows().stream()
                .map(CalculateKeepsTheRowsOtherColumnsTest::numbers).toList();
    }

    @Test
    void aDistrictFilterKeepsTheVillageOfTheRow() throws Exception {
        assertThat(rows("""
                EVALUATE SUMMARIZECOLUMNS('Place'[Village], "boats", [Boats],
                    "dahme", CALCULATE([Boats], 'Place'[District] = "Dahme-Spreewald"),
                    "all districts", CALCULATE([Boats], ALL('Place'[District])),
                    "all places", CALCULATE([Boats], ALL('Place')))
                ORDER BY 'Place'[Village]
                """)).containsExactly(Arrays.asList("Burg (Spreewald)", 25L, null, 25L, 145L),
                Arrays.asList("Lehde", 20L, null, 20L, 145L), Arrays.asList("Lübben", 30L, 30L, 30L, 145L),
                Arrays.asList("Lübbenau", 50L, null, 50L, 145L), Arrays.asList("Schlepzig", 12L, 12L, 12L, 145L),
                Arrays.asList("Straupitz", 8L, 8L, 8L, 145L));
    }

    @Test
    void aVillageFilterKeepsTheDistrictOfTheRow() throws Exception {
        assertThat(rows("""
                EVALUATE SUMMARIZECOLUMNS('Place'[District], 'Place'[Village],
                    "towns", CALCULATE([Boats], 'Place'[Village] IN {"Lübben", "Lübbenau"}))
                ORDER BY 'Place'[Village]
                """)).containsExactly(List.of("Oberspreewald-Lausitz", "Lehde", 50L),
                List.of("Dahme-Spreewald", "Lübben", 30L), List.of("Oberspreewald-Lausitz", "Lübbenau", 50L),
                List.of("Dahme-Spreewald", "Schlepzig", 30L), List.of("Dahme-Spreewald", "Straupitz", 30L));
        // grouped by the village alone, the filter on it replaces the row's
        assertThat(rows("""
                EVALUATE SUMMARIZECOLUMNS('Place'[Village], "towns", CALCULATE([Boats], 'Place'[Village] = "Lübben"))
                """)).extracting(r -> r.get(1)).containsOnly(30L).hasSize(6);
    }

    @Test
    void keepFiltersKeepsTheRowsFilterAtAnyLevel() throws Exception {
        assertThat(rows("""
                EVALUATE SUMMARIZECOLUMNS('Place'[District],
                    "osl", CALCULATE([Boats], 'Place'[District] = "Oberspreewald-Lausitz"),
                    "kept", CALCULATE([Boats], KEEPFILTERS('Place'[District] = "Oberspreewald-Lausitz")))
                ORDER BY 'Place'[District]
                """)).containsExactly(Arrays.asList("Dahme-Spreewald", 70L, null),
                Arrays.asList("Oberspreewald-Lausitz", 70L, 70L), Arrays.asList("Spree-Neiße", 70L, null));
        // coarser than the row: the village if it lies in the district
        assertThat(rows("""
                EVALUATE SUMMARIZECOLUMNS('Place'[Village], "boats", [Boats],
                    "kept", CALCULATE([Boats], KEEPFILTERS('Place'[District] = "Oberspreewald-Lausitz")))
                ORDER BY 'Place'[Village]
                """)).containsExactly(Arrays.asList("Burg (Spreewald)", 25L, null), Arrays.asList("Lehde", 20L, 20L),
                Arrays.asList("Lübben", 30L, null), Arrays.asList("Lübbenau", 50L, 50L),
                Arrays.asList("Schlepzig", 12L, null), Arrays.asList("Straupitz", 8L, null));
    }

    @Test
    void anOuterFilterOnAnotherLevelStays() throws Exception {
        assertThat(rows("""
                EVALUATE CALCULATETABLE(ROW("towns", CALCULATE([Boats], 'Place'[Village] IN {"Lübben", "Burg (Spreewald)"})),
                    'Place'[District] = "Dahme-Spreewald")
                """)).containsExactly(List.of(30L));
    }
}
