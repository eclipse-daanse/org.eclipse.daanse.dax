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

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.provider.api.spi.MemberSpec;
import org.eclipse.daanse.olap.provider.memory.MemoryStore;
import org.eclipse.daanse.olap.testkit.world.World;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/**
 * The scalar functions a defined measure needs most, IF, SWITCH, COALESCE, DATE, VALUE, FORMAT, ABS, ROUND and INT,
 * on constants and on the cube's measures: the wood carvers of the Erzgebirge, in pieces and hours; Annaberg-Buchholz
 * carved nothing yet, Schneeberg kept no hours.
 */
class DefinedMeasuresUseTheScalarFunctionsTest {

    private static final World ERZGEBIRGE = World.of(Olap.catalog("Erzgebirge Carving").cube("Carving", c -> c
            .dimension("Town", d -> d.hierarchy(h -> h.allMember("All Towns").level("Town")))
            .measure("Pieces").measure("Hours")).build(), store -> {
                store.members("Town").addPath(MemberSpec.of("Annaberg-Buchholz"));
                carved(store, "Seiffen", 120, 300);
                carved(store, "Olbernhau", 45, 150);
                store.fact("Carving").at("Town", "Schneeberg").value("Pieces", 8).add();
            });

    private static void carved(MemoryStore store, String town, int pieces, int hours) {
        store.fact("Carving").at("Town", town).value("Pieces", pieces).value("Hours", hours).add();
    }

    private final Dax dax = new Dax();

    @AfterAll
    static void close() {
        ERZGEBIRGE.close();
    }

    /** Whole numbers as long, others as double, so that the cube's number types do not matter. */
    private static List<Object> numbers(List<Object> row) {
        return row.stream().map(v -> v instanceof Number n
                ? (Double.isFinite(n.doubleValue()) && n.doubleValue() == Math.rint(n.doubleValue())
                        ? (Object) n.longValue() : (Object) n.doubleValue())
                : v).toList();
    }

    private List<List<Object>> rows(String query) throws Exception {
        // FORMAT writes in the connection's language
        return dax.ask(ERZGEBIRGE.connection(Locale.US), query).rows().stream()
                .map(DefinedMeasuresUseTheScalarFunctionsTest::numbers).toList();
    }

    @Test
    void conditionsChooseAndBlankFallsBack() throws Exception {
        // a SIZE of BLANK pieces is "small", not BLANK: Annaberg-Buchholz has a row
        assertThat(rows("""
                DEFINE
                    MEASURE 'Town'[Size] = SWITCH(TRUE(), [Pieces] >= 100, "large", [Pieces] >= 10, "middle", "small")
                    MEASURE 'Town'[Hours Kept] = COALESCE([Hours], 0)
                    MEASURE 'Town'[Busy] = IF([Hours] > 200, "busy")
                EVALUATE SUMMARIZECOLUMNS('Town'[Town], "size", [Size], "hours", [Hours Kept], "busy", [Busy])
                ORDER BY 'Town'[Town]
                """)).containsExactly(Arrays.asList("Annaberg-Buchholz", "small", 0L, null),
                Arrays.asList("Olbernhau", "middle", 150L, null), Arrays.asList("Schneeberg", "small", 0L, null),
                Arrays.asList("Seiffen", "large", 300L, "busy"));
        assertThat(rows("EVALUATE ROW(\"switch\", SWITCH(2, 1, \"one\", 2, \"two\"), \"none\", SWITCH(3, 1, \"one\"))"))
                .containsExactly(Arrays.asList("two", null));
    }

    @Test
    void numbersAreRoundedAwayFromZero() throws Exception {
        assertThat(rows("""
                EVALUATE ROW("r", ROUND(2.345, 2), "neg", ROUND(-2.5, 0), "left", ROUND(1234, -2), "int", INT(-2.5),
                    "abs", ABS(-3))
                """)).containsExactly(List.of(2.35, -3L, 1200L, -3L, 3L));
        assertThat(rows("""
                DEFINE MEASURE 'Town'[Hours Per Piece] = DIVIDE([Hours], [Pieces])
                EVALUATE ADDCOLUMNS(VALUES('Town'[Town]), "round", ROUND([Hours Per Piece], 1),
                    "int", INT([Hours Per Piece]), "abs", ABS(-[Pieces]))
                ORDER BY 'Town'[Town]
                """)).containsExactly(Arrays.asList("Annaberg-Buchholz", null, null, null),
                Arrays.asList("Olbernhau", 3.3, 3L, 45L), Arrays.asList("Schneeberg", null, null, 8L),
                Arrays.asList("Seiffen", 2.5, 2L, 120L));
    }

    @Test
    void datesTextsAndFormats() throws Exception {
        assertThat(rows("""
                EVALUATE ROW("date", DATE(2026, 12, 14), "carried", DATE(2026, 14, 1), "value", VALUE("12.5") + 1,
                    "formatted", FORMAT(1234.5, "#,##0.00"), "blank", FORMAT(BLANK(), "0"))
                """)).containsExactly(List.of(LocalDateTime.of(2026, 12, 14, 0, 0), LocalDateTime.of(2027, 2, 1, 0, 0),
                13.5, "1,234.50", ""));
        assertThat(rows("""
                EVALUATE ADDCOLUMNS(VALUES('Town'[Town]), "pieces", FORMAT([Pieces], "0 pieces"))
                ORDER BY 'Town'[Town]
                """)).containsExactly(List.of("Annaberg-Buchholz", ""), List.of("Olbernhau", "45 pieces"),
                List.of("Schneeberg", "8 pieces"), List.of("Seiffen", "120 pieces"));
    }
}
