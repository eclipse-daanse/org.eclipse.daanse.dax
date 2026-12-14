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
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.IntStream;

import org.eclipse.daanse.dax.engine.api.DaxColumn;
import org.eclipse.daanse.dax.engine.impl.plan.EvaluatePlan.SortKey;

/**
 * The first rows of a table by an order of its columns, as {@code TOPN} gives
 * them: the rows tied with the last of them on all keys are kept too, so there
 * may be more; BLANK is lower than any value. Without keys every row is tied:
 * all are kept, none if the count is 0 or less. Computed on the rows of its
 * source, in the order. Of an expression the source has a column, which the
 * result does not show.
 *
 * @param source    the table
 * @param count     how many rows; none if 0 or less
 * @param keys      the order, by columns of the source
 * @param partition how many first columns of the source the rows are grouped
 *                  by, the first rows of each group kept, as {@code TOPN} in
 *                  {@code GENERATE} keeps them for each outer row; 0 for all
 *                  rows together
 * @param shown     the columns of the source the result shows, in order
 */
public record TopN(TablePlan source, long count, List<SortKey> keys, int partition, List<Integer> shown)
        implements TablePlan {

    public TopN {
        Objects.requireNonNull(source, "source");
        keys = List.copyOf(keys);
        shown = List.copyOf(shown);
        int width = source.columns().size();
        if (partition < 0 || partition > width) {
            throw new IllegalArgumentException("partition " + partition);
        }
        if (shown.stream().anyMatch(c -> c < 0 || c >= width)) {
            throw new IllegalArgumentException("shown " + shown);
        }
    }

    /** The first rows of all rows together, of all columns. */
    public TopN(TablePlan source, long count, List<SortKey> keys) {
        this(source, count, keys, 0);
    }

    /** The first rows of each group, of all columns. */
    public TopN(TablePlan source, long count, List<SortKey> keys, int partition) {
        this(source, count, keys, partition, all(source.columns().size()));
    }

    /** @return the indexes of that many first columns */
    public static List<Integer> all(int columns) {
        return IntStream.range(0, columns).boxed().toList();
    }

    @Override
    public List<DaxColumn> columns() {
        List<DaxColumn> columns = source.columns();
        return shown.stream().map(columns::get).toList();
    }

    /**
     * @param rows the rows of the source
     * @return the first rows and those tied with the last of them, in order;
     *         of each group of the partition, in the order of their first rows;
     *         of the columns shown
     */
    public List<List<Object>> apply(List<List<Object>> rows) {
        List<List<Object>> first;
        if (partition == 0) {
            first = first(rows);
        } else {
            Map<List<Object>, List<List<Object>>> groups = new LinkedHashMap<>();
            for (List<Object> row : rows) {
                groups.computeIfAbsent(row.subList(0, partition), g -> new ArrayList<>()).add(row);
            }
            first = new ArrayList<>();
            for (List<List<Object>> group : groups.values()) {
                first.addAll(first(group));
            }
        }
        if (shown.equals(all(source.columns().size()))) {
            return first;
        }
        List<List<Object>> projected = new ArrayList<>(first.size());
        for (List<Object> row : first) {
            List<Object> values = new ArrayList<>(shown.size());
            for (int column : shown) {
                values.add(row.get(column));
            }
            projected.add(values);
        }
        return projected;
    }

    private List<List<Object>> first(List<List<Object>> rows) {
        if (count <= 0) {
            return List.of();
        }
        if (keys.isEmpty()) {
            // every row is tied with the last
            return rows;
        }
        Comparator<List<Object>> order = null;
        for (SortKey key : keys) {
            Comparator<List<Object>> byKey = (a, b) -> DaxValues.compare(a.get(key.column()), b.get(key.column()));
            if (!key.ascending()) {
                byKey = byKey.reversed();
            }
            order = order == null ? byKey : order.thenComparing(byKey);
        }
        List<List<Object>> sorted = new ArrayList<>(rows);
        sorted.sort(order);
        int end = (int) Math.min(Math.max(count, 0), sorted.size());
        // the rows tied with the last one
        while (end > 0 && end < sorted.size() && order.compare(sorted.get(end - 1), sorted.get(end)) == 0) {
            end++;
        }
        return sorted.subList(0, end);
    }
}
