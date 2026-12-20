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
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.dax.model.api;

/**
 * Where an element of a query starts in its text, as Analysis Services places a failure: {@code Query (1, 17)}.
 *
 * @param line   the line, from 1
 * @param column the column, from 1
 */
public record Position(int line, int column) {
}
