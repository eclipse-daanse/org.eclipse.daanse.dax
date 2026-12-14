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
 *   dbulahov - initial
 */
package org.eclipse.daanse.dax.engine.impl.model;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.eclipse.daanse.olap.api.tabular.ColumnKind;

/**
 * A table of the {@link TabularModel}: a dimension of the cube, or a measure group, which has no column a query reads.
 * The rows of a dimension's table are the members of its key attribute.
 *
 * @param name    the table name
 * @param columns the columns, in the order of the cube's tables
 * @param key     the names of the columns that identify a row, of the key attribute's level
 */
public record ModelTable(String name, List<ModelColumn> columns, List<String> key) {

    public ModelTable {
        Objects.requireNonNull(name, "name");
        columns = List.copyOf(columns);
        key = List.copyOf(key);
    }

    /** A table whose rows are the members of the deepest level its name columns show. */
    public ModelTable(String name, List<ModelColumn> columns) {
        this(name, columns, columns.stream().filter(c -> c.kind() == ColumnKind.NAME)
                .reduce((a, b) -> b.depth() > a.depth() ? b : a).map(c -> List.of(c.name())).orElse(List.of()));
    }

    /**
     * @param name the column name
     * @return the column of that name, ignoring case as DAX does
     */
    public Optional<ModelColumn> column(String name) {
        return columns.stream().filter(c -> c.name().equalsIgnoreCase(name)).findFirst();
    }

    /** @return the column whose members are the rows: the first of the key; empty for a table without columns */
    public Optional<ModelColumn> rows() {
        return key.stream().findFirst().flatMap(this::column);
    }
}
