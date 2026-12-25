package org.json;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/** The small part of Android's org.json that the game server uses. */
public class JSONObject {
    public static final Object NULL = new Object() {
        @Override
        public String toString() {
            return "null";
        }
    };

    final Map<String, Object> map = new LinkedHashMap<>();

    public JSONObject() {
    }

    public JSONObject(String source) throws JSONException {
        Object v = new Parser(source).whole();
        if (!(v instanceof JSONObject)) throw new JSONException("Not a JSON object");
        map.putAll(((JSONObject) v).map);
    }

    public JSONObject put(String key, Object value) throws JSONException {
        if (key == null) throw new JSONException("Null key");
        if (value == null) map.remove(key);
        else map.put(key, value);
        return this;
    }

    public JSONObject put(String key, int value) throws JSONException {
        return put(key, (Object) value);
    }

    public JSONObject put(String key, boolean value) throws JSONException {
        return put(key, (Object) value);
    }

    public boolean has(String key) {
        return map.containsKey(key);
    }

    public Object opt(String key) {
        return map.get(key);
    }

    public Object remove(String key) {
        return map.remove(key);
    }

    public Iterator<String> keys() {
        return map.keySet().iterator();
    }

    public int length() {
        return map.size();
    }

    public String optString(String key) {
        return optString(key, "");
    }

    public String optString(String key, String fallback) {
        Object v = map.get(key);
        return v == null || v == NULL ? fallback : v.toString();
    }

    public boolean optBoolean(String key, boolean fallback) {
        Object v = map.get(key);
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof String) {
            if ("true".equalsIgnoreCase((String) v)) return true;
            if ("false".equalsIgnoreCase((String) v)) return false;
        }
        return fallback;
    }

    public int optInt(String key) {
        Object v = map.get(key);
        if (v instanceof Number) return ((Number) v).intValue();
        if (v instanceof String) {
            try {
                return (int) Double.parseDouble((String) v);
            } catch (NumberFormatException ignored) {
            }
        }
        return 0;
    }

    public JSONObject optJSONObject(String key) {
        Object v = map.get(key);
        return v instanceof JSONObject ? (JSONObject) v : null;
    }

    public JSONArray optJSONArray(String key) {
        Object v = map.get(key);
        return v instanceof JSONArray ? (JSONArray) v : null;
    }

    @Override
    public String toString() {
        StringBuilder b = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : map.entrySet()) {
            if (!first) b.append(',');
            first = false;
            quote(e.getKey(), b);
            b.append(':');
            write(e.getValue(), b);
        }
        return b.append('}').toString();
    }

    static void write(Object v, StringBuilder b) {
        if (v == null || v == NULL) b.append("null");
        else if (v instanceof String) quote((String) v, b);
        else if (v instanceof Double || v instanceof Float) {
            double d = ((Number) v).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) b.append("null");
            else if (d == Math.rint(d) && Math.abs(d) < 1e15) b.append((long) d);
            else b.append(d);
        } else b.append(v);
    }

    static void quote(String s, StringBuilder b) {
        b.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                case '\b': b.append("\\b"); break;
                case '\f': b.append("\\f"); break;
                default:
                    if (c < 0x20 || c == '\u2028' || c == '\u2029') b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        b.append('"');
    }

    /** A strict JSON reader with a depth limit. */
    static final class Parser {
        private final String s;
        private int i, depth;

        Parser(String s) throws JSONException {
            if (s == null) throw new JSONException("Null source");
            this.s = s;
        }

        Object whole() throws JSONException {
            Object v = value();
            space();
            if (i != s.length()) throw new JSONException("Trailing text at " + i);
            return v;
        }

        private void space() {
            while (i < s.length() && " \t\r\n".indexOf(s.charAt(i)) >= 0) i++;
        }

        private Object value() throws JSONException {
            space();
            if (i >= s.length()) throw new JSONException("Unexpected end");
            char c = s.charAt(i);
            if (c == '{') return object();
            if (c == '[') return array();
            if (c == '"') return string();
            if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
            if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
            if (s.startsWith("null", i)) { i += 4; return NULL; }
            return number();
        }

        private JSONObject object() throws JSONException {
            if (++depth > 64) throw new JSONException("Too deep");
            JSONObject o = new JSONObject();
            i++;
            space();
            if (i < s.length() && s.charAt(i) == '}') { i++; depth--; return o; }
            while (true) {
                space();
                if (i >= s.length() || s.charAt(i) != '"') throw new JSONException("Expected key at " + i);
                String k = string();
                space();
                if (i >= s.length() || s.charAt(i) != ':') throw new JSONException("Expected : at " + i);
                i++;
                o.map.put(k, value());
                space();
                if (i >= s.length()) throw new JSONException("Unexpected end");
                char c = s.charAt(i++);
                if (c == '}') break;
                if (c != ',') throw new JSONException("Expected , at " + (i - 1));
            }
            depth--;
            return o;
        }

        private JSONArray array() throws JSONException {
            if (++depth > 64) throw new JSONException("Too deep");
            JSONArray a = new JSONArray();
            i++;
            space();
            if (i < s.length() && s.charAt(i) == ']') { i++; depth--; return a; }
            while (true) {
                a.list.add(value());
                space();
                if (i >= s.length()) throw new JSONException("Unexpected end");
                char c = s.charAt(i++);
                if (c == ']') break;
                if (c != ',') throw new JSONException("Expected , at " + (i - 1));
            }
            depth--;
            return a;
        }

        private String string() throws JSONException {
            StringBuilder b = new StringBuilder();
            i++;
            while (true) {
                if (i >= s.length()) throw new JSONException("Unterminated string");
                char c = s.charAt(i++);
                if (c == '"') return b.toString();
                if (c < 0x20) throw new JSONException("Control character in string");
                if (c != '\\') { b.append(c); continue; }
                if (i >= s.length()) throw new JSONException("Bad escape");
                char e = s.charAt(i++);
                switch (e) {
                    case '"': case '\\': case '/': b.append(e); break;
                    case 'n': b.append('\n'); break;
                    case 'r': b.append('\r'); break;
                    case 't': b.append('\t'); break;
                    case 'b': b.append('\b'); break;
                    case 'f': b.append('\f'); break;
                    case 'u':
                        if (i + 4 > s.length()) throw new JSONException("Bad \\u escape");
                        try {
                            b.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                        } catch (NumberFormatException x) {
                            throw new JSONException("Bad \\u escape");
                        }
                        i += 4;
                        break;
                    default:
                        throw new JSONException("Bad escape");
                }
            }
        }

        private Object number() throws JSONException {
            int start = i;
            while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
            String n = s.substring(start, i);
            if (n.isEmpty()) throw new JSONException("Unexpected character at " + start);
            try {
                if (n.matches("-?\\d{1,9}")) return Integer.parseInt(n);
                if (n.matches("-?\\d{1,18}")) return Long.parseLong(n);
                return Double.parseDouble(n);
            } catch (NumberFormatException x) {
                throw new JSONException("Bad number " + n);
            }
        }
    }
}
