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
package org.eclipse.daanse.dax.engine.impl.plan;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import org.eclipse.daanse.dax.engine.api.DaxExecutionException;
import org.eclipse.daanse.dax.engine.api.DaxType;
import org.eclipse.daanse.olap.util.format.Format;

/**
 * DAX's operators and scalar functions on values, BLANK being {@code null}. Adding and subtracting take BLANK as zero,
 * unless both are BLANK; multiplying gives BLANK with a BLANK factor; dividing BLANK gives BLANK, dividing by BLANK
 * or zero infinity, or NaN of zero; text joined with {@code &} takes BLANK as the empty text, unless both are BLANK.
 * Whole numbers stay whole while they fit, a fixed decimal stays fixed, else a number is a double.
 */
final class DaxScalars {

    private static final DateTimeFormatter TEXT_OF_DATE = DateTimeFormatter.ofPattern("M/d/yyyy h:mm:ss a",
            Locale.US);

    private DaxScalars() {
    }

    static Object add(Object a, Object b) throws DaxExecutionException {
        if (a == null && b == null) {
            return null;
        }
        Number x = number(a, "+");
        Number y = number(b, "+");
        if (x instanceof Long l && y instanceof Long m) {
            try {
                return Math.addExact(l, m);
            } catch (ArithmeticException overflow) {
                return l.doubleValue() + m.doubleValue();
            }
        }
        if (x instanceof Double || y instanceof Double) {
            return x.doubleValue() + y.doubleValue();
        }
        return decimal(x).add(decimal(y));
    }

    static Object subtract(Object a, Object b) throws DaxExecutionException {
        if (a == null && b == null) {
            return null;
        }
        return add(a == null ? 0L : a, negate(number(b, "-")));
    }

    static Object multiply(Object a, Object b) throws DaxExecutionException {
        if (a == null || b == null) {
            return null;
        }
        Number x = number(a, "*");
        Number y = number(b, "*");
        if (x instanceof Long l && y instanceof Long m) {
            try {
                return Math.multiplyExact(l, m);
            } catch (ArithmeticException overflow) {
                return l.doubleValue() * m.doubleValue();
            }
        }
        if (x instanceof Double || y instanceof Double) {
            return x.doubleValue() * y.doubleValue();
        }
        return decimal(x).multiply(decimal(y));
    }

    /** {@code /}: a double; by zero or BLANK infinity of the dividend's sign, NaN of zero. */
    static Object divide(Object a, Object b) throws DaxExecutionException {
        if (a == null) {
            return null;
        }
        double x = number(a, "/").doubleValue();
        double y = b == null ? 0 : number(b, "/").doubleValue();
        return x / y;
    }

    /** {@code DIVIDE(a, b[, alternate])}: the alternate, BLANK unless given, where b is zero or BLANK. */
    static Object divide(Object a, Object b, Object alternate) throws DaxExecutionException {
        if (b == null || number(b, "DIVIDE").doubleValue() == 0) {
            return alternate;
        }
        return a == null ? null : number(a, "DIVIDE").doubleValue() / number(b, "DIVIDE").doubleValue();
    }

    /** {@code ^}: a double; BLANK as zero, unless both are BLANK. */
    static Object power(Object a, Object b) throws DaxExecutionException {
        if (a == null && b == null) {
            return null;
        }
        return Math.pow(number(a, "^").doubleValue(), number(b, "^").doubleValue());
    }

    static Object negate(Object a) throws DaxExecutionException {
        if (a == null) {
            return null;
        }
        return switch (number(a, "-")) {
        case Long l when l != Long.MIN_VALUE -> -l;
        case Double d -> -d;
        case Number n -> decimal(n).negate();
        };
    }

    /** {@code &}: the values as text joined; BLANK if both are BLANK. */
    static Object concatenate(Object a, Object b) {
        if (a == null && b == null) {
            return null;
        }
        return text(a) + text(b);
    }

    static Object abs(Object a) throws DaxExecutionException {
        if (a == null) {
            return null;
        }
        Number x = number(a, "ABS");
        return switch (x) {
        case Long l when l != Long.MIN_VALUE -> Math.abs(l);
        case Double d -> Math.abs(d);
        default -> decimal(x).abs();
        };
    }

    /** {@code ROUND(value, digits)}: half away from zero; negative digits round left of the point. */
    static Object round(Object a, Object digits) throws DaxExecutionException {
        if (a == null) {
            return null;
        }
        Number x = number(a, "ROUND");
        int places = digits == null ? 0 : number(digits, "ROUND").intValue();
        if (x instanceof Double d && !Double.isFinite(d)) {
            return d;
        }
        return decimal(x).setScale(places, RoundingMode.HALF_UP).doubleValue();
    }

    /** {@code INT}: down to the next whole number. */
    static Object integer(Object a) throws DaxExecutionException {
        if (a == null) {
            return null;
        }
        Number x = number(a, "INT");
        if (x instanceof Long l) {
            return l;
        }
        BigInteger whole = decimal(x).setScale(0, RoundingMode.FLOOR).toBigInteger();
        if (whole.bitLength() >= 64) {
            throw new DaxExecutionException("INT of " + x + " is no whole number of 64 bits");
        }
        return whole.longValue();
    }

    /** {@code DATE(year, month, day)}: months and days beyond their range carry over; a year below 1900 adds 1900. */
    static Object date(Object year, Object month, Object day) throws DaxExecutionException {
        long y = whole(year, "DATE");
        long m = whole(month, "DATE");
        long d = whole(day, "DATE");
        if (y < 1900) {
            y += 1900;
        }
        if (y < 1900 || y > 9999) {
            throw new DaxExecutionException("DATE: the year " + y + " is not within 1900 and 9999");
        }
        return LocalDate.of((int) y, 1, 1).plusMonths(m - 1).plusDays(d - 1).atStartOfDay();
    }

    /** {@code VALUE(text)}: the number the text writes. */
    static Object value(Object a) throws DaxExecutionException {
        return switch (a) {
        case null -> null;
        case Number number -> number;
        case String text -> {
            try {
                BigDecimal parsed = new BigDecimal(text.strip());
                yield parsed.doubleValue();
            } catch (NumberFormatException notANumber) {
                throw new DaxExecutionException("VALUE cannot convert the text '" + text + "' to a number",
                        notANumber);
            }
        }
        default -> throw new DaxExecutionException("VALUE cannot convert the value '" + a + "' of type "
                + DaxType.of(a) + " to a number");
        };
    }

    /** {@code FORMAT(value, format)}: as a measure's format string formats it; BLANK is the empty text. */
    static Object format(Object a, Object format, Locale locale) throws DaxExecutionException {
        if (a == null) {
            return "";
        }
        if (!(format instanceof String pattern)) {
            throw new DaxExecutionException("FORMAT takes a format string");
        }
        Object value = a instanceof LocalDateTime dateTime ? Date
                .from(dateTime.atZone(ZoneId.systemDefault()).toInstant()) : a;
        return Format.get(pattern, locale).format(value);
    }

    /** @return DAX's text of a value: whole numbers without a point, TRUE and FALSE, dates in US form */
    static String text(Object value) {
        return switch (value) {
        case null -> "";
        case Double d when Double.isInfinite(d) -> d > 0 ? "Infinity" : "-Infinity";
        case Double d when d == Math.rint(d) && Math.abs(d) < 1e15 -> Long.toString(d.longValue());
        case Double d -> BigDecimal.valueOf(d).round(MathContext.DECIMAL64).stripTrailingZeros().toPlainString();
        case BigDecimal d -> d.stripTrailingZeros().toPlainString();
        case Boolean b -> b ? "TRUE" : "FALSE";
        case LocalDateTime dateTime -> dateTime.format(TEXT_OF_DATE);
        default -> value.toString();
        };
    }

    /**
     * @return the value as a number: BLANK as zero where the other operand is not BLANK, TRUE/FALSE as 1/0, a text
     *         that writes a number as that number
     */
    static Number number(Object value, String operator) throws DaxExecutionException {
        return switch (value) {
        // where the other operand is not BLANK
        case null -> 0L;
        case Number number -> number;
        case Boolean bool -> bool ? 1L : 0L;
        case String text -> {
            try {
                BigDecimal parsed = new BigDecimal(text.strip());
                yield parsed.scale() <= 0 && parsed.toBigInteger().bitLength() < 64 ? (Number) parsed.longValueExact()
                        : (Number) parsed.doubleValue();
            } catch (NumberFormatException | ArithmeticException notANumber) {
                throw new DaxExecutionException(operator + " cannot convert the value '" + text
                        + "' of type STRING to a number", notANumber);
            }
        }
        default -> throw new DaxExecutionException(operator + " cannot convert the value '" + value + "' of type "
                + DaxType.of(value) + " to a number");
        };
    }

    private static long whole(Object value, String function) throws DaxExecutionException {
        Number number = number(value, function);
        return number instanceof Long l ? l : (long) Math.floor(number.doubleValue());
    }

    private static BigDecimal decimal(Number number) {
        return number instanceof BigDecimal d ? d : new BigDecimal(number.toString());
    }

    /** @return the type of the result of adding, subtracting or multiplying values of these types */
    static DaxType numberType(List<DaxType> operands) {
        if (operands.contains(DaxType.DOUBLE) || operands.contains(DaxType.VARIANT)
                || operands.contains(DaxType.STRING)) {
            return DaxType.DOUBLE;
        }
        return operands.contains(DaxType.DECIMAL) ? DaxType.DECIMAL : DaxType.INTEGER;
    }
}
