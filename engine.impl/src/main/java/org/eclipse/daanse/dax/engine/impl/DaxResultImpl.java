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
package org.eclipse.daanse.dax.engine.impl;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.eclipse.daanse.dax.engine.api.DaxException;
import org.eclipse.daanse.dax.engine.api.DaxExecutionException;
import org.eclipse.daanse.dax.engine.api.DaxResult;
import org.eclipse.daanse.dax.engine.api.DaxTable;
import org.eclipse.daanse.dax.engine.impl.mdx.MdxGenerator;
import org.eclipse.daanse.dax.engine.impl.model.ModelColumn;
import org.eclipse.daanse.dax.engine.impl.plan.AddColumns;
import org.eclipse.daanse.dax.engine.impl.plan.ConstantTable;
import org.eclipse.daanse.dax.engine.impl.plan.DaxValues;
import org.eclipse.daanse.dax.engine.impl.plan.EvaluatePlan;
import org.eclipse.daanse.dax.engine.impl.plan.EvaluatePlan.SortKey;
import org.eclipse.daanse.dax.engine.impl.plan.Filter;
import org.eclipse.daanse.dax.engine.impl.plan.Generate;
import org.eclipse.daanse.dax.engine.impl.plan.Rollup;
import org.eclipse.daanse.dax.engine.impl.plan.Sample;
import org.eclipse.daanse.dax.engine.impl.plan.Summarize;
import org.eclipse.daanse.dax.engine.impl.plan.TablePlan;
import org.eclipse.daanse.dax.engine.impl.plan.TopN;

/**
 * Computes the table of an {@code EVALUATE} when it is asked for, one after
 * the other.
 */
final class DaxResultImpl implements DaxResult {

    /** At most this many groups of the values of properties are calculated members of a query. */
    static final int MAX_GROUPS = 10_000;

    private final List<EvaluatePlan> plans;
    private final String cube;
    private final MdxRunner runner;
    private final QueryControl control;

    private int next;
    private DaxTableImpl current;
    private boolean closed;

    DaxResultImpl(List<EvaluatePlan> plans, String cube, MdxRunner runner, QueryControl control) {
        this.plans = plans;
        this.cube = cube;
        this.runner = runner;
        this.control = control;
    }

    @Override
    public DaxTable nextTable() throws DaxException {
        if (closed) {
            throw new IllegalStateException("the result is closed");
        }
        invalidateCurrent();
        if (next >= plans.size()) {
            control.close();
            return null;
        }
        control.check();
        EvaluatePlan plan = plans.get(next);
        try {
            List<List<Object>> rows = rows(plan.table());
            next++;
            List<List<Object>> sorted = startingAt(sorted(rows, plan.orderBy()), plan.orderBy(), plan.startAt());
            if (plan.width() < plan.table().columns().size() || !plan.hidden().isEmpty()) {
                // the columns computed to sort by and the row numbers are left out
                sorted = sorted.stream().map(plan::shown).toList();
            }
            current = new DaxTableImpl(plan.columns(), sorted, control);
            return current;
        } catch (RuntimeException e) {
            throw new DaxExecutionException("computing the table failed: " + e.getMessage(), e);
        }
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            invalidateCurrent();
            control.close();
        }
    }

    private void invalidateCurrent() {
        if (current != null) {
            current.invalidate();
            current = null;
        }
    }

    private List<List<Object>> rows(TablePlan table) throws DaxException {
        return switch (table) {
        case ConstantTable constant -> constant.rows();
        case Summarize summarize -> summarize(summarize);
        case Generate generate -> generate(generate);
        case Filter filter -> filter.apply(rows(filter.source()));
        case TopN topN -> topN.apply(rows(topN.source()));
        case Sample sample -> sample.apply(rows(sample.source()));
        case AddColumns addColumns -> addColumns.apply(rows(addColumns.source()));
        case Rollup rollup -> {
            List<List<List<Object>>> levels = new ArrayList<>();
            for (TablePlan level : rollup.levels()) {
                levels.add(rows(level));
            }
            yield rollup.apply(levels);
        }
        };
    }

    /**
     * Without measures a group is its values: members of the same names or
     * property values are one. A grouping by the values of properties first
     * queries the values of each such hierarchy, then the measures of their
     * groups. So does one by a hierarchy filtered deeper than its groups with
     * measures the cube does not aggregate, of the groups the filters keep, see
     * {@link Summarize#byFilters()}.
     */
    private List<List<Object>> summarize(Summarize summarize) throws DaxException {
        Map<String, List<List<Object>>> groups = new LinkedHashMap<>();
        Set<String> byGroups = new LinkedHashSet<>(summarize.byValues());
        byGroups.addAll(summarize.byFilters());
        for (String hierarchy : byGroups) {
            List<ModelColumn> columns = summarize.groupBy().stream().filter(c -> c.hierarchy().equals(hierarchy))
                    .toList();
            List<TablePlan> filters = summarize.filters().stream().filter(f -> Summarize.filterColumns(f).stream()
                    .allMatch(c -> c.hierarchy().equals(hierarchy))).toList();
            List<List<Object>> values = distinct(runner.run(MdxGenerator.summarize(cube,
                    new Summarize(columns, List.of(), Optional.empty(), Optional.empty(), filters))), true);
            if (values.isEmpty()) {
                return List.of();
            }
            if (values.size() > MAX_GROUPS) {
                throw new DaxExecutionException("grouping by the values of " + columns.stream()
                        .map(ModelColumn::daxName).collect(Collectors.joining(", ")) + " gives " + values.size()
                        + " groups, more than " + MAX_GROUPS + " computed as calculated members");
            }
            groups.put(hierarchy, values);
        }
        List<List<Object>> rows = distinct(runner.run(MdxGenerator.summarize(cube, summarize, groups)),
                summarize.allMeasures().isEmpty());
        if (rows.isEmpty() && summarize.groupBy().isEmpty() && summarize.measures().isEmpty()
                && !summarize.added().isEmpty()) {
            // ROW: one row, also where its measures are BLANK
            return List.of(Arrays.asList(new Object[summarize.added().size()]));
        }
        return rows;
    }

    /**
     * The inner table of {@code GENERATE} is not filtered by the outer row; only its measures see it. Of a dimension
     * of both, the cube computes the inner rows of the outer member, of its hierarchy its ancestor or its descendants,
     * of another the members that share a row with it; the others are BLANK in the outer row's filter and are added,
     * unless the inner table leaves out the rows of BLANK measures.
     */
    private List<List<Object>> generate(Generate generate) throws DaxException {
        Summarize inner = generate.inner();
        List<List<Object>> related = distinct(runner.run(MdxGenerator.generate(cube, generate)),
                inner.allMeasures().isEmpty());
        Set<String> outerDimensions = Summarize.filterColumns(generate.outer()).stream()
                .map(c -> dimensionOf(c.hierarchy())).collect(Collectors.toSet());
        boolean shared = inner.groupBy().stream().anyMatch(c -> outerDimensions.contains(dimensionOf(c.hierarchy())));
        if (!shared || !inner.measures().isEmpty() || inner.condition().isPresent() || !inner.byValues().isEmpty()) {
            return related;
        }
        int outerWidth = generate.outer().columns().size();
        int key = outerWidth + inner.groupBy().size();
        Map<List<Object>, List<Object>> byKey = new LinkedHashMap<>();
        for (List<Object> row : related) {
            byKey.putIfAbsent(row.subList(0, key), row);
        }
        List<List<Object>> groups = distinct(runner.run(MdxGenerator.summarize(cube,
                new Summarize(inner.groupBy(), List.of(), Optional.empty(), Optional.empty(), inner.filters()))), true);
        int width = generate.columns().size();
        List<List<Object>> rows = new ArrayList<>();
        for (List<Object> outer : rows(generate.outer())) {
            for (List<Object> group : groups) {
                List<Object> pair = new ArrayList<>(outer);
                pair.addAll(group);
                List<Object> row = byKey.get(pair);
                if (row == null) {
                    row = new ArrayList<>(pair);
                    row.addAll(Arrays.asList(new Object[width - key]));
                }
                rows.add(row);
            }
        }
        return rows;
    }

    /** @return the dimension of a hierarchy's unique name, as {@code [Dimension]} of {@code [Dimension].[Hierarchy]} */
    private static String dimensionOf(String hierarchy) {
        int end = hierarchy.indexOf("].");
        return end < 0 ? hierarchy : hierarchy.substring(0, end + 1);
    }

    private static List<List<Object>> sorted(List<List<Object>> rows, List<SortKey> keys) {
        if (keys.isEmpty()) {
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
        return sorted;
    }

    /** @return the sorted rows from the first that reaches the values of {@code START AT} in the order of its keys */
    private static List<List<Object>> startingAt(List<List<Object>> rows, List<SortKey> keys, List<Object> startAt) {
        if (startAt.isEmpty()) {
            return rows;
        }
        int first = 0;
        while (first < rows.size() && before(rows.get(first), keys, startAt)) {
            first++;
        }
        return rows.subList(first, rows.size());
    }

    private static boolean before(List<Object> row, List<SortKey> keys, List<Object> startAt) {
        for (int i = 0; i < startAt.size(); i++) {
            int order = DaxValues.compare(row.get(keys.get(i).column()), startAt.get(i));
            if (order != 0) {
                return keys.get(i).ascending() ? order < 0 : order > 0;
            }
        }
        return false;
    }

    private static List<List<Object>> distinct(List<List<Object>> rows, boolean distinct) {
        return distinct ? new ArrayList<>(new LinkedHashSet<>(rows)) : rows;
    }
}
