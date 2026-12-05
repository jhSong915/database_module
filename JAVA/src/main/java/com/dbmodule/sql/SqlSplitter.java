package com.dbmodule.sql;

import java.util.ArrayList;
import java.util.List;

/**
 * 세미콜론(;)으로 구분된 다중 SQL 문을 문자열 리터럴·식별자·주석을 보존하며 안전하게 분리합니다.
 */
public final class SqlSplitter {

    private SqlSplitter() {
    }

    public static List<String> split(String multiSql) {
        if (multiSql == null || multiSql.isBlank()) {
            return List.of();
        }
        var statements = new ArrayList<String>();
        var current = new StringBuilder();
        int len = multiSql.length();

        int i = 0;
        while (i < len) {
            char c = multiSql.charAt(i);

            if (c == '\'') {
                current.append(c);
                i++;
                while (i < len) {
                    char ch = multiSql.charAt(i);
                    current.append(ch);
                    i++;
                    if (ch == '\'') {
                        if (i < len && multiSql.charAt(i) == '\'') {
                            current.append('\'');
                            i++;
                        } else {
                            break;
                        }
                    }
                }
                continue;
            }

            if (c == '"' || c == '`') {
                char quote = c;
                current.append(c);
                i++;
                while (i < len) {
                    char ch = multiSql.charAt(i);
                    current.append(ch);
                    i++;
                    if (ch == quote) {
                        if (i < len && multiSql.charAt(i) == quote) {
                            current.append(quote);
                            i++;
                        } else {
                            break;
                        }
                    }
                }
                continue;
            }

            if (c == '-' && i + 1 < len && multiSql.charAt(i + 1) == '-') {
                current.append("--");
                i += 2;
                while (i < len && multiSql.charAt(i) != '\n') {
                    current.append(multiSql.charAt(i));
                    i++;
                }
                continue;
            }

            if (c == '/' && i + 1 < len && multiSql.charAt(i + 1) == '*') {
                current.append("/*");
                i += 2;
                while (i < len) {
                    if (multiSql.charAt(i) == '*' && i + 1 < len && multiSql.charAt(i + 1) == '/') {
                        current.append("*/");
                        i += 2;
                        break;
                    }
                    current.append(multiSql.charAt(i));
                    i++;
                }
                continue;
            }

            if (c == ';') {
                String stmt = current.toString().trim();
                if (!stmt.isEmpty()) {
                    statements.add(stmt);
                }
                current.setLength(0);
                i++;
                continue;
            }

            current.append(c);
            i++;
        }

        String tail = current.toString().trim();
        if (!tail.isEmpty()) {
            statements.add(tail);
        }
        return List.copyOf(statements);
    }
}
