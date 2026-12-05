package com.dbmodule;

/**
 * 비동기 작업 또는 내부 데이터베이스 처리 중 발생하는 비검사 예외.
 */
public class DatabaseException extends RuntimeException {

    public DatabaseException(String message) {
        super(message);
    }

    public DatabaseException(String message, Throwable cause) {
        super(message, cause);
    }

    public DatabaseException(Throwable cause) {
        super(cause);
    }
}
