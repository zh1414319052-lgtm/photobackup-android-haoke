/*
 * Copyright (C) 2026 Haoke Community Optimization
 * Licensed under the Apache License, Version 2.0
 */

package fr.s13d.photobackup.updates;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Strict RFC 8259 JSON parser and deterministic sorted-key canonicalizer.
 * Rejects duplicate object keys, trailing tokens, and non-standard numbers.
 * Zero dependency on android.jar org.json stubs, so JVM unit tests run identically.
 */
public final class StrictJson
{
    private static final int MAX_DEPTH = 32;

    private final String src;
    private int pos;

    private StrictJson(String src)
    {
        this.src = src;
        this.pos = 0;
    }

    public static Object parse(String text)
    {
        if (text == null)
        {
            throw new IllegalArgumentException("null json");
        }
        StrictJson parser = new StrictJson(text);
        parser.skipWs();
        Object value = parser.parseValue(0);
        parser.skipWs();
        if (parser.pos != parser.src.length())
        {
            throw new IllegalArgumentException("trailing characters at " + parser.pos);
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String text)
    {
        Object v = parse(text);
        if (!(v instanceof Map))
        {
            throw new IllegalArgumentException("expected JSON object");
        }
        return (Map<String, Object>) v;
    }

    @SuppressWarnings("unchecked")
    public static String canonicalize(Object value)
    {
        StringBuilder sb = new StringBuilder();
        writeCanonical(value, sb);
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static void writeCanonical(Object value, StringBuilder sb)
    {
        if (value == null)
        {
            sb.append("null");
        }
        else if (value instanceof Boolean)
        {
            sb.append(((Boolean) value) ? "true" : "false");
        }
        else if (value instanceof Long || value instanceof Integer)
        {
            sb.append(value.toString());
        }
        else if (value instanceof Double)
        {
            double d = (Double) value;
            if (Double.isNaN(d) || Double.isInfinite(d))
            {
                throw new IllegalArgumentException("non-finite double");
            }
            sb.append(value.toString());
        }
        else if (value instanceof String)
        {
            writeJsonString((String) value, sb);
        }
        else if (value instanceof List)
        {
            List<Object> list = (List<Object>) value;
            sb.append('[');
            for (int i = 0; i < list.size(); i++)
            {
                if (i > 0)
                {
                    sb.append(',');
                }
                writeCanonical(list.get(i), sb);
            }
            sb.append(']');
        }
        else if (value instanceof Map)
        {
            Map<String, Object> map = (Map<String, Object>) value;
            List<String> keys = new ArrayList<>(map.keySet());
            Collections.sort(keys);
            sb.append('{');
            for (int i = 0; i < keys.size(); i++)
            {
                if (i > 0)
                {
                    sb.append(',');
                }
                String k = keys.get(i);
                writeJsonString(k, sb);
                sb.append(':');
                writeCanonical(map.get(k), sb);
            }
            sb.append('}');
        }
        else
        {
            throw new IllegalArgumentException("unsupported JSON value type: " + value.getClass());
        }
    }

    private static void writeJsonString(String s, StringBuilder sb)
    {
        sb.append('"');
        for (int i = 0; i < s.length(); i++)
        {
            char c = s.charAt(i);
            switch (c)
            {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\b':
                    sb.append("\\b");
                    break;
                case '\f':
                    sb.append("\\f");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                default:
                    if (c < 0x20)
                    {
                        sb.append(String.format("\\u%04x", (int) c));
                    }
                    else
                    {
                        sb.append(c);
                    }
                    break;
            }
        }
        sb.append('"');
    }

    private Object parseValue(int depth)
    {
        if (depth > MAX_DEPTH)
        {
            throw new IllegalArgumentException("JSON nesting too deep");
        }
        skipWs();
        if (pos >= src.length())
        {
            throw new IllegalArgumentException("unexpected end of JSON");
        }
        char c = src.charAt(pos);
        switch (c)
        {
            case '{':
                return parseObj(depth + 1);
            case '[':
                return parseArr(depth + 1);
            case '"':
                return parseStr();
            case 't':
                return parseLiteral("true", Boolean.TRUE);
            case 'f':
                return parseLiteral("false", Boolean.FALSE);
            case 'n':
                return parseLiteral("null", null);
            default:
                if (c == '-' || (c >= '0' && c <= '9'))
                {
                    return parseNum();
                }
                throw new IllegalArgumentException("unexpected char '" + c + "' at " + pos);
        }
    }

    private Map<String, Object> parseObj(int depth)
    {
        pos++; // '{'
        skipWs();
        Map<String, Object> map = new LinkedHashMap<>();
        if (pos < src.length() && src.charAt(pos) == '}')
        {
            pos++;
            return map;
        }
        while (true)
        {
            skipWs();
            if (pos >= src.length() || src.charAt(pos) != '"')
            {
                throw new IllegalArgumentException("expected string key at " + pos);
            }
            String key = parseStr();
            if (map.containsKey(key))
            {
                throw new IllegalArgumentException("duplicate key: " + key);
            }
            skipWs();
            if (pos >= src.length() || src.charAt(pos) != ':')
            {
                throw new IllegalArgumentException("expected ':' at " + pos);
            }
            pos++;
            Object val = parseValue(depth);
            map.put(key, val);
            skipWs();
            if (pos >= src.length())
            {
                throw new IllegalArgumentException("unterminated object");
            }
            char next = src.charAt(pos);
            if (next == '}')
            {
                pos++;
                return map;
            }
            if (next != ',')
            {
                throw new IllegalArgumentException("expected ',' or '}' at " + pos);
            }
            pos++;
        }
    }

    private List<Object> parseArr(int depth)
    {
        pos++; // '['
        skipWs();
        List<Object> list = new ArrayList<>();
        if (pos < src.length() && src.charAt(pos) == ']')
        {
            pos++;
            return list;
        }
        while (true)
        {
            list.add(parseValue(depth));
            skipWs();
            if (pos >= src.length())
            {
                throw new IllegalArgumentException("unterminated array");
            }
            char next = src.charAt(pos);
            if (next == ']')
            {
                pos++;
                return list;
            }
            if (next != ',')
            {
                throw new IllegalArgumentException("expected ',' or ']' at " + pos);
            }
            pos++;
        }
    }

    private String parseStr()
    {
        pos++; // '"'
        StringBuilder sb = new StringBuilder();
        while (pos < src.length())
        {
            char c = src.charAt(pos++);
            if (c == '"')
            {
                return sb.toString();
            }
            if (c < 0x20)
            {
                throw new IllegalArgumentException("unescaped control character");
            }
            if (c == '\\')
            {
                if (pos >= src.length())
                {
                    throw new IllegalArgumentException("unterminated escape");
                }
                char esc = src.charAt(pos++);
                switch (esc)
                {
                    case '"':
                        sb.append('"');
                        break;
                    case '\\':
                        sb.append('\\');
                        break;
                    case '/':
                        sb.append('/');
                        break;
                    case 'b':
                        sb.append('\b');
                        break;
                    case 'f':
                        sb.append('\f');
                        break;
                    case 'n':
                        sb.append('\n');
                        break;
                    case 'r':
                        sb.append('\r');
                        break;
                    case 't':
                        sb.append('\t');
                        break;
                    case 'u':
                        if (pos + 4 > src.length())
                        {
                            throw new IllegalArgumentException("short unicode escape");
                        }
                        String hex = src.substring(pos, pos + 4);
                        pos += 4;
                        try
                        {
                            sb.append((char) Integer.parseInt(hex, 16));
                        }
                        catch (NumberFormatException e)
                        {
                            throw new IllegalArgumentException("invalid unicode escape");
                        }
                        break;
                    default:
                        throw new IllegalArgumentException("invalid escape: \\" + esc);
                }
            }
            else
            {
                sb.append(c);
            }
        }
        throw new IllegalArgumentException("unterminated string");
    }

    private Object parseLiteral(String expected, Object value)
    {
        if (!src.startsWith(expected, pos))
        {
            throw new IllegalArgumentException("expected " + expected + " at " + pos);
        }
        pos += expected.length();
        return value;
    }

    private Number parseNum()
    {
        int start = pos;
        if (src.charAt(pos) == '-')
        {
            pos++;
        }
        if (pos >= src.length())
        {
            throw new IllegalArgumentException("invalid number");
        }
        if (src.charAt(pos) == '0')
        {
            pos++;
            if (pos < src.length() && src.charAt(pos) >= '0' && src.charAt(pos) <= '9')
            {
                throw new IllegalArgumentException("leading zero in number");
            }
        }
        else if (src.charAt(pos) >= '1' && src.charAt(pos) <= '9')
        {
            while (pos < src.length() && src.charAt(pos) >= '0' && src.charAt(pos) <= '9')
            {
                pos++;
            }
        }
        else
        {
            throw new IllegalArgumentException("invalid number");
        }

        boolean isFloat = false;
        if (pos < src.length() && src.charAt(pos) == '.')
        {
            isFloat = true;
            pos++;
            if (pos >= src.length() || src.charAt(pos) < '0' || src.charAt(pos) > '9')
            {
                throw new IllegalArgumentException("invalid fraction");
            }
            while (pos < src.length() && src.charAt(pos) >= '0' && src.charAt(pos) <= '9')
            {
                pos++;
            }
        }
        if (pos < src.length() && (src.charAt(pos) == 'e' || src.charAt(pos) == 'E'))
        {
            isFloat = true;
            pos++;
            if (pos < src.length() && (src.charAt(pos) == '+' || src.charAt(pos) == '-'))
            {
                pos++;
            }
            if (pos >= src.length() || src.charAt(pos) < '0' || src.charAt(pos) > '9')
            {
                throw new IllegalArgumentException("invalid exponent");
            }
            while (pos < src.length() && src.charAt(pos) >= '0' && src.charAt(pos) <= '9')
            {
                pos++;
            }
        }
        String raw = src.substring(start, pos);
        if (!isFloat)
        {
            try
            {
                return Long.parseLong(raw);
            }
            catch (NumberFormatException e)
            {
                throw new IllegalArgumentException("integer overflow: " + raw);
            }
        }
        double d = Double.parseDouble(raw);
        if (Double.isNaN(d) || Double.isInfinite(d))
        {
            throw new IllegalArgumentException("non-finite number");
        }
        return d;
    }

    private void skipWs()
    {
        while (pos < src.length())
        {
            char c = src.charAt(pos);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r')
            {
                pos++;
            }
            else
            {
                break;
            }
        }
    }
}
