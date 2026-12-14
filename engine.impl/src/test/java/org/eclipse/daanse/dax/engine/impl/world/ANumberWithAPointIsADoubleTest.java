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

import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.testkit.world.World;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/**
 * A number written with a point or an exponent is a double, one written without them a whole number: the starts of
 * the gliders on the Wasserkuppe.
 */
class ANumberWithAPointIsADoubleTest {

    private static final World GLIDERS = World.of(Olap.catalog("Wasserkuppe").cube("Starts", c -> c
            .dimension("Club", d -> d.hierarchy(h -> h.allMember("All Clubs").level("Club"))).measure("Starts"))
            .build(), store -> store.fact("Starts").at("Club", "Fliegergruppe Fulda").value("Starts", 12).add());

    private final Dax dax = new Dax();

    @AfterAll
    static void close() {
        GLIDERS.close();
    }

    private Object literal(String number) throws Exception {
        return dax.ask(GLIDERS.connection(), "EVALUATE ROW(\"x\", " + number + ")").rows().get(0).get(0);
    }

    @Test
    void anExponentOrAPointMakesADouble() throws Exception {
        assertThat(literal("1E3")).isEqualTo(1000.0);
        assertThat(literal("2.0")).isEqualTo(2.0);
        assertThat(literal("2.5E-1")).isEqualTo(0.25);
        assertThat(literal("1000")).isEqualTo(1000L);
    }
}
