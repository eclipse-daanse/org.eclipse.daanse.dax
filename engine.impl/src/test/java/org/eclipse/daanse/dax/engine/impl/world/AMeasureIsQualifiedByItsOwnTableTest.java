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
 * A measure is qualified by the table that holds it, its measure group's; another table has no column of that name,
 * as Analysis Services refuses it. The climbers on the lighthouses of the Baltic coast.
 */
class AMeasureIsQualifiedByItsOwnTableTest {

    private static final World LIGHTHOUSES = World.of(Olap.catalog("Baltic Lighthouses").cube("Climbs", c -> c
            .dimension("Lighthouse", d -> d.hierarchy(h -> h.allMember("All Lighthouses").level("Lighthouse")))
            .measure("Climbers")).build(), store -> {
                store.fact("Climbs").at("Lighthouse", "Kap Arkona").value("Climbers", 310).add();
                store.fact("Climbs").at("Lighthouse", "Warnemünde").value("Climbers", 270).add();
            });

    private final Dax dax = new Dax();

    @AfterAll
    static void close() {
        LIGHTHOUSES.close();
    }

    @Test
    void theTableOfItsGroupHoldsIt() throws Exception {
        assertThat(dax.ask(LIGHTHOUSES.connection(), "EVALUATE ROW(\"c\", 'Climbs'[Climbers])").rows())
                .extracting(row -> ((Number) row.get(0)).longValue()).containsExactly(580L);
    }

    @Test
    void anotherTableHasNoColumnOfItsName() {
        DaxException refusal = catchThrowableOfType(DaxException.class,
                () -> dax.ask(LIGHTHOUSES.connection(), "EVALUATE ROW(\"c\", 'Lighthouse'[Climbers])"));
        assertThat(refusal).as("a refusal of a measure qualified by another table").isNotNull();
        assertThat(refusal.code()).hasValue(3241803780L);
        assertThat(refusal.getMessage()).contains("'Lighthouse'", "Climbers");
    }

    @Test
    void aTableTheModelHasNotIsNoTable() {
        DaxException refusal = catchThrowableOfType(DaxException.class,
                () -> dax.ask(LIGHTHOUSES.connection(), "EVALUATE ROW(\"c\", 'Beacons'[Climbers])"));
        assertThat(refusal).as("a refusal of a table the model has not").isNotNull();
        assertThat(refusal.code()).hasValue(3241803779L);
        assertThat(refusal.getMessage()).contains("Beacons");
    }
}
