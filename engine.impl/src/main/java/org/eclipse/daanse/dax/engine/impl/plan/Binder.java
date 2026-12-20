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

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

import org.eclipse.daanse.dax.engine.api.DaxColumn;
import org.eclipse.daanse.dax.engine.api.DaxException.Location;
import org.eclipse.daanse.dax.engine.api.DaxExecutionException;
import org.eclipse.daanse.dax.engine.api.DaxSemanticException;
import org.eclipse.daanse.dax.engine.api.DaxType;
import org.eclipse.daanse.dax.engine.impl.model.ModelColumn;
import org.eclipse.daanse.dax.engine.impl.model.ModelMeasure;
import org.eclipse.daanse.dax.engine.impl.model.ModelTable;
import org.eclipse.daanse.dax.engine.impl.model.TabularModel;
import org.eclipse.daanse.dax.engine.impl.plan.EvaluatePlan.SortKey;
import org.eclipse.daanse.dax.engine.impl.plan.ScalarPlan.Aggregation;
import org.eclipse.daanse.dax.engine.impl.plan.ScalarPlan.Calculated;
import org.eclipse.daanse.dax.engine.impl.plan.ScalarPlan.Call;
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
import org.eclipse.daanse.dax.engine.impl.plan.ScalarPlan.Operation;
import org.eclipse.daanse.dax.model.api.ColumnDefinition;
import org.eclipse.daanse.dax.model.api.DaxStatement;
import org.eclipse.daanse.dax.model.api.DefineClause;
import org.eclipse.daanse.dax.model.api.EvaluateStatement;
import org.eclipse.daanse.dax.model.api.MeasureDefinition;
import org.eclipse.daanse.dax.model.api.OrderByItem;
import org.eclipse.daanse.dax.model.api.ParameterDefinition;
import org.eclipse.daanse.dax.model.api.Position;
import org.eclipse.daanse.dax.model.api.TableDefinition;
import org.eclipse.daanse.dax.model.api.VariableDefinition;
import org.eclipse.daanse.dax.model.api.expression.ArithmeticExpression;
import org.eclipse.daanse.dax.model.api.expression.BooleanExpression;
import org.eclipse.daanse.dax.model.api.expression.BooleanExpression.BooleanOperator;
import org.eclipse.daanse.dax.model.api.expression.BooleanLiteral;
import org.eclipse.daanse.dax.model.api.expression.DateTimeLiteral;
import org.eclipse.daanse.dax.model.api.expression.DaxExpression;
import org.eclipse.daanse.dax.model.api.expression.Entity;
import org.eclipse.daanse.dax.model.api.expression.FunctionCall;
import org.eclipse.daanse.dax.model.api.expression.Identifier;
import org.eclipse.daanse.dax.model.api.expression.Keyword;
import org.eclipse.daanse.dax.model.api.expression.Literal;
import org.eclipse.daanse.dax.model.api.expression.LogicalExpression;
import org.eclipse.daanse.dax.model.api.expression.LogicalExpression.LogicalOperator;
import org.eclipse.daanse.dax.model.api.expression.NumericLiteral;
import org.eclipse.daanse.dax.model.api.expression.Parameter;
import org.eclipse.daanse.dax.model.api.expression.RowConstructor;
import org.eclipse.daanse.dax.model.api.expression.StringExpression;
import org.eclipse.daanse.dax.model.api.expression.Scalar;
import org.eclipse.daanse.dax.model.api.expression.NotExpression;
import org.eclipse.daanse.dax.model.api.expression.SignExpression;
import org.eclipse.daanse.dax.model.api.expression.StringLiteral;
import org.eclipse.daanse.dax.model.api.expression.TableConstructor;
import org.eclipse.daanse.dax.model.api.expression.VariableReference;
import org.eclipse.daanse.olap.api.tabular.ColumnKind;

/**
 * Binds a parsed query to a {@link TabularModel}: resolves its names and
 * turns it into a {@link QueryPlan}. Every error of the query is found here,
 * before anything is computed.
 * <p>
 * Supported so far: table references, table constructors and {@code ROW} of
 * constants, {@code ROW} and {@code SUMMARIZECOLUMNS} of columns and measure
 * references, {@code DISTINCT} of a column or of a supported table,
 * {@code VALUES} of a column or a table name, {@code FILTER} of a supported
 * table by a condition on its columns and, computed by the cube, on measures,
 * {@code TOPN} of a supported table by expressions of its columns and measures, {@code SAMPLE}
 * of one by its columns, {@code SUMMARIZE} of a table, its {@code VALUES} or
 * {@code DISTINCT} or a grouping by its columns and measures, filter tables
 * of {@code SUMMARIZECOLUMNS} of these, {@code KEEPFILTERS} of a filter table
 * or of the table {@code FILTER}, {@code TOPN} or {@code ADDCOLUMNS} iterates, e.g. of
 * {@code VALUES}, {@code ADDCOLUMNS} of a supported table by expressions of
 * its columns, or of measures computed by the cube, {@code CALCULATETABLE} of
 * a supported table by filter tables as of {@code SUMMARIZECOLUMNS} and by
 * conditions on the text of columns of one table, {@code GENERATE} of a
 * table as a filter table is and a grouping of other hierarchies or of
 * levels of its own, computed by the cube for each row, the comparisons, {@code IN} a table
 * constructor, {@code &&}, {@code ||}, {@code AND}, {@code OR}, {@code NOT} and {@code ISBLANK} of
 * constants and columns, {@code SUM}, {@code AVERAGE}, {@code MIN}, {@code MAX},
 * {@code COUNT}, {@code COUNTA} and {@code DISTINCTCOUNT} of a column and
 * {@code CALCULATE} without filters, computed by the cube, constant {@code VAR} and parameter definitions,
 * {@code MEASURE} definitions of a table of the model, computed where referred to, and {@code ORDER BY} result
 * columns. Anything else fails as not supported yet.
 * </p>
 */
public final class Binder {

    /** Analysis Services' numbers of the refusals it shares: Cannot find table, a column cannot be found. */
    static final long NO_SUCH_TABLE = 0xC13A0003L;
    static final long NO_SUCH_COLUMN = 0xC13A0004L;
    /** Analysis Services: a name is no column of the row, or, where no row is current, has no value. */
    static final long NO_SUCH_NAME = 0xC13A0005L;
    static final long NO_VALUE_OF_NAME = 0xC13A002CL;

    /**
     * @param position where in the query text the refused expression starts
     * @return the refusal placed there, as Analysis Services places it ({@code Query (1, 17)}), unless it is placed
     *         already, at a part of the expression, or Analysis Services names no place for it
     */
    static DaxSemanticException placed(DaxSemanticException refusal, Optional<Position> position) {
        if (refusal.location().isPresent() || position.isEmpty()
                || refusal.code().orElse(0L) == TABLE_WITHOUT_COLUMNS) {
            return refusal;
        }
        DaxSemanticException placed = new DaxSemanticException(refusal.getMessage(), refusal.code().orElse(0L),
                new Location(position.get().line(), position.get().column()), refusal.getCause());
        placed.setStackTrace(refusal.getStackTrace());
        return placed;
    }

    /** @return the refusal of a table the model has not, as Analysis Services words it */
    static DaxSemanticException noSuchTable(String table) {
        return new DaxSemanticException("Cannot find table '" + table + "'.", NO_SUCH_TABLE);
    }

    /**
     * @param inRows whether the name stands where a row is current, as in an expression of {@code SUMMARIZE}
     * @return the refusal of a name that is no column of the row and no measure, as Analysis Services words it: no
     *         such column of the row, or, where no row is current, no value
     */
    static DaxSemanticException unknownName(String name, boolean inRows) {
        return inRows
                ? new DaxSemanticException("Column '" + name + "' cannot be found or may not be used in this expression.",
                        NO_SUCH_NAME)
                : new DaxSemanticException("The value for '" + name + "' cannot be determined. Either '" + name
                        + "' doesn't exist, or there is no current row for a column named '" + name + "'.",
                        NO_VALUE_OF_NAME);
    }

    /** @return the refusal of a column a table has not, as Analysis Services words it */
    static DaxSemanticException noSuchColumn(String table, String column) {
        return new DaxSemanticException("Column '" + column + "' in table '" + table
                + "' cannot be found or may not be used in this expression.", NO_SUCH_COLUMN);
    }
    /** Analysis Services: An Evaluate statement cannot return a table without columns. */
    static final long TABLE_WITHOUT_COLUMNS = 0xC13A009FL;

    /** The whole expression of the measure being bound, see {@link #measureScalar}. */
    private DaxExpression measureRoot;


    private final TabularModel model;
    private final Locale locale;
    private final Map<String, Object> parameters = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final Map<String, Object> variables = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    /** The measures the query defines, by name; they take the place of the model's of their names. */
    private final Map<String, MeasureDefinition> definedMeasures = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    /** The defined measures being bound, one referring to the next. */
    private final Set<String> bindingMeasures = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);

    /**
     * @param model      the model the query refers to
     * @param parameters the values of the query parameters by name, without
     *                   {@code @}; a value is {@code null} for BLANK
     */
    public Binder(TabularModel model, Map<String, Object> parameters) {
        this(model, parameters, Locale.US);
    }

    /** @param locale the language {@code FORMAT} writes in unless told another, the connection's */
    public Binder(TabularModel model, Map<String, Object> parameters, Locale locale) {
        this.model = model;
        this.parameters.putAll(parameters);
        this.locale = Objects.requireNonNull(locale, "locale");
    }

    /**
     * @param statement the parsed query
     * @return its plan
     * @throws DaxSemanticException if the query does not fit the model or uses
     *                              what is not supported yet
     */
    public QueryPlan bind(DaxStatement statement) throws DaxSemanticException {
        // a measure refers to those defined after it too
        for (DefineClause clause : statement.defineClauses()) {
            if (clause instanceof MeasureDefinition measure) {
                declare(measure);
            }
        }
        for (DefineClause clause : statement.defineClauses()) {
            define(clause);
        }
        List<EvaluatePlan> evaluates = new ArrayList<>();
        for (EvaluateStatement evaluate : statement.evaluateStatements()) {
            try {
                if (scalar(evaluate.tableExpression())) {
                    throw new DaxSemanticException(
                            "The expression specified in the EVALUATE statement is not a valid table expression.",
                            3241803862L);
                }
                TablePlan table = groupingProperties(table(evaluate.tableExpression()));
                checkProperties(table);
                evaluates.add(ordered(table, evaluate.orderBy()));
            } catch (DaxSemanticException e) {
                throw placed(e, evaluate.position());
            }
        }
        return new QueryPlan(evaluates);
    }

    /** @return whether the expression is a value, never a table: a literal, an operation, a measure or a column */
    private static boolean scalar(DaxExpression expression) {
        return expression instanceof Literal || expression instanceof ArithmeticExpression
                || expression instanceof LogicalExpression || expression instanceof NotExpression
                || expression instanceof StringExpression || expression instanceof SignExpression
                || expression instanceof Scalar || expression instanceof Identifier;
    }

    private void define(DefineClause clause) throws DaxSemanticException {
        switch (clause) {
        case VariableDefinition variable -> variables.put(variable.name(), constant(variable.expression()));
        case ParameterDefinition parameter -> {
            // a value the caller gives overrides the query's own
            if (!parameters.containsKey(parameter.name())) {
                parameters.put(parameter.name(), constant(parameter.expression()));
            }
        }
        // bound where it is referred to; bound here too, so that a fault shows where it is not
        case MeasureDefinition measure -> definedMeasure(measure.expression(), tableAndName(measure.name())[1]);
        case TableDefinition t -> throw notSupported("DEFINE TABLE");
        case ColumnDefinition c -> throw notSupported("DEFINE COLUMN");
        }
    }

    // --- tables

    private TablePlan table(DaxExpression expression) throws DaxSemanticException {
        try {
            return bindTable(expression);
        } catch (DaxSemanticException e) {
            throw placed(e, expression.position());
        }
    }

    private TablePlan bindTable(DaxExpression expression) throws DaxSemanticException {
        return switch (expression) {
        case Entity entity -> tableReference(entity.name());
        case Keyword keyword -> tableReference(keyword.name());
        case TableConstructor constructor -> tableConstructor(constructor);
        case FunctionCall call -> switch (call.functionName().toUpperCase(Locale.ROOT)) {
            case "ROW" -> row(call.arguments());
            case "SUMMARIZECOLUMNS" -> summarizeColumns(call.arguments());
            case "SUMMARIZE" -> summarizeTable(call.arguments());
            case "DISTINCT" -> distinct(call.arguments());
            case "VALUES" -> values(call.arguments());
            case "ALL" -> all(call.arguments());
            case "FILTER" -> filter(call.arguments());
            case "TOPN" -> topN(call.arguments());
            case "SAMPLE" -> sample(call.arguments());
            case "ADDCOLUMNS" -> addColumns(call.arguments());
            case "CALCULATETABLE" -> calculateTable(call.arguments());
            case "GENERATE" -> generate(call.arguments());
            case "KEEPFILTERS" -> throw new DaxSemanticException("KEEPFILTERS can only be used as a filter table, "
                    + "e.g. of SUMMARIZECOLUMNS, or as the table FILTER, TOPN or ADDCOLUMNS iterates");
            default -> throw unsupported("the table function", call.functionName(), "");
            };
        default -> throw notSupported("a table expression of kind " + kind(expression));
        };
    }

    private TablePlan tableReference(String name) throws DaxSemanticException {
        ModelTable table = model.table(name)
                .orElseThrow(() -> noSuchTable(name));
        if (table.columns().isEmpty()) {
            // a measure group's table holds measures, which are no columns
            throw new DaxSemanticException("An Evaluate statement cannot return a table without columns.",
                    TABLE_WITHOUT_COLUMNS);
        }
        // every column of the table, as Analysis Services answers it: the values and properties read from the members
        // that are its rows; the row number of a parent-child table tells them apart and is left out of the result
        return summarize(table.columns(), List.of());
    }

    private TablePlan tableConstructor(TableConstructor constructor) throws DaxSemanticException {
        List<List<Object>> rows = new ArrayList<>();
        int width = -1;
        for (RowConstructor row : constructor.rows()) {
            if (width >= 0 && row.columns().size() != width) {
                throw new DaxSemanticException("the rows of a table constructor must have the same number of values");
            }
            width = row.columns().size();
            List<Object> values = new ArrayList<>();
            for (DaxExpression value : row.columns()) {
                values.add(constant(value));
            }
            rows.add(values);
        }
        List<String> names = new ArrayList<>();
        for (int i = 1; i <= Math.max(width, 0); i++) {
            names.add(width == 1 ? "Value" : "Value" + i);
        }
        return constantTable(names, rows);
    }

    private TablePlan row(List<DaxExpression> arguments) throws DaxSemanticException {
        if (arguments.size() < 2) {
            throw new DaxSemanticException("Too few arguments were passed to the ROW function. The minimum argument"
                    + " count for the function is 2.", 3238658067L);
        }
        if (arguments.size() % 2 != 0) {
            throw new DaxSemanticException("ROW takes pairs of a name and an expression");
        }
        List<String> names = new ArrayList<>();
        List<DaxExpression> expressions = new ArrayList<>();
        for (int i = 0; i < arguments.size(); i += 2) {
            names.add(columnName(arguments.get(i), "ROW"));
            expressions.add(arguments.get(i + 1));
        }
        List<NamedMeasure> measures = new ArrayList<>();
        List<ScalarPlan> plans = new ArrayList<>();
        for (int i = 0; i < expressions.size(); i++) {
            Optional<ScalarPlan> onCube = cubeExpression(expressions.get(i), "ROW");
            if (onCube.isPresent()) {
                measures.add(new NamedMeasure(names.get(i), onCube.get()));
            }
            plans.add(onCube.isPresent() ? onCube.get() : scalar(expressions.get(i), null));
        }
        if (measures.size() == expressions.size() && measures.stream().allMatch(m -> onCube(m.expression()))) {
            // added measures: the row is kept where they are BLANK
            return new Summarize(List.of(), List.of()).withAdded(measures);
        }
        if (!measures.isEmpty()) {
            // the rows compute the rest, over the parts the cube computes
            List<NamedMeasure> parts = new ArrayList<>();
            List<AddColumns.Added> added = new ArrayList<>();
            for (int i = 0; i < plans.size(); i++) {
                added.add(new AddColumns.Added(names.get(i), residual(plans.get(i), 0, parts, names.get(i)),
                        resultType(plans.get(i), List.of()), usesMeasure(plans.get(i))));
            }
            return new AddColumns(new Summarize(List.of(), List.of()).withAdded(parts), 0, added);
        }
        List<Object> values = new ArrayList<>();
        List<DaxType> types = new ArrayList<>();
        for (ScalarPlan plan : plans) {
            try {
                values.add(plan.evaluate(List.of()));
            } catch (DaxExecutionException e) {
                throw new DaxSemanticException(e.getMessage(), e.code().orElse(0L), e);
            }
            types.add(type(plan, List.of()));
        }
        TablePlan table = constantTable(names, List.of(values));
        // a BLANK has the type of its expression, e.g. BLANK() & BLANK() of text
        List<DaxColumn> columns = new ArrayList<>(table.columns());
        for (int i = 0; i < columns.size(); i++) {
            if (values.get(i) == null && types.get(i) != DaxType.VARIANT) {
                columns.set(i, new DaxColumn(columns.get(i).name(), columns.get(i).table(), types.get(i)));
            }
        }
        return new ConstantTable(columns, ((ConstantTable) table).rows());
    }

    private TablePlan summarizeColumns(List<DaxExpression> arguments) throws DaxSemanticException {
        List<ModelColumn> groupBy = new ArrayList<>();
        List<TablePlan> filters = new ArrayList<>();
        int i = 0;
        for (; i < arguments.size() && !(arguments.get(i) instanceof StringLiteral); i++) {
            DaxExpression argument = arguments.get(i);
            if (argument instanceof Identifier identifier) {
                groupBy.add(column(identifier));
            } else {
                filterTable(argument, "SUMMARIZECOLUMNS").ifPresent(filters::add);
            }
        }
        if ((arguments.size() - i) % 2 != 0) {
            throw new DaxSemanticException("SUMMARIZECOLUMNS takes pairs of a name and an expression after its columns");
        }
        List<NamedMeasure> measures = new ArrayList<>();
        for (; i < arguments.size(); i += 2) {
            String name = columnName(arguments.get(i), "SUMMARIZECOLUMNS");
            DaxExpression expression = arguments.get(i + 1);
            ScalarPlan onCube = cubeExpression(expression, "SUMMARIZECOLUMNS")
                    .orElseThrow(() -> notSupported("SUMMARIZECOLUMNS with an expression of kind " + kind(expression)
                            + " of no measure"));
            measures.add(new NamedMeasure(name, onCube));
        }
        if (measures.stream().anyMatch(m -> !onCube(m.expression()))) {
            return summarizedOnRows(groupBy, measures, filters);
        }
        Summarize summarize = (Summarize) summarize(groupBy, measures);
        filters = withoutNonBlankFilters(summarize, filters);
        if (filters.isEmpty()) {
            return summarize;
        }
        Summarize filtered = new Summarize(summarize.groupBy(), measures, Optional.empty(), Optional.empty(), filters);
        checkFilters(filtered, filters);
        return filtered;
    }

    /**
     * {@code SUMMARIZECOLUMNS} of expressions the rows compute over parts the cube computes, see {@link #residual}:
     * the groups where a part is not BLANK, or all where an expression is not BLANK of BLANK parts, as
     * {@code [a] + 1}; of them those where an expression is not BLANK.
     */
    private TablePlan summarizedOnRows(List<ModelColumn> groupBy, List<NamedMeasure> measures,
            List<TablePlan> filters) throws DaxSemanticException {
        List<ModelColumn> grouped = ((Summarize) summarize(groupBy, List.of())).groupBy();
        int width = grouped.size();
        List<NamedMeasure> parts = new ArrayList<>();
        List<AddColumns.Added> added = new ArrayList<>();
        for (NamedMeasure measure : measures) {
            added.add(new AddColumns.Added(measure.name(), residual(measure.expression(), width, parts, measure.name()),
                    resultType(measure.expression(), List.of()), true));
        }
        boolean blankOfBlank = added.stream().allMatch(a -> blankOfBlank(a.expression(), width + parts.size()));
        Summarize source;
        if (blankOfBlank) {
            source = new Summarize(grouped, parts);
            filters = withoutNonBlankFilters(source, filters);
            source = new Summarize(grouped, parts, Optional.empty(), Optional.empty(), filters);
        } else {
            // the parts keep no group: every combination is one
            source = new Summarize(grouped, List.of(), Optional.empty(), Optional.empty(), filters, parts);
        }
        if (!filters.isEmpty()) {
            checkFilters(source, filters);
        }
        List<ScalarPlan> notBlank = new ArrayList<>();
        for (int i = 0; i < added.size(); i++) {
            notBlank.add(new Not(new IsBlank(new ColumnValue(width + i))));
        }
        ScalarPlan any = notBlank.get(0);
        for (ScalarPlan next : notBlank.subList(1, notBlank.size())) {
            any = new Logical(LogicalOperator.OR, any, next);
        }
        return new Filter(new AddColumns(source, width, added), any);
    }

    /**
     * @param function the function the filter table is of, for errors
     * @return the plan of a filter table of SUMMARIZECOLUMNS or
     *         CALCULATETABLE; empty if it filters nothing, as all values of
     *         columns
     */
    /**
     * {@code SUMMARIZE} of a table, its {@code VALUES} or {@code DISTINCT}, or a
     * grouping of columns: a grouping by its columns, the measures added, as they
     * keep the groups where they are BLANK. With {@code ROLLUP} of its last
     * columns, a {@link Rollup} of the groupings by fewer of them too, whose
     * {@code ISSUBTOTAL} tells the subtotals.
     */
    private TablePlan summarizeTable(List<DaxExpression> arguments) throws DaxSemanticException {
        if (arguments.size() < 2) {
            throw new DaxSemanticException("SUMMARIZE takes a table, columns and pairs of a name and an expression");
        }
        Summarized summarized = summarized(withoutKeepFilters(arguments.get(0)));
        List<ModelColumn> source = summarized.columns();
        List<ModelColumn> groupBy = new ArrayList<>();
        List<ModelColumn> rolled = new ArrayList<>();
        int i = 1;
        for (; i < arguments.size() && !(arguments.get(i) instanceof StringLiteral); i++) {
            DaxExpression argument = arguments.get(i);
            List<DaxExpression> columns = List.of(argument);
            boolean rolling = argument instanceof FunctionCall call && call.functionName().equalsIgnoreCase("ROLLUP");
            if (rolling) {
                FunctionCall call = (FunctionCall) argument;
                if (!rolled.isEmpty() || call.arguments().isEmpty()) {
                    throw notSupported("SUMMARIZE with several ROLLUP or one of no columns");
                }
                columns = call.arguments();
            } else if (!rolled.isEmpty()) {
                throw notSupported("SUMMARIZE with columns after ROLLUP");
            }
            for (DaxExpression expression : columns) {
                if (expression instanceof FunctionCall call && (call.functionName().equalsIgnoreCase("ROLLUPGROUP")
                        || call.functionName().equalsIgnoreCase("ROLLUP"))) {
                    throw notSupported("SUMMARIZE with " + call.functionName().toUpperCase(Locale.ROOT)
                            + (columns.size() == 1 ? "" : " in ROLLUP"));
                }
                if (!(expression instanceof Identifier identifier)) {
                    throw new DaxSemanticException("SUMMARIZE takes columns to group by, not an expression of kind "
                            + kind(expression));
                }
                ModelColumn column = column(identifier);
                if (!source.contains(column)) {
                    throw new DaxSemanticException("SUMMARIZE: the column " + column.daxName()
                            + " is not of its table");
                }
                if (groupBy.contains(column) || rolled.contains(column)) {
                    throw new DaxSemanticException("SUMMARIZE: the column " + column.daxName() + " is twice");
                }
                (rolling ? rolled : groupBy).add(column);
            }
        }
        if ((arguments.size() - i) % 2 != 0) {
            throw new DaxSemanticException("SUMMARIZE takes pairs of a name and an expression after its columns");
        }
        List<NamedMeasure> measures = new ArrayList<>();
        // of each named column, the measure or the column rolled up it is ISSUBTOTAL of; -1 if none is
        List<String> named = new ArrayList<>();
        List<Integer> subtotals = new ArrayList<>();
        Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        int firstNamed = i;
        for (; i < arguments.size(); i += 2) {
            String name = columnName(arguments.get(i), "SUMMARIZE");
            if (!names.add(name)) {
                throw new DaxSemanticException("SUMMARIZE: the column [" + name + "] exists already");
            }
            named.add(name);
            DaxExpression expression = arguments.get(i + 1);
            if (expression instanceof FunctionCall call && call.functionName().equalsIgnoreCase("ISSUBTOTAL")) {
                if (!(onlyArgument(call, "ISSUBTOTAL takes one column") instanceof Identifier identifier)) {
                    throw new DaxSemanticException("ISSUBTOTAL takes a column");
                }
                ModelColumn column = column(identifier);
                if (!groupBy.contains(column) && !rolled.contains(column)) {
                    throw new DaxSemanticException("ISSUBTOTAL: SUMMARIZE does not group by " + column.daxName());
                }
                subtotals.add(rolled.indexOf(column));
                continue;
            }
            ScalarPlan onCube = cubeExpression(expression, "SUMMARIZE")
                    .orElseThrow(() -> notSupported("SUMMARIZE with an expression of kind " + kind(expression)
                            + " of no measure"));
            if (!onCube(onCube)) {
                // as DAX recommends: the groups of SUMMARIZE, the columns added to them
                if (!rolled.isEmpty() || subtotals.stream().anyMatch(Objects::nonNull)
                        || arguments.subList(firstNamed, arguments.size()).stream().anyMatch(a -> a instanceof
                                FunctionCall c && c.functionName().equalsIgnoreCase("ISSUBTOTAL"))) {
                    throw notSupported("SUMMARIZE with ROLLUP or ISSUBTOTAL and arithmetic or functions of measures");
                }
                List<DaxExpression> added = new ArrayList<>();
                added.add(new Rewritten("SUMMARIZE", List.copyOf(arguments.subList(0, firstNamed))));
                added.addAll(arguments.subList(firstNamed, arguments.size()));
                return addColumns(added);
            }
            measures.add(new NamedMeasure(name, onCube));
            subtotals.add(null);
        }
        List<ModelColumn> all = new ArrayList<>(groupBy);
        all.addAll(rolled);
        if (summarized.ofAllColumns() && !all.containsAll(source)) {
            throw notSupported("SUMMARIZE by some of the columns of FILTER by measures, other than stored ones"
                    + " not BLANK");
        }
        Summarize summarize = summarizeGrouping(all, measures, summarized);
        if (rolled.isEmpty() && subtotals.stream().allMatch(Objects::isNull)) {
            return summarize;
        }
        TablePlan table = summarize;
        if (!rolled.isEmpty()) {
            List<TablePlan> levels = new ArrayList<>(List.of(summarize));
            for (int j = 1; j <= rolled.size(); j++) {
                // a group of the subtotals is kept where the groups have rows of it
                List<ModelColumn> fewer = all.subList(0, all.size() - j);
                levels.add(fewer.isEmpty() ? new Summarize(List.of(), measures)
                        : ((Summarize) summarize(fewer, List.of())).withAdded(measures));
            }
            table = new Rollup(levels, groupBy.size(), rolled.size());
        }
        // the named columns in their order
        List<AddColumns.Added> added = new ArrayList<>();
        int measure = all.size();
        for (int n = 0; n < named.size(); n++) {
            Integer subtotal = subtotals.get(n);
            if (subtotal == null) {
                NamedMeasure computed = measures.get(measure - all.size());
                added.add(new AddColumns.Added(named.get(n), new ColumnValue(measure++), computed.type(), true));
            } else {
                added.add(new AddColumns.Added(named.get(n), subtotal < 0 ? new Constant(Boolean.FALSE)
                        : new ColumnValue(all.size() + measures.size() + subtotal), DaxType.BOOLEAN));
            }
        }
        return new AddColumns(table, all.size(), added);
    }

    /** @return the grouping of SUMMARIZE by the columns, the measures added */
    private Summarize summarizeGrouping(List<ModelColumn> groupBy, List<NamedMeasure> measures,
            Summarized summarized)
            throws DaxSemanticException {
        Summarize summarize = (Summarize) summarize(groupBy, List.of());
        if (summarized.condition().isPresent()) {
            // of the columns of its table
            int[] index = summarized.columns().stream().mapToInt(groupBy::indexOf).toArray();
            summarize = summarize.filtered(remapped(summarized.condition().get(), index));
        }
        if (summarized.keeping().isPresent()) {
            if (groupBy.isEmpty()) {
                throw notSupported("SUMMARIZE without columns of GENERATE keeping where measures not stored"
                        + " are not BLANK");
            }
            summarize = new Summarize(summarize.groupBy(), summarize.measures(), summarize.condition(),
                    summarize.top(), List.of(summarized.keeping().get()));
        }
        return measures.isEmpty() ? summarize : summarize.withAdded(measures);
    }

    /**
     * The table {@code SUMMARIZE} groups.
     *
     * @param columns   its columns
     * @param condition of measures only, for which a group is one of its rows
     * @param keeping      the filter table whose rows the groups are related
     *                     to, where the condition is of measures not stored:
     *                     one of them may be BLANK of a group though not of its
     *                     members
     * @param ofAllColumns whether the condition is of the groups by all the
     *                     columns only, as of {@code FILTER} of their values
     *                     by measures other than stored ones not BLANK
     */
    private record Summarized(List<ModelColumn> columns, Optional<ScalarPlan> condition,
            Optional<TablePlan> keeping, boolean ofAllColumns) {

        Summarized(List<ModelColumn> columns, Optional<ScalarPlan> condition) {
            this(columns, condition, Optional.empty(), false);
        }
    }

    /**
     * @return the table SUMMARIZE groups: a table, its VALUES or DISTINCT, a
     *         grouping of columns, {@code FILTER} of one by measures, whose
     *         groups by all the columns are its rows, those by fewer, where
     *         stored measures are not BLANK, the groups where they are not
     *         BLANK, or {@code GENERATE} of such ones and of one
     *         keeping the values where measures are not BLANK, whose groups
     *         are those where these measures are not BLANK, as a stored
     *         measure is BLANK of a group where it is of each member; with
     *         others, those related to its rows
     */
    private Summarized summarized(DaxExpression table) throws DaxSemanticException {
        String name = switch (table) {
        case Entity entity -> entity.name();
        case Keyword keyword -> keyword.name();
        case FunctionCall call when call.arguments().size() == 1
                && List.of("VALUES", "DISTINCT").contains(call.functionName().toUpperCase(Locale.ROOT)) ->
            switch (call.arguments().get(0)) {
            case Entity entity -> entity.name();
            case Keyword keyword -> keyword.name();
            default -> null;
            };
        default -> null;
        };
        if (name != null) {
            // its columns only: the table of several hierarchies is not computed
            return new Summarized(model.table(name)
                    .orElseThrow(() -> noSuchTable(name)).columns(),
                    Optional.empty());
        }
        TablePlan plan = table(table);
        if (plan instanceof Summarize summarize && summarize.allMeasures().isEmpty() && summarize.top().isEmpty()
                && summarize.filters().isEmpty()) {
            // FILTER of the values by measures: its rows are the groups by all its columns
            boolean exists = summarize.condition()
                    .map(c -> Summarize.existsCondition(c) && collectMeasures(c, new LinkedHashSet<>())).orElse(true);
            return new Summarized(summarize.groupBy(), summarize.condition(), Optional.empty(), !exists);
        }
        if (plan instanceof Generate generate) {
            Summarize inner = generate.inner();
            Set<ModelMeasure> kept = new LinkedHashSet<>();
            boolean stored = inner.condition().map(c -> collectMeasures(c, kept)).orElse(true);
            if (inner.allMeasures().isEmpty() && inner.top().isEmpty() && inner.filters().isEmpty()
                    && inner.condition().map(Summarize::existsCondition).orElse(true)
                    && keepsWhereNotBlank(generate.outer(), kept)) {
                return stored ? new Summarized(Summarize.filterColumns(generate), inner.condition())
                        : new Summarized(Summarize.filterColumns(generate), Optional.empty(),
                                Optional.of(generate), false);
            }
        }
        throw notSupported("SUMMARIZE of a table other than a table, its VALUES or DISTINCT or a grouping of columns");
    }

    private Optional<TablePlan> filterTable(DaxExpression argument, String function) throws DaxSemanticException {
        TablePlan table = table(withoutKeepFilters(argument));
        if (!filterTableOnCube(table)) {
            throw notSupported(function + " with a filter table of kind " + table.getClass().getSimpleName()
                    + " or with conditions other than on the text of columns and on measures");
        }
        if (table instanceof Summarize summarize && summarize.condition().isEmpty() && summarize.top().isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(table);
    }

    /**
     * @return the table KEEPFILTERS is of, as a filter table or the table of an
     *         iterator; the argument if it is no KEEPFILTERS
     */
    private static DaxExpression withoutKeepFilters(DaxExpression argument) throws DaxSemanticException {
        // without outer filters there is nothing KEEPFILTERS keeps: it is its table
        while (argument instanceof FunctionCall call && call.functionName().equalsIgnoreCase("KEEPFILTERS")) {
            if (call.arguments().size() != 1) {
                throw new DaxSemanticException("KEEPFILTERS takes one table");
            }
            argument = call.arguments().get(0);
        }
        return argument;
    }

    /** @return whether the cube computes the table as a filter, see {@link Summarize#filters()} */
    private static boolean filterTableOnCube(TablePlan table) {
        return switch (table) {
        case Summarize summarize -> !summarize.groupBy().isEmpty() && summarize.measures().isEmpty()
                && summarize.filters().isEmpty();
        case Filter filter -> filterTableOnCube(filter.source()) && onMembers(filter);
        // the tuples of its rows, without measures
        case Generate generate -> filterTableOnCube(generate.outer()) && !generate.inner().groupBy().isEmpty()
                && generate.inner().allMeasures().isEmpty() && generate.inner().filters().isEmpty();
        default -> false;
        };
    }

    /** @return whether the cube computes the filter's condition, see {@link #onMembers(ScalarPlan, List)} */
    private static boolean onMembers(Filter filter) {
        return onMembers(filter.condition(), Summarize.filterColumns(filter.source()));
    }

    /**
     * @param columns the columns a {@link ColumnValue} refers to
     * @return whether the cube computes the condition on the names of members,
     *         compared with text, or on the values of their properties of
     *         another type, compared with values, see {@code MdxGenerator}
     */
    private static boolean onMembers(ScalarPlan plan, List<ModelColumn> columns) {
        return switch (plan) {
        case Comparison comparison -> comparable(comparison.left(), comparison.right(), columns)
                && comparable(comparison.right(), comparison.left(), columns);
        case InList in -> in.value() instanceof ColumnValue column
                && in.values().stream().allMatch(v -> v == null || v instanceof String
                        || columns.get(column.column()).type() != DaxType.STRING && !(v instanceof Boolean));
        case Logical logical -> onMembers(logical.left(), columns) && onMembers(logical.right(), columns);
        case Not not -> onMembers(not.operand(), columns);
        default -> false;
        };
    }

    /**
     * @return whether the operand of a comparison with the other is a column
     *         or a value the cube compares it with: text, or a value of
     *         another type but logical, which MDX {@code =} cannot compare,
     *         with a property of a type other than text
     */
    private static boolean comparable(ScalarPlan operand, ScalarPlan other, List<ModelColumn> columns) {
        return switch (operand) {
        case ColumnValue column -> true;
        case Constant c when c.value() instanceof String -> true;
        case Constant c -> c.value() != null && !(c.value() instanceof Boolean)
                && other instanceof ColumnValue column && columns.get(column.column()).type() != DaxType.STRING;
        default -> false;
        };
    }

    /**
     * A filter on hierarchies not grouped by goes to the slicer, which takes one
     * filter per hierarchy; one on hierarchies grouped by keeps the groups, and
     * with measures it must not be deeper than the groups, or they would compute
     * too much: unless the cube aggregates the measures over the members it
     * keeps, or computes them over calculated members of the groups, see
     * {@link Summarize#byFilters()}.
     */
    private static void checkFilters(Summarize summarize, List<TablePlan> filters) throws DaxSemanticException {
        Map<String, Integer> grouped = new TreeMap<>();
        for (ModelColumn column : summarize.groupBy()) {
            grouped.merge(column.hierarchy(), column.depth(), Math::max);
        }
        // the filters on the same hierarchies are one set of the slicer, their intersection
        Map<String, Set<String>> sliced = new TreeMap<>();
        for (TablePlan filter : filters) {
            List<ModelColumn> columns = Summarize.filterColumns(filter);
            Set<String> hierarchies = new LinkedHashSet<>();
            columns.forEach(c -> hierarchies.add(c.hierarchy()));
            if (hierarchies.stream().noneMatch(grouped::containsKey)) {
                for (String hierarchy : hierarchies) {
                    Set<String> together = sliced.putIfAbsent(hierarchy, hierarchies);
                    if (together != null && !together.equals(hierarchies)) {
                        throw notSupported("filter tables on the hierarchy " + hierarchy + " together with others");
                    }
                }
            } else if (grouped.keySet().containsAll(hierarchies)) {
                for (ModelColumn column : columns) {
                    // the measures are then aggregated over the members the filters keep, see MdxGenerator
                    if (computesMeasures(summarize) && column.depth() > grouped.get(column.hierarchy())
                            && (hierarchies.size() > 1 || !summarize.byValues().isEmpty()
                                    || !computesStoredMeasures(summarize)
                                            && !computedByGroups(summarize, column.hierarchy()))) {
                        throw notSupported("a filter table on " + column.daxName()
                                + ", deeper than SUMMARIZECOLUMNS groups by, with measures other than stored ones"
                                + " or on several hierarchies");
                    }
                }
            } else {
                throw notSupported("a filter table on hierarchies grouped by and others");
            }
        }
    }

    /**
     * @return whether the cube computes the measures over calculated members of
     *         the groups of the hierarchy, see {@link Summarize#byFilters()}:
     *         they have no names to compare or members under them to aggregate
     *         columns of
     */
    private static boolean computedByGroups(Summarize summarize, String hierarchy) {
        if (!summarize.byFilters().contains(hierarchy)) {
            return false;
        }
        Set<Integer> grouped = new TreeSet<>();
        for (int i = 0; i < summarize.groupBy().size(); i++) {
            if (summarize.groupBy().get(i).hierarchy().equals(hierarchy)) {
                grouped.add(i);
            }
        }
        return summarize.allMeasures().stream().noneMatch(m -> aggregatesColumns(m.expression()))
                && summarize.condition().filter(c -> aggregatesColumns(c) || usesColumns(c, grouped)).isEmpty();
    }

    private static boolean aggregatesColumns(ScalarPlan plan) {
        return switch (plan) {
        case ColumnAggregate aggregate -> true;
        case Comparison comparison -> aggregatesColumns(comparison.left()) || aggregatesColumns(comparison.right());
        case InList in -> aggregatesColumns(in.value());
        case Logical logical -> aggregatesColumns(logical.left()) || aggregatesColumns(logical.right());
        case Not not -> aggregatesColumns(not.operand());
        case IsBlank isBlank -> aggregatesColumns(isBlank.operand());
        case Currency currency -> aggregatesColumns(currency.operand());
        case Call call -> call.arguments().stream().anyMatch(Binder::aggregatesColumns);
        case Calculated calculated -> false;
        case MeasureValue measure -> false;
        case Constant constant -> false;
        case ColumnValue column -> false;
        };
    }

    /** @return whether all the cube computes for the groups are stored measures, which it can aggregate */
    private static boolean computesStoredMeasures(Summarize summarize) {
        Set<ModelMeasure> measures = new LinkedHashSet<>();
        for (NamedMeasure measure : summarize.allMeasures()) {
            if (!collectMeasures(measure.expression(), measures)) {
                return false;
            }
        }
        return summarize.condition().map(c -> collectMeasures(c, measures)).orElse(true)
                && summarize.top().map(t -> t.measure().stored()).orElse(true);
    }

    /** @return whether the cube computes measures for the groups, to keep them or not */
    private static boolean computesMeasures(Summarize summarize) {
        return !summarize.measures().isEmpty() || !summarize.added().isEmpty() || summarize.condition().isPresent()
                || summarize.top().isPresent();
    }

    /**
     * Replaces each {@code GENERATE} computing measures by a property without
     * its level, which MDX {@code Generate} of members cannot, by the grouping
     * by all its columns where it is one: the inner rows of each outer row are
     * then the groups of the values together, the measures computed for each.
     *
     * @return the table, with such groupings
     */
    private static TablePlan groupingProperties(TablePlan table) {
        return switch (table) {
        case Generate generate when computesByProperties(generate) -> grouping(generate).<TablePlan>map(s -> s)
                .orElse(generate);
        case Filter filter -> new Filter(groupingProperties(filter.source()), filter.condition());
        case TopN topN -> new TopN(groupingProperties(topN.source()), topN.count(), topN.keys(), topN.partition(),
                topN.shown());
        case Sample sample -> new Sample(groupingProperties(sample.source()), sample.count(), sample.keys());
        case Rollup rollup -> new Rollup(rollup.levels().stream().map(Binder::groupingProperties).toList(),
                rollup.keys(), rollup.rolled());
        case AddColumns addColumns -> new AddColumns(groupingProperties(addColumns.source()), addColumns.width(),
                addColumns.added());
        default -> table;
        };
    }

    /** @return whether the inner grouping computes measures by a property without its level */
    private static boolean computesByProperties(Generate generate) {
        List<ModelColumn> columns = Summarize.filterColumns(generate);
        Summarize inner = generate.inner();
        boolean computes = !inner.allMeasures().isEmpty() || inner.top().isPresent()
                || inner.condition().filter(c -> !Summarize.existsCondition(c)).isPresent();
        return computes && columns.stream().anyMatch(c -> Summarize.withoutItsLevel(c, columns));
    }

    /**
     * @return the grouping by the columns of the {@code GENERATE}, computing
     *         the measures of the inner grouping, if it has the same rows: the
     *         inner grouping has no top and keeps the groups where one of its
     *         measures is not BLANK, if any; the outer tables are groupings
     *         without measures, or {@code GENERATE} of them, keeping all values
     *         or those where one of these measures is not BLANK, which the
     *         inner ones are values of
     */
    private static Optional<Summarize> grouping(Generate generate) {
        Summarize inner = generate.inner();
        if (inner.top().isPresent() || !inner.filters().isEmpty()
                || inner.condition().filter(c -> !Summarize.existsCondition(c)).isPresent()) {
            return Optional.empty();
        }
        Set<ModelMeasure> kept = new LinkedHashSet<>();
        inner.condition().ifPresent(c -> collectMeasures(c, kept));
        if (!keepsWhereNotBlank(generate.outer(), kept)) {
            return Optional.empty();
        }
        return Optional.of(new Summarize(Summarize.filterColumns(generate), inner.measures(), inner.condition(),
                Optional.empty(), List.of(), inner.added()));
    }

    /**
     * @param kept the measures one of which is not BLANK in each group kept
     * @return whether the outer table of a {@code GENERATE} keeps all values of
     *         its columns or those where one of the measures is not BLANK, so
     *         at least each of the groups kept
     */
    private static boolean keepsWhereNotBlank(TablePlan outer, Set<ModelMeasure> kept) {
        return switch (outer) {
        case Summarize table -> table.allMeasures().isEmpty() && table.top().isEmpty() && table.filters().isEmpty()
                && table.condition().map(c -> {
                    Set<ModelMeasure> measures = new LinkedHashSet<>();
                    collectMeasures(c, measures);
                    return Summarize.existsCondition(c) && !kept.isEmpty() && measures.containsAll(kept);
                }).orElse(true);
        case Generate generate -> keepsWhereNotBlank(generate.outer(), kept)
                && keepsWhereNotBlank(generate.inner(), kept);
        default -> false;
        };
    }

    /**
     * A property of the members of a level grouped by without the level or a
     * deeper one of its hierarchy has a row for each member: they are made
     * distinct after the query. Measures for its values are computed by
     * calculated members of the groups, see {@link Summarize#byValues()},
     * which have no names or properties to filter on.
     */
    private static void checkProperties(TablePlan table) throws DaxSemanticException {
        switch (table) {
        case Summarize summarize -> checkByValues(summarize);
        case Generate generate -> {
            List<ModelColumn> columns = new ArrayList<>(Summarize.filterColumns(generate.outer()));
            columns.addAll(generate.inner().groupBy());
            Summarize inner = generate.inner();
            boolean computes = !inner.allMeasures().isEmpty() || inner.top().isPresent()
                    || inner.condition().filter(c -> !Summarize.existsCondition(c)).isPresent();
            for (ModelColumn column : columns) {
                if (computes && Summarize.withoutItsLevel(column, columns)) {
                    throw notSupported("GENERATE computing measures by " + column.daxName()
                            + ", a property, without its level");
                }
            }
        }
        case Filter filter -> checkProperties(filter.source());
        case TopN topN -> checkProperties(topN.source());
        case Sample sample -> checkProperties(sample.source());
        case Rollup rollup -> {
            for (TablePlan level : rollup.levels()) {
                checkProperties(level);
            }
        }
        case AddColumns addColumns -> checkProperties(addColumns.source());
        case ConstantTable constant -> {
        }
        }
    }

    private static void checkByValues(Summarize summarize) throws DaxSemanticException {
        Set<String> byValues = summarize.byValues();
        if (byValues.isEmpty()) {
            return;
        }
        Set<Integer> grouped = new TreeSet<>();
        for (int i = 0; i < summarize.groupBy().size(); i++) {
            ModelColumn column = summarize.groupBy().get(i);
            if (byValues.contains(column.hierarchy())) {
                grouped.add(i);
            }
        }
        if (summarize.condition().isPresent() && usesColumns(summarize.condition().get(), grouped)) {
            throw notSupported("a condition by measures on the columns of " + String.join(", ", byValues)
                    + ", grouped by the values of a property without its level");
        }
        // the members of the groups are those of the values under the members the filters keep by their text
        for (TablePlan filter : summarize.filters()) {
            if (!filtersByMeasure(filter)) {
                continue;
            }
            for (ModelColumn column : Summarize.filterColumns(filter)) {
                if (byValues.contains(column.hierarchy())) {
                    throw notSupported("a filter table on " + column.daxName()
                            + ", grouped by the values of a property without its level");
                }
            }
        }
    }

    /** @return whether the plan refers to one of the columns */
    private static boolean usesColumns(ScalarPlan plan, Set<Integer> columns) {
        return switch (plan) {
        case ColumnValue column -> columns.contains(column.column());
        case InList in -> usesColumns(in.value(), columns);
        case Comparison comparison -> usesColumns(comparison.left(), columns)
                || usesColumns(comparison.right(), columns);
        case Logical logical -> usesColumns(logical.left(), columns) || usesColumns(logical.right(), columns);
        case Not not -> usesColumns(not.operand(), columns);
        case IsBlank isBlank -> usesColumns(isBlank.operand(), columns);
        case Currency currency -> usesColumns(currency.operand(), columns);
        case Call call -> call.arguments().stream().anyMatch(a -> usesColumns(a, columns));
        default -> false;
        };
    }

    /** @return whether a filter table, see {@link Summarize#filters()}, keeps rows by a measure */
    private static boolean filtersByMeasure(TablePlan filter) {
        return switch (filter) {
        case Summarize summarize -> computesMeasures(summarize);
        case Filter f -> usesMeasure(f.condition()) || filtersByMeasure(f.source());
        case Generate generate -> filtersByMeasure(generate.outer()) || filtersByMeasure(generate.inner());
        default -> false;
        };
    }

    private TablePlan generate(List<DaxExpression> arguments) throws DaxSemanticException {
        if (arguments.size() != 2) {
            throw new DaxSemanticException("GENERATE takes two tables");
        }
        TablePlan outer = table(withoutKeepFilters(arguments.get(0)));
        TablePlan inner = table(withoutKeepFilters(arguments.get(1)));
        // its columns must be those of the set of its members, not also added ones
        if (!filterTableOnCube(outer) || Summarize.filterColumns(outer).size() != outer.columns().size()) {
            throw notSupported("GENERATE of a first table of kind " + outer.getClass().getSimpleName()
                    + ", with measures or with conditions other than on the text of columns and on measures");
        }
        // a level of an outer hierarchy: its members under the outer one, or the outer one's ancestor
        Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (DaxColumn column : outer.columns()) {
            names.add(column.name());
        }
        for (DaxColumn column : inner.columns()) {
            if (!names.add(column.name())) {
                throw new DaxSemanticException("GENERATE: the column " + column.name() + " is in both tables");
            }
        }
        return perRow(outer, inner);
    }

    /**
     * @param outer the outer table of {@code GENERATE}
     * @return the inner table computed for each outer row, the outer columns
     *         first: of a grouping a {@link Generate}; of the tables computed
     *         on the rows of their source, those of the source computed so,
     *         {@code TOPN} for each outer row
     */
    private static TablePlan perRow(TablePlan outer, TablePlan inner) throws DaxSemanticException {
        int width = outer.columns().size();
        return switch (inner) {
        // the first groups the cube keeps are computed once for the query, not for each outer row
        case Summarize summarize when summarize.top().isPresent() -> perRow(outer, onRows(summarize));
        case Summarize summarize when summarize.filters().isEmpty() -> new Generate(outer, summarize);
        case TopN topN -> {
            List<Integer> shown = new ArrayList<>(TopN.all(width));
            topN.shown().forEach(c -> shown.add(c + width));
            yield new TopN(perRow(outer, topN.source()), topN.count(),
                    topN.keys().stream().map(k -> new SortKey(k.column() + width, k.ascending())).toList(),
                    width + topN.partition(), shown);
        }
        case AddColumns addColumns -> {
            List<AddColumns.Added> added = new ArrayList<>();
            for (AddColumns.Added column : addColumns.added()) {
                added.add(new AddColumns.Added(column.name(), shifted(column.expression(), width), column.type(),
                        column.ofMeasures()));
            }
            yield new AddColumns(perRow(outer, addColumns.source()), width + addColumns.width(), added);
        }
        case Filter filter -> new Filter(perRow(outer, filter.source()), shifted(filter.condition(), width));
        case Rollup rollup -> {
            List<TablePlan> levels = new ArrayList<>();
            for (TablePlan level : rollup.levels()) {
                levels.add(perRow(outer, level));
            }
            yield new Rollup(levels, width + rollup.keys(), rollup.rolled());
        }
        default -> throw notSupported("GENERATE with a second table other than a grouping of columns and measures, "
                + "e.g. VALUES, TOPN or FILTER by a measure, SUMMARIZE, SUMMARIZECOLUMNS without filter tables or ROW,"
                + " or TOPN, FILTER or ADDCOLUMNS of one");
        };
    }

    /** @return the first groups of a grouping by a measure, chosen on its rows: the measure a hidden column */
    private static TablePlan onRows(Summarize topped) throws DaxSemanticException {
        Summarize.Top top = topped.top().orElseThrow();
        Summarize all = new Summarize(topped.groupBy(), topped.measures(), topped.condition(), Optional.empty(),
                topped.filters(), topped.added());
        int width = all.columns().size();
        return new TopN(all.withAdded(List.of(new NamedMeasure("TOPN 1", top.measure()))), top.count(),
                List.of(new SortKey(width, top.ascending())), 0, TopN.all(width));
    }

    /** @return the plan on rows with more columns before */
    private static ScalarPlan shifted(ScalarPlan plan, int columns) {
        int[] index = new int[usedColumns(plan) + 1];
        for (int i = 0; i < index.length; i++) {
            index[i] = i + columns;
        }
        return remapped(plan, index);
    }

    /** @return the greatest column index the plan refers to; -1 if none */
    private static int usedColumns(ScalarPlan plan) {
        return switch (plan) {
        case ColumnValue column -> column.column();
        case InList in -> usedColumns(in.value());
        case Comparison comparison -> Math.max(usedColumns(comparison.left()), usedColumns(comparison.right()));
        case Logical logical -> Math.max(usedColumns(logical.left()), usedColumns(logical.right()));
        case Not not -> usedColumns(not.operand());
        case IsBlank isBlank -> usedColumns(isBlank.operand());
        case Currency currency -> usedColumns(currency.operand());
        case Call call -> call.arguments().stream().mapToInt(Binder::usedColumns).max().orElse(-1);
        default -> -1;
        };
    }

    private TablePlan calculateTable(List<DaxExpression> arguments) throws DaxSemanticException {
        if (arguments.isEmpty()) {
            throw new DaxSemanticException("CALCULATETABLE takes a table and filters");
        }
        List<TablePlan> filters = new ArrayList<>();
        // without outer filters there is nothing KEEPFILTERS keeps
        addFilters(arguments.subList(1, arguments.size()), filters, true);
        DaxExpression source = arguments.get(0);
        // the only filter of the innermost CALCULATETABLE, if inner, is computed within all others
        Optional<TablePlan> within = Optional.empty();
        // the filters of an inner CALCULATETABLE apply within the outer ones
        while (source instanceof FunctionCall call && call.functionName().equalsIgnoreCase("CALCULATETABLE")
                && !call.arguments().isEmpty()) {
            List<TablePlan> outer = List.copyOf(filters);
            addFilters(call.arguments().subList(1, call.arguments().size()), filters, false);
            List<TablePlan> added = filters.stream().filter(f -> !outer.contains(f)).toList();
            within = added.size() == 1 && filters.size() > 1 ? Optional.of(added.getFirst()) : Optional.empty();
            source = call.arguments().get(0);
        }
        // ALL ignores the filters
        if (source instanceof FunctionCall call && call.functionName().equalsIgnoreCase("ALL")) {
            return table(source);
        }
        TablePlan table = table(source);
        if (filters.isEmpty()) {
            return table;
        }
        if (holdsAll(source)) {
            throw notSupported("CALCULATETABLE with filters of a table computed of ALL");
        }
        return calculated(table, filters, within);
    }

    /**
     * Adds the filter arguments of a CALCULATETABLE within the filters already
     * there, of the outer ones and of its other arguments: kept together with
     * them, as by KEEPFILTERS, or, of an inner one, replacing them on its columns.
     *
     * @param outermost whether there are no outer filters, which a filter would replace
     */
    private void addFilters(List<DaxExpression> arguments, List<TablePlan> filters, boolean outermost)
            throws DaxSemanticException {
        List<TablePlan> outer = List.copyOf(filters);
        for (DaxExpression argument : arguments) {
            boolean keep = outermost || withoutKeepFilters(argument) != argument;
            DaxExpression expression = withoutKeepFilters(argument);
            if (expression instanceof FunctionCall function && isAll(function)) {
                // no filter: the outer ones on its columns are removed
                if (!keep) {
                    List<ModelColumn> columns = allColumns(function);
                    for (TablePlan filter : outer) {
                        List<ModelColumn> on = Summarize.filterColumns(filter);
                        if (columns.containsAll(on)) {
                            filters.remove(filter);
                        } else if (on.stream().anyMatch(columns::contains)) {
                            throw notSupported("CALCULATETABLE removing the filter on some of the columns of an outer"
                                    + " filter table");
                        }
                    }
                }
                continue;
            }
            Optional<TablePlan> bound = isCondition(expression) ? Optional.of(conditionFilter(expression))
                    : filterTable(expression, "CALCULATETABLE");
            if (!keep) {
                // the outer filters on its columns are replaced, also by all their values
                Set<ModelColumn> columns = new LinkedHashSet<>(bound.isPresent()
                        ? Summarize.filterColumns(bound.get()) : filterColumns(expression));
                for (TablePlan filter : outer) {
                    List<ModelColumn> on = Summarize.filterColumns(filter);
                    if (columns.containsAll(on)) {
                        filters.remove(filter);
                    } else if (on.stream().anyMatch(columns::contains)) {
                        throw notSupported("CALCULATETABLE replacing the filter on some of the columns of an outer"
                                + " filter table");
                    }
                }
            }
            bound.ifPresent(filters::add);
        }
    }

    /** @return the columns of a filter table that keeps all their values, as {@code VALUES} of them */
    private List<ModelColumn> filterColumns(DaxExpression table) throws DaxSemanticException {
        return Summarize.filterColumns(table(table));
    }

    /**
     * Adds a filter table to the filters it is kept with: where one is on the
     * text of columns of the first table of a {@code GENERATE} of the other,
     * as one {@code GENERATE} of the rows kept of its first table; where one
     * keeps values of columns by measures and the other is on the text of
     * them, as the values kept by both. The table of both is kept with the
     * other filters in turn, as a {@code GENERATE} filtered on columns of its
     * first table and of the one it joins.
     */
    private static void kept(List<TablePlan> filters, TablePlan filter) {
        for (int i = 0; i < filters.size(); i++) {
            TablePlan other = filters.get(i);
            Optional<TablePlan> both = together(other, filter).or(() -> together(filter, other))
                    .or(() -> byMeasuresOf(other, filter)).or(() -> byMeasuresOf(filter, other));
            if (both.isPresent()) {
                filters.remove(i);
                kept(filters, both.get());
                return;
            }
        }
        filters.add(filter);
    }

    /**
     * @return the {@code GENERATE} with the table of the columns of the filter
     *         on their text restricted by it, its first one or one it joins;
     *         empty if it is not
     */
    private static Optional<TablePlan> together(TablePlan table, TablePlan filter) {
        if (!(table instanceof Generate generate) || !(filter instanceof Filter f) || !onMembers(f)
                || !filterTableOnCube(f)) {
            return Optional.empty();
        }
        List<ModelColumn> filtered = Summarize.filterColumns(f.source());
        if (Summarize.filterColumns(generate.outer()).containsAll(filtered)) {
            if (generate.outer() instanceof Generate outer) {
                return together(outer, filter).map(o -> new Generate(o, generate.inner()));
            }
            try {
                return Optional.of(new Generate(restricted(generate.outer(), f), generate.inner()));
            } catch (DaxSemanticException e) {
                return Optional.empty();
            }
        }
        // the rows joined to each outer one, kept by the condition too; before TOPN it would keep others
        Summarize inner = generate.inner();
        if (!inner.groupBy().containsAll(filtered) || inner.top().isPresent()
                || !(f.source() instanceof Summarize values) || values.condition().isPresent()) {
            return Optional.empty();
        }
        int[] index = filtered.stream().mapToInt(inner.groupBy()::indexOf).toArray();
        ScalarPlan condition = remapped(f.condition(), index);
        return Optional.of(new Generate(generate.outer(), new Summarize(inner.groupBy(), inner.measures(),
                Optional.of(inner.condition().map(c -> and(List.of(c, condition))).orElse(condition)), inner.top(),
                inner.filters(), inner.added())));
    }

    /**
     * The measures of a value of the columns are computed within the other
     * filter too, which keeps it or not: for one it keeps, filtered on these
     * columns only, they are those of the value alone.
     *
     * @param table  a filter table of values of columns kept by measures, as
     *               {@code FILTER(VALUES(column), NOT(ISBLANK([m])))}
     * @param filter a filter table on the text of some of these columns
     * @return the values of the columns kept by both, the text first; empty if
     *         the tables are not such ones
     */
    private static Optional<TablePlan> byMeasuresOf(TablePlan table, TablePlan filter) {
        if (!(table instanceof Summarize values) || !values.measures().isEmpty() || !values.added().isEmpty()
                || !values.filters().isEmpty() || values.condition().isEmpty() && values.top().isEmpty()
                || !(filter instanceof Filter f) || !onMembers(f)
                || !(f.source() instanceof Summarize source) || !source.measures().isEmpty()
                || source.condition().isPresent() || source.top().isPresent() || !source.filters().isEmpty()
                || !values.groupBy().containsAll(source.groupBy())) {
            return Optional.empty();
        }
        int[] index = source.groupBy().stream().mapToInt(values.groupBy()::indexOf).toArray();
        List<ScalarPlan> conditions = new ArrayList<>(List.of(remapped(f.condition(), index)));
        values.condition().ifPresent(conditions::add);
        return Optional.of(new Summarize(values.groupBy(), List.of(), Optional.of(and(conditions)), values.top()));
    }

    /** @return whether a filter argument is a condition, as {@code 'Product'[Category] = "Bikes"} */
    private static boolean isCondition(DaxExpression argument) {
        return argument instanceof BooleanExpression || argument instanceof LogicalExpression
                || argument instanceof NotExpression || argument instanceof FunctionCall call
                        && List.of("NOT", "AND", "OR").contains(call.functionName().toUpperCase(Locale.ROOT));
    }

    /**
     * @return the filter table of a condition on columns of one table: the
     *         values of the columns for which it is TRUE, as {@code FILTER} of
     *         {@code ALL} of them
     */
    private TablePlan conditionFilter(DaxExpression condition) throws DaxSemanticException {
        Set<ModelColumn> columns = new LinkedHashSet<>();
        collectColumns(condition, columns);
        if (columns.isEmpty()) {
            throw new DaxSemanticException("a condition filtering CALCULATETABLE must refer to a column");
        }
        if (columns.stream().map(c -> c.table().toLowerCase(Locale.ROOT)).distinct().count() > 1) {
            throw new DaxSemanticException("a condition filtering CALCULATETABLE must refer to columns of one table");
        }
        TablePlan values = summarize(List.copyOf(columns), List.of());
        ScalarPlan plan = scalar(condition, values.columns());
        if (!onMembers(plan, Summarize.filterColumns(values))) {
            throw notSupported("CALCULATETABLE with a condition other than on the text of columns");
        }
        return new Filter(values, plan);
    }

    /** Collects the columns of the model the expression refers to; other names are left to {@link #scalar}. */
    private void collectColumns(DaxExpression expression, Set<ModelColumn> columns) throws DaxSemanticException {
        switch (expression) {
        case Identifier identifier -> {
            String[] name = tableAndName(identifier);
            model.table(name[0]).flatMap(t -> t.column(name[1])).ifPresent(columns::add);
        }
        case BooleanExpression comparison -> {
            collectColumns(comparison.left(), columns);
            collectColumns(comparison.right(), columns);
        }
        case LogicalExpression logical -> {
            collectColumns(logical.left(), columns);
            collectColumns(logical.right(), columns);
        }
        case NotExpression not -> collectColumns(not.operand(), columns);
        case FunctionCall call -> {
            for (DaxExpression argument : call.arguments()) {
                collectColumns(argument, columns);
            }
        }
        default -> {
        }
        }
    }

    /**
     * @param within the filter table computed within all the others, as the only
     *               one of an inner CALCULATETABLE; empty if none is
     * @return the table computed with the filter tables too, as CALCULATETABLE
     *         computes it: they filter all the cube computes for it
     */
    private static TablePlan calculated(TablePlan table, List<TablePlan> filters, Optional<TablePlan> within)
            throws DaxSemanticException {
        return switch (table) {
        case Summarize summarize -> {
            List<TablePlan> all = new ArrayList<>(summarize.filters());
            Set<ModelColumn> filtered = new LinkedHashSet<>();
            all.forEach(f -> filtered.addAll(Summarize.filterColumns(f)));
            for (TablePlan filter : filters) {
                for (ModelColumn column : Summarize.filterColumns(filter)) {
                    // an inner filter on a column may replace the outer one, not keep both
                    if (filtered.contains(column)) {
                        throw notSupported("CALCULATETABLE filtering " + column.daxName()
                                + " of a table filtered on it already");
                    }
                }
            }
            all.addAll(filters);
            List<TablePlan> together = new ArrayList<>();
            for (TablePlan filter : withoutNonBlankFilters(summarize, all)) {
                kept(together, filter);
            }
            all = together;
            // a filter by a measure would be computed within the others, or they within it
            if (all.size() > 1 && all.stream().anyMatch(Binder::filtersByMeasure)
                    && !computedWithinOthers(summarize, all, within)) {
                throw notSupported("CALCULATETABLE with several filters, of them one by a measure");
            }
            Summarize calculated = new Summarize(summarize.groupBy(), summarize.measures(), summarize.condition(),
                    summarize.top(), all, summarize.added());
            if (!computesMeasures(calculated)) {
                // without measures a slicer does not filter the groups, as a filter on their table would
                Set<String> grouped = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                Set<String> hierarchies = new TreeSet<>();
                for (ModelColumn column : calculated.groupBy()) {
                    grouped.add(column.table());
                    hierarchies.add(column.hierarchy());
                }
                for (TablePlan filter : filters) {
                    List<ModelColumn> columns = Summarize.filterColumns(filter);
                    if (columns.stream().noneMatch(c -> hierarchies.contains(c.hierarchy()))
                            && columns.stream().anyMatch(c -> grouped.contains(c.table()))) {
                        throw notSupported("CALCULATETABLE of columns without measures filtered on other "
                                + "hierarchies of their table");
                    }
                }
            }
            checkFilters(calculated, all);
            yield calculated;
        }
        // the rows are computed as before, of the filtered source
        case Filter filter -> new Filter(calculated(filter.source(), filters, within), filter.condition());
        case TopN topN -> new TopN(calculated(topN.source(), filters, within), topN.count(), topN.keys(),
                topN.partition(), topN.shown());
        case Sample sample -> new Sample(calculated(sample.source(), filters, within), sample.count(), sample.keys());
        case Rollup rollup -> {
            List<TablePlan> levels = new ArrayList<>();
            for (TablePlan level : rollup.levels()) {
                levels.add(calculated(level, filters, within));
            }
            yield new Rollup(levels, rollup.keys(), rollup.rolled());
        }
        case AddColumns addColumns ->
            new AddColumns(calculated(addColumns.source(), filters, within), addColumns.width(), addColumns.added());
        // constants are not filtered
        case ConstantTable constant -> constant;
        // by a property without its level, the grouping by all its columns filtered as one
        case Generate generate when computesByProperties(generate) && grouping(generate).isPresent() ->
            calculated(grouping(generate).get(), filters, within);
        // the outer rows the filters keep, each joined with the inner ones computed for it
        case Generate generate -> {
            TablePlan outer = generate.outer();
            Summarize inner = generate.inner();
            List<ModelColumn> outerColumns = Summarize.filterColumns(outer);
            List<TablePlan> deeper = new ArrayList<>(inner.filters());
            List<TablePlan> sliced = new ArrayList<>();
            for (TablePlan filter : filters) {
                List<ModelColumn> columns = Summarize.filterColumns(filter);
                // of the inner columns only: the outer rows without inner rows left are dropped by GENERATE
                if (!outerColumns.containsAll(columns) && inner.groupBy().containsAll(columns)) {
                    inner = restrictedInner(inner, filter);
                } else if (deeperThanColumns(generate, filter)) {
                    deeper.add(filter);
                } else if (onOtherTables(generate, filter)) {
                    sliced.add(filter);
                } else {
                    outer = restricted(outer, filter);
                }
            }
            if (deeper.size() > inner.filters().size()) {
                Set<ModelMeasure> measures = new LinkedHashSet<>();
                inner.withMeasures(measure -> {
                    measures.add(measure);
                    return measure;
                });
                // a calculated measure is not aggregated over the members kept
                if (!measures.stream().allMatch(ModelMeasure::stored)) {
                    throw notSupported("CALCULATETABLE of GENERATE with calculated measures filtered on levels "
                            + "deeper than its columns");
                }
            }
            // the filters on other tables restrict the measures only, the slicer
            deeper.addAll(sliced);
            if (deeper.size() > inner.filters().size()) {
                inner = new Summarize(inner.groupBy(), inner.measures(), inner.condition(), inner.top(), deeper,
                        inner.added());
            }
            yield new Generate(outer, inner);
        }
        };
    }

    /**
     * @param filters the filter tables of the measures without groups, as of
     *                {@code ROW}
     * @param within  the filter table computed within all the others
     * @return whether it is the only one by a measure, on hierarchies none of
     *         the others is: its members are the slicer, computed within those
     *         the others keep, see MdxGenerator
     */
    private static boolean computedWithinOthers(Summarize summarize, List<TablePlan> filters,
            Optional<TablePlan> within) {
        if (!summarize.groupBy().isEmpty() || within.isEmpty() || !filters.contains(within.get())) {
            return false;
        }
        Set<String> hierarchies = new HashSet<>();
        Summarize.filterColumns(within.get()).forEach(c -> hierarchies.add(c.hierarchy()));
        return filters.stream().filter(f -> !f.equals(within.get())).noneMatch(f -> filtersByMeasure(f)
                || Summarize.filterColumns(f).stream().anyMatch(c -> hierarchies.contains(c.hierarchy())));
    }

    /**
     * @param filter a filter table
     * @return whether it is on the text of columns of tables other than those
     *         of the {@code GENERATE}: their values are not filtered by it,
     *         only the measures computed of its rows
     */
    private static boolean onOtherTables(Generate generate, TablePlan filter) {
        if (!filterTableOnCube(filter)) {
            return false;
        }
        Set<String> tables = new HashSet<>();
        Summarize.filterColumns(generate).forEach(c -> tables.add(c.table()));
        return Summarize.filterColumns(filter).stream().noneMatch(c -> tables.contains(c.table()));
    }

    /**
     * @param filter a filter table
     * @return whether it is on the text of columns of levels of hierarchies of
     *         the {@code GENERATE} deeper than its columns of each, which
     *         restrict the rows to those with members of them kept under them
     *         and their measures to these members
     */
    private static boolean deeperThanColumns(Generate generate, TablePlan filter) {
        if (generate.inner().groupBy().isEmpty() || !filterTableOnCube(filter)) {
            return false;
        }
        Map<String, Integer> depths = new HashMap<>();
        for (ModelColumn column : Summarize.filterColumns(generate)) {
            depths.merge(column.hierarchy(), column.depth(), Math::max);
        }
        return Summarize.filterColumns(filter).stream()
                .allMatch(c -> depths.containsKey(c.hierarchy()) && c.depth() > depths.get(c.hierarchy()));
    }

    /**
     * @param inner  the inner table of {@code GENERATE}
     * @param filter a filter table on columns the inner table groups by, by the
     *               text of columns
     * @return the inner table keeping the rows the filter keeps, before its
     *         own condition
     */
    private static Summarize restrictedInner(Summarize inner, TablePlan filter) throws DaxSemanticException {
        return switch (filter) {
        // all values of its columns: keeps all rows
        case Summarize values when values.measures().isEmpty() && values.condition().isEmpty()
                && values.top().isEmpty() && values.filters().isEmpty() -> inner;
        case Filter f when onMembers(f) -> {
            Summarize restricted = restrictedInner(inner, f.source());
            List<ModelColumn> filtered = Summarize.filterColumns(f.source());
            int[] index = new int[filtered.size()];
            for (int i = 0; i < index.length; i++) {
                index[i] = restricted.groupBy().indexOf(filtered.get(i));
            }
            ScalarPlan condition = remapped(f.condition(), index);
            yield new Summarize(restricted.groupBy(), restricted.measures(),
                    Optional.of(restricted.condition()
                            .<ScalarPlan>map(c -> new Logical(LogicalOperator.AND, condition, c)).orElse(condition)),
                    restricted.top(), restricted.filters(), restricted.added());
        }
        default -> throw notSupported("CALCULATETABLE of GENERATE filtered other than by the text of columns of "
                + "its tables");
        };
    }

    /**
     * @param table  a filter table, see {@link Summarize#filters()}
     * @param filter a filter table on columns of the table only, by the text of
     *               columns, as {@code FILTER(VALUES(column), column = "x")}
     * @return the rows of the table the filter keeps
     */
    private static TablePlan restricted(TablePlan table, TablePlan filter) throws DaxSemanticException {
        List<ModelColumn> columns = Summarize.filterColumns(table);
        return switch (filter) {
        // all values of its columns: keeps all rows
        case Summarize values when values.measures().isEmpty() && values.condition().isEmpty()
                && values.top().isEmpty() && values.filters().isEmpty()
                && columns.containsAll(values.groupBy()) -> table;
        case Filter f when onMembers(f) -> {
            List<ModelColumn> filtered = Summarize.filterColumns(f.source());
            int[] index = new int[filtered.size()];
            for (int i = 0; i < index.length; i++) {
                index[i] = columns.indexOf(filtered.get(i));
            }
            if (Arrays.stream(index).anyMatch(i -> i < 0)) {
                throw notSupported("CALCULATETABLE of GENERATE filtered on columns other than of its first table");
            }
            yield new Filter(restricted(table, f.source()), remapped(f.condition(), index));
        }
        default -> throw notSupported("CALCULATETABLE of GENERATE filtered other than by the text of columns of "
                + "its first table");
        };
    }

    /** @return the plan with each column index {@code i} replaced by {@code index[i]} */
    private static ScalarPlan remapped(ScalarPlan plan, int[] index) {
        return switch (plan) {
        case ColumnValue column -> new ColumnValue(index[column.column()]);
        case Comparison comparison -> new Comparison(comparison.operator(), remapped(comparison.left(), index),
                remapped(comparison.right(), index));
        case InList in -> new InList(remapped(in.value(), index), in.values());
        case Logical logical -> new Logical(logical.operator(), remapped(logical.left(), index),
                remapped(logical.right(), index));
        case Not not -> new Not(remapped(not.operand(), index));
        case IsBlank isBlank -> new IsBlank(remapped(isBlank.operand(), index));
        case Currency currency -> new Currency(remapped(currency.operand(), index));
        case Call call -> new Call(call.operation(), call.arguments().stream().map(a -> remapped(a, index)).toList());
        case Constant constant -> constant;
        case MeasureValue measure -> measure;
        case Calculated calculated -> calculated;
        case ColumnAggregate aggregate -> aggregate;
        };
    }

    /**
     * Drops the filter tables on hierarchies not grouped by that keep the
     * members where stored measures are not BLANK, as
     * {@code FILTER(VALUES(column), NOT(ISBLANK([measure])))} or
     * {@code GENERATE} of such ones and of {@code VALUES}, when the
     * grouping computes only these measures: a stored measure is BLANK where
     * it is BLANK of each member, so the members dropped change none of them.
     * So is a measure computed of stored measures, as
     * {@code [Store Sales] - [Store Cost]}, of a hierarchy it takes no other
     * members of, when the filter keeps the members where those are not BLANK:
     * where one of the measures of its condition is not BLANK where one of
     * them is, see {@code MeasureDecomposition}. In the slicer, the members
     * kept would be aggregated by the cube, which it cannot for more than its
     * maximum constraints, nor give a calculated measure their current member.
     *
     * @return the filter tables without those
     */
    private static List<TablePlan> withoutNonBlankFilters(Summarize summarize, List<TablePlan> filters) {
        Set<ModelMeasure> computed = new LinkedHashSet<>();
        for (NamedMeasure measure : summarize.allMeasures()) {
            if (!collectMeasures(measure.expression(), computed, ModelMeasure::computedOfStored)) {
                return filters;
            }
        }
        if (summarize.condition().isPresent()
                && !collectMeasures(summarize.condition().get(), computed, ModelMeasure::computedOfStored)) {
            return filters;
        }
        if (summarize.top().isPresent()) {
            if (!summarize.top().get().measure().computedOfStored()) {
                return filters;
            }
            computed.add(summarize.top().get().measure());
        }
        if (computed.isEmpty()) {
            return filters;
        }
        Set<String> grouped = new TreeSet<>();
        summarize.groupBy().forEach(c -> grouped.add(c.hierarchy()));
        // the measures are not the same of the members of a hierarchy they take others of
        Set<String> shifted = new TreeSet<>();
        computed.forEach(m -> shifted.addAll(m.shiftedHierarchies()));
        List<TablePlan> kept = new ArrayList<>();
        for (TablePlan filter : filters) {
            if (!(filter instanceof Summarize || filter instanceof Generate)
                    || Summarize.filterColumns(filter).stream()
                            .anyMatch(c -> grouped.contains(c.hierarchy()) || shifted.contains(c.hierarchy()))
                    || !keepsNonBlank(filter, computed)) {
                kept.add(filter);
            }
        }
        return kept;
    }

    /**
     * @param computed the stored measures and those computed of them within
     *                 the filter table
     * @return whether the filter table keeps at least the members where the
     *         stored measures they are computed of are not BLANK: values of
     *         columns, each kept where one of the measures of a condition is
     *         not BLANK, so where those are, or all of them, as {@code GENERATE} of
     *         {@code FILTER(VALUES(column), NOT(ISBLANK([measure])))} and
     *         {@code VALUES(column)} gives them
     */
    private static boolean keepsNonBlank(TablePlan filter, Set<ModelMeasure> computed) {
        return switch (filter) {
        case Summarize table -> !table.groupBy().isEmpty() && table.allMeasures().isEmpty() && table.top().isEmpty()
                && table.filters().isEmpty() && table.condition()
                        .map(c -> nonBlankMeasures(c).filter(m -> covers(m, computed)).isPresent()).orElse(true);
        case Generate generate -> keepsNonBlank(generate.outer(), computed)
                && keepsNonBlank(generate.inner(), computed);
        default -> false;
        };
    }

    /**
     * @param condition measures of a condition TRUE where one of them is not
     *                  BLANK
     * @return whether it is TRUE where each stored measure the measures
     *         computed are computed of is not BLANK
     */
    private static boolean covers(Set<ModelMeasure> condition, Set<ModelMeasure> computed) {
        return computed.stream().flatMap(m -> m.atoms().stream())
                .allMatch(atom -> condition.stream().anyMatch(c -> c.notBlankWhere(atom)));
    }

    /**
     * @param measures the measures the plan uses are added to
     * @return whether the plan uses only stored measures, of no columns
     *         aggregated, which members of other hierarchies filter
     */
    private static boolean collectMeasures(ScalarPlan plan, Set<ModelMeasure> measures) {
        return collectMeasures(plan, measures, ModelMeasure::stored);
    }

    /**
     * @param measures the measures the plan uses are added to
     * @param accepted the measures allowed
     * @return whether the plan uses only measures accepted, of no columns
     *         aggregated, which members of other hierarchies filter
     */
    private static boolean collectMeasures(ScalarPlan plan, Set<ModelMeasure> measures,
            Predicate<ModelMeasure> accepted) {
        return switch (plan) {
        case MeasureValue measure -> {
            measures.add(measure.measure());
            yield accepted.test(measure.measure());
        }
        case Constant constant -> true;
        case ColumnValue column -> true;
        case Comparison comparison -> collectMeasures(comparison.left(), measures, accepted)
                && collectMeasures(comparison.right(), measures, accepted);
        case InList in -> collectMeasures(in.value(), measures, accepted);
        case Logical logical -> collectMeasures(logical.left(), measures, accepted)
                && collectMeasures(logical.right(), measures, accepted);
        case Not not -> collectMeasures(not.operand(), measures, accepted);
        case IsBlank isBlank -> collectMeasures(isBlank.operand(), measures, accepted);
        case Currency currency -> collectMeasures(currency.operand(), measures, accepted);
        case Call call -> call.arguments().stream().allMatch(a -> collectMeasures(a, measures, accepted));
        case Calculated calculated -> false;
        case ColumnAggregate aggregate -> false;
        };
    }

    /**
     * @return the stored measures and those computed of them of a condition
     *         that is TRUE where one of them is not BLANK, as {@code NOT(ISBLANK([a])) || NOT(ISBLANK([b]))};
     *         empty if it is another
     */
    private static Optional<Set<ModelMeasure>> nonBlankMeasures(ScalarPlan condition) {
        return switch (condition) {
        case Not not when not.operand() instanceof IsBlank isBlank
                && isBlank.operand() instanceof MeasureValue measure && measure.measure().computedOfStored() ->
            Optional.of(Set.of(measure.measure()));
        case Logical logical when logical.operator() == LogicalOperator.OR ->
            nonBlankMeasures(logical.left()).flatMap(left -> nonBlankMeasures(logical.right()).map(right -> {
                Set<ModelMeasure> both = new LinkedHashSet<>(left);
                both.addAll(right);
                return both;
            }));
        default -> Optional.empty();
        };
    }

    /**
     * @return the expression of measures, e.g. a measure or {@code ISBLANK} of one; computed by the cube if
     *         {@link #onCube(ScalarPlan)}, else on the rows over its parts the cube computes, see
     *         {@link #residual}; empty if it uses no measure
     */
    private Optional<ScalarPlan> cubeExpression(DaxExpression expression, String function)
            throws DaxSemanticException {
        // SUMMARIZE computes its expressions on the rows of its groups, ROW and SUMMARIZECOLUMNS on none
        Optional<ModelMeasure> measure = measureReference(expression, function.equals("SUMMARIZE"));
        if (measure.isPresent()) {
            return Optional.of(new MeasureValue(measure.get()));
        }
        // no columns: a name is a measure
        ScalarPlan plan = measureScalar(expression, List.of());
        if (!usesMeasure(plan)) {
            return Optional.empty();
        }
        if (!onCube(plan) && !onRows(plan)) {
            throw notSupported(function + " with a measure in an expression with IN, BLANK or dates");
        }
        return Optional.of(plan);
    }

    /** @return whether the rows compute the plan over the parts the cube computes, see {@link #residual} */
    private static boolean onRows(ScalarPlan plan) {
        return switch (plan) {
        case Call call -> true;
        case Calculated calculated -> true;
        case Comparison comparison -> onRows(comparison.left()) || onRows(comparison.right());
        case InList in -> onRows(in.value());
        case Logical logical -> onRows(logical.left()) || onRows(logical.right());
        case Not not -> onRows(not.operand());
        case IsBlank isBlank -> onRows(isBlank.operand());
        case Currency currency -> onRows(currency.operand());
        default -> false;
        };
    }

    /** @return the expression of a measure of a table, which is the whole expression of its column */
    private ScalarPlan measureScalar(DaxExpression expression, List<DaxColumn> columns) throws DaxSemanticException {
        DaxExpression outer = measureRoot;
        measureRoot = expression;
        try {
            return scalar(expression, columns);
        } finally {
            measureRoot = outer;
        }
    }

    private TablePlan distinct(List<DaxExpression> arguments) throws DaxSemanticException {
        if (arguments.size() != 1) {
            throw new DaxSemanticException("DISTINCT takes one column or table");
        }
        DaxExpression argument = arguments.get(0);
        if (argument instanceof Identifier identifier) {
            // the values of a column: a grouping by it alone
            return summarize(List.of(column(identifier)), List.of());
        }
        return switch (table(argument)) {
        // a grouping has one row per group already
        case Summarize summarize -> summarize;
        // so has a filtered one: only a grouping is filtered after binding
        case Filter filter -> filter;
        case TopN topN -> topN;
        case Sample sample -> sample;
        // added columns depend on the rest of the row
        case AddColumns addColumns -> addColumns;
        // as MDX Generate gives each tuple once
        case Generate generate -> generate;
        // the subtotals are of distinct groups
        case Rollup rollup -> rollup;
        case ConstantTable constant ->
            new ConstantTable(constant.columns(), new ArrayList<>(new LinkedHashSet<>(constant.rows())));
        };
    }

    private TablePlan values(List<DaxExpression> arguments) throws DaxSemanticException {
        if (arguments.size() != 1) {
            throw new DaxSemanticException("VALUES takes one column or table name");
        }
        // the cube has no rows breaking a relationship, so no blank row is added
        return switch (arguments.get(0)) {
        case Identifier identifier -> summarize(List.of(column(identifier)), List.of());
        case Entity entity -> tableReference(entity.name());
        case Keyword keyword -> tableReference(keyword.name());
        default -> throw new DaxSemanticException("VALUES takes a column or table name, not an expression of kind "
                + kind(arguments.get(0)));
        };
    }

    /**
     * {@code ALL} of a table or of columns of one table: the rows {@code VALUES} gives without filters, which
     * {@link #calculateTable} does not apply to it.
     */
    private TablePlan all(List<DaxExpression> arguments) throws DaxSemanticException {
        if (arguments.isEmpty()) {
            throw new DaxSemanticException("ALL takes a table or columns of one table");
        }
        if (arguments.size() == 1 && !(arguments.get(0) instanceof Identifier)) {
            return values(arguments);
        }
        List<ModelColumn> columns = new ArrayList<>();
        for (DaxExpression argument : arguments) {
            if (!(argument instanceof Identifier identifier)) {
                throw new DaxSemanticException("ALL takes a table or columns of one table, not an expression of kind "
                        + kind(argument));
            }
            columns.add(column(identifier));
        }
        if (columns.stream().map(c -> c.table().toLowerCase(Locale.ROOT)).distinct().count() > 1) {
            throw new DaxSemanticException("ALL takes columns of one table");
        }
        return summarize(columns, List.of());
    }

    /** A call the binder writes in place of one the query has, as one DAX recommends. */
    private record Rewritten(String functionName, List<DaxExpression> arguments) implements FunctionCall {
    }

    /** @return whether the expression is or holds {@code ALL} as a table */
    private static boolean holdsAll(DaxExpression expression) {
        return expression instanceof FunctionCall call && (call.functionName().equalsIgnoreCase("ALL")
                || call.arguments().stream().anyMatch(Binder::holdsAll));
    }

    private TablePlan filter(List<DaxExpression> arguments) throws DaxSemanticException {
        if (arguments.size() != 2) {
            throw new DaxSemanticException("FILTER takes a table and a condition");
        }
        TablePlan source = table(withoutKeepFilters(arguments.get(0)));
        // the parts of a condition that are and-ed are computed apart: those on
        // measures by the cube, the others on the rows it answers
        List<ScalarPlan> onRows = new ArrayList<>();
        List<ScalarPlan> onCube = new ArrayList<>();
        for (ScalarPlan part : conjuncts(scalar(arguments.get(1), source.columns()))) {
            (usesMeasure(part) ? onCube : onRows).add(part);
        }
        if (!onCube.isEmpty()) {
            ScalarPlan condition = and(onCube);
            // a part on measures may compare the text of columns grouped by too, e.g. by ||
            if (!onCube(condition, groupedColumns(source))) {
                if (!onRows(condition)) {
                    throw notSupported("FILTER by a condition joining measures with columns other than grouped by "
                            + "and compared with text, with IN of other than text, BLANK or dates other than by &&");
                }
                // computed on the rows, over the parts the cube computes for each, which are left out after
                int width = source.columns().size();
                List<NamedMeasure> parts = new ArrayList<>();
                onRows.add(residual(condition, width, parts, "FILTER"));
                return new AddColumns(new Filter(withAdded(source, parts, "FILTER"), and(onRows)), width, List.of());
            }
            source = filteredByCube(source, condition);
        }
        if (onRows.isEmpty()) {
            return source;
        }
        Filter filter = new Filter(source, and(onRows));
        if (source instanceof ConstantTable constant) {
            // nothing to query: filtered right away
            try {
                return new ConstantTable(constant.columns(), filter.apply(constant.rows()));
            } catch (DaxExecutionException e) {
                throw new DaxSemanticException(e.getMessage(), e);
            }
        }
        return filter;
    }

    private static TablePlan filteredByCube(TablePlan table, ScalarPlan condition) throws DaxSemanticException {
        return switch (table) {
        case Summarize summarize when summarize.groupBy().isEmpty() -> throw notSupported("FILTER by a measure of ROW");
        case Summarize summarize when summarize.top().isPresent() ->
            throw notSupported("FILTER of TOPN by a measure");
        // the filter tables filter within SUMMARIZECOLUMNS only, not the measures of FILTER
        case Summarize summarize when !summarize.filters().isEmpty() ->
            throw notSupported("FILTER by a measure of SUMMARIZECOLUMNS with filter tables");
        case Summarize summarize -> summarize.filtered(condition);
        case Filter filter -> new Filter(filteredByCube(filter.source(), condition), filter.condition());
        // added columns keep the rows: filtered before
        case AddColumns addColumns ->
            new AddColumns(filteredByCube(addColumns.source(), condition), addColumns.width(), addColumns.added());
        case TopN topN -> throw notSupported("FILTER of TOPN by a measure");
        case Sample sample -> throw notSupported("FILTER of SAMPLE by a measure");
        case ConstantTable constant -> throw notSupported("FILTER of a table constructor by a measure");
        case Generate generate -> throw notSupported("FILTER of GENERATE by a measure");
        case Rollup rollup -> throw notSupported("FILTER of SUMMARIZE with ROLLUP by a measure");
        };
    }

    /**
     * {@code TOPN}: by one measure of a grouping computed by the cube, so that it is a filter table too; else on the
     * rows, each order expression a hidden column of them, the cube's measures computed for each row
     */
    private TablePlan topN(List<DaxExpression> arguments) throws DaxSemanticException {
        if (arguments.size() < 3) {
            throw new DaxSemanticException("TOPN takes a number of rows, a table and expressions to order by");
        }
        if (!(constant(arguments.get(0)) instanceof Number count)) {
            throw new DaxSemanticException("TOPN takes a number of rows");
        }
        TablePlan source = table(withoutKeepFilters(arguments.get(1)));
        List<DaxColumn> columns = source.columns();
        int width = columns.size();
        List<ScalarPlan> orders = new ArrayList<>();
        List<Boolean> ascending = new ArrayList<>();
        for (int i = 2; i < arguments.size(); i++) {
            DaxExpression expression = arguments.get(i);
            // descending unless told
            boolean up = false;
            if (i + 1 < arguments.size() && isOrder(arguments.get(i + 1))) {
                up = ascending(arguments.get(++i));
            }
            orders.add(measureScalar(expression, columns));
            ascending.add(up);
        }
        if (orders.size() == 1 && orders.get(0) instanceof MeasureValue measure
                && source instanceof Summarize summarize && !summarize.groupBy().isEmpty()
                && summarize.top().isEmpty() && summarize.filters().isEmpty()) {
            return summarize.topped(new Summarize.Top(count.longValue(), measure.measure(), ascending.get(0)));
        }
        // a constant orders nothing; the cube's columns come before those computed on the rows
        List<NamedMeasure> onCube = new ArrayList<>();
        List<AddColumns.Added> onRows = new ArrayList<>();
        // of each order, the column of the cube's, or minus one minus that of the rows'
        int[] orderColumns = new int[orders.size()];
        for (int i = 0; i < orders.size(); i++) {
            ScalarPlan order = orders.get(i);
            if (order instanceof ColumnValue || order instanceof Constant) {
                continue;
            }
            if (usesMeasure(order) && onCube(order)) {
                onCube.add(new NamedMeasure("TOPN " + (i + 1), order));
                orderColumns[i] = onCube.size() - 1;
            } else {
                ScalarPlan onTheRows = usesMeasure(order) ? residual(order, width, onCube, "TOPN " + (i + 1)) : order;
                onRows.add(new AddColumns.Added("TOPN " + (i + 1), onTheRows, type(order, columns)));
                orderColumns[i] = -onRows.size();
            }
        }
        List<SortKey> keys = new ArrayList<>();
        for (int i = 0; i < orders.size(); i++) {
            ScalarPlan order = orders.get(i);
            if (order instanceof ColumnValue column) {
                keys.add(new SortKey(column.column(), ascending.get(i)));
            } else if (!(order instanceof Constant)) {
                int column = orderColumns[i] >= 0 ? width + orderColumns[i]
                        : width + onCube.size() - orderColumns[i] - 1;
                keys.add(new SortKey(column, ascending.get(i)));
            }
        }
        TablePlan ordered = onCube.isEmpty() ? source : withAdded(source, onCube, "TOPN");
        if (!onRows.isEmpty()) {
            ordered = new AddColumns(ordered, width + onCube.size(), onRows);
        }
        TopN topN = new TopN(ordered, count.longValue(), keys, 0, TopN.all(width));
        // nothing to query: computed right away
        try {
            if (ordered instanceof ConstantTable constant) {
                return new ConstantTable(topN.columns(), topN.apply(constant.rows()));
            }
            if (ordered instanceof AddColumns added && added.source() instanceof ConstantTable constant) {
                return new ConstantTable(topN.columns(), topN.apply(added.apply(constant.rows())));
            }
        } catch (DaxExecutionException e) {
            throw new DaxSemanticException(e.getMessage(), e);
        }
        return topN;
    }

    private TablePlan addColumns(List<DaxExpression> arguments) throws DaxSemanticException {
        if (arguments.size() < 3 || arguments.size() % 2 == 0) {
            throw new DaxSemanticException("ADDCOLUMNS takes a table and pairs of a name and an expression");
        }
        TablePlan source = table(withoutKeepFilters(arguments.get(0)));
        List<DaxColumn> columns = source.columns();
        int width = columns.size();
        List<AddColumns.Added> added = new ArrayList<>();
        List<NamedMeasure> onCube = new ArrayList<>();
        Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (int i = 1; i < arguments.size(); i += 2) {
            String name = columnName(arguments.get(i), "ADDCOLUMNS");
            // a column of a table has its name in brackets after the table's
            String bracketed = ("[" + name + "]").toLowerCase(Locale.ROOT);
            if (columns.stream().anyMatch(c -> c.name().toLowerCase(Locale.ROOT).endsWith(bracketed))
                    || !names.add(name)) {
                throw new DaxSemanticException("ADDCOLUMNS: the column [" + name + "] exists already");
            }
            ScalarPlan expression = measureScalar(arguments.get(i + 1), columns);
            if (usesMeasure(expression) && onCube(expression)) {
                // computed by the cube, for each row
                NamedMeasure measure = new NamedMeasure(name, expression);
                onCube.add(measure);
                added.add(new AddColumns.Added(name, new ColumnValue(width + onCube.size() - 1), measure.type(),
                        true));
            } else if (usesMeasure(expression)) {
                // computed on the rows, over the parts the cube computes for each
                added.add(new AddColumns.Added(name, residual(expression, width, onCube, name),
                        resultType(expression, columns), true));
            } else {
                added.add(new AddColumns.Added(name, expression, type(expression, columns)));
            }
        }
        if (!onCube.isEmpty()) {
            source = withAdded(source, onCube, "ADDCOLUMNS");
            boolean asAdded = onCube.size() == added.size();
            for (int i = 0; asAdded && i < added.size(); i++) {
                asAdded = added.get(i).expression().equals(new ColumnValue(width + i));
            }
            if (asAdded) {
                // the cube's columns are the last ones, in order
                return source;
            }
        }
        AddColumns addColumns = new AddColumns(source, width, added);
        if (source instanceof ConstantTable constant) {
            // nothing to query: computed right away
            try {
                return new ConstantTable(addColumns.columns(), addColumns.apply(constant.rows()));
            } catch (DaxExecutionException e) {
                throw new DaxSemanticException(e.getMessage(), e);
            }
        }
        return addColumns;
    }

    /**
     * @param function the function adding them, for its refusal
     * @return the table computing the measures too, as its last columns, for the rows it has
     */
    private static TablePlan withAdded(TablePlan table, List<NamedMeasure> measures, String function)
            throws DaxSemanticException {
        return switch (table) {
        case Summarize summarize when summarize.groupBy().isEmpty() ->
            throw notSupported(function + " by a measure of ROW");
        // the filter tables filter within SUMMARIZECOLUMNS only, not the measures added
        case Summarize summarize when !summarize.filters().isEmpty() ->
            throw notSupported(function + " by a measure of SUMMARIZECOLUMNS with filter tables");
        case Summarize summarize -> summarize.withAdded(measures);
        // the columns are added after those the filter and the order refer to
        case Filter filter -> new Filter(withAdded(filter.source(), measures, function), filter.condition());
        case TopN topN -> {
            List<Integer> shown = new ArrayList<>(topN.shown());
            int width = topN.source().columns().size();
            for (int i = 0; i < measures.size(); i++) {
                shown.add(width + i);
            }
            yield new TopN(withAdded(topN.source(), measures, function), topN.count(), topN.keys(),
                    topN.partition(), shown);
        }
        case Rollup rollup -> throw notSupported(function + " by a measure of SUMMARIZE with ROLLUP");
        case Sample sample -> new Sample(withAdded(sample.source(), measures, function), sample.count(), sample.keys());
        case AddColumns addColumns -> throw notSupported(function + " by a measure of ADDCOLUMNS computing columns");
        case ConstantTable constant -> throw notSupported(function + " of a table constructor by a measure");
        // computed for the rows as the inner measures are
        case Generate generate -> new Generate(generate.outer(), generate.inner().withAdded(measures));
        };
    }

    /**
     * @return the type of a result column of the expression: a calculated measure's values keep their own types, as
     *         Analysis Services types each cell of one, a quotient a double of all its digits
     */
    private static DaxType resultType(ScalarPlan plan, List<DaxColumn> columns) {
        return switch (plan) {
        case MeasureValue measure when !measure.measure().stored() -> DaxType.VARIANT;
        case Calculated calculated when !calculated.measure().measure().stored() -> DaxType.VARIANT;
        default -> type(plan, columns);
        };
    }

    /** @return the type of the values of the expression on rows of the columns */
    private static DaxType type(ScalarPlan plan, List<DaxColumn> columns) {
        return switch (plan) {
        case Constant constant -> constant.value() == null ? DaxType.VARIANT : DaxType.of(constant.value());
        case ColumnValue column -> columns.get(column.column()).type();
        case MeasureValue measure -> measure.measure().type();
        case Comparison comparison -> DaxType.BOOLEAN;
        case InList in -> DaxType.BOOLEAN;
        case Logical logical -> DaxType.BOOLEAN;
        case Not not -> DaxType.BOOLEAN;
        case IsBlank isBlank -> DaxType.BOOLEAN;
        case Currency currency -> DaxType.DECIMAL;
        case Call call -> type(call, columns);
        case Calculated calculated -> calculated.measure().measure().type();
        case ColumnAggregate aggregate -> aggregate.type();
        };
    }

    private TablePlan sample(List<DaxExpression> arguments) throws DaxSemanticException {
        if (arguments.size() < 3) {
            throw new DaxSemanticException("SAMPLE takes a number of rows, a table and expressions to order by");
        }
        if (!(constant(arguments.get(0)) instanceof Number count)) {
            throw new DaxSemanticException("SAMPLE takes a number of rows");
        }
        TablePlan source = table(withoutKeepFilters(arguments.get(1)));
        List<SortKey> keys = new ArrayList<>();
        for (int i = 2; i < arguments.size(); i++) {
            DaxExpression expression = arguments.get(i);
            // ascending unless told
            boolean ascending = true;
            if (i + 1 < arguments.size() && isOrder(arguments.get(i + 1))) {
                ascending = ascending(arguments.get(++i));
            }
            switch (scalar(expression, source.columns())) {
            case ColumnValue column -> keys.add(new SortKey(column.column(), ascending));
            case MeasureValue measure -> throw notSupported("SAMPLE by a measure");
            default -> throw notSupported("SAMPLE by an expression of kind " + kind(expression));
            }
        }
        Sample sample = new Sample(source, count.longValue(), keys);
        if (source instanceof ConstantTable constant) {
            // nothing to query: computed right away
            return new ConstantTable(sample.columns(), sample.apply(constant.rows()));
        }
        return sample;
    }

    /** @return whether the argument is an order of TOPN or SAMPLE: ASC, DESC, TRUE, FALSE, 0 or 1 */
    private static boolean isOrder(DaxExpression argument) {
        return switch (argument) {
        case Keyword keyword -> List.of("ASC", "DESC", "TRUE", "FALSE").contains(keyword.name().toUpperCase(Locale.ROOT));
        case BooleanLiteral bool -> true;
        case NumericLiteral number -> number.value().signum() == 0 || number.value().compareTo(BigDecimal.ONE) == 0;
        case FunctionCall call -> call.arguments().isEmpty()
                && List.of("TRUE", "FALSE").contains(call.functionName().toUpperCase(Locale.ROOT));
        default -> false;
        };
    }

    private static boolean ascending(DaxExpression order) {
        return switch (order) {
        case Keyword keyword -> List.of("ASC", "TRUE").contains(keyword.name().toUpperCase(Locale.ROOT));
        case BooleanLiteral bool -> bool.value();
        case NumericLiteral number -> number.value().signum() != 0;
        case FunctionCall call -> call.functionName().equalsIgnoreCase("TRUE");
        default -> throw new IllegalArgumentException("no order: " + order);
        };
    }

    /** @return the parts of the condition joined by {@code &&} */
    private static List<ScalarPlan> conjuncts(ScalarPlan condition) {
        if (condition instanceof Logical logical && logical.operator() == LogicalOperator.AND) {
            List<ScalarPlan> parts = new ArrayList<>(conjuncts(logical.left()));
            parts.addAll(conjuncts(logical.right()));
            return parts;
        }
        return List.of(condition);
    }

    private static ScalarPlan and(List<ScalarPlan> parts) {
        ScalarPlan joined = parts.get(0);
        for (ScalarPlan part : parts.subList(1, parts.size())) {
            joined = new Logical(LogicalOperator.AND, joined, part);
        }
        return joined;
    }

    private static boolean usesMeasure(ScalarPlan plan) {
        return switch (plan) {
        case MeasureValue measure -> true;
        case Constant constant -> false;
        case ColumnValue column -> false;
        case Comparison comparison -> usesMeasure(comparison.left()) || usesMeasure(comparison.right());
        case InList in -> usesMeasure(in.value());
        case Logical logical -> usesMeasure(logical.left()) || usesMeasure(logical.right());
        case Not not -> usesMeasure(not.operand());
        case IsBlank isBlank -> usesMeasure(isBlank.operand());
        case Currency currency -> usesMeasure(currency.operand());
        case Call call -> call.arguments().stream().anyMatch(Binder::usesMeasure);
        case Calculated calculated -> true;
        // computed by the cube, as a measure
        case ColumnAggregate aggregate -> true;
        };
    }

    /** @return whether the cube can compute the condition, see {@code MdxGenerator} */
    private static boolean onCube(ScalarPlan plan) {
        return onCube(plan, 0);
    }

    /**
     * @param columns how many first columns of the rows are the columns a
     *                grouping groups by, whose text the cube compares by the
     *                names of members
     * @return whether the cube computes the condition, see {@code MdxGenerator}
     */
    private static boolean onCube(ScalarPlan plan, int columns) {
        return switch (plan) {
        case MeasureValue measure -> true;
        case Constant constant -> constant.value() instanceof Number || constant.value() instanceof String
                || constant.value() instanceof Boolean;
        case ColumnValue column -> false;
        case InList in -> text(in.value(), columns)
                && in.values().stream().allMatch(v -> v == null || v instanceof String);
        case Comparison comparison when comparison.left() instanceof ColumnValue
                || comparison.right() instanceof ColumnValue ->
            text(comparison.left(), columns) && text(comparison.right(), columns);
        case Comparison comparison -> onCube(comparison.left(), columns) && onCube(comparison.right(), columns);
        case Logical logical -> onCube(logical.left(), columns) && onCube(logical.right(), columns);
        case Not not -> onCube(not.operand(), columns);
        case IsBlank isBlank -> isBlank.operand() instanceof MeasureValue;
        // a number the cube computes: a measure, or of measures
        case Currency currency -> !(currency.operand() instanceof ColumnValue) && onCube(currency.operand(), columns);
        // MDX treats BLANK otherwise: computed on the rows, see residual
        case Call call -> false;
        // a measure of its own, see residual
        case Calculated calculated -> false;
        case ColumnAggregate aggregate -> true;
        };
    }

    /** @return whether the plan is text the cube compares: a column grouped by or a text constant */
    private static boolean text(ScalarPlan plan, int columns) {
        return plan instanceof ColumnValue column ? column.column() < columns
                : plan instanceof Constant constant && constant.value() instanceof String;
    }

    /**
     * @return how many first columns of the table are those the grouping it is
     *         computed of groups by; 0 if none is
     */
    private static int groupedColumns(TablePlan table) {
        return switch (table) {
        case Summarize summarize -> summarize.groupBy().size();
        // these keep the first columns of their source
        case Filter filter -> groupedColumns(filter.source());
        case TopN topN -> groupedColumns(topN.source());
        case Sample sample -> groupedColumns(sample.source());
        case AddColumns addColumns -> Math.min(addColumns.width(), groupedColumns(addColumns.source()));
        case ConstantTable constant -> 0;
        case Generate generate -> 0;
        case Rollup rollup -> 0;
        };
    }

    private TablePlan summarize(List<ModelColumn> groupBy, List<NamedMeasure> measures) throws DaxSemanticException {
        // the combinations of two hierarchies of one table are those the rows of its dimension carry: the cube
        // narrows a crossjoin of them to the pairs a row holds (auto-exists)
        return new Summarize(List.copyOf(new LinkedHashSet<>(groupBy)), measures);
    }

    private static TablePlan constantTable(List<String> names, List<List<Object>> rows) {
        List<DaxColumn> columns = new ArrayList<>();
        for (int c = 0; c < names.size(); c++) {
            Set<DaxType> types = EnumSet.noneOf(DaxType.class);
            for (List<Object> row : rows) {
                if (row.get(c) != null) {
                    types.add(DaxType.of(row.get(c)));
                }
            }
            DaxType type;
            if (types.isEmpty()) {
                // BLANK alone: a whole number, as Analysis Services types it
                type = DaxType.INTEGER;
            } else if (types.size() == 1) {
                type = types.iterator().next();
            } else if (types.equals(EnumSet.of(DaxType.INTEGER, DaxType.DOUBLE))) {
                type = DaxType.DOUBLE;
                for (List<Object> row : rows) {
                    if (row.get(c) instanceof Long whole) {
                        row.set(c, whole.doubleValue());
                    }
                }
            } else {
                type = DaxType.VARIANT;
            }
            columns.add(new DaxColumn("[" + names.get(c) + "]", Optional.empty(), type));
        }
        return new ConstantTable(columns, rows);
    }

    // --- references

    private ModelColumn column(Identifier identifier) throws DaxSemanticException {
        String[] name = tableAndName(identifier);
        ModelTable table = model.table(name[0])
                .orElseThrow(() -> placed(noSuchTable(name[0]), identifier.position()));
        return table.column(name[1]).orElseThrow(
                () -> placed(noSuchColumn(name[0], name[1]), identifier.position()));
    }

    /** A measure the query defines, of a table of the model. */
    private void declare(MeasureDefinition measure) throws DaxSemanticException {
        String[] name = tableAndName(measure.name());
        measureTable(name[0]);
        if (definedMeasures.putIfAbsent(name[1], measure) != null) {
            throw new DaxSemanticException("the measure [" + name[1] + "] is defined twice");
        }
    }

    /** @throws DaxSemanticException if a measure is qualified by a table the model has not */
    private void measureTable(String table) throws DaxSemanticException {
        if (model.table(table).isEmpty()) {
            throw noSuchTable(table);
        }
    }

    /**
     * @param name the measure's name as the reference writes it
     * @throws DaxSemanticException if a measure of the model is qualified by a table that does not hold it: no column
     *                              of that table has the name
     */
    private void measureTable(String table, String name) throws DaxSemanticException {
        measureTable(table);
        Optional<String> holder = model.tableOf(name);
        if (holder.isPresent() && !holder.get().equalsIgnoreCase(table)) {
            throw noSuchColumn(table, name);
        }
    }

    /**
     * @param reference where the measure is referred to
     * @return the expression of the measure the query defines of that name, bound where it is referred to; empty if
     *         the query defines none
     */
    private Optional<ScalarPlan> definedMeasure(DaxExpression reference, String name) throws DaxSemanticException {
        MeasureDefinition measure = definedMeasures.get(name);
        if (measure == null) {
            return Optional.empty();
        }
        if (!bindingMeasures.add(name)) {
            throw new DaxSemanticException("the measure [" + name + "] refers to itself");
        }
        DaxExpression outer = measureRoot;
        // its expression is the whole of the one referring to it only where the reference is
        if (measureRoot == reference) {
            measureRoot = measure.expression();
        }
        try {
            return Optional.of(scalar(measure.expression(), List.of()));
        } finally {
            measureRoot = outer;
            bindingMeasures.remove(name);
        }
    }

    /**
     * @param inRows whether a row is current where the expression stands, which words the refusal of an unknown name
     * @return the measure of the model the expression refers to, as {@code [Measure]} or
     *         {@code 'Table'[Measure]}; empty if it is no such reference, or one to a measure the query defines
     */
    private Optional<ModelMeasure> measureReference(DaxExpression expression, boolean inRows)
            throws DaxSemanticException {
        try {
            return referredMeasure(expression, inRows);
        } catch (DaxSemanticException e) {
            throw placed(e, expression.position());
        }
    }

    private Optional<ModelMeasure> referredMeasure(DaxExpression expression, boolean inRows)
            throws DaxSemanticException {
        if (formatString(expression).isPresent()) {
            // the companion that gives a measure's format is a constant
            return Optional.empty();
        }
        if (expression instanceof Scalar scalar) {
            if (definedMeasures.containsKey(scalar.name())) {
                return Optional.empty();
            }
            return Optional.of(model.measure(scalar.name())
                    .orElseThrow(() -> unknownName(scalar.name(), inRows)));
        }
        if (expression instanceof Identifier identifier) {
            String[] name = tableAndName(identifier);
            if (definedMeasures.containsKey(name[1])) {
                measureTable(name[0]);
                return Optional.empty();
            }
            Optional<ModelMeasure> measure = model.measure(name[1]);
            if (measure.isPresent()) {
                measureTable(name[0], name[1]);
            }
            if (measure.isEmpty()) {
                // refused where the model has no such table or column
                column(identifier);
                throw new DaxSemanticException(
                        "'" + name[0] + "'[" + name[1] + "] is no measure; only measures are supported here yet");
            }
            return measure;
        }
        return Optional.empty();
    }

    /**
     * @return the format of a measure, if the expression names the hidden measure {@code [<Measure>.FormatString]}
     *         that gives it, as {@code [Name]} or {@code 'Table'[Name]}
     */
    private Optional<String> formatString(DaxExpression expression) throws DaxSemanticException {
        if (expression instanceof Scalar scalar) {
            return model.formatString(scalar.name());
        }
        if (expression instanceof Identifier identifier && identifier.parts().size() == 2
                && identifier.parts().get(1) instanceof Scalar) {
            return model.formatString(tableAndName(identifier)[1]);
        }
        return Optional.empty();
    }

    private static String[] tableAndName(Identifier identifier) throws DaxSemanticException {
        List<DaxExpression> parts = identifier.parts();
        if (parts.size() == 2 && parts.get(1) instanceof Scalar column) {
            if (parts.get(0) instanceof Entity table) {
                return new String[] { table.name(), column.name() };
            }
            if (parts.get(0) instanceof Keyword table) {
                return new String[] { table.name(), column.name() };
            }
        }
        throw notSupported("the reference " + identifier);
    }

    /**
     * @return the name of the referenced column as a result column has it, e.g.
     *         {@code Product[Category]}, also if referred to by the unique name
     *         of its level, as {@code 'Product'[Product.Product.Category]}
     */
    private String qualifiedName(Identifier identifier) throws DaxSemanticException {
        String[] name = tableAndName(identifier);
        return model.table(name[0]).flatMap(t -> t.column(name[1])).map(ModelColumn::daxName)
                .orElse(name[0] + "[" + name[1] + "]");
    }

    private static String columnName(DaxExpression expression, String function) throws DaxSemanticException {
        if (expression instanceof StringLiteral name) {
            return name.value();
        }
        throw new DaxSemanticException(function + " takes a string as column name");
    }

    // --- scalars

    private Object constant(DaxExpression expression) throws DaxSemanticException {
        try {
            return scalar(expression, null).evaluate(List.of());
        } catch (DaxExecutionException e) {
            throw new DaxSemanticException(e.getMessage(), e);
        }
    }

    /**
     * @param row the columns of the row the expression is computed on;
     *            {@code null} where a constant is expected
     */
    private ScalarPlan scalar(DaxExpression expression, List<DaxColumn> row) throws DaxSemanticException {
        try {
            return bindScalar(expression, row);
        } catch (DaxSemanticException e) {
            throw placed(e, expression.position());
        }
    }

    private ScalarPlan bindScalar(DaxExpression expression, List<DaxColumn> row) throws DaxSemanticException {
        Optional<String> format = formatString(expression);
        if (format.isPresent()) {
            return new Constant(format.get());
        }
        return switch (expression) {
        case NumericLiteral number -> new Constant(number(number.value()));
        case SignExpression sign -> signed(sign, row);
        case ArithmeticExpression arithmetic -> call(switch (arithmetic.operator()) {
            case ADD -> Operation.ADD;
            case MINUS -> Operation.SUBTRACT;
            case MULTIPLY -> Operation.MULTIPLY;
            case DIVIDE -> Operation.DIVIDE;
            case POWER -> Operation.POWER;
            }, List.of(scalar(arithmetic.left(), row), scalar(arithmetic.right(), row)));
        case StringExpression text ->
            call(Operation.CONCATENATE, List.of(scalar(text.left(), row), scalar(text.right(), row)));
        case NotExpression not -> new Not(scalar(not.operand(), row));
        case StringLiteral string -> new Constant(string.value());
        case BooleanLiteral bool -> new Constant(bool.value());
        case DateTimeLiteral dateTime -> new Constant(dateTime.value());
        case FunctionCall call when call.functionName().equalsIgnoreCase("ISBLANK") ->
            new IsBlank(scalar(onlyArgument(call, "ISBLANK takes one value"), row));
        case FunctionCall call when call.functionName().equalsIgnoreCase("NOT") ->
            new Not(scalar(onlyArgument(call, "NOT takes one value"), row));
        case FunctionCall call when call.functionName().equalsIgnoreCase("AND") -> logical(call, LogicalOperator.AND, row);
        case FunctionCall call when call.functionName().equalsIgnoreCase("OR") -> logical(call, LogicalOperator.OR, row);
        case FunctionCall call when call.functionName().equalsIgnoreCase("CALCULATE") -> calculate(call, row);
        case FunctionCall call when call.functionName().equalsIgnoreCase("CURRENCY") -> currency(call, row);
        case FunctionCall call when operation(call.functionName()).isPresent() -> function(call, row);
        case FunctionCall call when Aggregation.of(call.functionName()).isPresent() -> columnAggregate(call, row);
        case FunctionCall call when call.functionName().equalsIgnoreCase("COUNTROWS") -> countRows(call, row);
        case FunctionCall call when call.arguments().isEmpty() -> switch (call.functionName().toUpperCase(Locale.ROOT)) {
            case "BLANK" -> new Constant(null);
            default -> throw unsupported("the function", call.functionName(), where(row));
            };
        case BooleanExpression comparison when comparison.operator() == BooleanOperator.IN -> in(comparison, row);
        case BooleanExpression comparison -> new Comparison(comparison.operator(), scalar(comparison.left(), row),
                scalar(comparison.right(), row));
        case LogicalExpression logical -> new Logical(logical.operator(), scalar(logical.left(), row),
                scalar(logical.right(), row));
        case Parameter parameter -> {
            if (!parameters.containsKey(parameter.name())) {
                throw new DaxSemanticException("the parameter @" + parameter.name() + " has no value");
            }
            yield new Constant(parameters.get(parameter.name()));
        }
        case VariableReference variable -> {
            if (!variables.containsKey(variable.name())) {
                throw new DaxSemanticException("the variable " + variable.name() + " is not defined");
            }
            yield new Constant(variables.get(variable.name()));
        }
        case Identifier identifier when row != null -> {
            // 'Measures'[Sales] is a measure, one the query defines first, unless the row has such a column
            String name = qualifiedName(identifier);
            String[] parts = tableAndName(identifier);
            if (indexOf(row, name) >= 0) {
                yield columnValue(name, row);
            }
            Optional<ScalarPlan> defined = definedMeasure(expression, parts[1]);
            Optional<ModelMeasure> measure = model.measure(parts[1]);
            if (defined.isPresent()) {
                measureTable(parts[0]);
            } else if (measure.isPresent()) {
                measureTable(parts[0], parts[1]);
            } else {
                // refused where the model has no such table or column
                column(identifier);
            }
            yield defined.isPresent() ? defined.get()
                    : measure.isPresent() ? new MeasureValue(measure.get()) : columnValue(name, row);
        }
        case Scalar scalar when row != null -> {
            // [S] is a column of the row first, e.g. of SUMMARIZECOLUMNS, then a measure, one the query defines first
            if (indexOf(row, "[" + scalar.name() + "]") >= 0) {
                yield columnValue("[" + scalar.name() + "]", row);
            }
            Optional<ScalarPlan> defined = definedMeasure(expression, scalar.name());
            Optional<ModelMeasure> measure = model.measure(scalar.name());
            if (defined.isEmpty() && measure.isEmpty()) {
                throw unknownName(scalar.name(), !row.isEmpty());
            }
            yield defined.isPresent() ? defined.get() : new MeasureValue(measure.get());
        }
        case FunctionCall call -> throw unsupported("the function", call.functionName(), where(row));
        default -> throw notSupported("an expression of kind " + kind(expression) + where(row));
        };
    }

    /** @return {@code AND} or {@code OR} of two values, as {@code &&} or {@code ||} of them */
    private ScalarPlan logical(FunctionCall call, LogicalOperator operator, List<DaxColumn> row)
            throws DaxSemanticException {
        if (call.arguments().size() != 2) {
            throw new DaxSemanticException(operator + " takes two values");
        }
        return new Logical(operator, scalar(call.arguments().get(0), row), scalar(call.arguments().get(1), row));
    }

    /** @return {@code CURRENCY} of a value; of a constant, as a constant, which the cube compares too */
    private ScalarPlan currency(FunctionCall call, List<DaxColumn> row) throws DaxSemanticException {
        ScalarPlan operand = scalar(onlyArgument(call, "CURRENCY takes one value"), row);
        if (operand instanceof Constant constant) {
            try {
                return new Constant(ScalarPlan.currency(constant.value()));
            } catch (DaxExecutionException e) {
                throw new DaxSemanticException(e.getMessage(), e);
            }
        }
        return new Currency(operand);
    }

    private ScalarPlan calculate(FunctionCall call, List<DaxColumn> row) throws DaxSemanticException {
        if (call.arguments().isEmpty()) {
            throw new DaxSemanticException("CALCULATE takes an expression and filters");
        }
        // without filters it computes the expression as a measure: in the cube, for the row
        ScalarPlan expression = scalar(call.arguments().get(0), row);
        List<Calculated.Restriction> restrictions = new ArrayList<>();
        Set<ModelColumn> cleared = new LinkedHashSet<>();
        for (DaxExpression argument : call.arguments().subList(1, call.arguments().size())) {
            boolean kept = withoutKeepFilters(argument) != argument;
            DaxExpression filter = withoutKeepFilters(argument);
            if (filter instanceof FunctionCall function && isAll(function)) {
                // kept, all values keep the current ones
                if (!kept) {
                    cleared.addAll(allColumns(function));
                }
                continue;
            }
            Optional<TablePlan> table = isCondition(filter) ? Optional.of(conditionFilter(filter))
                    : filterTable(filter, "CALCULATE");
            if (table.isEmpty()) {
                // all values of columns: those of the row
                continue;
            }
            Set<String> hierarchies = new LinkedHashSet<>();
            Summarize.filterColumns(table.get()).forEach(c -> hierarchies.add(c.hierarchy()));
            if (hierarchies.size() != 1) {
                throw notSupported("CALCULATE with a filter on several hierarchies");
            }
            restrictions.add(new Calculated.Restriction(table.get(), hierarchies.iterator().next(), kept));
        }
        if (restrictions.isEmpty() && cleared.isEmpty()) {
            return expression;
        }
        return calculated(expression, restrictions, List.copyOf(cleared));
    }

    /** @return whether the filter argument removes filters: {@code ALL} or {@code REMOVEFILTERS} */
    private static boolean isAll(FunctionCall function) {
        return List.of("ALL", "REMOVEFILTERS").contains(function.functionName().toUpperCase(Locale.ROOT));
    }

    /** @return the columns {@code ALL} or {@code REMOVEFILTERS} names, or those of the table it names */
    private List<ModelColumn> allColumns(FunctionCall function) throws DaxSemanticException {
        Set<ModelColumn> columns = new LinkedHashSet<>();
        for (DaxExpression argument : function.arguments()) {
            if (argument instanceof Identifier identifier) {
                columns.add(column(identifier));
                continue;
            }
            String name = switch (argument) {
            case Entity entity -> entity.name();
            case Keyword keyword -> keyword.name();
            default -> throw notSupported(function.functionName().toUpperCase(Locale.ROOT)
                    + " of an expression of kind " + kind(argument));
            };
            ModelTable table = model.table(name).orElseThrow(
                    () -> noSuchTable(name));
            columns.addAll(table.columns());
        }
        if (columns.isEmpty()) {
            // REMOVEFILTERS() of all tables
            throw notSupported(function.functionName().toUpperCase(Locale.ROOT) + " of no table or column");
        }
        return List.copyOf(columns);
    }

    /**
     * @return the expression with each measure computed with the filters of {@code CALCULATE}; those of an inner
     *         {@code CALCULATE} replace the outer ones on their hierarchies
     */
    private static ScalarPlan calculated(ScalarPlan expression, List<Calculated.Restriction> restrictions,
            List<ModelColumn> cleared) throws DaxSemanticException {
        return switch (expression) {
        case MeasureValue measure -> new Calculated(measure, restrictions, cleared);
        case Calculated inner -> {
            // the inner filters replace the outer ones on their columns
            Set<ModelColumn> replaced = new LinkedHashSet<>(inner.cleared());
            inner.restrictions().stream().filter(r -> !r.kept())
                    .forEach(r -> replaced.addAll(Summarize.filterColumns(r.table())));
            List<Calculated.Restriction> all = new ArrayList<>();
            for (Calculated.Restriction outer : restrictions) {
                List<ModelColumn> on = Summarize.filterColumns(outer.table());
                if (on.stream().noneMatch(replaced::contains)) {
                    all.add(outer);
                } else if (!replaced.containsAll(on)) {
                    throw notSupported("CALCULATE within CALCULATE replacing the filter on some of the columns of an"
                            + " outer filter table");
                }
            }
            all.addAll(inner.restrictions());
            Set<ModelColumn> allCleared = new LinkedHashSet<>(cleared);
            inner.restrictions().stream().filter(r -> !r.kept())
                    .forEach(r -> allCleared.removeAll(Summarize.filterColumns(r.table())));
            allCleared.addAll(inner.cleared());
            yield new Calculated(inner.measure(), all, List.copyOf(allCleared));
        }
        case Constant constant -> constant;
        case ColumnValue column -> column;
        case Call call -> {
            List<ScalarPlan> arguments = new ArrayList<>();
            for (ScalarPlan argument : call.arguments()) {
                arguments.add(calculated(argument, restrictions, cleared));
            }
            yield new Call(call.operation(), arguments);
        }
        case Comparison comparison -> new Comparison(comparison.operator(),
                calculated(comparison.left(), restrictions, cleared), calculated(comparison.right(), restrictions, cleared));
        case InList in -> new InList(calculated(in.value(), restrictions, cleared), in.values());
        case Logical logical -> new Logical(logical.operator(), calculated(logical.left(), restrictions, cleared),
                calculated(logical.right(), restrictions, cleared));
        case Not not -> new Not(calculated(not.operand(), restrictions, cleared));
        case IsBlank isBlank -> new IsBlank(calculated(isBlank.operand(), restrictions, cleared));
        case Currency currency -> new Currency(calculated(currency.operand(), restrictions, cleared));
        case ColumnAggregate aggregate -> throw notSupported("CALCULATE with filters of an aggregation of a column");
        };
    }

    private ScalarPlan columnAggregate(FunctionCall call, List<DaxColumn> row) throws DaxSemanticException {
        String function = call.functionName().toUpperCase(Locale.ROOT);
        if (!(onlyArgument(call, function + " takes one column") instanceof Identifier identifier)) {
            throw new DaxSemanticException(function + " takes a column, not an expression of kind "
                    + kind(call.arguments().get(0)));
        }
        if (row == null) {
            throw notSupported("the function " + function + where(row));
        }
        Aggregation aggregation = Aggregation.of(function).orElseThrow();
        ModelColumn column = column(identifier);
        if (column.type() == DaxType.STRING && (aggregation == Aggregation.SUM || aggregation == Aggregation.AVERAGE
                || aggregation == Aggregation.MIN || aggregation == Aggregation.MAX)) {
            throw placed(new DaxSemanticException("The function " + function + " takes an argument that evaluates to"
                    + " numbers or dates and cannot work with values of type String.", 3241803832L),
                    identifier.position());
        }
        if (aggregation == Aggregation.DISTINCTCOUNT && !column.ofTheMember() && call != measureRoot) {
            // the values are counted when the cell is read, so only a measure's whole expression counts them
            throw notSupported("DISTINCTCOUNT of a value or property column within an expression");
        }
        return new ColumnAggregate(aggregation, column, rowsOf(column.table()));
    }

    /** @return the column whose members are the rows of the table */
    private ModelColumn rowsOf(String name) throws DaxSemanticException {
        ModelTable table = model.table(name)
                .orElseThrow(() -> noSuchTable(name));
        return table.rows().orElseThrow(() -> new DaxSemanticException("the table '" + name + "' has no rows"));
    }

    /**
     * @return {@code COUNTROWS} of a table: the count of the members of its
     *         key attribute, one for each row, as the cube computes it for the row
     */
    private ScalarPlan countRows(FunctionCall call, List<DaxColumn> row) throws DaxSemanticException {
        DaxExpression table = onlyArgument(call, "COUNTROWS takes one table");
        if (row == null) {
            throw notSupported("the function COUNTROWS" + where(row));
        }
        Optional<String> name = tableName(table);
        if (name.isPresent()) {
            ModelColumn rows = rowsOf(name.get());
            return new ColumnAggregate(Aggregation.ROWS, rows, rows);
        }
        return countOfMembers(table);
    }

    private static Optional<String> tableName(DaxExpression table) {
        return switch (table) {
        case Entity entity -> Optional.of(entity.name());
        case Keyword keyword -> Optional.of(keyword.name());
        default -> Optional.empty();
        };
    }

    /**
     * @return {@code COUNTROWS} of the distinct members of one hierarchy: {@code VALUES} or {@code DISTINCT} of a
     *         table, of a column of a member, or {@code SUMMARIZE} of a table by such columns of one hierarchy; the
     *         count of the existing members of the deepest level, as each has one member of each level above it
     */
    private ScalarPlan countOfMembers(DaxExpression table) throws DaxSemanticException {
        if (table instanceof FunctionCall call) {
            String function = call.functionName().toUpperCase(Locale.ROOT);
            List<DaxExpression> arguments = call.arguments();
            List<DaxExpression> grouped = null;
            if ((function.equals("VALUES") || function.equals("DISTINCT")) && arguments.size() == 1) {
                Optional<String> name = tableName(arguments.get(0));
                if (name.isPresent()) {
                    ModelColumn rows = rowsOf(name.get());
                    return new ColumnAggregate(Aggregation.ROWS, rows, rows);
                }
                grouped = arguments;
            } else if (function.equals("SUMMARIZE") && arguments.size() > 1
                    && tableName(arguments.get(0)).isPresent()) {
                grouped = arguments.subList(1, arguments.size());
            }
            if (grouped != null && grouped.stream().allMatch(Identifier.class::isInstance)) {
                List<ModelColumn> columns = new ArrayList<>();
                for (DaxExpression column : grouped) {
                    columns.add(column((Identifier) column));
                }
                if (columns.stream().allMatch(ModelColumn::ofTheMember)
                        && columns.stream().map(ModelColumn::hierarchy).distinct().count() == 1) {
                    ModelColumn deepest = columns.stream().max(Comparator.comparingInt(ModelColumn::depth))
                            .orElseThrow();
                    return new ColumnAggregate(Aggregation.ROWS, deepest, deepest);
                }
            }
        }
        throw notSupported("COUNTROWS of an expression of kind " + kind(table)
                + " other than VALUES, DISTINCT or SUMMARIZE of the members of one hierarchy");
    }

    private ScalarPlan in(BooleanExpression in, List<DaxColumn> row) throws DaxSemanticException {
        if (!(in.right() instanceof TableConstructor constructor)) {
            throw notSupported("IN an expression of kind " + kind(in.right()));
        }
        TablePlan list = tableConstructor(constructor);
        if (list.columns().size() != 1 || in.left() instanceof RowConstructor) {
            throw notSupported("IN with several columns");
        }
        List<Object> values = new ArrayList<>();
        for (List<Object> value : ((ConstantTable) list).rows()) {
            values.add(value.get(0));
        }
        return new InList(scalar(in.left(), row), values);
    }

    private static ScalarPlan columnValue(String name, List<DaxColumn> row) throws DaxSemanticException {
        int index = indexOf(row, name);
        if (index < 0) {
            throw new DaxSemanticException("the column " + name + " is not in the table the condition is computed on");
        }
        return new ColumnValue(index);
    }

    private static DaxExpression onlyArgument(FunctionCall call, String message) throws DaxSemanticException {
        if (call.arguments().size() != 1) {
            throw new DaxSemanticException(message);
        }
        return call.arguments().get(0);
    }

    private static String where(List<DaxColumn> row) {
        return row == null ? " where a constant is expected" : " in a row condition";
    }

    /** @return a signed value: a sign before a number is a constant number */
    private ScalarPlan signed(SignExpression sign, List<DaxColumn> row) throws DaxSemanticException {
        ScalarPlan operand = scalar(sign.operand(), row);
        if (sign.operator() == SignExpression.SignOperator.PLUS) {
            return operand;
        }
        if (operand instanceof Constant constant) {
            switch (constant.value()) {
            case Long value -> {
                return new Constant(-value);
            }
            case Double value -> {
                return new Constant(-value);
            }
            case BigDecimal value -> {
                return new Constant(value.negate());
            }
            default -> {
            }
            }
        }
        return call(Operation.NEGATE, List.of(operand));
    }

    /** @return the operation of a scalar function computed on the rows, see {@link Operation} */
    private static Optional<Operation> operation(String function) {
        return Optional.ofNullable(switch (function.toUpperCase(Locale.ROOT)) {
        case "DIVIDE" -> Operation.DIVIDE_OR;
        case "IF" -> Operation.IF;
        case "SWITCH" -> Operation.SWITCH;
        case "COALESCE" -> Operation.COALESCE;
        case "DATE" -> Operation.DATE;
        case "VALUE" -> Operation.VALUE;
        case "FORMAT" -> Operation.FORMAT;
        case "ABS" -> Operation.ABS;
        case "ROUND" -> Operation.ROUND;
        case "INT" -> Operation.INT;
        default -> null;
        });
    }

    private ScalarPlan function(FunctionCall call, List<DaxColumn> row) throws DaxSemanticException {
        Operation operation = operation(call.functionName()).orElseThrow();
        int count = call.arguments().size();
        String takes = switch (operation) {
        case DIVIDE_OR -> count == 2 || count == 3 ? null : "a numerator, a denominator and an alternate result";
        case IF -> count == 2 || count == 3 ? null : "a condition, a value if TRUE and one if FALSE";
        case SWITCH -> count >= 3 ? null : "a value, pairs of a value and a result, and a result else";
        case COALESCE -> count >= 2 ? null : "at least two values";
        case DATE -> count == 3 ? null : "a year, a month and a day";
        case FORMAT -> count == 2 || count == 3 ? null : "a value, a format string and the name of a locale";
        case ROUND -> count == 2 ? null : "a number and the digits to round it to";
        default -> count == 1 ? null : "one value";
        };
        if (takes != null) {
            throw new DaxSemanticException(call.functionName().toUpperCase(Locale.ROOT) + " takes " + takes);
        }
        List<ScalarPlan> arguments = new ArrayList<>();
        for (DaxExpression argument : call.arguments()) {
            arguments.add(scalar(argument, row));
        }
        if (operation == Operation.FORMAT) {
            // in the language the third argument names, else the connection's
            if (count == 2) {
                arguments.add(new Constant(locale.toLanguageTag()));
            } else if (!(arguments.get(2) instanceof Constant name && name.value() instanceof String tag
                    && known(tag))) {
                throw new DaxSemanticException("FORMAT: the locale " + call.arguments().get(2)
                        + " is no name of a known locale, as 'de-DE'");
            }
        }
        return call(operation, arguments);
    }

    /** @return whether the name is of a locale whose language and country the platform knows */
    private static boolean known(String tag) {
        Locale named = Locale.forLanguageTag(tag);
        return !named.getLanguage().isEmpty() && Arrays.stream(Locale.getAvailableLocales())
                .anyMatch(l -> l.getLanguage().equals(named.getLanguage())
                        && (named.getCountry().isEmpty() || l.getCountry().equals(named.getCountry())));
    }

    /**
     * @return the operation on the arguments; of constants, the value it gives, unless BLANK, whose type the
     *         operation tells
     */
    private static ScalarPlan call(Operation operation, List<ScalarPlan> arguments) throws DaxSemanticException {
        Call call = new Call(operation, arguments);
        if (arguments.stream().allMatch(Constant.class::isInstance)) {
            try {
                Object value = call.evaluate(List.of());
                if (value != null) {
                    return new Constant(value);
                }
            } catch (DaxExecutionException e) {
                throw new DaxSemanticException(e.getMessage(), e);
            }
        }
        return call;
    }

    /** @return the type of the values of an operation, as Analysis Services types them */
    private static DaxType type(Call call, List<DaxColumn> columns) {
        List<ScalarPlan> arguments = call.arguments();
        List<ScalarPlan> results = switch (call.operation()) {
        case IF -> arguments.subList(1, arguments.size());
        case SWITCH -> {
            List<ScalarPlan> branches = new ArrayList<>();
            for (int i = 2; i < arguments.size(); i += 2) {
                branches.add(arguments.get(i));
            }
            if (arguments.size() % 2 == 0) {
                branches.add(arguments.get(arguments.size() - 1));
            }
            yield branches;
        }
        default -> arguments;
        };
        // BLANK has the type of the other values
        List<DaxType> types = new ArrayList<>();
        for (ScalarPlan result : results) {
            if (!(result instanceof Constant constant && constant.value() == null)) {
                types.add(type(result, columns));
            }
        }
        return switch (call.operation()) {
        case ADD, SUBTRACT, MULTIPLY, NEGATE, ABS -> DaxScalars.numberType(types);
        case DIVIDE, DIVIDE_OR, POWER, VALUE, ROUND -> DaxType.DOUBLE;
        case CONCATENATE, FORMAT -> DaxType.STRING;
        case INT -> DaxType.INTEGER;
        case DATE -> DaxType.DATETIME;
        case IF, SWITCH, COALESCE -> {
            Set<DaxType> distinct = EnumSet.noneOf(DaxType.class);
            distinct.addAll(types);
            if (distinct.size() == 1) {
                yield distinct.iterator().next();
            }
            yield distinct.isEmpty() || EnumSet.of(DaxType.INTEGER, DaxType.DECIMAL, DaxType.DOUBLE)
                    .containsAll(distinct) ? DaxScalars.numberType(types) : DaxType.VARIANT;
        }
        };
    }

    /**
     * Splits what the cube computes from what the rows compute: a measure, or a condition the cube computes of
     * measures, is a part, a column the cube adds to the rows; operations on parts, as MDX treats BLANK otherwise,
     * and on the columns of the rows are computed on the rows.
     *
     * @param offset the column of the first part
     * @param parts  the parts, added to, each once
     * @param name   the name of the column computed, of its parts
     * @return the plan on the rows, of their columns and the parts after {@code offset}
     */
    private static ScalarPlan residual(ScalarPlan plan, int offset, List<NamedMeasure> parts, String name) {
        if (usesMeasure(plan) && onCube(plan) || plan instanceof Calculated) {
            for (int i = 0; i < parts.size(); i++) {
                if (parts.get(i).expression().equals(plan)) {
                    return new ColumnValue(offset + i);
                }
            }
            parts.add(new NamedMeasure(name + " " + (parts.size() + 1), plan));
            return new ColumnValue(offset + parts.size() - 1);
        }
        return switch (plan) {
        case Call call -> new Call(call.operation(),
                call.arguments().stream().map(a -> residual(a, offset, parts, name)).toList());
        case Comparison comparison -> new Comparison(comparison.operator(),
                residual(comparison.left(), offset, parts, name), residual(comparison.right(), offset, parts, name));
        case InList in -> new InList(residual(in.value(), offset, parts, name), in.values());
        case Logical logical -> new Logical(logical.operator(), residual(logical.left(), offset, parts, name),
                residual(logical.right(), offset, parts, name));
        case Not not -> new Not(residual(not.operand(), offset, parts, name));
        case IsBlank isBlank -> new IsBlank(residual(isBlank.operand(), offset, parts, name));
        case Currency currency -> new Currency(residual(currency.operand(), offset, parts, name));
        default -> plan;
        };
    }

    /** @return whether the plan on the rows is BLANK where all the columns it uses are, as {@code [a] * 2} */
    private static boolean blankOfBlank(ScalarPlan plan, int columns) {
        try {
            return plan.evaluate(Collections.nCopies(columns, null)) == null;
        } catch (DaxExecutionException | RuntimeException e) {
            return false;
        }
    }

    /** @return a literal's value: a whole number where it is written without a point or an exponent, else a double */
    private static Object number(BigDecimal value) {
        if (value.scale() == 0 && value.toBigInteger().bitLength() < 64) {
            return value.longValueExact();
        }
        return value.doubleValue();
    }

    // --- order

    /**
     * {@code ORDER BY} columns of the result or expressions computed on its rows, as {@code ADDCOLUMNS} computes them:
     * each a column computed to sort by, left out of the result.
     */
    private EvaluatePlan ordered(TablePlan table, List<OrderByItem> items) throws DaxSemanticException {
        List<DaxColumn> columns = table.columns();
        int width = columns.size();
        List<NamedMeasure> onCube = new ArrayList<>();
        List<AddColumns.Added> onRows = new ArrayList<>();
        // of each order, the result column, or minus two minus the column of the cube's or of the rows'
        List<int[]> orders = new ArrayList<>();
        List<Object> startAt = new ArrayList<>();
        for (OrderByItem item : items) {
            if (item.startAt().isPresent()) {
                if (startAt.size() < orders.size()) {
                    throw new DaxSemanticException("START AT names the values of the first ORDER BY keys");
                }
                startAt.add(constant(item.startAt().get()));
            }
            DaxExpression expression = item.expression();
            Optional<String> name = switch (expression) {
            case Scalar scalar -> Optional.of("[" + scalar.name() + "]");
            case Identifier identifier -> Optional.of(qualifiedName(identifier));
            default -> Optional.empty();
            };
            int index = name.isPresent() ? indexOf(columns, name.get()) : -1;
            if (index >= 0) {
                orders.add(new int[] { index, item.direction() != OrderByItem.SortDirection.DESC ? 1 : 0 });
                continue;
            }
            boolean noMeasure = false;
            if (expression instanceof Identifier identifier) {
                String[] parts = tableAndName(identifier);
                noMeasure = model.table(parts[0]).flatMap(t -> t.column(parts[1])).isPresent();
            } else if (expression instanceof Scalar scalar) {
                noMeasure = definedMeasure(expression, scalar.name()).isEmpty() && model.measure(scalar.name()).isEmpty();
            }
            if (noMeasure) {
                throw new DaxSemanticException("ORDER BY " + name.get() + ": no such column in the result");
            }
            ScalarPlan order = measureScalar(expression, columns);
            int ascending = item.direction() != OrderByItem.SortDirection.DESC ? 1 : 0;
            String label = "ORDER BY " + (orders.size() + 1);
            if (order instanceof ColumnValue column) {
                orders.add(new int[] { column.column(), ascending });
            } else if (order instanceof Constant) {
                // orders nothing
                continue;
            } else if (usesMeasure(order) && onCube(order)) {
                onCube.add(new NamedMeasure(label, order));
                orders.add(new int[] { -2 - (onCube.size() - 1), ascending, 0 });
            } else {
                ScalarPlan onTheRows = usesMeasure(order) ? residual(order, width, onCube, label) : order;
                onRows.add(new AddColumns.Added(label, onTheRows, type(order, columns)));
                orders.add(new int[] { -2 - (onRows.size() - 1), ascending, 1 });
            }
        }
        List<SortKey> keys = new ArrayList<>();
        for (int[] order : orders) {
            int column = order[0] >= 0 ? order[0]
                    : order[2] == 0 ? width - 2 - order[0] : width + onCube.size() - 2 - order[0];
            keys.add(new SortKey(column, order[1] == 1));
        }
        TablePlan sorted = onCube.isEmpty() ? table : withAdded(table, onCube, "ORDER BY");
        if (!onRows.isEmpty()) {
            sorted = new AddColumns(sorted, width + onCube.size(), onRows);
        }
        return new EvaluatePlan(sorted, keys, width, startAt, rowNumbers(table.columns(), width));
    }

    /** @return the indexes of the columns up to the width that are row numbers, which no result shows */
    private Set<Integer> rowNumbers(List<DaxColumn> columns, int width) {
        Set<String> rowNumbers = new HashSet<>();
        for (ModelTable table : model.tables().values()) {
            for (ModelColumn column : table.columns()) {
                if (column.kind() == ColumnKind.ROW_NUMBER) {
                    rowNumbers.add(column.daxName().toLowerCase(Locale.ROOT));
                }
            }
        }
        Set<Integer> hidden = new HashSet<>();
        for (int i = 0; i < width; i++) {
            if (rowNumbers.contains(columns.get(i).name().toLowerCase(Locale.ROOT))) {
                hidden.add(i);
            }
        }
        return hidden;
    }

    private static int indexOf(List<DaxColumn> columns, String name) {
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).name().equalsIgnoreCase(name)) {
                return i;
            }
        }
        return -1;
    }

    // --- errors

    /**
     * @return the error of a function the binder does not bind: a function of DAX is not supported yet, any other
     *         name is unknown, in the words Analysis Services uses
     */
    private static DaxSemanticException unsupported(String what, String name, String where) {
        if (DaxFunctions.isFunction(name)) {
            return notSupported(what + " " + name + where);
        }
        return new DaxSemanticException(
                "Failed to resolve name '" + name + "'. It is not a valid table or a function name.", 3241803821L);
    }

    private static DaxSemanticException notSupported(String what) {
        return new DaxSemanticException(what + " is not supported yet");
    }

    /** @return the name of the model interface the expression implements */
    private static String kind(DaxExpression expression) {
        for (Class<?> type = expression.getClass(); type != null; type = type.getSuperclass()) {
            for (Class<?> implemented : type.getInterfaces()) {
                if (DaxExpression.class.isAssignableFrom(implemented) && implemented != DaxExpression.class) {
                    return implemented.getSimpleName();
                }
            }
        }
        return expression.getClass().getSimpleName();
    }
}
