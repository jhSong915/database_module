package com.dbmodule.mapping;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Date;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.UUID;

/**
 * JDBC 드라이버별 반환 타입 차이(Oracle NUMBER/CLOB, SQLite TEXT 날짜/정수 불리언 등)를
 * Java 21 패턴 매칭 기반으로 안전하게 흡수·변환하는 스칼라 변환기.
 */
public final class ScalarConverter {

    private ScalarConverter() {
    }

    public static boolean isScalarType(Class<?> type) {
        return type.isPrimitive()
                || type == String.class
                || Number.class.isAssignableFrom(type)
                || type == Boolean.class
                || type == Character.class
                || type == LocalDate.class
                || type == LocalDateTime.class
                || type == LocalTime.class
                || type == Instant.class
                || type == OffsetDateTime.class
                || type == UUID.class
                || type == byte[].class
                || type.isEnum()
                || type == Object.class;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static <T> T convert(Object rawValue, Class<T> targetType) throws SQLException {
        if (rawValue == null) {
            return defaultPrimitiveValue(targetType);
        }

        // Clob / Blob 선처리
        Object val = unwrapLob(rawValue);
        if (val == null) {
            return defaultPrimitiveValue(targetType);
        }

        Class<?> boxed = boxType(targetType);
        if (boxed.isInstance(val)) {
            return (T) val;
        }

        if (boxed.isEnum()) {
            return (T) Enum.valueOf((Class<? extends Enum>) boxed, String.valueOf(val).trim());
        }

        Object converted = switch (boxed.getName()) {
            case "java.lang.String" -> String.valueOf(val);
            case "java.lang.Integer" -> toInteger(val);
            case "java.lang.Long" -> toLong(val);
            case "java.lang.Double" -> toDouble(val);
            case "java.lang.Float" -> toFloat(val);
            case "java.lang.Short" -> toShort(val);
            case "java.lang.Byte" -> toByte(val);
            case "java.math.BigDecimal" -> toBigDecimal(val);
            case "java.math.BigInteger" -> toBigInteger(val);
            case "java.lang.Boolean" -> toBoolean(val);
            case "java.time.LocalDate" -> toLocalDate(val);
            case "java.time.LocalDateTime" -> toLocalDateTime(val);
            case "java.time.LocalTime" -> toLocalTime(val);
            case "java.time.Instant" -> toInstant(val);
            case "java.time.OffsetDateTime" -> toOffsetDateTime(val);
            case "java.util.UUID" -> toUuid(val);
            default -> val;
        };

        return (T) converted;
    }

    private static Object unwrapLob(Object rawValue) throws SQLException {
        return switch (rawValue) {
            case Clob clob -> {
                long len = clob.length();
                yield len == 0 ? "" : clob.getSubString(1, (int) len);
            }
            case Blob blob -> {
                long len = blob.length();
                yield len == 0 ? new byte[0] : blob.getBytes(1, (int) len);
            }
            default -> rawValue;
        };
    }

    private static Integer toInteger(Object val) {
        return switch (val) {
            case Number n -> n.intValue();
            case Boolean b -> b ? 1 : 0;
            default -> Integer.valueOf(String.valueOf(val).trim());
        };
    }

    private static Long toLong(Object val) {
        return switch (val) {
            case Number n -> n.longValue();
            case Boolean b -> b ? 1L : 0L;
            default -> Long.valueOf(String.valueOf(val).trim());
        };
    }

    private static Double toDouble(Object val) {
        return switch (val) {
            case Number n -> n.doubleValue();
            default -> Double.valueOf(String.valueOf(val).trim());
        };
    }

    private static Float toFloat(Object val) {
        return switch (val) {
            case Number n -> n.floatValue();
            default -> Float.valueOf(String.valueOf(val).trim());
        };
    }

    private static Short toShort(Object val) {
        return switch (val) {
            case Number n -> n.shortValue();
            default -> Short.valueOf(String.valueOf(val).trim());
        };
    }

    private static Byte toByte(Object val) {
        return switch (val) {
            case Number n -> n.byteValue();
            default -> Byte.valueOf(String.valueOf(val).trim());
        };
    }

    private static BigDecimal toBigDecimal(Object val) {
        return switch (val) {
            case BigDecimal bd -> bd;
            case BigInteger bi -> new BigDecimal(bi);
            case Integer i -> BigDecimal.valueOf(i);
            case Long l -> BigDecimal.valueOf(l);
            case Number n -> new BigDecimal(n.toString());
            default -> new BigDecimal(String.valueOf(val).trim());
        };
    }

    private static BigInteger toBigInteger(Object val) {
        return switch (val) {
            case BigInteger bi -> bi;
            case BigDecimal bd -> bd.toBigInteger();
            case Number n -> BigInteger.valueOf(n.longValue());
            default -> new BigInteger(String.valueOf(val).trim());
        };
    }

    private static Boolean toBoolean(Object val) {
        return switch (val) {
            case Boolean b -> b;
            case Number n -> n.intValue() != 0;
            case String s -> {
                String norm = s.trim().toLowerCase(Locale.ROOT);
                yield switch (norm) {
                    case "true", "1", "y", "yes", "t" -> Boolean.TRUE;
                    case "false", "0", "n", "no", "f", "" -> Boolean.FALSE;
                    default -> Boolean.valueOf(norm);
                };
            }
            default -> Boolean.valueOf(String.valueOf(val));
        };
    }

    private static LocalDate toLocalDate(Object val) {
        return switch (val) {
            case LocalDate ld -> ld;
            case LocalDateTime ldt -> ldt.toLocalDate();
            case Date d -> d.toLocalDate();
            case Timestamp ts -> ts.toLocalDateTime().toLocalDate();
            case OffsetDateTime odt -> odt.toLocalDate();
            case String s -> {
                String trimmed = s.trim();
                yield trimmed.length() > 10
                        ? LocalDate.parse(trimmed.substring(0, 10))
                        : LocalDate.parse(trimmed);
            }
            default -> LocalDate.parse(String.valueOf(val).trim());
        };
    }

    private static LocalDateTime toLocalDateTime(Object val) {
        return switch (val) {
            case LocalDateTime ldt -> ldt;
            case Timestamp ts -> ts.toLocalDateTime();
            case Date d -> d.toLocalDate().atStartOfDay();
            case OffsetDateTime odt -> odt.toLocalDateTime();
            case Instant inst -> LocalDateTime.ofInstant(inst, ZoneOffset.UTC);
            case String s -> LocalDateTime.parse(s.trim().replace(' ', 'T'));
            default -> LocalDateTime.parse(String.valueOf(val).trim().replace(' ', 'T'));
        };
    }

    private static LocalTime toLocalTime(Object val) {
        return switch (val) {
            case LocalTime lt -> lt;
            case Time t -> t.toLocalTime();
            case Timestamp ts -> ts.toLocalDateTime().toLocalTime();
            case LocalDateTime ldt -> ldt.toLocalTime();
            default -> LocalTime.parse(String.valueOf(val).trim());
        };
    }

    private static Instant toInstant(Object val) {
        return switch (val) {
            case Instant inst -> inst;
            case Timestamp ts -> ts.toInstant();
            case OffsetDateTime odt -> odt.toInstant();
            case LocalDateTime ldt -> ldt.toInstant(ZoneOffset.UTC);
            case Number n -> Instant.ofEpochMilli(n.longValue());
            default -> Instant.parse(String.valueOf(val).trim());
        };
    }

    private static OffsetDateTime toOffsetDateTime(Object val) {
        return switch (val) {
            case OffsetDateTime odt -> odt;
            case Timestamp ts -> ts.toInstant().atOffset(ZoneOffset.UTC);
            case Instant inst -> inst.atOffset(ZoneOffset.UTC);
            case LocalDateTime ldt -> ldt.atOffset(ZoneOffset.UTC);
            default -> OffsetDateTime.parse(String.valueOf(val).trim());
        };
    }

    private static UUID toUuid(Object val) {
        return switch (val) {
            case UUID u -> u;
            case byte[] bytes -> {
                ByteBuffer bb = ByteBuffer.wrap(bytes);
                yield new UUID(bb.getLong(), bb.getLong());
            }
            default -> UUID.fromString(String.valueOf(val).trim());
        };
    }

    private static Class<?> boxType(Class<?> type) {
        if (!type.isPrimitive()) {
            return type;
        }
        return switch (type.getName()) {
            case "int" -> Integer.class;
            case "long" -> Long.class;
            case "double" -> Double.class;
            case "float" -> Float.class;
            case "short" -> Short.class;
            case "byte" -> Byte.class;
            case "boolean" -> Boolean.class;
            case "char" -> Character.class;
            default -> type;
        };
    }

    @SuppressWarnings("unchecked")
    private static <T> T defaultPrimitiveValue(Class<T> type) {
        if (!type.isPrimitive()) {
            return null;
        }
        return (T) switch (type.getName()) {
            case "int" -> 0;
            case "long" -> 0L;
            case "double" -> 0.0d;
            case "float" -> 0.0f;
            case "short" -> (short) 0;
            case "byte" -> (byte) 0;
            case "boolean" -> Boolean.FALSE;
            case "char" -> '\0';
            default -> null;
        };
    }
}
