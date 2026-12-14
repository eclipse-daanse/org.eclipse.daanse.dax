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
 * {@code CALCULATE} computes a measure with filters of its own: a column equal to a value, IN a list, a condition on
 * one column, a FILTER table, ALL or REMOVEFILTERS, KEEPFILTERS; each replaces the filter of the row on its column.
 * The beach chairs of Usedom's resorts, rented per month; Zinnowitz rented none yet, Koserow only in July.
 */
class CalculateFiltersWhatItComputesTest {

    private static final World USEDOM = World.of(Olap.catalog("Usedom Beach Chairs").cube("Rentals", c -> c
            .dimension("Resort", d -> d.hierarchy(h -> h.allMember("All Resorts").level("Resort")))
            .dimension("Month", d -> d.hierarchy(h -> h.allMember("All Months").level("Month")))
            .measure("Chairs")).build(), store -> {
                store.members("Resort").addPath(MemberSpec.of("Zinnowitz"));
                rented(store, "Ahlbeck", 300, 500, 1200, 1100);
                rented(store, "Heringsdorf", 400, 700, 1500, 1400);
                rented(store, "Bansin", 200, 300, 900, 800);
                store.fact("Rentals").at("Resort", "Koserow").at("Month", "July").value("Chairs", 150).add();
            });

    private static void rented(MemoryStore store, String resort, int may, int june, int july, int august) {
        String[] months = { "May", "June", "July", "August" };
        int[] chairs = { may, june, july, august };
        for (int i = 0; i < months.length; i++) {
            store.fact("Rentals").at("Resort", resort).at("Month", months[i]).value("Chairs", chairs[i]).add();
        }
    }

    private final Dax dax = new Dax();

    @AfterAll
    static void close() {
        USEDOM.close();
    }

    /** Whole numbers as long, others as double, so that the cube's number types do not matter. */
    private static List<Object> numbers(List<Object> row) {
        return row.stream().map(v -> v instanceof Number n
                ? (Double.isFinite(n.doubleValue()) && n.doubleValue() == Math.rint(n.doubleValue())
                        ? (Object) n.longValue() : (Object) n.doubleValue())
                : v).toList();
    }

    private List<List<Object>> rows(String query) throws Exception {
        return dax.ask(USEDOM.connection(), query).rows().stream().map(CalculateFiltersWhatItComputesTest::numbers)
                .toList();
    }

    @Test
    void aValueAListAndAConditionOnOneColumn() throws Exception {
        assertThat(rows("""
                EVALUATE SUMMARIZECOLUMNS('Resort'[Resort], "july", CALCULATE([Chairs], 'Month'[Month] = "July"),
                    "summer", CALCULATE([Chairs], 'Month'[Month] IN {"July", "August"}),
                    "spring", CALCULATE([Chairs], 'Month'[Month] = "May" || 'Month'[Month] = "June"))
                ORDER BY 'Resort'[Resort]
                """)).containsExactly(List.of("Ahlbeck", 1200L, 2300L, 800L), List.of("Bansin", 900L, 1700L, 500L),
                List.of("Heringsdorf", 1500L, 2900L, 1100L), Arrays.asList("Koserow", 150L, 150L, null));
    }

    @Test
    void theFilterReplacesThatOfTheRowUnlessKept() throws Exception {
        // each row computes Bansin's chairs; kept, only Bansin's row is not BLANK
        assertThat(rows("""
                EVALUATE SUMMARIZECOLUMNS('Resort'[Resort], "bansin", CALCULATE([Chairs], 'Resort'[Resort] = "Bansin"),
                    "kept", CALCULATE([Chairs], KEEPFILTERS('Resort'[Resort] = "Bansin")))
                ORDER BY 'Resort'[Resort]
                """)).containsExactly(Arrays.asList("Ahlbeck", 2200L, null), Arrays.asList("Bansin", 2200L, 2200L),
                Arrays.asList("Heringsdorf", 2200L, null), Arrays.asList("Koserow", 2200L, null),
                Arrays.asList("Zinnowitz", 2200L, null));
        // kept with a filter of another column: Bansin in July
        assertThat(rows("""
                EVALUATE SUMMARIZECOLUMNS('Resort'[Resort],
                    "july", CALCULATE([Chairs], KEEPFILTERS('Resort'[Resort] = "Bansin"), 'Month'[Month] = "July"))
                """)).containsExactly(List.of("Bansin", 900L));
    }

    @Test
    void allAndRemoveFiltersComputeOverAllMembers() throws Exception {
        assertThat(rows("""
                EVALUATE ADDCOLUMNS(VALUES('Resort'[Resort]), "share", DIVIDE([Chairs], CALCULATE([Chairs], ALL('Resort'))),
                    "total", CALCULATE([Chairs], REMOVEFILTERS('Resort'[Resort])))
                ORDER BY 'Resort'[Resort]
                """)).containsExactly(Arrays.asList("Ahlbeck", 3100 / 9450.0, 9450L), Arrays.asList("Bansin", 2200 / 9450.0, 9450L),
                Arrays.asList("Heringsdorf", 4000 / 9450.0, 9450L), Arrays.asList("Koserow", 150 / 9450.0, 9450L),
                Arrays.asList("Zinnowitz", null, 9450L));
    }

    @Test
    void calculateTableRemovesTheOuterFilters() throws Exception {
        assertThat(rows("""
                EVALUATE CALCULATETABLE(
                    CALCULATETABLE(SUMMARIZECOLUMNS('Resort'[Resort], "chairs", [Chairs]), REMOVEFILTERS('Month'[Month])),
                    'Month'[Month] = "July", 'Resort'[Resort] IN {"Bansin", "Koserow"})
                ORDER BY 'Resort'[Resort]
                """)).containsExactly(List.of("Bansin", 2200L), List.of("Koserow", 150L));
        assertThat(rows("""
                EVALUATE CALCULATETABLE(SUMMARIZECOLUMNS('Resort'[Resort], "chairs", [Chairs]), ALL('Month'),
                    'Resort'[Resort] = "Ahlbeck")
                """)).containsExactly(List.of("Ahlbeck", 3100L));
    }

    @Test
    void aFilterTableKeepsTheMonthsOfTheRow() throws Exception {
        // the busy months of each resort, those over a thousand chairs
        assertThat(rows("""
                DEFINE MEASURE 'Resort'[Busy Months] = CALCULATE([Chairs], FILTER(VALUES('Month'[Month]), [Chairs] > 1000))
                EVALUATE SUMMARIZECOLUMNS('Resort'[Resort], "busy", [Busy Months])
                ORDER BY 'Resort'[Resort]
                """)).containsExactly(List.of("Ahlbeck", 2300L), List.of("Heringsdorf", 2900L));
    }
}
