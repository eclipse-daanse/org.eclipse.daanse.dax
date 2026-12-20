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

import java.util.List;
import java.util.Map;

import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.provider.api.spi.MemberSpec;
import org.eclipse.daanse.olap.testkit.world.World;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/**
 * An aggregate of a column goes over the rows of its table: {@code COUNT} and {@code COUNTA} leave out the BLANK
 * values, {@code DISTINCTCOUNT} counts each number once and BLANK as a value of its own, {@code SUM},
 * {@code AVERAGE}, {@code MIN} and {@code MAX} read only the values there are. The windmills of the Uckermark and
 * the year each was built; two were built in the same year, nobody knows when the mills of Gramzow and Schwaneberg
 * were.
 */
class AnAggregateOfAColumnReadsItsBlankValuesTest {

    private static final World MILLS = World.of(Olap.catalog("Uckermark Mills").cube("Grinding", c -> c
            .dimension("Mill", d -> d.hierarchy(h -> h.allMember("All Mills")
                    .level("Mill", l -> l.property("Built", ValueKind.INTEGER))))
            .measure("Sacks")).build(), store -> {
                store.members("Mill").addPath(MemberSpec.of("Wendemark").properties(Map.of("Built", 1856)));
                store.members("Mill").addPath(MemberSpec.of("Pinnow").properties(Map.of("Built", 1856)));
                store.members("Mill").addPath(MemberSpec.of("Woldegk").properties(Map.of("Built", 1902)));
                store.members("Mill").addPath(MemberSpec.of("Gramzow"));
                store.members("Mill").addPath(MemberSpec.of("Schwaneberg"));
                store.fact("Grinding").at("Mill", "Woldegk").value("Sacks", 40).add();
            });

    private final Dax dax = new Dax();

    @AfterAll
    static void close() {
        MILLS.close();
    }

    private List<Object> row(String values) throws Exception {
        return dax.ask(MILLS.connection(), "EVALUATE ROW(" + values + ")").rows().get(0);
    }

    @Test
    void theCountsLeaveOutBlank() throws Exception {
        assertThat(row("\"rows\", COUNTROWS('Mill'), \"count\", COUNT('Mill'[Mill.Built]), "
                + "\"counta\", COUNTA('Mill'[Mill.Built])"))
                .extracting(value -> ((Number) value).longValue()).containsExactly(5L, 3L, 3L);
    }

    @Test
    void theDistinctCountCountsEachNumberAndBlankOnce() throws Exception {
        assertThat(row("\"distinct\", DISTINCTCOUNT('Mill'[Mill.Built])"))
                .extracting(value -> ((Number) value).longValue()).containsExactly(3L);
    }

    @Test
    void theOtherAggregatesReadTheValuesThereAre() throws Exception {
        assertThat(row("\"sum\", SUM('Mill'[Mill.Built]), \"min\", MIN('Mill'[Mill.Built]), "
                + "\"max\", MAX('Mill'[Mill.Built]), \"average\", AVERAGE('Mill'[Mill.Built])"))
                .extracting(value -> ((Number) value).doubleValue()).containsExactly(5614.0, 1856.0, 1902.0,
                        5614.0 / 3);
    }
}
