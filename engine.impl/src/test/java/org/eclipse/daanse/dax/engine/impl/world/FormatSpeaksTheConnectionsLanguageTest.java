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
import java.util.Locale;

import org.eclipse.daanse.dax.engine.api.DaxSemanticException;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.testkit.world.World;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/**
 * {@code FORMAT} writes numbers and dates in the language of the connection, as XMLA's LocaleIdentifier gives it, or
 * in the one its third argument names: the mustard of Bautzen, sold in jars.
 */
class FormatSpeaksTheConnectionsLanguageTest {

    private static final World BAUTZEN = World.of(Olap.catalog("Bautzen Mustard").cube("Mustard", c -> c
            .dimension("Shop", d -> d.hierarchy(h -> h.allMember("All Shops").level("Shop")))
            .measure("Revenue")).build(), store -> {
                store.fact("Mustard").at("Shop", "Kornmarkt").value("Revenue", 1000).add();
                store.fact("Mustard").at("Shop", "Reichenturm").value("Revenue", 234.5).add();
            });

    private static final String QUERY = """
            EVALUATE ROW("revenue", FORMAT([Revenue], "#,##0.00"), "day", FORMAT(DATE(2026, 12, 14), "dddd"))
            """;

    private final Dax dax = new Dax();

    @AfterAll
    static void close() {
        BAUTZEN.close();
    }

    @Test
    void inTheLanguageOfTheConnection() throws Exception {
        assertThat(dax.ask(BAUTZEN.connection(Locale.US), QUERY).rows())
                .containsExactly(List.of("1,234.50", "Monday"));
        assertThat(dax.ask(BAUTZEN.connection(Locale.GERMANY), QUERY).rows())
                .containsExactly(List.of("1.234,50", "Montag"));
    }

    @Test
    void inTheLanguageTheThirdArgumentNames() throws Exception {
        assertThat(dax.ask(BAUTZEN.connection(Locale.US), """
                EVALUATE ROW("revenue", FORMAT([Revenue], "#,##0.00", "de-DE"), "day", FORMAT(DATE(2026, 12, 14),
                    "dddd", "de-DE"))
                """).rows()).containsExactly(List.of("1.234,50", "Montag"));
        assertThatExceptionOfType(DaxSemanticException.class).isThrownBy(
                () -> dax.ask(BAUTZEN.connection(Locale.US), "EVALUATE ROW(\"x\", FORMAT(1, \"0\", \"qq-QQ\"))"))
                .withMessageContaining("qq-QQ");
    }
}
