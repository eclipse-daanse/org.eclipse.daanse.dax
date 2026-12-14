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
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.List;
import java.util.Map;

import org.eclipse.daanse.dax.engine.api.DaxQueryStatement;
import org.eclipse.daanse.dax.engine.api.DaxResult;
import org.eclipse.daanse.dax.engine.api.DaxSemanticException;
import org.eclipse.daanse.dax.engine.impl.OlapDaxEngine;
import org.eclipse.daanse.dax.engine.impl.Parsers;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.provider.api.spi.MemberSpec;
import org.eclipse.daanse.olap.provider.memory.MemoryStore;
import org.eclipse.daanse.olap.testkit.world.World;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/**
 * A query defines measures of its own ({@code DEFINE MEASURE}), which refer to the model's and to each other's,
 * defined before or after them, and which only that query knows: the narrow-gauge railways of the Harz, counted in
 * passengers per station; Eisfelder Talmühle has none yet.
 */
class AQueryDefinesItsOwnMeasuresTest {

    private static final World HARZ = World.of(Olap.catalog("Harz Railways").cube("Rides", c -> c
            .dimension("Station", d -> d.hierarchy(h -> h.allMember("All Stations").level("Line").level("Station")))
            .measure("Passengers")).build(), store -> {
                store.members("Station").addPath(MemberSpec.of("Harzquerbahn"), MemberSpec.of("Eisfelder Talmühle"));
                ride(store, "Brockenbahn", "Drei Annen Hohne", 420);
                ride(store, "Brockenbahn", "Schierke", 610);
                ride(store, "Brockenbahn", "Brocken", 1500);
                ride(store, "Selketalbahn", "Gernrode", 380);
                ride(store, "Selketalbahn", "Alexisbad", 150);
                ride(store, "Harzquerbahn", "Wernigerode", 900);
            });

    private static void ride(MemoryStore store, String line, String station,
            int passengers) {
        store.fact("Rides").at("Station", line, station).value("Passengers", passengers).add();
    }

    private final Dax dax = new Dax();

    @AfterAll
    static void close() {
        HARZ.close();
    }

    private static List<Object> numbers(List<Object> row) {
        return row.stream().map(v -> v instanceof Number n ? (Object) n.longValue() : v).toList();
    }

    @Test
    void aMeasureRefersToMeasuresDefinedBeforeAndAfterIt() throws Exception {
        assertThat(dax.ask(HARZ.connection(), """
                DEFINE
                    MEASURE 'Station'[Riders] = [Travellers]
                    MEASURE 'Measures'[Travellers] = [Passengers]
                    MEASURE 'Station'[Quiet] = ISBLANK([Riders])
                EVALUATE ROW("riders", [Riders], "travellers", 'Station'[Travellers], "quiet", [Quiet])
                """).rows()).extracting(AQueryDefinesItsOwnMeasuresTest::numbers)
                .containsExactly(List.of(3960L, 3960L, false));
    }

    @Test
    void aDefinedMeasureIsComputedForEachGroup() throws Exception {
        assertThat(dax.ask(HARZ.connection(), """
                DEFINE MEASURE 'Station'[Travellers] = [Passengers]
                EVALUATE SUMMARIZECOLUMNS('Station'[Line], "travellers", [Travellers])
                ORDER BY 'Station'[Line]
                """).rows()).extracting(AQueryDefinesItsOwnMeasuresTest::numbers).containsExactly(
                        List.of("Brockenbahn", 2530L), List.of("Harzquerbahn", 900L), List.of("Selketalbahn", 530L));
        assertThat(dax.ask(HARZ.connection(), """
                DEFINE MEASURE 'Station'[Busy] = [Passengers] > 500
                EVALUATE FILTER(VALUES('Station'[Station]), [Busy])
                ORDER BY 'Station'[Station]
                """).rows()).containsExactly(List.of("Brocken"), List.of("Schierke"), List.of("Wernigerode"));
    }

    @Test
    void onlyTheQueryThatDefinesAMeasureKnowsIt() throws Exception {
        try (OlapDaxEngine engine = new OlapDaxEngine(Parsers.DAX);
                DaxQueryStatement statement = engine.createStatement(HARZ.connection(), Map.of())) {
            try (DaxResult result = statement.execute("""
                    DEFINE MEASURE 'Station'[Riders] = [Passengers]
                    EVALUATE ROW("riders", [Riders])
                    """)) {
                assertThat(result.nextTable().next()).isTrue();
            }
            assertThatExceptionOfType(DaxSemanticException.class)
                    .isThrownBy(() -> statement.execute("EVALUATE ROW(\"riders\", [Riders])"))
                    .withMessageContaining("[Riders] does not exist");
        }
    }

    @Test
    void aMeasureQualifiedByATableNamesOneThatExists() throws Exception {
        assertThat(dax.ask(HARZ.connection(),
                "EVALUATE ROW(\"measures\", 'Measures'[Passengers], \"station\", 'Station'[Passengers])").rows())
                .extracting(AQueryDefinesItsOwnMeasuresTest::numbers).containsExactly(List.of(3960L, 3960L));
        assertThatExceptionOfType(DaxSemanticException.class)
                .isThrownBy(() -> dax.ask(HARZ.connection(), "EVALUATE ROW(\"p\", 'Platform'[Passengers])"))
                .withMessageContaining("'Platform'").satisfies(e -> assertThat(e.code()).hasValue(0xC13A0003L));
        assertThatExceptionOfType(DaxSemanticException.class).isThrownBy(() -> dax.ask(HARZ.connection(), """
                DEFINE MEASURE 'Platform'[Riders] = [Passengers]
                EVALUATE ROW("riders", [Riders])
                """)).withMessageContaining("'Platform'").satisfies(e -> assertThat(e.code()).hasValue(0xC13A0003L));
    }

    @Test
    void aMeasureMayNotReferToItselfNorBeDefinedTwice() {
        assertThatExceptionOfType(DaxSemanticException.class).isThrownBy(() -> dax.ask(HARZ.connection(), """
                DEFINE
                    MEASURE 'Station'[Early] = [Late]
                    MEASURE 'Station'[Late] = ISBLANK([Early])
                EVALUATE ROW("early", [Early])
                """)).withMessageContaining("[Early] refers to itself");
        assertThatExceptionOfType(DaxSemanticException.class).isThrownBy(() -> dax.ask(HARZ.connection(), """
                DEFINE
                    MEASURE 'Station'[Riders] = [Passengers]
                    MEASURE 'Measures'[Riders] = [Passengers]
                EVALUATE ROW("riders", [Riders])
                """)).withMessageContaining("[Riders] is defined twice");
    }
}
