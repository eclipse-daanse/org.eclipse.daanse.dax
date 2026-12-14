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
 * A filter of {@code CALCULATE} on a numeric key column takes a number as the key it compares: the windmills of
 * Ostfriesland, their district by its number.
 */
class AKeyFilterTakesANumberTest {

    private static final TableDef MILLS = new TableDef("mill", null, TableDef.Kind.TABLE, null);

    private static final World WINDMILLS = World.of(Olap.catalog("Windmills").cube("Flour", c -> c
            .dimension("Mill", d -> d.hierarchy(h -> h.allMember("All Mills")
                    .rows(RelationalSource.Table.of(MILLS), column("mill", ValueKind.STRING))
                    .level("District", l -> l.uniqueMembers().columns(new LevelColumns(
                            List.of(column("district_id", ValueKind.INTEGER)), column("district", ValueKind.STRING),
                            null, List.of(), null)))
                    .level("Mill", l -> l.columns(LevelColumns.of(column("mill", ValueKind.STRING))))))
            .measure("Sacks")).build(), store -> {
                store.members("Mill").addPath(MemberSpec.of(1, "Aurich"), MemberSpec.of("Stiftsmühle"));
                store.members("Mill").addPath(MemberSpec.of(2, "Leer"), MemberSpec.of("Mühle Hesel"));
                store.fact("Flour").at("Mill", 1, "Stiftsmühle").value("Sacks", 40).add();
                store.fact("Flour").at("Mill", 2, "Mühle Hesel").value("Sacks", 25).add();
            });

    private static PhysicalColumnDef column(String name, ValueKind type) {
        return new PhysicalColumnDef(name, MILLS, type, null, null, true);
    }

    private final Dax dax = new Dax();

    @AfterAll
    static void close() {
        WINDMILLS.close();
    }

    private long sacks(String filter) throws Exception {
        return ((Number) dax.ask(WINDMILLS.connection(), "EVALUATE ROW(\"s\", CALCULATE([Sacks], " + filter + "))")
                .rows().get(0).get(0)).longValue();
    }

    @Test
    void theKeyIsANumber() throws Exception {
        assertThat(sacks("'Mill'[District.Key0] = 1")).isEqualTo(40L);
        assertThat(sacks("'Mill'[District.Key0] = 2")).isEqualTo(25L);
        assertThat(sacks("'Mill'[District] = \"Leer\"")).isEqualTo(25L);
    }
}
