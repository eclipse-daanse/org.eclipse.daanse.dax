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
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.LevelColumns;
import org.eclipse.daanse.olap.metadata.relational.PhysicalColumnDef;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.provider.api.spi.MemberSpec;
import org.eclipse.daanse.olap.testkit.world.World;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/**
 * In the view of member classes, the setting of the world's context, a table reads, beside the name of the member
 * it refers to, what tells that member apart, which its relationship leads to: a Lichtenau lies in Mittelsachsen,
 * another in the district of Ansbach.
 */
class AReferenceReadsWhatIdentifiesTheMemberTest {

    private static final TableDef BAKERIES = new TableDef("bakery", null, TableDef.Kind.TABLE, null);

    private static final World BREAD = World.of(Olap.catalog("Bread").cube("Loaves", c -> c
            .dimension("Bakery", d -> d.hierarchy(h -> h.allMember("All Bakeries")
                    .rows(RelationalSource.Table.of(BAKERIES), column("bakery_id", ValueKind.INTEGER))
                    .level("District", l -> l.columns(LevelColumns.of(column("district", ValueKind.STRING))))
                    .level("Town", l -> l.uniqueMembers().columns(new LevelColumns(
                            List.of(column("town_id", ValueKind.INTEGER)), column("town", ValueKind.STRING), null,
                            List.of(), null)))
                    .level("Bakery", l -> l.uniqueMembers().columns(new LevelColumns(
                            List.of(column("bakery_id", ValueKind.INTEGER)), column("bakery_name", ValueKind.STRING),
                            null, List.of(), null)))))
            .measure("Loaves")).build(), store -> {
                store.members("Bakery").addPath(MemberSpec.of("Mittelsachsen"), MemberSpec.of(1, "Lichtenau"),
                        MemberSpec.of(11, "Bäckerei am Markt"));
                store.members("Bakery").addPath(MemberSpec.of("Ansbach"), MemberSpec.of(2, "Lichtenau"),
                        MemberSpec.of(21, "Backhaus an der Rezat"));
                store.fact("Loaves").at("Bakery", "Mittelsachsen", 1, 11).value("Loaves", 300).add();
                store.fact("Loaves").at("Bakery", "Ansbach", 2, 21).value("Loaves", 120).add();
            }).config("tableView", "Classes");

    private static PhysicalColumnDef column(String name, ValueKind type) {
        return new PhysicalColumnDef(name, BAKERIES, type, null, null, true);
    }

    private final Dax dax = new Dax();

    @AfterAll
    static void close() {
        BREAD.close();
    }

    private static List<Object> numbers(List<Object> row) {
        return row.stream().map(v -> v instanceof Number n ? (Object) n.longValue() : v).toList();
    }

    @Test
    void aBakeryReadsTheNumberOfItsTown() throws Exception {
        Dax.Answer bakeries = dax.ask(BREAD.connection(), "EVALUATE 'Bakery' ORDER BY 'Bakery'[Key0]");
        assertThat(bakeries.columns()).containsExactly("Bakery[Key0]", "Bakery[Bakery]", "Bakery[Town]",
                "Bakery[Town.Key0]");
        assertThat(bakeries.rows()).extracting(AReferenceReadsWhatIdentifiesTheMemberTest::numbers).containsExactly(
                List.of(11L, "Bäckerei am Markt", "Lichtenau", 1L),
                List.of(21L, "Backhaus an der Rezat", "Lichtenau", 2L));
    }

    @Test
    void theTownsOfOneNameAreTwoRowsOfTheirClass() throws Exception {
        assertThat(dax.ask(BREAD.connection(),
                "EVALUATE 'Town' ORDER BY 'Town'[Key0]").rows())
                .extracting(AReferenceReadsWhatIdentifiesTheMemberTest::numbers)
                .containsExactly(List.of(1L, "Lichtenau", "Mittelsachsen"), List.of(2L, "Lichtenau", "Ansbach"));
    }
}
