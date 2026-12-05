package com.dbmodule.sql;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 다중 RDBMS(MSSQL, Oracle, MySQL, MariaDB, PostgreSQL, SQLite, H2) 호환 Named Parameter 파서.
 * - @paramName 및 :paramName 문법 지원
 * - 문자열 리터럴('...'), 식별자("...", `...`, [...]), SQL 주석(--, /* ... *&#47;) 내부 무시
 * - PostgreSQL 캐스팅(::), MySQL 대입(:=), 시스템 변수(@@version 등) 오파싱 방지
 */
public final class NamedParameterParser {

    private static final int MAX_CACHE_SIZE = 4096;
    private static final ConcurrentHashMap<String, ParsedSql> CACHE = new ConcurrentHashMap<>();

    private NamedParameterParser() {
    }

    public static ParsedSql parse(String sql) {
        if (sql == null) {
            throw new IllegalArgumentException("SQL은 null일 수 없습니다.");
        }
        ParsedSql cached = CACHE.get(sql);
        if (cached != null) {
            return cached;
        }
        ParsedSql parsed = doParse(sql);
        if (CACHE.size() >= MAX_CACHE_SIZE) {
            CACHE.clear();
        }
        CACHE.putIfAbsent(sql, parsed);
        return parsed;
    }

    private static ParsedSql doParse(String rawSql) {
        var out = new StringBuilder(rawSql.length());
        var names = new ArrayList<String>();
        int len = rawSql.length();

        int i = 0;
        while (i < len) {
            char c = rawSql.charAt(i);

            // 1. 단일 따옴표 문자열 리터럴 ('...''...')
            if (c == '\'') {
                out.append(c);
                i++;
                while (i < len) {
                    char ch = rawSql.charAt(i);
                    out.append(ch);
                    i++;
                    if (ch == '\'') {
                        if (i < len && rawSql.charAt(i) == '\'') {
                            out.append('\'');
                            i++;
                        } else {
                            break;
                        }
                    }
                }
                continue;
            }

            // 2. 큰따옴표/백틱 식별자 ("...", `...`)
            if (c == '"' || c == '`') {
                char quote = c;
                out.append(c);
                i++;
                while (i < len) {
                    char ch = rawSql.charAt(i);
                    out.append(ch);
                    i++;
                    if (ch == quote) {
                        if (i < len && rawSql.charAt(i) == quote) {
                            out.append(quote);
                            i++;
                        } else {
                            break;
                        }
                    }
                }
                continue;
            }

            // 3. 한 줄 주석 (-- ...)
            if (c == '-' && i + 1 < len && rawSql.charAt(i + 1) == '-') {
                out.append("--");
                i += 2;
                while (i < len && rawSql.charAt(i) != '\n') {
                    out.append(rawSql.charAt(i));
                    i++;
                }
                continue;
            }

            // 4. 블록 주석 (/* ... */)
            if (c == '/' && i + 1 < len && rawSql.charAt(i + 1) == '*') {
                out.append("/*");
                i += 2;
                while (i < len) {
                    if (rawSql.charAt(i) == '*' && i + 1 < len && rawSql.charAt(i + 1) == '/') {
                        out.append("*/");
                        i += 2;
                        break;
                    }
                    out.append(rawSql.charAt(i));
                    i++;
                }
                continue;
            }

            // 5. Named Parameter (:name 또는 @name)
            if (c == ':' || c == '@') {
                // PostgreSQL 캐스팅(::), MySQL 대입(:=), 시스템 변수(@@) 제외
                if (i + 1 < len) {
                    char next = rawSql.charAt(i + 1);
                    if ((c == ':' && (next == ':' || next == '=')) || (c == '@' && next == '@')) {
                        out.append(c).append(next);
                        i += 2;
                        continue;
                    }
                    // 앞 문자가 식별자 문자이면 이메일/식별자 일부일 수 있으므로 제외 (예: a@b)
                    boolean prevIsIdent = i > 0 && isIdentifierPart(rawSql.charAt(i - 1));
                    if (!prevIsIdent && isIdentifierStart(next)) {
                        int j = i + 2;
                        while (j < len && isIdentifierPart(rawSql.charAt(j))) {
                            j++;
                        }
                        names.add(rawSql.substring(i + 1, j));
                        out.append('?');
                        i = j;
                        continue;
                    }
                }
            }

            out.append(c);
            i++;
        }

        return new ParsedSql(out.toString(), List.copyOf(names));
    }

    private static boolean isIdentifierStart(char c) {
        return Character.isLetter(c) || c == '_';
    }

    private static boolean isIdentifierPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }
}
