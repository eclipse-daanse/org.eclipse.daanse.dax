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
import static org.junit.jupiter.api.Assertions.assertTimeout;

import java.time.Duration;
import java.util.List;

import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.testkit.world.World;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The first rows {@code TOPN} keeps as a filter table are chosen with sets computed once for the query, so that the
 * cost grows with the rows: the 8000 parcels of the fields around Kyritz, rye on the even ones, oats on the odd ones.
 * Each harvest weighs 0 to 999 tonnes, eight parcels each; the heaviest eight are tied. With the last value computed
 * again for each parcel, the heaviest took 20 seconds, the lightest 42; with the sets, less than one.
 */
class TopNStaysLinearOverManyRowsTest {

    private static final int PARCELS = 8000;

    private static final World KYRITZ = World.of(Olap.catalog("Kyritz Fields").cube("Harvest", c -> c
            .dimension("Parcel", d -> d.hierarchy(h -> h.allMember("All Parcels").level("Parcel")))
            .dimension("Crop", d -> d.hierarchy(h -> h.allMember("All Crops").level("Crop")))
            .measure("Tonnes")).build(), store -> {
                for (int i = 0; i < PARCELS; i++) {
                    store.fact("Harvest").at("Parcel", String.format("Flur %04d", i))
                            .at("Crop", i % 2 == 0 ? "Rye" : "Oats").value("Tonnes", (i * 7919) % 1000).add();
                }
            });

    private static final Dax DAX = new Dax();

    @BeforeAll
    static void readTheHarvestOfEachParcel() throws Exception {
        // the cells of all parcels read once, as the query that comes first reads them
        DAX.ask(KYRITZ.connection(), "EVALUATE SUMMARIZECOLUMNS('Parcel'[Parcel], \"tonnes\", [Tonnes])");
    }

    @AfterAll
    static void close() {
        KYRITZ.close();
    }

    private static List<List<Object>> ask(String dax) {
        return assertTimeout(Duration.ofSeconds(10), () -> DAX.ask(KYRITZ.connection(), dax).rows(),
                "comparing each parcel with its own last value grows with their square");
    }

    @Test
    void theHeaviestParcelsFilterTheHarvestOfEachCrop() {
        assertThat(ask("""
                EVALUATE SUMMARIZECOLUMNS('Crop'[Crop], TOPN(5, VALUES('Parcel'[Parcel]), [Tonnes]), "tonnes", [Tonnes])
                """)).extracting(row -> List.of(row.get(0), ((Number) row.get(1)).longValue()))
                .as("eight tied parcels of 999 tonnes, all odd").containsExactly(List.of("Oats", 7992L));
    }

    @Test
    void theLightestParcelsToo() {
        assertThat(ask("""
                EVALUATE CALCULATETABLE(SUMMARIZECOLUMNS('Crop'[Crop], "tonnes", [Tonnes]),
                    TOPN(9, VALUES('Parcel'[Parcel]), [Tonnes], ASC))
                ORDER BY 'Crop'[Crop]
                """)).extracting(row -> List.of(row.get(0), ((Number) row.get(1)).longValue()))
                .as("eight even parcels of no tonne, eight odd ones of one tied with the ninth")
                .containsExactly(List.of("Oats", 8L), List.of("Rye", 0L));
    }
}
