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
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.dax.model.api;

import java.util.List;
import java.util.Optional;

import org.eclipse.daanse.dax.model.api.expression.DaxExpression;

/**
 * Example:
 * EVALUATE Sales
 * ORDER BY Sales[OrderDate] DESC
 */
public interface EvaluateStatement {

    /**
     * @return the table expression to evaluate
     */
    DaxExpression tableExpression();

    /**
     * @return the {@code ORDER BY} items, in order; empty when the
     *         statement has no {@code ORDER BY} clause
     */
    List<OrderByItem> orderBy();

    /** @return where the statement starts in the query text; empty where it was not read from one */
    default Optional<Position> position() {
        return Optional.empty();
    }
}
