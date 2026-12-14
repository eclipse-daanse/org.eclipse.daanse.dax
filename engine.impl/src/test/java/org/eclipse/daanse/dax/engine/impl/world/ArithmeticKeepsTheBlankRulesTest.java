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
 * Arithmetic and text keep DAX's rules for BLANK, also over the cube's measures: firewood of the Spreewald villages in
 * stere and euros; Lehde sold none, Straupitz gave its four stere away.
 */
class ArithmeticKeepsTheBlankRulesTest {

    private static final World SPREEWALD = World.of(Olap.catalog("Spreewald Firewood").cube("Firewood", c -> c
            .dimension("Village", d -> d.hierarchy(h -> h.allMember("All Villages").level("District").level("Village")))
            .dimension("Month", d -> d.hierarchy(h -> h.allMember("All Months").level("Month")))
            .measure("Stere").measure("Revenue")).build(), store -> {
                store.members("Village").addPath(MemberSpec.of("Oberspreewald-Lausitz"), MemberSpec.of("Lehde"));
                sold(store, "Oberspreewald-Lausitz", "Lübbenau", "October", 12, 960);
                sold(store, "Oberspreewald-Lausitz", "Lübbenau", "November", 20, 1740);
                sold(store, "Spree-Neiße", "Burg (Spreewald)", "October", 8, 600);
                store.fact("Firewood").at("Village", "Dahme-Spreewald", "Straupitz").at("Month", "November")
                        .value("Stere", 4).add();
            });

    private static void sold(MemoryStore store, String district, String village, String month, int stere,
            int revenue) {
        store.fact("Firewood").at("Village", district, village).at("Month", month).value("Stere", stere)
                .value("Revenue", revenue).add();
    }

    private final Dax dax = new Dax();

    @AfterAll
    static void close() {
        SPREEWALD.close();
    }

    /** Whole numbers as long, others as double, so that the cube's number types do not matter. */
    private static List<Object> numbers(List<Object> row) {
        return row.stream().map(v -> v instanceof Number n
                ? (Double.isFinite(n.doubleValue()) && n.doubleValue() == Math.rint(n.doubleValue())
                        ? (Object) n.longValue() : (Object) n.doubleValue())
                : v).toList();
    }

    private List<List<Object>> rows(String query) throws Exception {
        return dax.ask(SPREEWALD.connection(), query).rows().stream().map(ArithmeticKeepsTheBlankRulesTest::numbers)
                .toList();
    }

    @Test
    void theOperatorsBindAsDaxOrdersThem() throws Exception {
        assertThat(rows("""
                EVALUATE ROW("x", 1 + 2 * 3, "y", -(2 + 3), "p", 2 ^ 3 ^ 2, "n", -2 ^ 2, "t", "Lehde " & 1)
                """)).containsExactly(List.of(7L, -5L, 512L, -4L, "Lehde 1"));
    }

    @Test
    void blankIsZeroBesideAValueAndBlankOfBlanks() throws Exception {
        assertThat(rows("""
                EVALUATE ROW("a", BLANK() + BLANK(), "b", BLANK() + 1, "c", 3 - BLANK(), "d", BLANK() - 3,
                    "m", BLANK() * 2, "t", BLANK() & BLANK(), "u", BLANK() & "Burg")
                """)).containsExactly(Arrays.asList(null, 1L, 3L, -3L, null, null, "Burg"));
    }

    /** As DAX's logical operators take it, BLANK is FALSE: BLANK || BLANK is FALSE, not BLANK. */
    @Test
    void blankIsFalseInLogic() throws Exception {
        assertThat(rows("""
                EVALUATE ROW("or", BLANK() || BLANK(), "and", BLANK() && TRUE(), "not", NOT(BLANK()))
                """)).containsExactly(List.of(false, false, true));
    }

    @Test
    void dividingByZeroIsInfiniteUnlessByDivide() throws Exception {
        assertThat(rows("""
                EVALUATE ROW("inf", 1 / 0, "minus", -1 / 0, "nan", 0 / 0, "byBlank", 5 / BLANK(),
                    "blank", BLANK() / 5, "divide", DIVIDE(1, 0), "instead", DIVIDE(1, 0, -1), "half", DIVIDE(1, 2))
                """)).containsExactly(Arrays.asList(Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NaN,
                Double.POSITIVE_INFINITY, null, null, -1L, 0.5));
    }

    @Test
    void overMeasuresTheRowsComputeWhereMdxTreatsBlankOtherwise() throws Exception {
        assertThat(rows("""
                EVALUATE ROW("price", DIVIDE([Revenue], [Stere]), "left", [Stere] - 40, "region", "Spreewald")
                """)).containsExactly(List.of(75L, 4L, "Spreewald"));
        // BLANK + 1 is 1: Lehde has a row, as DAX leaves out only rows of BLANK alone
        assertThat(rows("""
                EVALUATE SUMMARIZECOLUMNS('Village'[Village], "price", DIVIDE([Revenue], [Stere]), "more", [Stere] + 1)
                ORDER BY 'Village'[Village]
                """)).containsExactly(Arrays.asList("Burg (Spreewald)", 75L, 9L), Arrays.asList("Lehde", null, 1L),
                Arrays.asList("Lübbenau", 84.375, 33L), Arrays.asList("Straupitz", null, 5L));
        // BLANK * 2 is BLANK: Lehde has none
        assertThat(rows("""
                EVALUATE SUMMARIZECOLUMNS('Village'[Village], "twice", [Stere] * 2)
                ORDER BY 'Village'[Village]
                """)).containsExactly(List.of("Burg (Spreewald)", 16L), List.of("Lübbenau", 64L),
                List.of("Straupitz", 8L));
    }

    @Test
    void aDefinedMeasureOfArithmeticFiltersAndAddsColumns() throws Exception {
        assertThat(rows("""
                DEFINE MEASURE 'Village'[Price] = DIVIDE([Revenue], [Stere])
                EVALUATE FILTER(VALUES('Village'[Village]), [Price] > 80)
                """)).containsExactly(List.of("Lübbenau"));
        assertThat(rows("""
                DEFINE MEASURE 'Village'[Price] = DIVIDE([Revenue], [Stere])
                EVALUATE ADDCOLUMNS(VALUES('Village'[Village]), "price", [Price] & " EUR")
                ORDER BY 'Village'[Village]
                """)).containsExactly(List.of("Burg (Spreewald)", "75 EUR"), List.of("Lehde", " EUR"),
                List.of("Lübbenau", "84.375 EUR"), List.of("Straupitz", " EUR"));
    }
}
