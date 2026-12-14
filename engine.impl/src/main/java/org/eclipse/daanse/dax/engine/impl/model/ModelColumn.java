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

import java.util.Objects;
import java.util.Optional;

import org.eclipse.daanse.dax.engine.api.DaxType;
import org.eclipse.daanse.olap.api.tabular.ColumnKind;

/**
 * A column of a {@link ModelTable}: the names of the members of an attribute, a part of their key, their unique name,
 * their value or a member property, read at the level that shows the attribute.
 *
 * @param table     the name of the table the column belongs to
 * @param name      the column name, e.g. {@code City.Key0}
 * @param hierarchy the unique name of the hierarchy, e.g. {@code [Store].[Store]}
 * @param level     the unique name of the level, e.g. {@code [Store].[Store].[City]}
 * @param depth     the depth of the level within its hierarchy
 * @param type      the type of the values
 * @param property  the member property the values are read from, e.g. {@code KEY0}, {@code MEMBER_VALUE}; empty for
 *                  the members' names
 * @param kind      what the values are
 * @param calculated whether the level holds calculated members of the catalog, which are rows too
 * @param rows      the column whose members are the rows of the table, where it is another one; a value of this
 *                  column is read from such a member
 */
public record ModelColumn(String table, String name, String hierarchy, String level, int depth, DaxType type,
        Optional<String> property, ColumnKind kind, boolean calculated, Optional<ModelColumn> rows) {

    public ModelColumn {
        Objects.requireNonNull(table, "table");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(hierarchy, "hierarchy");
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(property, "property");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(rows, "rows");
    }

    /** A column of a table whose rows are not known to be another column's members. */
    public ModelColumn(String table, String name, String hierarchy, String level, int depth, DaxType type,
            Optional<String> property, ColumnKind kind, boolean calculated) {
        this(table, name, hierarchy, level, depth, type, property, kind, calculated, Optional.empty());
    }

    /** Two columns are the same column whatever they know of the rows of their table. */
    @Override
    public boolean equals(Object other) {
        return other instanceof ModelColumn that && table.equals(that.table) && name.equals(that.name)
                && hierarchy.equals(that.hierarchy) && level.equals(that.level) && depth == that.depth
                && type == that.type && property.equals(that.property) && kind == that.kind
                && calculated == that.calculated;
    }

    @Override
    public int hashCode() {
        return Objects.hash(table, name, hierarchy, level, depth, type, property, kind, calculated);
    }

    /** @return this column of a table whose rows are the members of {@code rows} */
    public ModelColumn withRows(ModelColumn rows) {
        return new ModelColumn(table, name, hierarchy, level, depth, type, property, kind, calculated,
                Optional.of(rows));
    }

    /** A column of a level without calculated members. */
    public ModelColumn(String table, String name, String hierarchy, String level, int depth, DaxType type,
            Optional<String> property, ColumnKind kind) {
        this(table, name, hierarchy, level, depth, type, property, kind, false);
    }

    /** A column of a member property, or of the names of the level's members where there is none. */
    public ModelColumn(String table, String name, String hierarchy, String level, int depth, DaxType type,
            Optional<String> property) {
        this(table, name, hierarchy, level, depth, type, property,
                property.isPresent() ? ColumnKind.PROPERTY : ColumnKind.NAME, false);
    }

    /** A column of the names of the level's members. */
    public ModelColumn(String table, String name, String hierarchy, String level, int depth, DaxType type) {
        this(table, name, hierarchy, level, depth, type, Optional.empty(), ColumnKind.NAME, false);
    }

    /**
     * Whether a value of the column stands for one member: its name, a part of its key or its unique name; grouping
     * by it groups by the members. A value or a property may be shared by several members.
     */
    public boolean ofTheMember() {
        return kind == ColumnKind.NAME || kind == ColumnKind.KEY || kind == ColumnKind.UNIQUE_NAME
                || kind == ColumnKind.ROW_NUMBER;
    }

    /** @return the members of the column's level in MDX, the calculated ones among them where there are */
    public String members() {
        if (kind == ColumnKind.ROW_NUMBER) {
            // every member of a parent-child hierarchy from its level on is a row
            return "Descendants(" + level + ".Members, " + level + ", SELF_AND_AFTER)";
        }
        return level + (calculated ? ".AllMembers" : ".Members");
    }

    /** @return the column name as DAX writes it, e.g. {@code Store[City]} */
    public String daxName() {
        return table + "[" + name + "]";
    }
}
