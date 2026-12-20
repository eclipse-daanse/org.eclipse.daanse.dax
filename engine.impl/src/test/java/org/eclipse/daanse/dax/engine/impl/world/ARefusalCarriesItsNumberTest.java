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
 *   SmartCity Jena - initial
 */
package org.eclipse.daanse.dax.engine.impl.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.util.LinkedHashMap;
import java.util.Map;

import org.eclipse.daanse.dax.engine.api.DaxException;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.testkit.world.World;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/**
 * A query refused carries the number Analysis Services gives the same refusal, so that a client tells the faults
 * apart: the queries of the visitors' counts of the Sorbian museums in Bautzen.
 */
class ARefusalCarriesItsNumberTest {

    private static final World MUSEUMS = World.of(Olap.catalog("Lusatian Museums").cube("Visits", c -> c
            .dimension("Museum", d -> d.hierarchy(h -> h.allMember("All Museums").level("Museum")))
            .measure("Visitors")).build(),
            store -> store.fact("Visits").at("Museum", "Sorbisches Museum").value("Visitors", 140).add());

    private final Dax dax = new Dax();

    @AfterAll
    static void close() {
        MUSEUMS.close();
    }

    private DaxException refused(String query) {
        DaxException refusal = catchThrowableOfType(DaxException.class, () -> dax.ask(MUSEUMS.connection(), query));
        assertThat(refusal).as("a refusal of %s", query).isNotNull();
        return refusal;
    }

    @Test
    void valuesOfTwoTypesAreNotCompared() {
        DaxException refusal = refused("EVALUATE ROW(\"x\", 1 = \"1\")");
        assertThat(refusal.code()).hasValue(3241803941L);
        assertThat(refusal.getMessage()).contains("values of type Integer with values of type Text");
    }

    @Test
    void anUnknownFunctionIsNotResolved() {
        assertThat(refused("EVALUATE ROW(\"x\", NOSUCHFUNCTION(1))").code()).hasValue(3241803821L);
    }

    @Test
    void rowTakesTwoArgumentsAtLeast() {
        DaxException refusal = refused("EVALUATE ROW(\"x\")");
        assertThat(refusal.code()).hasValue(3238658067L);
        assertThat(refusal.getMessage()).contains("minimum argument count for the function is 2");
    }

    @Test
    void evaluateTakesATable() {
        assertThat(refused("EVALUATE 1").code()).hasValue(3241803862L);
        assertThat(refused("EVALUATE 1 + [Visitors]").code()).hasValue(3241803862L);
        assertThat(refused("EVALUATE [Visitors]").code()).hasValue(3241803862L);
    }

    @Test
    void anUnknownTableCannotBeFound() {
        DaxException refusal = refused("EVALUATE VALUES('Galleries'[Museum])");
        assertThat(refusal.code()).hasValue(3241803779L);
        assertThat(refusal.getMessage()).isEqualTo("Cannot find table 'Galleries'.");
    }

    @Test
    void anUnknownColumnCannotBeFoundInItsTable() {
        DaxException refusal = refused("EVALUATE VALUES('Museum'[Founded])");
        assertThat(refusal.code()).hasValue(3241803780L);
        assertThat(refusal.getMessage())
                .isEqualTo("Column 'Founded' in table 'Museum' cannot be found or may not be used in this expression.");
        assertThat(refused("EVALUATE FILTER(VALUES('Museum'[Museum]), 'Museum'[Founded] > 1900)").getMessage())
                .isEqualTo("Column 'Founded' in table 'Museum' cannot be found or may not be used in this expression.");
    }

    @Test
    void anUnknownNameHasNoValueWhereNoRowIsCurrent() {
        DaxException refusal = refused("EVALUATE ROW(\"x\", [Guides])");
        assertThat(refusal.code()).hasValue(3241803820L);
        assertThat(refusal.getMessage()).isEqualTo("The value for 'Guides' cannot be determined. Either 'Guides'"
                + " doesn't exist, or there is no current row for a column named 'Guides'.");
    }

    @Test
    void anUnknownNameIsNoColumnOfTheCurrentRow() {
        for (String query : new String[] {
                "EVALUATE SUMMARIZE('Museum', 'Museum'[Museum], \"x\", [Guides])",
                "EVALUATE FILTER(VALUES('Museum'[Museum]), [Guides] > 1)" }) {
            DaxException refusal = refused(query);
            assertThat(refusal.code()).as(query).hasValue(3241803781L);
            assertThat(refusal.getMessage()).as(query)
                    .isEqualTo("Column 'Guides' cannot be found or may not be used in this expression.");
        }
    }

    @Test
    void aRefusalNamesThePlaceOfWhatItRefuses() {
        Map<String, Integer> columns = new LinkedHashMap<>();
        columns.put("EVALUATE VALUES('Galleries'[Museum])", 17);
        columns.put("EVALUATE VALUES('Museum'[Founded])", 17);
        columns.put("EVALUATE ROW(\"x\", 'Museum'[Visitors])", 19);
        columns.put("EVALUATE ROW(\"x\", [Guides])", 19);
        columns.put("EVALUATE SUMMARIZE('Museum', 'Museum'[Museum], \"x\", [Guides])", 53);
        columns.put("EVALUATE ROW(\"x\", NOSUCHFUNCTION(1))", 19);
        columns.put("EVALUATE ROW(\"x\")", 10);
        columns.put("EVALUATE ROW(\"x\", SUM('Museum'[Museum]))", 23);
        columns.put("EVALUATE 1", 1);
        columns.forEach((query, column) -> assertThat(refused(query).location()).as(query)
                .contains(new DaxException.Location(1, column)));
        assertThat(refused("EVALUATE ROW(\"x\", 1)\nEVALUATE\n    VALUES('Museum'[Founded])").location())
                .contains(new DaxException.Location(3, 12));
    }

    @Test
    void aQueryEndingTooEarlyReachesTheEndOfTheInput() {
        DaxException ended = refused("EVALUATE ROW(\"x\", 1\n");
        assertThat(ended.code()).hasValue(3238920193L);
        assertThat(ended.getMessage()).isEqualTo("Parser: The end of the input was reached.");
        assertThat(ended.location()).as("no place where the input ended").isEmpty();
    }

    @Test
    void aSyntaxErrorNamesItsToken() {
        DaxException wrong = refused("EVALUATE ROW(\"x\", 1)) x");
        assertThat(wrong.code()).hasValue(3238920194L);
        assertThat(wrong.getMessage()).isEqualTo("Parser: The syntax for ')' is incorrect.");
        assertThat(wrong.location()).contains(new DaxException.Location(1, 21));
    }
}
