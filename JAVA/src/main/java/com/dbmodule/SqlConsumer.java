package com.dbmodule;

/**
 * 체크 예외(SQLException 등)를 던질 수 있는 컨슈머 함수형 인터페이스.
 */
@FunctionalInterface
public interface SqlConsumer<T> {
    void accept(T t) throws Exception;
}
