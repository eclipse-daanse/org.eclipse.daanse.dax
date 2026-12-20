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
package org.eclipse.daanse.dax.model.api.expression;

import java.util.Optional;

import org.eclipse.daanse.dax.model.api.Position;

/**
 * Root interface of all DAX expressions.
 * <p>
 * The interface is sealed over the expression kinds produced by the parser
 * </p>
 */
public sealed interface DaxExpression permits Literal, TableConstructor, BooleanExpression, ArithmeticExpression, SignExpression, NotExpression,
        LogicalExpression, StringExpression, Entity, FunctionCall, Identifier, Scalar, Keyword, Parameter,
        VarExpression, VariableReference, TableReference {

    /** @return where the expression starts in the query text; empty where it was not read from one */
    default Optional<Position> position() {
        return Optional.empty();
    }
}
