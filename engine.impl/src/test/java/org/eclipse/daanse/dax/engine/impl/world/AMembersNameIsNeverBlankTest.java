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
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.eclipse.daanse.dax.engine.impl.Parsers;
import org.eclipse.daanse.dax.engine.impl.language.DaxStatementLanguage;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.testkit.world.World;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * A column of members' names has a value in every row, as Analysis Services declares it required; a measure and a
 * name rolled up to a subtotal may be BLANK. The salt works of Bad Dürrenberg and Bad Kösen.
 */
class AMembersNameIsNeverBlankTest {

    private static final World SALT = World.of(Olap.catalog("Saale Salt").cube("Brine", c -> c
            .dimension("Works", d -> d.hierarchy(h -> h.allMember("All Works").level("Town").level("Works")))
            .measure("Tonnes")).build(), store -> {
                store.fact("Brine").at("Works", "Bad Dürrenberg", "Gradierwerk Dürrenberg").value("Tonnes", 70).add();
                store.fact("Brine").at("Works", "Bad Kösen", "Gradierwerk Kösen").value("Tonnes", 30).add();
            });

    private final DaxStatementLanguage language = new DaxStatementLanguage(Parsers.DAX);

    @AfterEach
    void deactivate() {
        language.deactivate();
    }

    @AfterAll
    static void close() {
        SALT.close();
    }

    private static List<Integer> nullable(ResultSet answer) throws Exception {
        ResultSetMetaData metaData = answer.getMetaData();
        return IntStream.rangeClosed(1, metaData.getColumnCount()).mapToObj(c -> {
            try {
                return metaData.isNullable(c);
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }).toList();
    }

    @Test
    void aNameHasAValueInEveryRow() throws Exception {
        List<ResultSet> answers = language.execute(SALT.connection(), """
                EVALUATE SUMMARIZECOLUMNS('Works'[Town], "t", [Tonnes])
                EVALUATE SUMMARIZE('Works', ROLLUP('Works'[Town]), "t", [Tonnes])
                """, Map.of());
        assertThat(nullable(answers.get(0))).containsExactly(ResultSetMetaData.columnNoNulls,
                ResultSetMetaData.columnNullable);
        assertThat(nullable(answers.get(1)).subList(0, 2)).containsExactly(ResultSetMetaData.columnNullable,
                ResultSetMetaData.columnNullable);
    }
}
