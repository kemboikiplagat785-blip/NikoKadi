package org.json;

import java.util.ArrayList;
import java.util.List;

/** The small part of Android's org.json that the game server uses. */
public class JSONArray {
    final List<Object> list = new ArrayList<>();

    public JSONArray() {
    }

    public JSONArray(String source) throws JSONException {
        Object v = new JSONObject.Parser(source).whole();
        if (!(v instanceof JSONArray)) throw new JSONException("Not a JSON array");
        list.addAll(((JSONArray) v).list);
    }

    public JSONArray put(Object value) {
        list.add(value == null ? JSONObject.NULL : value);
        return this;
    }

    public int length() {
        return list.size();
    }

    public Object opt(int index) {
        return index >= 0 && index < list.size() ? list.get(index) : null;
    }

    public JSONObject optJSONObject(int index) {
        Object v = opt(index);
        return v instanceof JSONObject ? (JSONObject) v : null;
    }

    public JSONObject getJSONObject(int index) throws JSONException {
        JSONObject o = optJSONObject(index);
        if (o == null) throw new JSONException("No object at " + index);
        return o;
    }

    @Override
    public String toString() {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) b.append(',');
            JSONObject.write(list.get(i), b);
        }
        return b.append(']').toString();
    }
}
