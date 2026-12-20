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
package org.eclipse.daanse.dax.parser.ccc;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.dax.model.api.EvaluateStatement;
import org.eclipse.daanse.dax.model.api.Position;
import org.eclipse.daanse.dax.model.api.expression.FunctionCall;
import org.eclipse.daanse.dax.parser.api.DaxParserException;
import org.junit.jupiter.api.Test;

/** A statement and each expression of it tell where they start in the query text, line and column from 1. */
class AnElementKnowsWhereItStartsTest {

    @Test
    void theStatementAndItsExpressionsStartWhereTheTextHasThem() throws DaxParserException {
        EvaluateStatement evaluate = new DaxParserWrapper("EVALUATE\n  ROW(\"x\", 'Shop'[Name])").parseDaxStatement()
                .evaluateStatements().get(0);
        FunctionCall row = (FunctionCall) evaluate.tableExpression();

        assertThat(evaluate.position()).contains(new Position(1, 1));
        assertThat(row.position()).contains(new Position(2, 3));
        assertThat(row.arguments().get(0).position()).as("a literal, a token").contains(new Position(2, 7));
        assertThat(row.arguments().get(1).position()).contains(new Position(2, 12));
    }
}
