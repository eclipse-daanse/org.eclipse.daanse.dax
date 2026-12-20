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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.eclipse.daanse.dax.engine.api.DaxType;
import org.eclipse.daanse.dax.engine.impl.mdx.MdxNames;
import org.eclipse.daanse.olap.api.DataTypeJdbc;
import org.eclipse.daanse.olap.api.aggregator.Aggregator;
import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.element.Property;
import org.eclipse.daanse.olap.api.element.StoredMeasure;
import org.eclipse.daanse.olap.api.result.Property.StandardCellProperty;
import org.eclipse.daanse.olap.api.tabular.ColumnKind;
import org.eclipse.daanse.olap.api.tabular.CubeTable;
import org.eclipse.daanse.olap.api.tabular.CubeTables;
import org.eclipse.daanse.olap.api.tabular.TableColumn;
import org.eclipse.daanse.olap.api.tabular.TableKind;
import org.eclipse.daanse.olap.api.tabular.TableMeasure;
import org.eclipse.daanse.olap.api.tabular.TableView;

/**
 * Builds the {@link TabularModel} of a cube, as a role sees it, from the tables the cube shows in the view of its
 * dimensions ({@link CubeTables}), so that DAX names what the CSDL document names.
 * <p>
 * A dimension's table has a column per attribute, {@code 'Store'[City]}, of the names of its members, hidden ones of
 * their key, {@code [City.Key0]}, and unique name, {@code [City.UniqueName]}, one of their value,
 * {@code [City.Value]}, and one per member property, {@code [City.Inhabitants]}. A measure group's table holds
 * measures and no column a query reads. The names of a column are read from its members as MDX gives them, the
 * others from the members' properties KEY0..n, MEMBER_UNIQUE_NAME, MEMBER_VALUE and the property itself; a name
 * column typed by its key (the key is the name) reads the key.
 * </p>
 */
public final class TabularModelBuilder {

    private TabularModelBuilder() {
    }

    /**
     * @param reader the catalog reader of the connection, which applies its
     *               role
     * @param cube   the cube to view
     * @return the tabular model of the cube
     */
    public static TabularModel build(CatalogReader reader, Cube cube) {
        return build(reader, cube, TableView.DIMENSION_TABLES);
    }

    /**
     * @param view how the cube is shown as tables
     * @return the tabular model of the cube in the view
     */
    public static TabularModel build(CatalogReader reader, Cube cube, TableView view) {
        CubeTables cubeTables = CubeTables.of(reader, cube, view);
        List<ModelTable> tables = new ArrayList<>();
        List<Member> all = new ArrayList<>();
        Map<String, String> formatStrings = new HashMap<>();
        Map<String, String> measureTables = new HashMap<>();
        for (CubeTable table : cubeTables.tables()) {
            List<ModelColumn> columns = new ArrayList<>();
            // a dimension's or a class's rows are members; a group's are facts, which no column reads
            boolean ofMembers = table.kind() == TableKind.DIMENSION || table.kind() == TableKind.MEMBER_CLASS;
            if (ofMembers) {
                for (TableColumn column : table.columns()) {
                    columns.add(column(reader, table, column));
                }
            }
            tables.add(new ModelTable(table.name(), columns, ofMembers ? table.key() : List.of()));
            for (TableMeasure measure : table.measures()) {
                all.add(measure.measure());
                measureTables.putIfAbsent(measure.measure().getName(), table.name());
                measure.formatBy().ifPresent(format -> formatStrings.put(format.name(), format.format()));
            }
        }
        Map<String, Member> cubeMeasures = new HashMap<>();
        for (Member measure : cube.getMeasures()) {
            cubeMeasures.put(measure.getUniqueName(), measure);
        }
        for (Member measure : all) {
            cubeMeasures.putIfAbsent(measure.getUniqueName(), measure);
        }
        List<ModelMeasure> measures = new ArrayList<>();
        for (Member measure : all) {
            Optional<MeasureDecomposition> decomposition = measure.isCalculated()
                    ? MeasureDecomposition.of(measure, cubeMeasures)
                    : Optional.empty();
            measures.add(new ModelMeasure(measure.getName(), measure.getUniqueName(), !measure.isCalculated(),
                    measureType(measure), decomposition,
                    measure.isCalculated() ? Optional.empty() : cellType(measure)));
        }
        return new TabularModel(MdxNames.quote(cube.getName()), tables, measures, formatStrings, measureTables);
    }

    private static ModelColumn column(CatalogReader reader, CubeTable table, TableColumn column) {
        Level level = column.level().orElseThrow();
        DaxType type = type(column.type());
        Optional<String> property = switch (column.kind()) {
        // a name typed otherwise than as text is the key: the key is the name
        case NAME -> type == DaxType.STRING ? Optional.empty() : Optional.of("KEY0");
        case KEY -> Optional.of("KEY" + column.keyPart());
        case UNIQUE_NAME -> Optional.of("MEMBER_UNIQUE_NAME");
        case VALUE -> Optional.of("MEMBER_VALUE");
        case PROPERTY -> column.property().map(Property::getName);
        // the rows of a parent-child dimension, the members of every level: told apart by their unique names
        case ROW_NUMBER -> Optional.of("MEMBER_UNIQUE_NAME");
        };
        // a row number stands at the deepest level, so that it is the rows of a table grouped by all its columns
        int depth = column.kind() == ColumnKind.ROW_NUMBER
                ? reader.getHierarchyLevels(level.getHierarchy()).stream().mapToInt(Level::getDepth).max()
                        .orElse(level.getDepth())
                : level.getDepth();
        return new ModelColumn(table.name(), column.name(), level.getHierarchy().getUniqueName(),
                level.getUniqueName(), depth, type, property, column.kind(),
                !reader.getCalculatedMembers(level).isEmpty());
    }

    private static DaxType type(Property.Datatype type) {
        return switch (type) {
        case TYPE_INTEGER, TYPE_LONG -> DaxType.INTEGER;
        case TYPE_NUMERIC -> DaxType.DOUBLE;
        case TYPE_BOOLEAN -> DaxType.BOOLEAN;
        case TYPE_DATE, TYPE_TIME, TYPE_TIMESTAMP -> DaxType.DATETIME;
        case TYPE_STRING, TYPE_OTHER -> DaxType.STRING;
        };
    }

    /**
     * The type of a measure's values, as the CSDL of the cube declares it
     * (DefaultTypeMapper.measureType of the XMLA connector): by the aggregator,
     * else by the type of the measure's source.
     */
    static DaxType measureType(Member measure) {
        String aggregator = aggregatorOf(measure);
        Optional<DaxType> source = sourceType(measure);
        return switch (aggregator) {
        case "count", "distinct-count" -> DaxType.INTEGER;
        case "sum" -> DaxType.DECIMAL;
        case "avg" -> source.filter(DaxType.DECIMAL::equals).orElse(DaxType.DOUBLE);
        case "min", "max" -> source.orElse(DaxType.DECIMAL);
        case "listagg" -> DaxType.STRING;
        default -> DaxType.DECIMAL;
        };
    }

    /**
     * The type of a stored measure's cells, as Analysis Services answers them: a count and a sum of whole numbers
     * whole, an average a double; empty where the cell's value has its own, the source's, type.
     */
    static Optional<DaxType> cellType(Member measure) {
        String aggregator = aggregatorOf(measure);
        return switch (aggregator) {
        case "count", "distinct-count" -> Optional.of(DaxType.INTEGER);
        case "avg" -> Optional.of(DaxType.DOUBLE);
        case "sum", "min", "max" -> sourceType(measure).filter(DaxType.INTEGER::equals);
        default -> Optional.empty();
        };
    }

    /**
     * How the measure rolls up, as the CSDL reads it: from the measure where it carries an aggregator, else from the
     * property every measure answers; {@code None} for neither.
     */
    private static String aggregatorOf(Member measure) {
        if (measure instanceof StoredMeasure stored && stored.getAggregateFunction() != null) {
            return stored.getAggregateFunction();
        }
        return measure.getPropertyValue("AGGREGATION_TYPE") instanceof Aggregator aggregator
                && aggregator.getName() != null ? aggregator.getName() : "None";
    }

    private static Optional<DaxType> sourceType(Member measure) {
        Object datatype = measure.getPropertyValue(StandardCellProperty.DATATYPE.getName());
        if (datatype instanceof String name) {
            return switch (name) {
            case "UNDEFINED", "String" -> Optional.of(DaxType.STRING);
            case "NUMERIC" -> Optional.of(DaxType.DECIMAL);
            case "Integer", "INTEGER" -> Optional.of(DaxType.INTEGER);
            case "Boolean" -> Optional.of(DaxType.BOOLEAN);
            case "Date", "Time", "Timestamp" -> Optional.of(DaxType.DATETIME);
            default -> Optional.empty();
            };
        }
        if (measure instanceof StoredMeasure stored) {
            return stored.getDataType().map(TabularModelBuilder::type);
        }
        return Optional.empty();
    }

    private static DaxType type(DataTypeJdbc type) {
        return switch (type) {
        case VARCHAR -> DaxType.STRING;
        case NUMERIC, FLOAT, REAL, DOUBLE -> DaxType.DECIMAL;
        case INTEGER, BIGINT, SMALLINT -> DaxType.INTEGER;
        case BOOLEAN -> DaxType.BOOLEAN;
        case DATE, TIME, TIMESTAMP -> DaxType.DATETIME;
        default -> DaxType.VARIANT;
        };
    }

}
