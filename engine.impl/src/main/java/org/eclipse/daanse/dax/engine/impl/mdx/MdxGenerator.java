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
package org.eclipse.daanse.dax.engine.impl.mdx;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.daanse.dax.engine.api.DaxType;
import org.eclipse.daanse.dax.engine.impl.mdx.MdxQuery.ValueSource;
import org.eclipse.daanse.dax.engine.impl.model.ModelColumn;
import org.eclipse.daanse.olap.api.tabular.ColumnKind;
import org.eclipse.daanse.dax.engine.impl.model.ModelMeasure;
import org.eclipse.daanse.dax.engine.impl.plan.NamedMeasure;
import org.eclipse.daanse.dax.engine.impl.plan.ScalarPlan;
import org.eclipse.daanse.dax.engine.impl.plan.ScalarPlan.ColumnAggregate;
import org.eclipse.daanse.dax.engine.impl.plan.ScalarPlan.ColumnValue;
import org.eclipse.daanse.dax.engine.impl.plan.ScalarPlan.Comparison;
import org.eclipse.daanse.dax.engine.impl.plan.ScalarPlan.Constant;
import org.eclipse.daanse.dax.engine.impl.plan.ScalarPlan.Currency;
import org.eclipse.daanse.dax.engine.impl.plan.ScalarPlan.InList;
import org.eclipse.daanse.dax.engine.impl.plan.ScalarPlan.IsBlank;
import org.eclipse.daanse.dax.engine.impl.plan.ScalarPlan.Logical;
import org.eclipse.daanse.dax.engine.impl.plan.ScalarPlan.MeasureValue;
import org.eclipse.daanse.dax.engine.impl.plan.ScalarPlan.Not;
import org.eclipse.daanse.dax.engine.impl.plan.Filter;
import org.eclipse.daanse.dax.engine.impl.plan.Generate;
import org.eclipse.daanse.dax.engine.impl.plan.Summarize;
import org.eclipse.daanse.dax.engine.impl.plan.TablePlan;
import org.eclipse.daanse.dax.model.api.expression.LogicalExpression.LogicalOperator;

/**
 * Translates plans into MDX.
 * <p>
 * A {@link Summarize} puts its measures on the columns axis and the cross join
 * of its hierarchies on the rows axis, {@code NON EMPTY} when it has measures.
 * Of the columns of one hierarchy only the deepest level goes on the axis; the
 * others are read from the ancestors of its members. Its condition filters
 * the rows set by MDX {@code Filter}, its top then as DAX keeps it, by
 * {@code TopCount} or {@code BottomCount} with the groups tied and BLANK. A result
 * expression other than a measure is a calculated member of {@code WITH},
 * e.g. {@code ISBLANK} of a measure is {@code IsEmpty} of it. Added measures
 * follow the measures on the columns axis. An aggregation of a column is one
 * of the members of its level {@code Existing} in the context: the counts
 * count them, the others aggregate their names that are numbers; with them, {@code NonEmpty} of the
 * measures replaces {@code NON EMPTY}.
 * </p>
 * <p>
 * A filter table on hierarchies grouped by keeps the rows set by
 * {@code Exists}; the filter tables on others are the slicer, {@code WHERE}.
 * A filter table is the set of its members, filtered by a condition on their
 * names or property values ignoring case, as DAX compares text.
 * </p>
 */
public final class MdxGenerator {

    private MdxGenerator() {
    }

    /**
     * @param cube      the cube name, as MDX writes it
     * @param summarize the plan
     * @return the MDX query computing the plan's table
     */
    public static MdxQuery summarize(String cube, Summarize summarize) {
        return summarize(cube, summarize, Map.of());
    }

    /**
     * @param cube      the cube name, as MDX writes it
     * @param summarize the plan
     * @param groups    of each hierarchy of {@link Summarize#byValues()}, the
     *                  values of its columns grouped by, in their order, of
     *                  each group
     * @return the MDX query computing the plan's table: a group of the values
     *         of a hierarchy is a calculated member aggregating the members
     *         of the values, of them those the filter tables on the hierarchy
     *         keep, its measures are computed over them
     */
    public static MdxQuery summarize(String cube, Summarize summarize, Map<String, List<List<Object>>> groups) {
        Map<String, ModelColumn> deepest = deepest(summarize.groupBy());
        List<String> hierarchies = new ArrayList<>(deepest.keySet());

        StringBuilder mdx = new StringBuilder();
        Map<String, String> groupSets = new LinkedHashMap<>();
        Map<ModelColumn, Map<String, Object>> groupValues = new LinkedHashMap<>();
        List<TablePlan> grouping = new ArrayList<>();
        for (Map.Entry<String, List<List<Object>>> entry : groups.entrySet()) {
            List<TablePlan> filters = summarize.filters().stream().filter(f -> Summarize.filterColumns(f).stream()
                    .allMatch(c -> c.hierarchy().equals(entry.getKey()))).toList();
            grouping.addAll(filters);
            groupSets.put(entry.getKey(), groupMembers(entry.getKey(), entry.getValue(), summarize.groupBy(), filters,
                    mdx, groupValues));
        }
        List<ValueSource> sources = new ArrayList<>();
        for (ModelColumn column : summarize.groupBy()) {
            int member = hierarchies.indexOf(column.hierarchy());
            sources.add(groupValues.containsKey(column) ? new ValueSource.GroupValue(member, groupValues.get(column))
                    : source(member, column));
        }
        List<TablePlan> kept = new ArrayList<>();
        Map<List<String>, List<TablePlan>> sliced = new LinkedHashMap<>();
        for (TablePlan filter : summarize.filters()) {
            List<ModelColumn> columns = Summarize.filterColumns(filter);
            if (grouping.contains(filter)) {
                // kept by the members of the groups
            } else if (columns.stream().anyMatch(c -> deepest.containsKey(c.hierarchy()))) {
                kept.add(filter);
            } else {
                // the filters on the same hierarchies are one set of the slicer
                List<String> together = columns.stream().map(ModelColumn::hierarchy).distinct().toList();
                sliced.computeIfAbsent(together, h -> new ArrayList<>()).add(filter);
            }
        }
        Set<ModelMeasure> computed = computedMeasures(summarize);
        summarize = inFilters(summarize, deepest, kept, mdx);
        String slicer = slicer(sliced, computed, deepest.isEmpty(), mdx);
        Measures measures = measures(summarize, mdx, sources, !groups.isEmpty(),
                new RowContext(summarize.groupBy(), summarize.filters(), groups.keySet()));
        String keeping = measures.keeping();

        boolean rows = !deepest.isEmpty();
        String set = null;
        if (rows) {
            set = set(summarize, groupSets);
            for (TablePlan filter : kept) {
                set = "Exists(" + set + ", " + filterSet(filter, mdx) + ")";
            }
            set = conditionAndTop(set, summarize, mdx);
        }
        mdx.append(mdx.isEmpty() ? "" : " ").append("SELECT ").append(measures.all()).append(" ON COLUMNS");
        if (rows) {
            mdx.append(", ");
            if (!summarize.measures().isEmpty() && !summarize.added().isEmpty()) {
                // NON EMPTY of the axis would count the added measures too
                set = "NonEmpty(" + set + ", " + keeping + ")";
            } else if (!summarize.measures().isEmpty()) {
                mdx.append("NON EMPTY ");
            }
            mdx.append(set).append(" ON ROWS");
        }
        mdx.append(" FROM ").append(cube);
        if (slicer != null) {
            mdx.append(" WHERE ").append(slicer);
        }
        return new MdxQuery(mdx.toString(), sources, rows);
    }

    private static Set<ModelMeasure> computedMeasures(Summarize summarize) {
        Set<ModelMeasure> measures = new LinkedHashSet<>();
        summarize.withMeasures(measure -> {
            measures.add(measure);
            return measure;
        });
        return measures;
    }

    /**
     * The slicer of the filter tables on hierarchies not grouped by: the
     * members of each hierarchy, or of hierarchies together, they keep.
     * <p>
     * With a measure that may take the current member of a hierarchy, as
     * {@code [Employees].CurrentMember} of a calculated one, its members are a
     * calculated member aggregating them instead, which the measures are
     * computed over: one member is the current member, several in the slicer
     * are not. The tuples of several hierarchies together are a calculated
     * member of one of them whose current member is taken, as
     * {@code [Time].CurrentMember.PrevMember}, the others left at their
     * default members.
     * </p>
     * <p>
     * Of measures without groups, as of {@code ROW}, a filter table by
     * measures beside others is computed within the members they keep, as of
     * an inner CALCULATETABLE: each is a calculated member of a lower solve
     * order than its one, which then computes its condition over theirs.
     * </p>
     *
     * @param sliced   the filter tables, by the hierarchies they are on
     * @param computed the measures computed
     * @param alone    whether the measures are computed without groups
     * @return the slicer; {@code null} without filter tables
     */
    private static String slicer(Map<List<String>, List<TablePlan>> sliced, Set<ModelMeasure> computed,
            boolean alone, StringBuilder mdx) {
        List<String> sets = new ArrayList<>();
        List<String> members = new ArrayList<>();
        Set<String> taken = new LinkedHashSet<>();
        boolean byMeasures = alone && sliced.size() > 1
                && sliced.values().stream().anyMatch(f -> f.stream().anyMatch(MdxGenerator::byMeasures));
        for (Map.Entry<List<String>, List<TablePlan>> filters : sliced.entrySet()) {
            String set = intersection(filters.getValue(), mdx);
            // the tuples of several hierarchies are one member of the first
            // whose current member is taken, the others left at their default
            Optional<String> hierarchy = filters.getKey().stream()
                    .filter(h -> !taken.contains(h) && computed.stream().anyMatch(m -> m.takesCurrentMember(h)))
                    .findFirst();
            if (byMeasures && hierarchy.isEmpty()) {
                hierarchy = filters.getKey().stream().filter(h -> !taken.contains(h)).findFirst();
            }
            if (hierarchy.isEmpty()) {
                sets.add(set);
                continue;
            }
            taken.add(hierarchy.get());
            String member = hierarchy.get() + "." + MdxNames.quote("DAX slicer " + (members.size() + 1));
            // computed before the measures, as members of the hierarchy each
            mdx.append(mdx.isEmpty() ? "WITH " : " ").append("MEMBER ").append(member).append(" AS Aggregate(")
                    .append(set).append("), SOLVE_ORDER = ")
                    .append(byMeasures && filters.getValue().stream().noneMatch(MdxGenerator::byMeasures) ? -200 : -100);
            members.add(member);
        }
        if (sets.isEmpty() && !members.isEmpty()) {
            return "(" + String.join(", ", members) + ")";
        }
        members.forEach(m -> sets.add("{" + m + "}"));
        String slicer = null;
        for (String set : sets) {
            slicer = slicer == null ? set : "CrossJoin(" + slicer + ", " + set + ")";
        }
        return slicer;
    }

    /** @return whether the filter table keeps members by measures computed for them */
    private static boolean byMeasures(TablePlan filter) {
        return switch (filter) {
        case Summarize summarize -> summarize.condition().isPresent() || summarize.top().isPresent();
        case Filter f -> byMeasures(f.source());
        case Generate generate -> byMeasures(generate.outer()) || byMeasures(generate.inner());
        default -> false;
        };
    }

    /**
     * Filter tables on a level of a hierarchy grouped by deeper than the groups
     * restrict what the measures compute for a group to its members of that
     * level the filters keep: each measure is replaced by a calculated member
     * aggregating it over them, if all are stored; else they are computed for
     * the groups. The groups are kept as before, by {@code Exists} of the
     * filters.
     *
     * @return the grouping computing the measures over the members kept
     */
    private static Summarize inFilters(Summarize summarize, Map<String, ModelColumn> deepest, List<TablePlan> kept,
            StringBuilder mdx) {
        StringJoiner scope = new StringJoiner(", ");
        int hierarchies = 0;
        for (Map.Entry<String, ModelColumn> grouped : deepest.entrySet()) {
            List<TablePlan> filters = kept.stream().filter(f -> Summarize.filterColumns(f).stream()
                    .allMatch(c -> c.hierarchy().equals(grouped.getKey()))).toList();
            ModelColumn level = deepest(filters.stream().flatMap(f -> Summarize.filterColumns(f).stream()).toList())
                    .get(grouped.getKey());
            if (level == null || level.depth() <= grouped.getValue().depth()) {
                continue;
            }
            String members = "Descendants(" + grouped.getKey() + ".CurrentMember, " + level.level() + ")";
            for (TablePlan filter : filters) {
                members = "Exists(" + members + ", " + filterSet(filter, mdx) + ")";
            }
            scope.add(members);
            hierarchies++;
        }
        // a calculated measure is not aggregated: it is computed for the group,
        // as for one of SUMMARIZE of GENERATE keeping where it is not BLANK
        if (hierarchies == 0 || !computedMeasures(summarize).stream().allMatch(ModelMeasure::stored)) {
            return summarize;
        }
        String set = hierarchies == 1 ? scope.toString() : "CrossJoin(" + scope + ")";
        Map<ModelMeasure, ModelMeasure> replaced = new LinkedHashMap<>();
        Summarize computed = summarize.withMeasures(measure -> replaced.computeIfAbsent(measure,
                m -> new ModelMeasure(m.name(), "[Measures]." + MdxNames.quote("DAX in filters " + m.name()),
                        m.stored(), m.type())));
        for (Map.Entry<ModelMeasure, ModelMeasure> measure : replaced.entrySet()) {
            mdx.append(mdx.isEmpty() ? "WITH " : " ").append("MEMBER ").append(measure.getValue().uniqueName())
                    .append(" AS Aggregate(").append(set).append(", ").append(measure.getKey().uniqueName())
                    .append(")");
        }
        return computed;
    }

    /**
     * @param filters filter tables on one hierarchy
     * @return the members of the deepest level of them all keep: of each, those
     *         related to members of all others
     */
    private static String intersection(List<TablePlan> filters, StringBuilder mdx) {
        List<TablePlan> deepestFirst = new ArrayList<>(filters);
        deepestFirst.sort((a, b) -> Integer.compare(depth(b), depth(a)));
        String set = filterSet(deepestFirst.getFirst(), mdx);
        for (TablePlan filter : deepestFirst.subList(1, deepestFirst.size())) {
            set = "Exists(" + set + ", " + filterSet(filter, mdx) + ")";
        }
        return set;
    }

    /**
     * The filters of the row a measure is computed for: of the columns grouped by, by their current members, and of
     * the filter tables.
     *
     * @param byGroups the hierarchies grouped by calculated members of groups of values
     */
    private record RowContext(List<ModelColumn> grouped, List<TablePlan> filters, Set<String> byGroups) {
    }

    /**
     * Appends a calculated member of each hierarchy a {@code CALCULATE} filters, aggregating the members its filters
     * keep: computed before the measures, as the members of a slicer. A filter replaces the row's filters on its own
     * columns only; those on other columns of the hierarchy stay, as do all with {@code KEEPFILTERS}: of the members
     * of the deepest level, those related to the members of each. Where they stay on the columns grouped by, only
     * the measure sees the current member: it aggregates a stored measure over them.
     *
     * @return the expression of the measure: the tuple of the measure and those members
     * @throws IllegalArgumentException where the row's filters cannot be kept so
     */
    private static String calculated(ScalarPlan.Calculated calculated, RowContext row, StringBuilder mdx) {
        Set<String> hierarchies = new LinkedHashSet<>();
        calculated.cleared().forEach(c -> hierarchies.add(c.hierarchy()));
        calculated.restrictions().forEach(r -> hierarchies.add(r.hierarchy()));
        ModelMeasure measure = calculated.measure().measure();
        StringJoiner tuple = new StringJoiner(", ", "(", ")");
        tuple.add(measure.uniqueName());
        List<String> members = new ArrayList<>();
        List<String> ofTheRow = new ArrayList<>();
        for (String hierarchy : hierarchies) {
            List<ScalarPlan.Calculated.Restriction> restrictions = calculated.restrictions().stream()
                    .filter(r -> r.hierarchy().equals(hierarchy)).toList();
            // the columns whose filters CALCULATE replaces
            Set<ModelColumn> replaced = new LinkedHashSet<>();
            calculated.cleared().stream().filter(c -> c.hierarchy().equals(hierarchy)).forEach(replaced::add);
            restrictions.stream().filter(r -> !r.kept())
                    .forEach(r -> replaced.addAll(Summarize.filterColumns(r.table())));
            // the sets of members kept, each with the depth of its level
            List<Map.Entry<String, Integer>> sets = new ArrayList<>();
            for (ScalarPlan.Calculated.Restriction restriction : restrictions) {
                sets.add(Map.entry(filterSet(restriction.table(), mdx), depth(restriction.table())));
            }
            for (TablePlan filter : row.filters()) {
                List<ModelColumn> on = Summarize.filterColumns(filter);
                if (on.stream().noneMatch(c -> c.hierarchy().equals(hierarchy)) || replaced.containsAll(on)) {
                    continue;
                }
                if (!measure.stored() || on.stream().anyMatch(replaced::contains)
                        || on.stream().anyMatch(c -> !c.hierarchy().equals(hierarchy)) || byMeasures(filter)) {
                    throw new IllegalArgumentException("CALCULATE of " + measure.uniqueName() + " filtering "
                            + hierarchy + " within a filter table on it that stays is not supported");
                }
                sets.add(Map.entry(filterSet(filter, mdx), depth(filter)));
            }
            List<ModelColumn> grouped = row.grouped().stream().filter(c -> c.hierarchy().equals(hierarchy)).toList();
            List<ModelColumn> staying = grouped.stream().filter(c -> !replaced.contains(c)).toList();
            if (!staying.isEmpty()) {
                if (row.byGroups().contains(hierarchy)) {
                    throw new IllegalArgumentException("CALCULATE filtering " + hierarchy
                            + " grouped by values no member stands for is not supported");
                }
                int deepest = grouped.stream().mapToInt(ModelColumn::depth).max().orElseThrow();
                ModelColumn stays = staying.stream().max(Comparator.comparingInt(ModelColumn::depth))
                        .orElseThrow();
                String current = hierarchy + ".CurrentMember";
                sets.add(Map.entry("{" + (stays.depth() == deepest ? current
                        : "Ancestor(" + current + ", " + stays.level() + ")") + "}", stays.depth()));
            }
            String set = sets.isEmpty() ? hierarchy + ".Levels(0).Members" : intersected(sets);
            if (!staying.isEmpty()) {
                ofTheRow.add(set);
                continue;
            }
            String member = hierarchy + "." + MdxNames.quote("DAX calculate " + nextCalculate(mdx));
            mdx.append(mdx.isEmpty() ? "WITH " : " ").append("MEMBER ").append(member).append(" AS Aggregate(")
                    .append(set).append("), SOLVE_ORDER = -100");
            tuple.add(member);
            members.add(member);
        }
        if (ofTheRow.isEmpty()) {
            return tuple.toString();
        }
        if (!measure.stored()) {
            throw new IllegalArgumentException("CALCULATE of " + measure.uniqueName()
                    + " keeping the filters of the row on the hierarchy it filters is supported for a stored measure"
                    + " only");
        }
        // the measure aggregated over the members kept with those of the row, and the others of the tuple
        List<String> sets = new ArrayList<>(ofTheRow);
        members.forEach(m -> sets.add("{" + m + "}"));
        String set = sets.size() == 1 ? sets.getFirst() : "CrossJoin(" + String.join(", ", sets) + ")";
        return "Aggregate(" + set + ", " + measure.uniqueName() + ")";
    }

    /** @return of sets of members of one hierarchy, those of the deepest related to members of all others */
    private static String intersected(List<Map.Entry<String, Integer>> sets) {
        List<Map.Entry<String, Integer>> deepestFirst = new ArrayList<>(sets);
        deepestFirst.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        String set = deepestFirst.getFirst().getKey();
        for (Map.Entry<String, Integer> other : deepestFirst.subList(1, deepestFirst.size())) {
            set = "Exists(" + set + ", " + other.getKey() + ")";
        }
        return set;
    }

    private static int nextCalculate(StringBuilder mdx) {
        Matcher matcher = Pattern.compile("\\[DAX calculate \\d+\\] AS").matcher(mdx);
        int count = 1;
        while (matcher.find()) {
            count++;
        }
        return count;
    }

    private static int depth(TablePlan filter) {
        return Summarize.filterColumns(filter).stream().mapToInt(ModelColumn::depth).max().orElse(0);
    }

    /**
     * Appends a calculated member for each group of the values of the columns
     * of the hierarchy: the aggregate of the members of the deepest level of
     * them whose names and properties have the values; with filter tables on
     * the hierarchy, of the members of their deepest level they keep those
     * under them, or of them those under the members they keep if none is
     * deeper.
     *
     * @param values  the values of each group, of the columns of the hierarchy
     *                grouped by, in their order
     * @param filters the filter tables on the hierarchy
     * @param byName  where the values of each column of the hierarchy are put,
     *                by the name of the member of their group
     * @return the set of the calculated members
     */
    private static String groupMembers(String hierarchy, List<List<Object>> values, List<ModelColumn> groupBy,
            List<TablePlan> filters, StringBuilder mdx, Map<ModelColumn, Map<String, Object>> byName) {
        List<ModelColumn> columns = groupBy.stream().filter(c -> c.hierarchy().equals(hierarchy)).toList();
        ModelColumn deepest = deepest(columns).get(hierarchy);
        String level = deepest.level();
        boolean deeper = filters.stream().anyMatch(f -> depth(f) > deepest.depth());
        columns.forEach(c -> byName.put(c, new LinkedHashMap<>()));
        StringJoiner set = new StringJoiner(", ", "{", "}");
        for (int g = 0; g < values.size(); g++) {
            List<Object> group = values.get(g);
            String name = "DAX group " + (g + 1);
            String member = hierarchy + "." + MdxNames.quote(name);
            StringJoiner condition = new StringJoiner(" AND ");
            for (int i = 0; i < columns.size(); i++) {
                ModelColumn column = columns.get(i);
                Object value = group.get(i);
                byName.get(column).put(name, value);
                String term = memberName(column, columns);
                // a property may have no value; a name always has
                term = value == null ? "IsEmpty(" + term + ")" : equal(term, column, value);
                condition.add(columns.size() == 1 ? term : "(" + term + ")");
            }
            String members = "Filter(" + level + ".Members, " + condition + ")";
            if (deeper) {
                members = "Exists(" + intersection(filters, mdx) + ", " + members + ")";
            } else if (!filters.isEmpty()) {
                members = "Exists(" + members + ", " + intersection(filters, mdx) + ")";
            }
            mdx.append(mdx.isEmpty() ? "WITH " : " ").append("MEMBER ").append(member).append(" AS Aggregate(")
                    .append(members).append(")");
            set.add(member);
        }
        return set.toString();
    }

    /**
     * @param all     the members of the columns axis: the measures, then the
     *                added ones
     * @param keeping the members of the measures, not of the added ones, which
     *                keep no group
     */
    private record Measures(String all, String keeping) {
    }

    /**
     * Appends the {@code WITH} clause of the measures that are no measure of
     * the cube, and a cell source for each measure.
     *
     * @param overGroups whether they are computed over calculated members of
     *                   groups, which they are computed after
     */
    private static Measures measures(Summarize summarize, StringBuilder mdx, List<ValueSource> sources,
            boolean overGroups, RowContext row) {
        StringJoiner measures = new StringJoiner(", ", "{", "}");
        StringJoiner keeping = new StringJoiner(", ", "{", "}");
        List<NamedMeasure> all = summarize.allMeasures();
        for (int i = 0; i < all.size(); i++) {
            NamedMeasure measure = all.get(i);
            String member;
            if (measure.expression() instanceof MeasureValue value) {
                member = value.measure().uniqueName();
            } else {
                member = "[Measures]." + MdxNames.quote("DAX " + measure.name());
                // the members a CALCULATE computes for come first
                String expression = measure.expression() instanceof ScalarPlan.Calculated calculated
                        ? calculated(calculated, row, mdx) : condition(measure.expression());
                mdx.append(mdx.isEmpty() ? "WITH " : " ").append("MEMBER ").append(member).append(" AS ")
                        .append(expression);
                if (overGroups) {
                    mdx.append(", SOLVE_ORDER = 1");
                }
            }
            measures.add(member);
            if (i < summarize.measures().size()) {
                keeping.add(member);
            }
            if (measure.expression() instanceof ColumnAggregate aggregate) {
                sources.add(aggregate.distinctValues() ? new ValueSource.DistinctValues(i)
                        : new ValueSource.CellValue(i, Optional.of(aggregate.type())));
            } else if (measure.expression() instanceof MeasureValue value) {
                // a stored measure's cells in the type of its kind
                sources.add(new ValueSource.CellValue(i, value.measure().cellType()));
            } else {
                sources.add(new ValueSource.CellValue(i));
            }
        }
        return new Measures(measures.toString(), keeping.toString());
    }

    /**
     * @param cube     the cube name, as MDX writes it
     * @param generate the plan
     * @return the MDX query computing the plan's table: its rows are MDX
     *         {@code Generate} of the outer set, joining each of its tuples
     *         with the inner set computed for it; the filter tables on
     *         hierarchies of neither are the slicer
     */
    public static MdxQuery generate(String cube, Generate generate) {
        Summarize inner = generate.inner();
        List<ModelColumn> outerColumns = Summarize.filterColumns(generate.outer());
        // the outer hierarchies the inner grouping goes deeper in are its own on the axis
        List<String> hierarchies = new ArrayList<>(deepest(outerColumns).keySet());
        hierarchies.removeAll(deepest(inner.groupBy()).keySet());
        hierarchies.addAll(deepest(inner.groupBy()).keySet());

        List<ValueSource> sources = new ArrayList<>();
        List<ModelColumn> grouped = new ArrayList<>(outerColumns);
        grouped.addAll(inner.groupBy());
        for (ModelColumn column : grouped) {
            sources.add(source(hierarchies.indexOf(column.hierarchy()), column));
        }
        StringBuilder mdx = new StringBuilder();
        List<TablePlan> deeper = new ArrayList<>();
        Map<List<String>, List<TablePlan>> sliced = new LinkedHashMap<>();
        for (TablePlan filter : inner.filters()) {
            List<ModelColumn> columns = Summarize.filterColumns(filter);
            if (columns.stream().anyMatch(c -> hierarchies.contains(c.hierarchy()))) {
                deeper.add(filter);
            } else {
                sliced.computeIfAbsent(columns.stream().map(ModelColumn::hierarchy).distinct().toList(),
                        h -> new ArrayList<>()).add(filter);
            }
        }
        Set<ModelMeasure> computed = computedMeasures(inner);
        inner = inFilters(inner, deepest(grouped), deeper, mdx);
        String slicer = slicer(sliced, computed, false, mdx);
        Measures measures = measures(inner, mdx, sources, false, new RowContext(grouped, inner.filters(), Set.of()));

        String set = filterSet(generate.outer(), mdx);
        if (!inner.groupBy().isEmpty()) {
            // computed for the members of each outer tuple, of them those with members the filters keep
            String innerSet = innerSet(generate);
            for (TablePlan filter : deeper) {
                innerSet = "Exists(" + innerSet + ", " + filterSet(filter, mdx) + ")";
            }
            innerSet = conditionAndTop(innerSet, inner, Summarize.filterColumns(generate), mdx);
            if (!inner.measures().isEmpty()) {
                innerSet = "NonEmpty(" + innerSet + ", " + measures.keeping() + ")";
            }
            set = generateSet(generate, innerSet, nonEmptyOf(inner), mdx);
        }
        mdx.append(mdx.isEmpty() ? "" : " ").append("SELECT ").append(measures.all()).append(" ON COLUMNS, ")
                .append(set).append(" ON ROWS FROM ")
                .append(cube);
        if (slicer != null) {
            mdx.append(" WHERE ").append(slicer);
        }
        return new MdxQuery(mdx.toString(), sources, true);
    }

    /**
     * @return the stored measures of the inner grouping's condition, if it keeps
     *         the groups where one of them is not BLANK: as a stored measure is
     *         empty of a tuple where it is of each tuple under it, the outer
     *         tuples where they are all empty have no rows and are left out
     *         before the inner set is computed for them
     */
    private static Optional<String> nonEmptyOf(Summarize inner) {
        if (inner.condition().isEmpty()) {
            return Optional.empty();
        }
        // of conditions joined by AND, the groups are kept where the last one is TRUE too
        ScalarPlan exists = inner.condition().get();
        while (exists instanceof Logical logical && logical.operator() == LogicalOperator.AND) {
            exists = logical.right();
        }
        if (!Summarize.existsCondition(exists)) {
            return Optional.empty();
        }
        Set<ModelMeasure> measures = new LinkedHashSet<>();
        existsMeasures(exists, measures);
        if (!measures.stream().allMatch(ModelMeasure::stored)) {
            return Optional.empty();
        }
        StringJoiner set = new StringJoiner(", ", "{", "}");
        measures.forEach(m -> set.add(m.uniqueName()));
        return Optional.of(set.toString());
    }

    /** Collects the measures of a condition {@link Summarize#existsCondition} is TRUE of. */
    private static void existsMeasures(ScalarPlan condition, Set<ModelMeasure> measures) {
        switch (condition) {
        case Not not -> measures.add(((MeasureValue) ((IsBlank) not.operand()).operand()).measure());
        case Logical logical -> {
            existsMeasures(logical.left(), measures);
            existsMeasures(logical.right(), measures);
        }
        default -> throw new IllegalArgumentException("no condition of measures not BLANK: " + condition);
        }
    }

    /**
     * @param innerSet the inner set, computed for the members of each outer tuple
     * @param nonEmpty the measures one of which is not empty of each tuple of
     *                 the rows, see {@link #nonEmptyOf}: the inner sets of the
     *                 outer tables are the tuples where one is not empty
     * @return MDX {@code Generate} of the outer set, joining each of its tuples
     *         with the inner set
     */
    private static String generateSet(Generate generate, String innerSet, Optional<String> nonEmpty,
            StringBuilder mdx) {
        // the members of a hierarchy the inner set goes deeper in are its own
        List<String> outer = new ArrayList<>(deepest(Summarize.filterColumns(generate.outer())).keySet());
        outer.removeAll(deepest(generate.inner().groupBy()).keySet());
        if (outer.isEmpty()) {
            return "Generate(" + filterSet(generate.outer(), nonEmpty, mdx) + ", " + innerSet + ")";
        }
        StringJoiner current = new StringJoiner(", ", outer.size() == 1 ? "{" : "{(", outer.size() == 1 ? "}" : ")}");
        outer.forEach(h -> current.add(h + ".CurrentMember"));
        return "Generate(" + filterSet(generate.outer(), nonEmpty, mdx) + ", CrossJoin(" + current + ", " + innerSet
                + "))";
    }

    /**
     * @return the cross join of the deepest level of each hierarchy the inner
     *         grouping groups by: of a hierarchy of the outer table the
     *         members under its current member, or the current member itself
     *         when the level is not deeper, as its ancestor is the inner one
     */
    private static String innerSet(Generate generate) {
        Map<String, ModelColumn> outer = deepest(Summarize.filterColumns(generate.outer()));
        String set = null;
        for (ModelColumn column : deepest(generate.inner().groupBy()).values()) {
            ModelColumn outerColumn = outer.get(column.hierarchy());
            String members;
            if (outerColumn == null) {
                members = column.members();
            } else if (column.depth() > outerColumn.depth()) {
                members = "Descendants(" + column.hierarchy() + ".CurrentMember, " + column.level() + ")";
            } else {
                members = "{" + column.hierarchy() + ".CurrentMember}";
            }
            set = set == null ? members : "CrossJoin(" + set + ", " + members + ")";
        }
        return set;
    }

    /** @return the cross join of the deepest level of each hierarchy grouped by */
    private static String set(Summarize summarize) {
        return set(summarize, Map.of());
    }

    /**
     * @param groups the set of the calculated members of the groups of each
     *               hierarchy grouped by values
     */
    private static String set(Summarize summarize, Map<String, String> groups) {
        Map<String, List<ModelColumn>> byTable = new LinkedHashMap<>();
        for (ModelColumn column : deepest(summarize.groupBy()).values()) {
            byTable.computeIfAbsent(column.table(), t -> new ArrayList<>()).add(column);
        }
        String set = null;
        for (List<ModelColumn> columns : byTable.values()) {
            String members = rowsOf(columns, groups);
            set = set == null ? members : "CrossJoin(" + set + ", " + members + ")";
        }
        return set;
    }

    /**
     * @param columns the deepest columns of each hierarchy of one table grouped by
     * @return their members as the rows of the table pair them: for each key member one tuple of the members it
     *         stands with, the one member of each other hierarchy its row carries, so that no cross join of
     *         hierarchies of a dimension needs auto-exists to narrow it and none is evaluated per row
     */
    private static String rowsOf(List<ModelColumn> columns, Map<String, String> groups) {
        Optional<ModelColumn> rows = columns.stream().map(ModelColumn::rows).flatMap(Optional::stream).findFirst();
        if (columns.size() < 2 || rows.isEmpty() || columns.stream().anyMatch(c -> groups.containsKey(c.hierarchy()))) {
            String set = null;
            for (ModelColumn column : columns) {
                String members = groups.getOrDefault(column.hierarchy(), column.members());
                set = set == null ? members : "CrossJoin(" + set + ", " + members + ")";
            }
            return set;
        }
        ModelColumn key = rows.get();
        String row = key.hierarchy() + ".CurrentMember";
        List<String> members = new ArrayList<>(columns.size());
        for (ModelColumn column : columns) {
            if (!column.hierarchy().equals(key.hierarchy())) {
                members.add("Exists(" + column.members() + ", {" + row + "}).Item(0)");
            } else if (column.depth() == key.depth()) {
                members.add(row);
            } else {
                members.add("Ancestor(" + row + ", " + column.level() + ")");
            }
        }
        return "Generate(" + key.members() + ", {(" + String.join(", ", members) + ")})";
    }

    private static String conditionAndTop(String set, Summarize summarize, StringBuilder mdx) {
        String kept = condition(set, summarize, summarize.groupBy());
        return summarize.top().isPresent() ? top(kept, summarize.top().get(), mdx) : kept;
    }

    /**
     * @param current the columns whose deepest of each hierarchy is the level of
     *                the members of the set
     */
    private static String conditionAndTop(String set, Summarize summarize, List<ModelColumn> current,
            StringBuilder mdx) {
        if (summarize.top().isPresent()) {
            // the sets of the first groups are computed once for the query, not for each outer tuple
            throw new IllegalArgumentException("a top of an inner grouping, chosen on the rows instead: " + summarize);
        }
        return condition(set, summarize, current);
    }

    private static String condition(String set, Summarize summarize, List<ModelColumn> current) {
        if (summarize.condition().isEmpty()) {
            return set;
        }
        return "Filter(" + set + ", " + condition(summarize.condition().get(), summarize.groupBy(), current) + ")";
    }

    /**
     * The first groups as DAX {@code TOPN} keeps them: those tied with the last too, BLANK the lowest value, so that
     * its groups are kept where they reach the count. Descending: all groups where fewer than the count are not
     * BLANK, else those not BLANK as high as the last of {@code TopCount}. Ascending: the BLANK ones, and where fewer
     * than the count, those not BLANK as low as the last of {@code BottomCount} of the rest. The groups, those not
     * BLANK and the last are sets of the query ({@code WITH SET}), computed once in its context: each group is then
     * compared with one value, so that the cost grows with the groups, not with their square.
     */
    private static String top(String set, Summarize.Top top, StringBuilder mdx) {
        long count = top.count();
        if (count <= 0) {
            return "Head(" + set + ", 0)";
        }
        String measure = top.measure().uniqueName();
        String name = "DAX top " + nextTop(mdx);
        String all = MdxNames.quote(name);
        String values = MdxNames.quote(name + " values");
        String last = MdxNames.quote(name + " last");
        withSet(mdx, all, set);
        withSet(mdx, values, "NonEmpty(" + all + ", {" + measure + "})");
        if (!top.ascending()) {
            withSet(mdx, last, "Tail(TopCount(" + values + ", " + count + ", " + measure + "), 1)");
            return "Union(Head(" + all + ", IIf(Count(" + values + ") < " + count + ", Count(" + all + "), 0)), "
                    + "Filter(" + values + ", " + measure + " >= Min(" + last + ", " + measure + ")))";
        }
        String blank = MdxNames.quote(name + " blank");
        withSet(mdx, blank, "Filter(" + all + ", IsEmpty(" + measure + "))");
        String fewer = "Count(" + blank + ") < " + count;
        withSet(mdx, last, "Tail(BottomCount(" + values + ", IIf(" + fewer + ", " + count + " - Count(" + blank
                + "), 1), " + measure + "), 1)");
        return "Union(" + blank + ", Head(Filter(" + values + ", " + measure + " <= Min(" + last + ", " + measure
                + ")), IIf(" + fewer + ", Count(" + values + "), 0)))";
    }

    /** @return the number of the next first groups of the query: one more than those it has */
    private static int nextTop(StringBuilder mdx) {
        Matcher defined = Pattern.compile("SET \\[DAX top \\d+\\] AS").matcher(mdx);
        int count = 0;
        while (defined.find()) {
            count++;
        }
        return count + 1;
    }

    private static void withSet(StringBuilder mdx, String name, String set) {
        mdx.append(mdx.isEmpty() ? "WITH " : " ").append("SET ").append(name).append(" AS ").append(set);
    }

    /** @return the set of the members of a filter table, see {@link Summarize#filters()} */
    private static String filterSet(TablePlan filter, StringBuilder mdx) {
        return filterSet(filter, Optional.empty(), mdx);
    }

    /**
     * @param nonEmpty the measures one of which is not empty of each tuple the
     *                 set is computed for, see {@link #nonEmptyOf}: the inner
     *                 sets of {@code Generate} are the tuples where one is
     */
    private static String filterSet(TablePlan filter, Optional<String> nonEmpty, StringBuilder mdx) {
        return switch (filter) {
        case Summarize summarize -> conditionAndTop(set(summarize), summarize, mdx);
        case Filter f -> "Filter(" + filterSet(f.source(), nonEmpty, mdx) + ", "
                + condition(f.condition(), Summarize.filterColumns(f.source())) + ")";
        case Generate generate -> {
            String innerSet = conditionAndTop(innerSet(generate), generate.inner(), Summarize.filterColumns(generate),
                    mdx);
            yield generateSet(generate, nonEmpty.map(m -> "NonEmpty(" + innerSet + ", " + m + ")").orElse(innerSet),
                    nonEmpty, mdx);
        }
        default -> throw new IllegalArgumentException("no filter table: " + filter);
        };
    }

    /** @return the deepest column of each hierarchy, in order of first appearance */
    private static Map<String, ModelColumn> deepest(List<ModelColumn> columns) {
        Map<String, ModelColumn> deepest = new LinkedHashMap<>();
        for (ModelColumn column : columns) {
            deepest.merge(column.hierarchy(), column, (a, b) -> b.depth() > a.depth() ? b : a);
        }
        // the hierarchies of one table side by side, as its rows give them together
        Map<String, ModelColumn> byTable = new LinkedHashMap<>();
        for (String table : deepest.values().stream().map(ModelColumn::table).distinct().toList()) {
            deepest.forEach((hierarchy, column) -> {
                if (column.table().equals(table)) {
                    byTable.put(hierarchy, column);
                }
            });
        }
        return byTable;
    }

    /**
     * @param plan an expression of measures and non-BLANK constants, as
     *             {@link Summarize#condition()} has; {@code ISBLANK} of a
     *             measure is {@code IsEmpty}
     * @return it as an MDX expression
     */
    static String condition(ScalarPlan plan) {
        return condition(plan, List.of());
    }

    /**
     * @param plan    a condition as {@link #condition(ScalarPlan)} takes, or on
     *                the text of columns
     * @param columns the columns a {@link ColumnValue} refers to, each the name
     *                of a member of the row or of its ancestor
     * @return it as an MDX expression
     */
    static String condition(ScalarPlan plan, List<ModelColumn> columns) {
        return condition(plan, columns, columns);
    }

    /**
     * @param current the columns whose deepest of each hierarchy is the level of
     *                the current members
     */
    private static String condition(ScalarPlan plan, List<ModelColumn> columns, List<ModelColumn> current) {
        return switch (plan) {
        case MeasureValue measure -> measure.measure().uniqueName();
        case Constant constant -> literal(constant.value());
        // text compared ignoring case; a property of another type as it is
        case ColumnValue column -> columns.get(column.column()).type() == DaxType.STRING
                ? "UCase(" + memberName(columns.get(column.column()), current) + ")"
                : memberName(columns.get(column.column()), current);
        case InList in -> {
            StringJoiner any = new StringJoiner(" OR ", "(", ")").setEmptyValue("(1 = 0)");
            for (Object value : in.values()) {
                // a member's name is never BLANK; text compared in upper case, as the column is
                if (value != null) {
                    any.add(condition(in.value(), columns, current) + " = "
                            + literal(value instanceof String text ? text.toUpperCase(Locale.ROOT) : value));
                }
            }
            yield any.toString();
        }
        case Comparison comparison -> term(comparison.left(), comparison, columns, current) + " " + switch (comparison.operator()) {
            case EQUAL -> "=";
            case NOT_EQUAL -> "<>";
            case LESS_THAN -> "<";
            case LESS_THAN_OR_EQUAL -> "<=";
            case GREATER_THAN -> ">";
            case GREATER_THAN_OR_EQUAL -> ">=";
            case IN -> throw new IllegalArgumentException("IN is an InList");
            } + " " + term(comparison.right(), comparison, columns, current);
        case Logical logical -> operand(logical.left(), columns, current)
                + (logical.operator() == LogicalOperator.AND ? " AND " : " OR ")
                + operand(logical.right(), columns, current);
        case Not not -> "NOT " + operand(not.operand(), columns, current);
        case IsBlank isBlank -> "IsEmpty(" + condition(isBlank.operand(), columns, current) + ")";
        case ColumnAggregate aggregate -> aggregate(aggregate);
        // CCur, which the cube does not know: the number rounded to four places
        case Currency currency -> "Round(CDbl(" + condition(currency.operand(), columns, current) + "), "
                + ScalarPlan.CURRENCY_SCALE + ")";
        case ScalarPlan.Calculated calculated ->
            throw new IllegalArgumentException("CALCULATE is a measure of its own, see calculated");
        case ScalarPlan.Call call ->
            throw new IllegalArgumentException(call.operation() + " is computed on the rows, as MDX treats BLANK otherwise");
        };
    }

    /**
     * @param term  the value of the column, as MDX computes it
     * @param value its value, not BLANK
     * @return whether the term is the value: a logical one is the condition
     *         itself or its negation, which MDX {@code =} cannot compare
     */
    private static String equal(String term, ModelColumn column, Object value) {
        if (column.type() == DaxType.BOOLEAN && value instanceof Boolean bool) {
            return bool ? term : "NOT " + term;
        }
        return term + " = " + literal(value);
    }

    /**
     * An aggregation of a column over the rows of its table: the members of the key attribute that exist with the
     * context, each with the column's value, read from the member itself, from its ancestor at the column's level, or
     * from the member of the column's hierarchy that shares a row of the dimension with it.
     */
    private static String aggregate(ColumnAggregate aggregate) {
        ModelColumn column = aggregate.column();
        ModelColumn rows = aggregate.rows();
        String members = "Existing " + rows.members();
        String row = rows.hierarchy() + ".CurrentMember";
        String member = memberOfRow(column, rows, row);
        String value = typed(member, column);
        return switch (aggregate.aggregation()) {
        case SUM -> "Sum(" + members + ", " + value + ")";
        case AVERAGE -> "Avg(" + members + ", " + value + ")";
        case MIN -> "Min(" + members + ", " + value + ")";
        case MAX -> "Max(" + members + ", " + value + ")";
        // a row whose value is BLANK is not counted; nothing to count is BLANK, as in DAX
        case COUNT, COUNTA -> "Sum(" + members + ", IIf(IsEmpty(" + value + "), NULL, 1))";
        // the values the rows show, of the members the rows reach: BLANK is the value of a member of its own
        // values no member stands for: the cube joins those of the rows, they are counted when read; BLANK is
        // the empty text, any other value has a mark in front, so that BLANK is a value of its own
        case DISTINCTCOUNT -> aggregate.distinctValues()
                ? "IIf(Count(" + members + ") = 0, NULL, Generate(" + members + ", IIf(IsEmpty(" + value
                        + "), \"\", " + literal(MdxQuery.VALUE_MARK) + " || " + text(member, column) + "), "
                        + literal(MdxQuery.VALUES_SEPARATOR) + "))"
                : "IIf(Count(" + members + ") = 0, NULL, Count(Generate(" + members + ", {" + member + "})))";
        case ROWS -> "IIf(Count(" + members + ") = 0, NULL, Count(" + members + "))";
        };
    }

    /** @return the member of the column's level a row of the table, its key member {@code row}, shows */
    private static String memberOfRow(ModelColumn column, ModelColumn rows, String row) {
        if (!column.hierarchy().equals(rows.hierarchy())) {
            // another hierarchy of the dimension: its member that shares a row with the key member
            return "Exists(" + column.level() + ".Members, {" + row + "}).Item(0)";
        }
        if (column.kind() == ColumnKind.ROW_NUMBER || rows.kind() != ColumnKind.ROW_NUMBER && column.depth() == rows.depth()) {
            return row;
        }
        return "Ancestor(" + row + ", " + column.level() + ")";
    }

    /** @return the value of the column of a member, a property in its own type */
    private static String typed(String member, ModelColumn column) {
        return column.property().map(p -> member + ".Properties(" + literal(p) + ", TYPED)")
                .orElse(member + ".Name");
    }

    /** @return an operand of a comparison; text compared with a column in upper case, as the column is */
    private static String term(ScalarPlan plan, Comparison comparison, List<ModelColumn> columns,
            List<ModelColumn> current) {
        boolean withColumn = comparison.left() instanceof ColumnValue || comparison.right() instanceof ColumnValue;
        if (withColumn && plan instanceof Constant constant && constant.value() instanceof String text) {
            return literal(text.toUpperCase(Locale.ROOT));
        }
        return condition(plan, columns, current);
    }

    /**
     * @return the value of the column of the member: the current one, or its ancestor at the column's level; a column
     *         that holds no text in its own type, as a condition compares it with a number or a date
     */
    private static String memberName(ModelColumn column, List<ModelColumn> current) {
        String member = column.hierarchy() + ".CurrentMember";
        if (deepest(current).get(column.hierarchy()).depth() != column.depth()) {
            member = "Ancestor(" + member + ", " + column.level() + ")";
        }
        return column.type() == DaxType.STRING ? value(member, column) : typed(member, column);
    }

    /**
     * @return the value of the column of a member as text, to be joined with others by {@code ||}: a number or a
     *         date cast, as MDX joins only text
     */
    private static String text(String member, ModelColumn column) {
        return column.type() == DaxType.STRING ? value(member, column)
                : "Cast(" + value(member, column) + " AS String)";
    }

    /** @return the value of the column of a member: its name, or the value of its property */
    private static String value(String member, ModelColumn column) {
        return column.property().map(p -> member + ".Properties(" + literal(p) + ")").orElse(member + ".Name");
    }

    /** @return where the value of the column is found, of the member of the hierarchy at the index */
    private static ValueSource source(int member, ModelColumn column) {
        if (column.kind() == ColumnKind.ROW_NUMBER) {
            // the row itself, whatever its level
            return new ValueSource.MemberProperty(member, -1, column.property().orElseThrow(), column.type());
        }
        return column.property()
                .<ValueSource>map(p -> new ValueSource.MemberProperty(member, column.depth(), p, column.type()))
                .orElseGet(() -> new ValueSource.MemberName(member, column.depth()));
    }

    private static String operand(ScalarPlan plan, List<ModelColumn> columns, List<ModelColumn> current) {
        String mdx = condition(plan, columns, current);
        return plan instanceof Logical || plan instanceof Comparison ? "(" + mdx + ")" : mdx;
    }

    private static String literal(Object value) {
        return switch (value) {
        case String string -> "\"" + string.replace("\"", "\"\"") + "\"";
        case Boolean bool -> bool ? "TRUE" : "FALSE";
        case BigDecimal decimal -> decimal.toPlainString();
        case Double number -> BigDecimal.valueOf(number).toPlainString();
        case Number number -> number.toString();
        case LocalDateTime time when time.toLocalTime().equals(LocalTime.MIDNIGHT) ->
            "DateSerial(" + time.getYear() + ", " + time.getMonthValue() + ", " + time.getDayOfMonth() + ")";
        default -> throw new IllegalArgumentException("no MDX literal for " + value);
        };
    }
}
