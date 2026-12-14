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

import java.util.Objects;

import org.eclipse.daanse.dax.engine.api.DaxType;
import org.eclipse.daanse.dax.engine.impl.model.ModelMeasure;

/**
 * A measure, or an expression the cube computes of measures, as a result
 * column.
 *
 * @param name       the column name the query gives, without brackets
 * @param expression a {@link ScalarPlan.MeasureValue}, or an expression of
 *                   measures and constants as {@link Summarize#condition()}
 *                   has
 */
public record NamedMeasure(String name, ScalarPlan expression) {

    public NamedMeasure {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(expression, "expression");
    }

    /** A measure of the model as a result column. */
    public NamedMeasure(String name, ModelMeasure measure) {
        this(name, new ScalarPlan.MeasureValue(measure));
    }

    /**
     * @return the type of the column: a stored measure's, the aggregation's of a
     *         column, or {@link DaxType#VARIANT} for a calculated measure and an
     *         expression of measures, whose values keep their own types: a
     *         quotient a double of all its digits
     */
    public DaxType type() {
        return switch (expression) {
        case ScalarPlan.MeasureValue value when value.measure().stored() -> value.measure().type();
        case ScalarPlan.MeasureValue value -> DaxType.VARIANT;
        case ScalarPlan.ColumnAggregate aggregate -> aggregate.type();
        default -> DaxType.VARIANT;
        };
    }

    /**
     * @return whether the column's values are those of measures, each in its
     *         own type; an aggregation of a column has the aggregation's type
     */
    public boolean ofMeasures() {
        return !(expression instanceof ScalarPlan.ColumnAggregate);
    }
}
