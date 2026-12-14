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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.eclipse.daanse.dax.engine.api.DaxColumn;
import org.eclipse.daanse.dax.engine.api.DaxQueryStatement;
import org.eclipse.daanse.dax.engine.api.DaxResult;
import org.eclipse.daanse.dax.engine.api.DaxTable;
import org.eclipse.daanse.dax.engine.impl.OlapDaxEngine;
import org.eclipse.daanse.dax.engine.impl.Parsers;
import org.eclipse.daanse.olap.api.connection.Connection;

/** Asks a world's cube in DAX and reads the first table of the answer. */
final class Dax {

    /** The column names and the rows of a table. */
    record Answer(List<String> columns, List<List<Object>> rows) {
    }

    Answer ask(Connection connection, String dax) throws Exception {
        return ask(connection, Map.of(), dax);
    }

    /** @param properties the properties of the caller's request, as {@code Cube} */
    Answer ask(Connection connection, Map<String, String> properties, String dax) throws Exception {
        try (OlapDaxEngine engine = new OlapDaxEngine(Parsers.DAX);
                DaxQueryStatement statement = engine.createStatement(connection, properties);
                DaxResult result = statement.execute(dax)) {
            DaxTable table = result.nextTable();
            List<String> columns = table.columns().stream().map(DaxColumn::name).toList();
            List<List<Object>> rows = new ArrayList<>();
            while (table.next()) {
                List<Object> row = new ArrayList<>();
                for (int c = 0; c < columns.size(); c++) {
                    row.add(table.getObject(c));
                }
                rows.add(row);
            }
            return new Answer(columns, rows);
        }
    }
}
