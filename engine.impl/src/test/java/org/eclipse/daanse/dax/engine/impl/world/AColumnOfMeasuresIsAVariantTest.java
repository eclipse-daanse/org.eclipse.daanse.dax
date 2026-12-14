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
import java.sql.ResultSetMetaData;
import java.sql.Types;
import java.util.List;
import java.util.Map;

import org.eclipse.daanse.dax.engine.impl.language.DaxStatementLanguage;
import org.eclipse.daanse.dax.engine.impl.Parsers;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.testkit.world.World;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * A column of measure values is declared without a type, as Analysis Services declares one in the multidimensional
 * mode, and each value has the type of its measure or expression; a column of constants keeps its type. The wine of
 * Radebeul's vineyards.
 */
class AColumnOfMeasuresIsAVariantTest {

    private static final World RADEBEUL = World.of(Olap.catalog("Radebeul Wine").cube("Wine", c -> c
            .dimension("Vineyard", d -> d.hierarchy(h -> h.allMember("All Vineyards").level("Vineyard")))
            .measure("Litres")).build(), store -> {
                store.fact("Wine").at("Vineyard", "Goldener Wagen").value("Litres", 3000).add();
                store.fact("Wine").at("Vineyard", "Steinrücken").value("Litres", 1500).add();
            });

    private final DaxStatementLanguage language = new DaxStatementLanguage(Parsers.DAX);

    @AfterEach
    void deactivate() {
        language.deactivate();
    }

    @AfterAll
    static void close() {
        RADEBEUL.close();
    }

    @Test
    void measureColumnsAreVariantsOfTypedValues() throws Exception {
        List<ResultSet> answers = language.execute(RADEBEUL.connection(), """
                EVALUATE SUMMARIZECOLUMNS('Vineyard'[Vineyard], "litres", [Litres], "bottles", DIVIDE([Litres], 0.75))
                ORDER BY 'Vineyard'[Vineyard]
                EVALUATE ROW("one", 1)
                """, Map.of());

        ResultSetMetaData byVineyard = answers.get(0).getMetaData();
        assertThat(List.of(byVineyard.getColumnType(1), byVineyard.getColumnType(2), byVineyard.getColumnType(3)))
                .containsExactly(Types.VARCHAR, Types.JAVA_OBJECT, Types.JAVA_OBJECT);
        ResultSet rows = answers.get(0);
        assertThat(rows.next()).isTrue();
        // a sum is a decimal, as the cube's CSDL declares the measure
        assertThat(rows.getObject(2)).isEqualTo(new BigDecimal("3000.0000"));
        assertThat(rows.getObject(3)).isInstanceOf(Double.class).isEqualTo(4000.0);

        assertThat(answers.get(1).getMetaData().getColumnType(1)).isEqualTo(Types.BIGINT);
    }
}
