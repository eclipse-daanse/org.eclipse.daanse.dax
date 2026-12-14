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
package org.eclipse.daanse.dax.engine.impl.plan;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import org.eclipse.daanse.dax.engine.api.DaxColumn;

/**
 * The plan of one {@code EVALUATE}.
 *
 * @param table   how to compute the table
 * @param orderBy how to sort it; empty to keep the order of computing
 * @param width   how many of the table's first columns are the result's; the others are computed to sort by
 * @param startAt of {@code START AT}, the values of the first sort keys the first row reaches; empty to start at the
 *                first row
 */
public record EvaluatePlan(TablePlan table, List<SortKey> orderBy, int width, List<Object> startAt) {

    public EvaluatePlan {
        Objects.requireNonNull(table, "table");
        orderBy = List.copyOf(orderBy);
        if (width < 0 || width > table.columns().size()) {
            throw new IllegalArgumentException("width " + width);
        }
        if (startAt.size() > orderBy.size()) {
            throw new IllegalArgumentException("START AT has more values than ORDER BY keys");
        }
        // a value may be BLANK
        startAt = Collections.unmodifiableList(new ArrayList<>(startAt));
    }

    /** A plan starting at its first row. */
    public EvaluatePlan(TablePlan table, List<SortKey> orderBy, int width) {
        this(table, orderBy, width, List.of());
    }

    /** A plan whose result has all columns of the table. */
    public EvaluatePlan(TablePlan table, List<SortKey> orderBy) {
        this(table, orderBy, table.columns().size());
    }

    /** @return the columns of the result */
    public List<DaxColumn> columns() {
        return table.columns().subList(0, width);
    }

    /**
     * A sort key of {@code ORDER BY}.
     *
     * @param column    the 0-based index of the result column
     * @param ascending whether to sort ascending
     */
    public record SortKey(int column, boolean ascending) {
    }
}
