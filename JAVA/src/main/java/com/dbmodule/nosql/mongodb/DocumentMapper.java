package com.dbmodule.nosql.mongodb;

import com.dbmodule.DatabaseException;
import com.dbmodule.mapping.ObjectMapper;
import com.dbmodule.mapping.ScalarConverter;
import org.bson.Document;
import org.bson.types.ObjectId;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * MongoDB {@link Document}와 Java 21 Record / POJO / Map 간 경량 양방향 매퍼.
 * - {@code _id} ↔ {@code id} 자동 매핑
 * - {@link ObjectId}, {@link Date}, {@link LocalDateTime}, {@link Instant}, {@link Enum} 자동 변환
 */
public final class DocumentMapper {

    private DocumentMapper() {
    }

    /**
     * 임의의 객체(Document, Map, Record, POJO)를 MongoDB {@link Document}로 변환합니다.
     */
    @SuppressWarnings("unchecked")
    public static Document toDocument(Object source) {
        if (source == null) {
            throw new IllegalArgumentException("Document로 변환할 객체는 null일 수 없습니다.");
        }
        if (source instanceof Document doc) {
            return doc;
        }
        Map<String, Object> rawMap = (source instanceof Map<?, ?> map)
                ? (Map<String, Object>) map
                : ObjectMapper.toParameterMap(source);

        var doc = new Document();
        for (Map.Entry<String, Object> entry : rawMap.entrySet()) {
            doc.put(entry.getKey(), normalizeForBson(entry.getValue()));
        }
        return doc;
    }

    /**
     * MongoDB {@link Document}를 지정한 타입(Document, Map, Record, POJO)으로 변환합니다.
     */
    @SuppressWarnings("unchecked")
    public static <T> T fromDocument(Document doc, Class<T> targetType) {
        if (doc == null) {
            return null;
        }
        if (targetType == Document.class || targetType == Object.class) {
            return (T) doc;
        }
        if (Map.class.isAssignableFrom(targetType)) {
            return (T) new HashMap<>(doc);
        }
        if (targetType.isRecord()) {
            return mapRecord(doc, targetType);
        }
        return mapPojo(doc, targetType);
    }

    private static Object normalizeForBson(Object value) {
        return switch (value) {
            case null -> null;
            case Enum<?> e -> e.name();
            case LocalDateTime ldt -> Date.from(ldt.toInstant(ZoneOffset.UTC));
            case LocalDate ld -> Date.from(ld.atStartOfDay(ZoneOffset.UTC).toInstant());
            case Instant inst -> Date.from(inst);
            case List<?> list -> {
                var out = new ArrayList<>(list.size());
                for (Object elem : list) {
                    out.add(normalizeForBson(elem));
                }
                yield out;
            }
            case Map<?, ?> map -> {
                var sub = new Document();
                map.forEach((k, v) -> sub.put(String.valueOf(k), normalizeForBson(v)));
                yield sub;
            }
            default -> {
                if (ScalarConverter.isScalarType(value.getClass()) || value instanceof ObjectId || value instanceof Date || value instanceof Document) {
                    yield value;
                }
                yield toDocument(value);
            }
        };
    }

    @SuppressWarnings("unchecked")
    private static <T> T mapRecord(Document doc, Class<T> recordClass) {
        RecordComponent[] components = recordClass.getRecordComponents();
        Class<?>[] paramTypes = new Class<?>[components.length];
        Object[] args = new Object[components.length];

        for (int i = 0; i < components.length; i++) {
            paramTypes[i] = components[i].getType();
            Object raw = lookupValue(doc, components[i].getName());
            args[i] = convertValue(raw, paramTypes[i]);
        }

        try {
            Constructor<T> ctor = recordClass.getDeclaredConstructor(paramTypes);
            ctor.setAccessible(true);
            return ctor.newInstance(args);
        } catch (Exception e) {
            throw new DatabaseException("Document -> Record 변환 실패: " + recordClass.getName(), e);
        }
    }

    private static <T> T mapPojo(Document doc, Class<T> pojoClass) {
        try {
            Constructor<T> ctor = pojoClass.getDeclaredConstructor();
            ctor.setAccessible(true);
            T instance = ctor.newInstance();
            for (Class<?> cur = pojoClass; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
                for (Field f : cur.getDeclaredFields()) {
                    if (!Modifier.isStatic(f.getModifiers()) && !f.isSynthetic()) {
                        Object raw = lookupValue(doc, f.getName());
                        if (raw != null) {
                            f.setAccessible(true);
                            f.set(instance, convertValue(raw, f.getType()));
                        }
                    }
                }
            }
            return instance;
        } catch (Exception e) {
            throw new DatabaseException("Document -> POJO 변환 실패: " + pojoClass.getName(), e);
        }
    }

    private static Object lookupValue(Document doc, String fieldName) {
        if (doc.containsKey(fieldName)) {
            return doc.get(fieldName);
        }
        if ("id".equals(fieldName) && doc.containsKey("_id")) {
            return doc.get("_id");
        }
        String normTarget = normalize(fieldName);
        for (Map.Entry<String, Object> entry : doc.entrySet()) {
            if (normalize(entry.getKey()).equals(normTarget)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static Object convertValue(Object raw, Class<?> targetType) {
        if (raw == null) {
            try {
                return ScalarConverter.convert(null, targetType);
            } catch (SQLException e) {
                throw new DatabaseException(e);
            }
        }
        if (targetType.isInstance(raw)) {
            return raw;
        }
        if (raw instanceof ObjectId oid && targetType == String.class) {
            return oid.toHexString();
        }
        if (raw instanceof Date d) {
            Instant inst = d.toInstant();
            if (targetType == Instant.class) {
                return inst;
            }
            if (targetType == LocalDateTime.class) {
                return LocalDateTime.ofInstant(inst, ZoneOffset.UTC);
            }
            if (targetType == LocalDate.class) {
                return LocalDate.ofInstant(inst, ZoneOffset.UTC);
            }
        }
        if (raw instanceof Document subDoc && !Map.class.isAssignableFrom(targetType) && !ScalarConverter.isScalarType(targetType)) {
            return fromDocument(subDoc, targetType);
        }
        try {
            return ScalarConverter.convert(raw, targetType);
        } catch (SQLException e) {
            throw new DatabaseException("MongoDB 필드 타입 변환 실패: " + targetType.getName(), e);
        }
    }

    private static String normalize(String name) {
        var sb = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c != '_' && c != '-') {
                sb.append(Character.toLowerCase(c));
            }
        }
        return sb.toString();
    }
}
