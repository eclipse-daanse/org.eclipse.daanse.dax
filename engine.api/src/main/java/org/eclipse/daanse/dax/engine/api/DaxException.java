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
 *   dbulahov - initial
 */
package org.eclipse.daanse.dax.engine.api;

import java.util.Optional;
import java.util.OptionalLong;

/**
 * Failure of a DAX query. The subclass tells what went wrong, so a caller can
 * map it, e.g. to an XMLA error code.
 */
public abstract sealed class DaxException extends Exception
        permits DaxSyntaxException, DaxSemanticException, DaxExecutionException, DaxCancelledException {

    private static final long serialVersionUID = 1L;

    private final long code;

    private final transient Location location;

    /**
     * Where in the query text a failure is, as Analysis Services places it ({@code Query (1, 23)}).
     *
     * @param line   the line, from 1
     * @param column the column, from 1
     */
    public record Location(int line, int column) {
    }

    protected DaxException(String message) {
        this(message, 0L);
    }

    protected DaxException(String message, Throwable cause) {
        this(message, 0L, null, cause);
    }

    /**
     * @param code the number Analysis Services gives the same failure, e.g. {@code 3241803832}; 0 for none
     */
    protected DaxException(String message, long code) {
        this(message, code, null, null);
    }

    /**
     * @param code     the number Analysis Services gives the same failure; 0 for none
     * @param location where in the query text it is; {@code null} where not known
     */
    protected DaxException(String message, long code, Location location, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.location = location;
    }

    /** @return where in the query text the failure is; empty where not known */
    public Optional<Location> location() {
        return Optional.ofNullable(location);
    }

    /** @return the number Analysis Services gives the same failure, as XMLA's ErrorCode; empty where none is known */
    public OptionalLong code() {
        return code == 0L ? OptionalLong.empty() : OptionalLong.of(code);
    }
}
