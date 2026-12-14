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

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.eclipse.daanse.dax.engine.api.DaxType;

/**
 * An MDX query computing a table, and where each column of the table is found
 * in its result.
 *
 * @param text    the MDX text
 * @param sources one source per table column, in column order
 * @param rows    whether the query has a rows axis; without, the result is at
 *                most one row
 */
public record MdxQuery(String text, List<ValueSource> sources, boolean rows) {

    public MdxQuery {
        Objects.requireNonNull(text, "text");
        sources = List.copyOf(sources);
    }

    /** Between the values a cell joins, a character no name or value of a member is expected to hold. */
    public static final String VALUES_SEPARATOR = "\u241e";

    /** In front of each value a cell joins that is not BLANK, which is joined as the empty text. */
    public static final String VALUE_MARK = "=";

    /** Where the value of a table column is found in the result. */
    public sealed interface ValueSource {

        /**
         * The name of the ancestor, at the given depth, of a member of the
         * rows axis.
         *
         * @param member the index of the member in a position of the rows axis
         * @param depth  the depth of the ancestor's level
         */
        record MemberName(int member, int depth) implements ValueSource {
        }

        /**
         * The value of a property of the ancestor, at the given depth, of a
         * member of the rows axis.
         *
         * @param member   the index of the member in a position of the rows axis
         * @param depth    the depth of the ancestor's level
         * @param property the name of the property
         * @param type     the type of the column the value is of
         */
        record MemberProperty(int member, int depth, String property, DaxType type) implements ValueSource {
        }

        /**
         * The value of a column for the calculated member of the rows axis
         * computing its group.
         *
         * @param member the index of the member in a position of the rows axis
         * @param values the value of each group, by the name of its member;
         *               {@code null} for BLANK
         */
        record GroupValue(int member, Map<String, Object> values) implements ValueSource {

            public GroupValue {
                values = Collections.unmodifiableMap(new HashMap<>(values));
            }
        }

        /**
         * The count of the distinct values a cell joins, {@link MdxQuery#VALUES_SEPARATOR} between them; an empty
         * cell is BLANK.
         *
         * @param column the index of the position of the columns axis
         */
        record DistinctValues(int column) implements ValueSource {
        }

        /**
         * The value of a cell.
         *
         * @param column the index of the position of the columns axis
         * @param type   the type the value is given in, as a count is whole; empty for the cube's
         */
        record CellValue(int column, Optional<DaxType> type) implements ValueSource {

            /** A value of a cell as the cube gives it. */
            public CellValue(int column) {
                this(column, Optional.empty());
            }
        }
    }
}
