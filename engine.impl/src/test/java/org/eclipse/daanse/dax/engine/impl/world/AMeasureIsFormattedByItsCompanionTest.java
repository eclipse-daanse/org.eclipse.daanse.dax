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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.eclipse.daanse.dax.engine.api.DaxSemanticException;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.testkit.world.World;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/**
 * A measure with a format has a hidden companion {@code [<Measure>.FormatString]} a client reads the format from, as
 * the CSDL names it: the cucumbers of the Spreewald, weighed in tonnes and counted in crates.
 */
class AMeasureIsFormattedByItsCompanionTest {

    private static final World HARVEST = World.of(Olap.catalog("Spreewald").cube("Harvest", c -> c
            .dimension("Village", d -> d.hierarchy(h -> h.level("Village")))
            .measure("Tonnes", m -> m.formatString("#,0.0")).measure("Crates")).build(), store -> store
                    .fact("Harvest").at("Village", "Lehde").value("Tonnes", 12).value("Crates", 400).add());

    private final Dax dax = new Dax();

    @AfterAll
    static void close() {
        HARVEST.close();
    }

    @Test
    void theCompanionGivesTheFormat() throws Exception {
        assertThat(dax.ask(HARVEST.connection(), "EVALUATE ROW(\"format\", [Tonnes.FormatString])").rows())
                .containsExactly(List.of("#,0.0"));
        assertThat(dax.ask(HARVEST.connection(), "EVALUATE ROW(\"format\", 'Harvest'[Tonnes.FormatString])").rows())
                .containsExactly(List.of("#,0.0"));
    }

    @Test
    void aMeasureWithoutAFormatHasNoCompanion() {
        assertThatThrownBy(() -> dax.ask(HARVEST.connection(), "EVALUATE ROW(\"format\", [Crates.FormatString])"))
                .isInstanceOf(DaxSemanticException.class).hasMessageContaining("Crates.FormatString");
    }
}
