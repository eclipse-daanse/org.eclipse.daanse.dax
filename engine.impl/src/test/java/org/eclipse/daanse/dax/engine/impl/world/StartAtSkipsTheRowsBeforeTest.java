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

import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.provider.memory.MemoryStore;
import org.eclipse.daanse.olap.testkit.world.World;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/**
 * {@code START AT} leaves out the sorted rows before the first that reaches its values, in the direction of each key:
 * the bottles of the wine towns on the Saxon wine route.
 */
class StartAtSkipsTheRowsBeforeTest {

    private static final World WINE = World.of(Olap.catalog("Saxon Wine Route").cube("Wine", c -> c
            .dimension("Town", d -> d.hierarchy(h -> h.allMember("All Towns").level("Town"))).measure("Bottles"))
            .build(), store -> {
                bottle(store, "Diesbar-Seußlitz", 300);
                bottle(store, "Meißen", 900);
                bottle(store, "Pillnitz", 300);
                bottle(store, "Radebeul", 700);
            });

    private static void bottle(MemoryStore store, String town, int bottles) {
        store.fact("Wine").at("Town", town).value("Bottles", bottles).add();
    }

    private final Dax dax = new Dax();

    @AfterAll
    static void close() {
        WINE.close();
    }

    private List<Object> towns(String orderBy) throws Exception {
        return dax.ask(WINE.connection(), "EVALUATE ADDCOLUMNS(VALUES('Town'[Town]), \"B\", [Bottles]) ORDER BY "
                + orderBy).rows().stream().map(row -> row.get(0)).toList();
    }

    @Test
    void theRowsBeforeTheValueAreLeftOut() throws Exception {
        assertThat(towns("'Town'[Town] START AT \"P\"")).containsExactly("Pillnitz", "Radebeul");
        assertThat(towns("'Town'[Town] DESC START AT \"P\"")).containsExactly("Meißen", "Diesbar-Seußlitz");
        assertThat(towns("'Town'[Town] START AT \"Pillnitz\"")).containsExactly("Pillnitz", "Radebeul");
    }

    @Test
    void theValuesNameTheFirstKeys() throws Exception {
        assertThat(towns("[B] DESC, 'Town'[Town] START AT 700")).containsExactly("Radebeul", "Diesbar-Seußlitz",
                "Pillnitz");
        assertThat(towns("[B], 'Town'[Town] START AT 300, \"E\"")).containsExactly("Pillnitz", "Radebeul", "Meißen");
    }
}
