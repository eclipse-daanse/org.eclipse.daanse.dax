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

import java.math.BigDecimal;
import java.sql.ResultSet;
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
 * A calculated measure that divides keeps every digit of its quotient, a double, as Analysis Services answers it; a
 * measure's value is not cut to the four places of a currency. The ferries of the Mosel at Kröv and Bernkastel.
 */
class AQuotientKeepsItsDigitsTest {

    private static final World MOSEL = World.of(Olap.catalog("Mosel Ferries").cube("Crossings", c -> c
            .dimension("Ferry", d -> d.hierarchy(h -> h.allMember("All Ferries").level("Ferry")))
            .measure("Cars").measure("Trips")
            .calculatedMember("Cars per Trip", "[Measures].[Cars] / [Measures].[Trips]")).build(), store -> {
                store.fact("Crossings").at("Ferry", "Kröv").value("Cars", new BigDecimal(10)).value("Trips",
                        new BigDecimal(3)).add();
                store.fact("Crossings").at("Ferry", "Bernkastel").value("Cars", new BigDecimal("2.5"))
                        .value("Trips", new BigDecimal(1)).add();
            });

    private final DaxStatementLanguage language = new DaxStatementLanguage(Parsers.DAX);

    @AfterEach
    void deactivate() {
        language.deactivate();
    }

    @AfterAll
    static void close() {
        MOSEL.close();
    }

    @Test
    void theQuotientIsADoubleWithAllItsDigits() throws Exception {
        List<ResultSet> answers = language.execute(MOSEL.connection(), """
                EVALUATE ROW("q", CALCULATE([Cars per Trip], 'Ferry'[Ferry] = "Kröv"))
                """, Map.of());
        ResultSet answer = answers.get(0);
        assertThat(answer.next()).isTrue();
        assertThat(answer.getObject(1)).isEqualTo(10.0 / 3);
    }

    @Test
    void theQuotientOfEachRowKeepsItsDigits() throws Exception {
        List<ResultSet> answers = language.execute(MOSEL.connection(), """
                EVALUATE SUMMARIZE('Ferry', 'Ferry'[Ferry], "q", [Cars per Trip]) ORDER BY 'Ferry'[Ferry] DESC
                """, Map.of());
        ResultSet answer = answers.get(0);
        assertThat(answer.next()).isTrue();
        assertThat(answer.getString(1)).isEqualTo("Kröv");
        assertThat(answer.getObject(2)).isEqualTo(10.0 / 3);
    }

    @Test
    void aSummedMeasureStaysADecimal() throws Exception {
        List<ResultSet> answers = language.execute(MOSEL.connection(), """
                EVALUATE ROW("c", CALCULATE([Cars], 'Ferry'[Ferry] = "Bernkastel"))
                """, Map.of());
        ResultSet answer = answers.get(0);
        assertThat(answer.next()).isTrue();
        assertThat(answer.getObject(1)).isInstanceOf(BigDecimal.class)
                .satisfies(cars -> assertThat((BigDecimal) cars).isEqualByComparingTo("2.5"));
    }
}
