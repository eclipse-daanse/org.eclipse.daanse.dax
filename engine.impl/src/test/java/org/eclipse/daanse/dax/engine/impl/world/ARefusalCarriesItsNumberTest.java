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
        return catchThrowableOfType(DaxException.class, () -> dax.ask(MUSEUMS.connection(), query));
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
    void aQueryEndingTooEarlyReachesTheEndOfTheInput() {
        assertThat(refused("EVALUATE ROW(\"x\", 1\n").code()).hasValue(3238920193L);
        assertThat(refused("EVALUATE ROW(\"x\", 1)) x").code()).hasValue(3238920194L);
    }
}
