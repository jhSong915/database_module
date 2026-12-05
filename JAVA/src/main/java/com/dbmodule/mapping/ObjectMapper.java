package com.dbmodule.mapping;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * JDK 21 Record / POJO / Map 양방향 경량 매퍼.
 * - 객체 -> Named Parameter Map 변환 (리플렉션 캐싱, 상속 필드 포함)
 * - ResultSet -> Record / POJO / Map / Scalar 자동 매핑 (snake_case ↔ camelCase, 대소문자 무시)
 * - 객체/Map 리스트 -> Bulk Insert/Merge용 테이블 데이터 변환
 */
public final class ObjectMapper {

    public record TableData(List<String> columns, List<List<Object>> rows) {
    }

    private record FieldAccessor(String name, Class<?> type, Function<Object, Object> getter) {
    }

    private record RecordMeta(Constructor<?> canonicalConstructor, RecordComponent[] components, String[] normalizedNames) {
    }

    private record PojoMeta(Constructor<?> noArgConstructor, Map<String, Field> normalizedFields) {
    }

    private static final ConcurrentHashMap<Class<?>, FieldAccessor[]> ACCESSOR_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, RecordMeta> RECORD_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, PojoMeta> POJO_CACHE = new ConcurrentHashMap<>();

    private ObjectMapper() {
    }

    /**
     * 파라미터 객체(Map, Record, POJO)를 이름 -> 값 맵으로 변환합니다.
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> toParameterMap(Object param) {
        if (param == null) {
            return Collections.emptyMap();
        }
        if (param instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        FieldAccessor[] accessors = getAccessors(param.getClass());
        var map = new LinkedHashMap<String, Object>(accessors.length * 2);
        for (FieldAccessor accessor : accessors) {
            map.put(accessor.name(), accessor.getter().apply(param));
        }
        return map;
    }

    /**
     * 현재 ResultSet 행을 지정한 타입(Record, POJO, Map, Scalar)으로 매핑합니다.
     */
    @SuppressWarnings("unchecked")
    public static <T> T mapRow(ResultSet rs, Class<T> targetType) throws SQLException {
        if (Map.class.isAssignableFrom(targetType)) {
            return (T) extractRowMap(rs);
        }
        if (ScalarConverter.isScalarType(targetType)) {
            return ScalarConverter.convert(rs.getObject(1), targetType);
        }

        Map<String, Object> normalizedRow = extractNormalizedRow(rs);
        if (targetType.isRecord()) {
            return mapRecord(normalizedRow, targetType);
        }
        return mapPojo(normalizedRow, targetType);
    }

    /**
     * 현재 ResultSet 행을 컬럼 라벨 순서를 유지하는 Map으로 추출합니다.
     */
    public static Map<String, Object> extractRowMap(ResultSet rs) throws SQLException {
        ResultSetMetaData meta = rs.getMetaData();
        int colCount = meta.getColumnCount();
        var row = new LinkedHashMap<String, Object>(colCount * 2);
        for (int i = 1; i <= colCount; i++) {
            String label = meta.getColumnLabel(i);
            String key = (label != null && !label.isBlank()) ? label : meta.getColumnName(i);
            row.put(key, rs.getObject(i));
        }
        return row;
    }

    /**
     * 객체(Record, POJO, Map) 리스트를 Bulk 작업용 (컬럼 목록, 행 값 리스트) 구조로 변환합니다.
     */
    @SuppressWarnings("unchecked")
    public static TableData extractTableData(List<?> items) {
        if (items == null || items.isEmpty()) {
            return new TableData(List.of(), List.of());
        }
        Object first = items.getFirst();
        if (first instanceof Map<?, ?>) {
            var firstMap = (Map<String, Object>) first;
            List<String> columns = new ArrayList<>(firstMap.keySet());
            var rows = new ArrayList<List<Object>>(items.size());
            for (Object item : items) {
                var map = (Map<String, Object>) item;
                var row = new ArrayList<Object>(columns.size());
                for (String col : columns) {
                    row.add(map.get(col));
                }
                rows.add(row);
            }
            return new TableData(columns, rows);
        }

        FieldAccessor[] accessors = getAccessors(first.getClass());
        List<String> columns = new ArrayList<>(accessors.length);
        for (FieldAccessor fa : accessors) {
            columns.add(fa.name());
        }
        var rows = new ArrayList<List<Object>>(items.size());
        for (Object item : items) {
            var row = new ArrayList<Object>(accessors.length);
            for (FieldAccessor fa : accessors) {
                row.add(fa.getter().apply(item));
            }
            rows.add(row);
        }
        return new TableData(columns, rows);
    }

    private static FieldAccessor[] getAccessors(Class<?> clazz) {
        return ACCESSOR_CACHE.computeIfAbsent(clazz, c -> {
            var list = new ArrayList<FieldAccessor>();
            if (c.isRecord()) {
                for (RecordComponent rc : c.getRecordComponents()) {
                    var method = rc.getAccessor();
                    method.setAccessible(true);
                    list.add(new FieldAccessor(rc.getName(), rc.getType(), obj -> {
                        try {
                            return method.invoke(obj);
                        } catch (Exception e) {
                            throw new IllegalStateException("Record 접근 실패: " + rc.getName(), e);
                        }
                    }));
                }
            } else {
                var hierarchy = new ArrayList<Class<?>>();
                for (Class<?> cur = c; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
                    hierarchy.add(cur);
                }
                Collections.reverse(hierarchy);
                for (Class<?> cls : hierarchy) {
                    for (Field f : cls.getDeclaredFields()) {
                        if (!Modifier.isStatic(f.getModifiers()) && !f.isSynthetic()) {
                            f.setAccessible(true);
                            list.add(new FieldAccessor(f.getName(), f.getType(), obj -> {
                                try {
                                    return f.get(obj);
                                } catch (Exception e) {
                                    throw new IllegalStateException("필드 접근 실패: " + f.getName(), e);
                                }
                            }));
                        }
                    }
                }
            }
            return list.toArray(FieldAccessor[]::new);
        });
    }

    @SuppressWarnings("unchecked")
    private static <T> T mapRecord(Map<String, Object> normalizedRow, Class<T> recordClass) throws SQLException {
        RecordMeta meta = RECORD_CACHE.computeIfAbsent(recordClass, c -> {
            RecordComponent[] components = c.getRecordComponents();
            Class<?>[] paramTypes = new Class<?>[components.length];
            String[] normNames = new String[components.length];
            for (int i = 0; i < components.length; i++) {
                paramTypes[i] = components[i].getType();
                normNames[i] = normalizeName(components[i].getName());
            }
            try {
                Constructor<?> ctor = c.getDeclaredConstructor(paramTypes);
                ctor.setAccessible(true);
                return new RecordMeta(ctor, components, normNames);
            } catch (NoSuchMethodException e) {
                throw new IllegalStateException("Record 기본 생성자를 찾을 수 없습니다: " + c.getName(), e);
            }
        });

        Object[] args = new Object[meta.components().length];
        for (int i = 0; i < meta.components().length; i++) {
            Object rawVal = normalizedRow.get(meta.normalizedNames()[i]);
            args[i] = ScalarConverter.convert(rawVal, meta.components()[i].getType());
        }
        try {
            return (T) meta.canonicalConstructor().newInstance(args);
        } catch (Exception e) {
            throw new SQLException("Record 인스턴스 생성 실패: " + recordClass.getName(), e);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T mapPojo(Map<String, Object> normalizedRow, Class<T> pojoClass) throws SQLException {
        PojoMeta meta = POJO_CACHE.computeIfAbsent(pojoClass, c -> {
            try {
                Constructor<?> ctor = c.getDeclaredConstructor();
                ctor.setAccessible(true);
                Map<String, Field> fieldMap = new HashMap<>();
                for (Class<?> cur = c; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
                    for (Field f : cur.getDeclaredFields()) {
                        if (!Modifier.isStatic(f.getModifiers()) && !f.isSynthetic()) {
                            f.setAccessible(true);
                            fieldMap.putIfAbsent(normalizeName(f.getName()), f);
                        }
                    }
                }
                return new PojoMeta(ctor, fieldMap);
            } catch (NoSuchMethodException e) {
                throw new IllegalStateException("POJO 매핑을 위해 기본 생성자가 필요합니다: " + c.getName(), e);
            }
        });

        try {
            T instance = (T) meta.noArgConstructor().newInstance();
            for (Map.Entry<String, Object> entry : normalizedRow.entrySet()) {
                Field field = meta.normalizedFields().get(entry.getKey());
                if (field != null) {
                    Object converted = ScalarConverter.convert(entry.getValue(), field.getType());
                    field.set(instance, converted);
                }
            }
            return instance;
        } catch (SQLException e) {
            throw e;
        } catch (Exception e) {
            throw new SQLException("POJO 매핑 실패: " + pojoClass.getName(), e);
        }
    }

    private static Map<String, Object> extractNormalizedRow(ResultSet rs) throws SQLException {
        ResultSetMetaData meta = rs.getMetaData();
        int colCount = meta.getColumnCount();
        var map = new HashMap<String, Object>(colCount * 2);
        for (int i = 1; i <= colCount; i++) {
            String label = meta.getColumnLabel(i);
            String name = (label != null && !label.isBlank()) ? label : meta.getColumnName(i);
            map.put(normalizeName(name), rs.getObject(i));
        }
        return map;
    }

    /**
     * 컬럼명과 Java 필드명을 대소문자·언더스코어 무관하게 매칭하기 위한 정규화.
     * 예: "USER_NAME", "user_name", "userName" -> "username"
     */
    static String normalizeName(String name) {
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
