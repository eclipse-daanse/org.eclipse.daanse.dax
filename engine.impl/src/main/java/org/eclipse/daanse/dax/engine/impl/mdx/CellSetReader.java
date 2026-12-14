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
import java.math.BigInteger;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import org.eclipse.daanse.dax.engine.api.DaxExecutionException;
import org.eclipse.daanse.dax.engine.api.DaxType;
import org.eclipse.daanse.dax.engine.impl.mdx.MdxQuery.ValueSource;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.result.Cell;
import org.eclipse.daanse.olap.api.result.CellSet;
import org.eclipse.daanse.olap.api.result.Position;

/**
 * Reads the rows of a table from the {@link CellSet} of its {@link MdxQuery}.
 */
public final class CellSetReader {

    private CellSetReader() {
    }

    /**
     * @return the rows; one per position of the rows axis, or, without a rows
     *         axis, one unless all its cells are empty
     * @throws DaxExecutionException if a cell holds an error
     */
    public static List<List<Object>> read(CellSet cellSet, MdxQuery query) throws DaxExecutionException {
        List<List<Object>> rows = new ArrayList<>();
        if (!query.rows()) {
            List<Object> row = new ArrayList<>();
            boolean blank = true;
            for (ValueSource source : query.sources()) {
                Object value = switch (source) {
                case ValueSource.CellValue cell -> cellValue(cellSet.getCell(List.of(cell.column())), cell.type());
                case ValueSource.DistinctValues values -> distinctValues(cellSet.getCell(List.of(values.column())));
                default -> throw new IllegalStateException("no cell: " + source);
                };
                blank &= value == null;
                row.add(value);
            }
            if (!blank) {
                rows.add(row);
            }
            return rows;
        }
        List<Position> positions = cellSet.getAxes().get(1).getPositions();
        for (int r = 0; r < positions.size(); r++) {
            List<Member> members = positions.get(r).getMembers();
            List<Object> row = new ArrayList<>(query.sources().size());
            for (ValueSource source : query.sources()) {
                row.add(switch (source) {
                case ValueSource.MemberName name -> memberName(members.get(name.member()), name.depth());
                case ValueSource.MemberProperty property ->
                    propertyValue(members.get(property.member()), property.depth(), property.property(),
                            property.type());
                case ValueSource.GroupValue group -> group.values().get(members.get(group.member()).getName());
                case ValueSource.CellValue cell -> cellValue(cellSet.getCell(List.of(cell.column(), r)), cell.type());
                case ValueSource.DistinctValues values -> distinctValues(cellSet.getCell(List.of(values.column(), r)));
                });
            }
            rows.add(row);
        }
        return rows;
    }

    private static String memberName(Member member, int depth) {
        Member ancestor = ancestor(member, depth);
        return ancestor == null ? null : ancestor.getName();
    }

    /** @return the property value of the type; BLANK if the member has none */
    private static Object propertyValue(Member member, int depth, String property, DaxType type) {
        Member ancestor = ancestor(member, depth);
        if (ancestor != null && (ancestor.isUnknownMember() || ancestor.isCalculated())
                && !"MEMBER_UNIQUE_NAME".equals(property)) {
            // a member that stands for no row of the dimension has no key, value or property: BLANK
            return null;
        }
        Object value = normalize(ancestor == null ? null : ancestor.getPropertyValue(property));
        return switch (type) {
        case STRING -> value == null ? null : value.toString();
        case INTEGER -> value instanceof Number number ? (Object) number.longValue() : value;
        case DOUBLE -> value instanceof Number number ? (Object) number.doubleValue() : value;
        // a database without a boolean type stores it as a number or text
        case BOOLEAN -> switch (value) {
        case Number number -> number.doubleValue() != 0;
        case String text -> text.equalsIgnoreCase("true") || text.equals("1");
        case null, default -> value;
        };
        default -> value;
        };
    }

    /** @return the member's ancestor at the depth, or itself; null if there is none */
    private static Member ancestor(Member member, int depth) {
        if (depth < 0) {
            // the member itself, whatever its level
            return member;
        }
        Member ancestor = member;
        while (ancestor != null && ancestor.getLevel().getDepth() > depth) {
            ancestor = ancestor.getParentMember();
        }
        return ancestor == null || ancestor.getLevel().getDepth() != depth ? null : ancestor;
    }

    /** @return the count of the distinct values the cell joins, BLANK one of them; BLANK for an empty cell */
    private static Object distinctValues(Cell cell) throws DaxExecutionException {
        Object joined = cellValue(cell, Optional.empty());
        if (joined == null) {
            return null;
        }
        return Arrays.stream(joined.toString().split(MdxQuery.VALUES_SEPARATOR, -1)).distinct().count();
    }

    private static Object cellValue(Cell cell, Optional<DaxType> type) throws DaxExecutionException {
        if (cell.isError()) {
            throw new DaxExecutionException("a cell holds an error: " + cell.getValue());
        }
        Object value = cell.isNull() ? null : normalize(cell.getValue());
        return switch (type.orElse(null)) {
        case INTEGER -> value instanceof Number number ? (Object) number.longValue() : value;
        case DOUBLE -> value instanceof Number number ? (Object) number.doubleValue() : value;
        case null, default -> value;
        };
    }

    /** @return the value as one of the Java types of DAX values */
    static Object normalize(Object value) {
        return switch (value) {
        case null -> null;
        case Integer i -> i.longValue();
        case Short s -> s.longValue();
        case Byte b -> b.longValue();
        case Float f -> f.doubleValue();
        case BigInteger i -> new BigDecimal(i);
        case java.sql.Timestamp t -> t.toLocalDateTime();
        case java.sql.Date d -> d.toLocalDate().atStartOfDay();
        case Date d -> LocalDateTime.ofInstant(d.toInstant(), ZoneId.systemDefault());
        case Long l -> l;
        case Double d -> d;
        case BigDecimal d -> d;
        case String s -> s;
        case Boolean b -> b;
        case LocalDateTime t -> t;
        case byte[] bytes -> bytes;
        default -> value.toString();
        };
    }
}
