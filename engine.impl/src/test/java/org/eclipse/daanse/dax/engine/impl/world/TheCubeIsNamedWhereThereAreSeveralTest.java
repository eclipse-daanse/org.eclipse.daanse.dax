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
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.Map;

import org.eclipse.daanse.dax.engine.api.DaxSemanticException;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.testkit.world.World;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/**
 * A DAX query asks the catalog's one cube without being told; of several, the one the Cube property names, as no
 * rule chooses one: the lakes of Lusatia, where people bathe and sail.
 */
class TheCubeIsNamedWhereThereAreSeveralTest {

    private static final World BATHING = World.of(Olap.catalog("Lusatian Bathing").cube("Bathing", c -> c
            .dimension("Lake", d -> d.hierarchy(h -> h.allMember("All Lakes").level("Lake"))).measure("Swimmers"))
            .build(), store -> store.fact("Bathing").at("Lake", "Senftenberger See").value("Swimmers", 900).add());

    private static final World LAKES = World.of(Olap.catalog("Lusatian Lakes")
            .cube("Bathing", c -> c.dimension("Lake", d -> d.hierarchy(h -> h.allMember("All Lakes").level("Lake")))
                    .measure("Swimmers"))
            .cube("Sailing", c -> c.dimension("Lake", d -> d.hierarchy(h -> h.allMember("All Lakes").level("Lake")))
                    .measure("Boats"))
            .build(), store -> {
                store.fact("Bathing").at("Lake", "Partwitzer See").value("Swimmers", 400).add();
                store.fact("Sailing").at("Lake", "Partwitzer See").value("Boats", 35).add();
            });

    private final Dax dax = new Dax();

    @AfterAll
    static void close() {
        BATHING.close();
        LAKES.close();
    }

    @Test
    void theOneCubeIsAskedUntold() throws Exception {
        assertThat(dax.ask(BATHING.connection(), "EVALUATE ROW(\"swimmers\", [Swimmers])").rows()).hasSize(1);
    }

    @Test
    void ofSeveralTheCubePropertyNamesIt() throws Exception {
        assertThat(dax.ask(LAKES.connection(), Map.of("Cube", "Sailing"), "EVALUATE ROW(\"boats\", [Boats])").rows())
                .extracting(r -> ((Number) r.getFirst()).longValue()).containsExactly(35L);
        assertThatExceptionOfType(DaxSemanticException.class)
                .isThrownBy(() -> dax.ask(LAKES.connection(), "EVALUATE ROW(\"boats\", [Boats])"))
                .withMessageContainingAll("Cube property", "'Bathing'", "'Sailing'");
    }
}
