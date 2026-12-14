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

import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Types;
import java.util.List;
import java.util.Map;

import org.eclipse.daanse.dax.engine.impl.Parsers;
import org.eclipse.daanse.dax.engine.impl.language.DaxStatementLanguage;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.testkit.world.World;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * A column of an aggregation of a column, as {@code COUNTROWS} or {@code DISTINCTCOUNT} computes it, has the type of
 * the aggregation; only a column of measures is declared without one. The orchards of the Altes Land.
 */
class AnAggregationOfAColumnIsTypedTest {

    private static final World ORCHARDS = World.of(Olap.catalog("Altes Land").cube("Harvest", c -> c
            .dimension("Orchard", d -> d.hierarchy(h -> h.allMember("All Orchards").level("Village").level("Orchard")))
            .measure("Crates")).build(), store -> {
                store.fact("Harvest").at("Orchard", "Jork", "Obsthof Lefers").value("Crates", 800).add();
                store.fact("Harvest").at("Orchard", "Steinkirchen", "Obsthof am Deich").value("Crates", 450).add();
            });

    private final DaxStatementLanguage language = new DaxStatementLanguage(Parsers.DAX);

    @AfterEach
    void deactivate() {
        language.deactivate();
    }

    @AfterAll
    static void close() {
        ORCHARDS.close();
    }

    @Test
    void countsAreWholeNumbersAndMeasuresVariants() throws Exception {
        List<ResultSet> answers = language.execute(ORCHARDS.connection(), """
                EVALUATE ROW("n", COUNTROWS('Orchard'), "v", DISTINCTCOUNT('Orchard'[Village]), "c", [Crates])
                """, Map.of());
        ResultSetMetaData row = answers.get(0).getMetaData();
        assertThat(List.of(row.getColumnType(1), row.getColumnType(2), row.getColumnType(3)))
                .containsExactly(Types.BIGINT, Types.BIGINT, Types.JAVA_OBJECT);
        ResultSet rows = answers.get(0);
        assertThat(rows.next()).isTrue();
        assertThat(rows.getObject(1)).isEqualTo(2L);
        assertThat(rows.getObject(2)).isEqualTo(2L);
    }
}
