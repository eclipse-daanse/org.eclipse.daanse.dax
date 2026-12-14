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

import java.math.BigDecimal;
import java.util.List;

import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.AggregatorDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.provider.memory.MemoryStore;
import org.eclipse.daanse.olap.testkit.world.World;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/**
 * The cell of a stored measure has the type of the measure's kind, as Analysis Services answers it: a count, a
 * distinct count and a sum of whole numbers are whole, an average a double, whatever type the source sums them in.
 * The bicycles rented in Leipzig, their trips and minutes kept as decimals.
 */
class AMeasureCellHasTheTypeOfItsKindTest {

    private static final World BIKES = World.of(Olap.catalog("Leipzig Bikes").cube("Rentals", c -> c
            .dimension("Station", d -> d.hierarchy(h -> h.allMember("All Stations").level("Station")))
            .measure("Trips", m -> m.kind(ValueKind.INTEGER))
            .measure("Rentals", m -> m.aggregator(AggregatorDef.Standard.COUNT))
            .measure("Riders", m -> m.aggregator(AggregatorDef.Standard.DISTINCT_COUNT))
            .measure("Minutes", m -> m.aggregator(AggregatorDef.Standard.AVG).kind(ValueKind.INTEGER)))
            .build(), store -> {
                rent(store, "Hauptbahnhof", 3, "R1", 20);
                rent(store, "Augustusplatz", 2, "R2", 15);
            });

    private static void rent(MemoryStore store, String station, int trips,
            String rider, int minutes) {
        store.fact("Rentals").at("Station", station).value("Trips", new BigDecimal(trips)).value("Rentals", 1)
                .value("Riders", rider).value("Minutes", new BigDecimal(minutes)).add();
    }

    private final Dax dax = new Dax();

    @AfterAll
    static void close() {
        BIKES.close();
    }

    @Test
    void eachCellHasTheTypeOfItsMeasure() throws Exception {
        List<Object> row = dax.ask(BIKES.connection(), "EVALUATE ROW(\"t\", [Trips], \"r\", [Rentals], \"d\", [Riders],"
                + " \"m\", [Minutes])").rows().get(0);
        assertThat(row.get(0)).isEqualTo(5L);
        assertThat(row.get(1)).isEqualTo(2L);
        assertThat(row.get(2)).isEqualTo(2L);
        assertThat(row.get(3)).isEqualTo(17.5);
    }
}
