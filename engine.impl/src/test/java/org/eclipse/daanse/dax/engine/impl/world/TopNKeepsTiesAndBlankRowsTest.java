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
import org.eclipse.daanse.olap.provider.api.spi.MemberSpec;
import org.eclipse.daanse.olap.provider.memory.MemoryStore;
import org.eclipse.daanse.olap.testkit.world.World;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/**
 * {@code TOPN} as DAX defines it: the rows tied with the last one are kept, BLANK is the lowest value and its rows are
 * kept where they reach the count, a constant orders nothing, and inside {@code GENERATE} the first rows are those of
 * each outer row. The boats rented on the lakes of Mecklenburg; Kölpinsee and Plauer See rent as many, nobody rents
 * on Tollensesee and Goldberger See yet, in winter only on Müritz and Plauer See.
 */
class TopNKeepsTiesAndBlankRowsTest {

    private static final String SEENPLATTE = "Mecklenburgische Seenplatte";
    private static final String PARCHIM = "Ludwigslust-Parchim";

    private static final World LAKES = World.of(Olap.catalog("Mecklenburg Lakes").cube("Rentals", c -> c
            .dimension("Lake", d -> d.hierarchy(h -> h.allMember("All Lakes").level("District").level("Lake")))
            .dimension("Season", d -> d.hierarchy(h -> h.allMember("All Seasons").level("Season")))
            .measure("Boats")).build(), store -> {
                store.members("Lake").addPath(MemberSpec.of(SEENPLATTE), MemberSpec.of("Tollensesee"));
                store.members("Lake").addPath(MemberSpec.of(PARCHIM), MemberSpec.of("Goldberger See"));
                rent(store, SEENPLATTE, "Müritz", "Summer", 700);
                rent(store, SEENPLATTE, "Müritz", "Winter", 200);
                rent(store, SEENPLATTE, "Kölpinsee", "Summer", 600);
                rent(store, SEENPLATTE, "Fleesensee", "Summer", 300);
                rent(store, PARCHIM, "Plauer See", "Summer", 500);
                rent(store, PARCHIM, "Plauer See", "Winter", 100);
                rent(store, PARCHIM, "Schweriner See", "Summer", 450);
            });

    private static void rent(MemoryStore store, String district, String lake,
            String season, int boats) {
        store.fact("Rentals").at("Lake", district, lake).at("Season", season).value("Boats", boats).add();
    }

    private final Dax dax = new Dax();

    @AfterAll
    static void close() {
        LAKES.close();
    }

    private List<Object> lakes(String topN) throws Exception {
        return dax.ask(LAKES.connection(), "EVALUATE " + topN + " ORDER BY 'Lake'[Lake]").rows().stream()
                .map(row -> row.get(0)).toList();
    }

    @Test
    void theRowsTiedWithTheLastAreKept() throws Exception {
        assertThat(lakes("TOPN(2, VALUES('Lake'[Lake]), [Boats])")).containsExactly("Kölpinsee", "Müritz",
                "Plauer See");
        assertThat(lakes("TOPN(1, VALUES('Lake'[Lake]), [Boats], DESC)")).containsExactly("Müritz");
    }

    @Test
    void blankIsLowestAndItsRowsAreKeptWhereTheyReachTheCount() throws Exception {
        assertThat(lakes("TOPN(5, VALUES('Lake'[Lake]), [Boats])")).containsExactly("Fleesensee", "Kölpinsee",
                "Müritz", "Plauer See", "Schweriner See");
        assertThat(lakes("TOPN(6, VALUES('Lake'[Lake]), [Boats])")).containsExactly("Fleesensee", "Goldberger See",
                "Kölpinsee", "Müritz", "Plauer See", "Schweriner See", "Tollensesee");
        assertThat(lakes("TOPN(1, VALUES('Lake'[Lake]), [Boats], ASC)")).containsExactly("Goldberger See",
                "Tollensesee");
        assertThat(lakes("TOPN(3, VALUES('Lake'[Lake]), [Boats], 1)")).containsExactly("Fleesensee",
                "Goldberger See", "Tollensesee");
    }

    @Test
    void aConstantOrdersNothingAndNoRowIsNone() throws Exception {
        assertThat(lakes("TOPN(2, VALUES('Lake'[Lake]), 1)")).hasSize(7);
        assertThat(lakes("TOPN(0, VALUES('Lake'[Lake]), [Boats])")).isEmpty();
    }

    @Test
    void anExpressionOrdersToo() throws Exception {
        assertThat(lakes("TOPN(1, VALUES('Lake'[Lake]), [Boats] > 500)")).containsExactly("Kölpinsee", "Müritz",
                "Plauer See");
        assertThat(lakes("TOPN(1, VALUES('Lake'[Lake]), 'Lake'[Lake] IN {\"Fleesensee\", \"Müritz\"})"))
                .containsExactly("Fleesensee", "Müritz");
        assertThat(lakes("TOPN(2, VALUES('Lake'[Lake]), [Boats], DESC, 'Lake'[Lake], ASC)"))
                .containsExactly("Kölpinsee", "Müritz");
    }

    @Test
    void insideGenerateTheFirstRowsAreThoseOfEachOuterRow() throws Exception {
        assertThat(dax.ask(LAKES.connection(), """
                EVALUATE GENERATE(VALUES('Lake'[District]), TOPN(2, VALUES('Lake'[Lake]), [Boats]))
                ORDER BY 'Lake'[District], 'Lake'[Lake]
                """).rows()).containsExactly(List.of(PARCHIM, "Plauer See"), List.of(PARCHIM, "Schweriner See"),
                        List.of(SEENPLATTE, "Kölpinsee"), List.of(SEENPLATTE, "Müritz"));
        // the lakes of the other district are BLANK in the outer row's filter, tied with its own BLANK ones
        assertThat(dax.ask(LAKES.connection(), """
                EVALUATE GENERATE(VALUES('Lake'[District]), TOPN(1, VALUES('Lake'[Lake]), [Boats], ASC))
                ORDER BY 'Lake'[District], 'Lake'[Lake]
                """).rows()).containsExactly(List.of(PARCHIM, "Fleesensee"), List.of(PARCHIM, "Goldberger See"),
                        List.of(PARCHIM, "Kölpinsee"), List.of(PARCHIM, "Müritz"), List.of(PARCHIM, "Tollensesee"),
                        List.of(SEENPLATTE, "Goldberger See"), List.of(SEENPLATTE, "Plauer See"),
                        List.of(SEENPLATTE, "Schweriner See"), List.of(SEENPLATTE, "Tollensesee"));
        assertThat(dax.ask(LAKES.connection(), """
                EVALUATE GENERATE(VALUES('Lake'[District]), TOPN(4, VALUES('Lake'[Lake]), [Boats]))
                ORDER BY 'Lake'[District], 'Lake'[Lake]
                """).rows()).hasSize(14);
    }

    @Test
    void insideGenerateOverAnotherDimensionTheTiesAndBlankRowsOfEachOuterRowAreKept() throws Exception {
        assertThat(dax.ask(LAKES.connection(), """
                EVALUATE GENERATE(VALUES('Season'[Season]), TOPN(3, VALUES('Lake'[Lake]), [Boats]))
                ORDER BY 'Season'[Season], 'Lake'[Lake]
                """).rows()).containsExactly(List.of("Summer", "Kölpinsee"), List.of("Summer", "Müritz"),
                        List.of("Summer", "Plauer See"), List.of("Winter", "Fleesensee"),
                        List.of("Winter", "Goldberger See"), List.of("Winter", "Kölpinsee"),
                        List.of("Winter", "Müritz"), List.of("Winter", "Plauer See"),
                        List.of("Winter", "Schweriner See"), List.of("Winter", "Tollensesee"));
        assertThat(dax.ask(LAKES.connection(), """
                EVALUATE GENERATE(VALUES('Season'[Season]), TOPN(6, VALUES('Lake'[Lake]), [Boats], ASC))
                ORDER BY 'Season'[Season], 'Lake'[Lake]
                """).rows()).containsExactly(List.of("Summer", "Fleesensee"), List.of("Summer", "Goldberger See"),
                        List.of("Summer", "Kölpinsee"), List.of("Summer", "Plauer See"),
                        List.of("Summer", "Schweriner See"), List.of("Summer", "Tollensesee"),
                        List.of("Winter", "Fleesensee"), List.of("Winter", "Goldberger See"),
                        List.of("Winter", "Kölpinsee"), List.of("Winter", "Plauer See"),
                        List.of("Winter", "Schweriner See"), List.of("Winter", "Tollensesee"));
    }

    @Test
    void asAFilterTheFirstRowsKeepTheirTies() throws Exception {
        assertThat(dax.ask(LAKES.connection(), """
                EVALUATE SUMMARIZECOLUMNS('Lake'[District], TOPN(2, VALUES('Lake'[Lake]), [Boats]), "boats", [Boats])
                ORDER BY 'Lake'[District]
                """).rows()).extracting(row -> List.of(row.get(0), ((Number) row.get(1)).longValue()))
                .containsExactly(List.of(PARCHIM, 600L), List.of(SEENPLATTE, 1500L));
    }
}
