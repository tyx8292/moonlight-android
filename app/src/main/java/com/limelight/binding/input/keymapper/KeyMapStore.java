package com.limelight.binding.input.keymapper;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** JSON persistence for key mapping profiles ("方案"). */
public class KeyMapStore {
    private static final String TAG = "KeyMapStore";
    private static final String FILE_NAME = "keymapper.json";

    private final File file;
    private final List<KeyMapProfile> profiles = new ArrayList<>();
    private String activeId = null;

    public KeyMapStore(Context context) {
        this.file = new File(context.getFilesDir(), FILE_NAME);
        load();
    }

    public List<KeyMapProfile> getProfiles() {
        return profiles;
    }

    public KeyMapProfile getActiveProfile() {
        for (KeyMapProfile p : profiles) {
            if (p.id.equals(activeId)) {
                return p;
            }
        }
        if (!profiles.isEmpty()) {
            activeId = profiles.get(0).id;
            return profiles.get(0);
        }
        return null;
    }

    public void setActiveProfile(String id) {
        this.activeId = id;
    }

    public KeyMapProfile createProfile(String name) {
        String id = UUID.randomUUID().toString();
        KeyMapProfile p = new KeyMapProfile(id, name);
        profiles.add(p);
        activeId = id;
        return p;
    }

    public void deleteProfile(String id) {
        KeyMapProfile toRemove = null;
        for (KeyMapProfile p : profiles) {
            if (p.id.equals(id)) {
                toRemove = p;
                break;
            }
        }
        if (toRemove != null) {
            profiles.remove(toRemove);
        }
        if (profiles.isEmpty()) {
            createDefaultProfile();
        }
        if (id.equals(activeId)) {
            activeId = profiles.get(0).id;
        }
    }

    public void renameProfile(String id, String newName) {
        for (KeyMapProfile p : profiles) {
            if (p.id.equals(id)) {
                p.name = newName;
                break;
            }
        }
    }

    private void createDefaultProfile() {
        KeyMapProfile p = new KeyMapProfile("default", "示例方案");
        // A small out-of-the-box layout: WASD + Space + mouse buttons
        p.entries.add(new KeyMapProfile.Entry("W", new int[]{'W'}, 0.11f, 0.68f, 46f, 0.6f));
        p.entries.add(new KeyMapProfile.Entry("A", new int[]{'A'}, 0.055f, 0.80f, 46f, 0.6f));
        p.entries.add(new KeyMapProfile.Entry("S", new int[]{'S'}, 0.11f, 0.80f, 46f, 0.6f));
        p.entries.add(new KeyMapProfile.Entry("D", new int[]{'D'}, 0.165f, 0.80f, 46f, 0.6f));
        p.entries.add(new KeyMapProfile.Entry("Space", new int[]{0x20}, 0.11f, 0.92f, 46f, 0.6f));
        p.entries.add(new KeyMapProfile.Entry("左键", new int[]{KeyMapCatalog.MOUSE_LEFT}, 0.86f, 0.78f, 46f, 0.6f));
        p.entries.add(new KeyMapProfile.Entry("右键", new int[]{KeyMapCatalog.MOUSE_RIGHT}, 0.93f, 0.68f, 46f, 0.6f));
        profiles.add(p);
        activeId = p.id;
    }

    private void load() {
        if (!file.exists()) {
            createDefaultProfile();
            return;
        }
        try {
            byte[] buf = new byte[(int) file.length()];
            FileInputStream in = new FileInputStream(file);
            int read = 0;
            while (read < buf.length) {
                int n = in.read(buf, read, buf.length - read);
                if (n < 0) {
                    break;
                }
                read += n;
            }
            in.close();
            JSONObject root = new JSONObject(new String(buf, 0, read, StandardCharsets.UTF_8));
            activeId = root.optString("active", null);
            JSONArray arr = root.optJSONArray("profiles");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject po = arr.getJSONObject(i);
                    KeyMapProfile p = new KeyMapProfile(po.optString("id", UUID.randomUUID().toString()),
                            po.optString("name", "方案"));
                    JSONArray ea = po.optJSONArray("entries");
                    if (ea != null) {
                        for (int j = 0; j < ea.length(); j++) {
                            JSONObject eo = ea.getJSONObject(j);
                            KeyMapProfile.Entry e = new KeyMapProfile.Entry();
                            e.label = eo.optString("label", "");
                            JSONArray ca = eo.optJSONArray("codes");
                            if (ca != null) {
                                e.codes = new int[ca.length()];
                                for (int k = 0; k < ca.length(); k++) {
                                    e.codes[k] = ca.getInt(k);
                                }
                            }
                            e.x = (float) eo.optDouble("x", 0.5);
                            e.y = (float) eo.optDouble("y", 0.5);
                            e.sizeDp = (float) eo.optDouble("size", 48);
                            e.alpha = (float) eo.optDouble("alpha", 0.65);
                            e.type = eo.optString("type", KeyMapProfile.TYPE_KEY);
                            e.func = eo.optString("func", "");
                            JSONArray wa = eo.optJSONArray("wheelCodes");
                            if (wa != null && wa.length() == 4) {
                                e.wheelCodes = new int[4];
                                for (int k = 0; k < 4; k++) {
                                    e.wheelCodes[k] = wa.getInt(k);
                                }
                            }
                            e.floating = eo.optBoolean("floating", false);
                            e.expandedScale = (float) eo.optDouble("expandedScale", 1.0);
                            JSONArray sa = eo.optJSONArray("slots");
                            if (sa != null) {
                                for (int k = 0; k < sa.length(); k++) {
                                    JSONObject so = sa.getJSONObject(k);
                                    KeyMapProfile.Slot slot = new KeyMapProfile.Slot();
                                    slot.label = so.optString("label", "");
                                    JSONArray sca = so.optJSONArray("codes");
                                    if (sca != null) {
                                        slot.codes = new int[sca.length()];
                                        for (int m = 0; m < sca.length(); m++) {
                                            slot.codes[m] = sca.getInt(m);
                                        }
                                    }
                                    e.slots.add(slot);
                                }
                            }
                            p.entries.add(e);
                        }
                    }
                    profiles.add(p);
                }
            }
        } catch (IOException | JSONException | RuntimeException e) {
            Log.w(TAG, "Failed to load key mapping, using defaults", e);
            profiles.clear();
        }
        if (profiles.isEmpty()) {
            createDefaultProfile();
        }
        if (activeId == null || getActiveProfile() == null) {
            activeId = profiles.get(0).id;
        }
    }

    public void save() {
        try {
            JSONObject root = new JSONObject();
            root.put("active", activeId);
            JSONArray arr = new JSONArray();
            for (KeyMapProfile p : profiles) {
                JSONObject po = new JSONObject();
                po.put("id", p.id);
                po.put("name", p.name);
                JSONArray ea = new JSONArray();
                for (KeyMapProfile.Entry e : p.entries) {
                    JSONObject eo = new JSONObject();
                    eo.put("label", e.label);
                    JSONArray ca = new JSONArray();
                    for (int c : e.codes) {
                        ca.put(c);
                    }
                    eo.put("codes", ca);
                    eo.put("x", e.x);
                    eo.put("y", e.y);
                    eo.put("size", e.sizeDp);
                    eo.put("alpha", e.alpha);
                    eo.put("type", e.type);
                    eo.put("func", e.func);
                    JSONArray wa = new JSONArray();
                    for (int c : e.wheelCodes) {
                        wa.put(c);
                    }
                    eo.put("wheelCodes", wa);
                    eo.put("floating", e.floating);
                    eo.put("expandedScale", e.expandedScale);
                    JSONArray sa = new JSONArray();
                    for (KeyMapProfile.Slot s : e.slots) {
                        JSONObject so = new JSONObject();
                        so.put("label", s.label);
                        JSONArray sca = new JSONArray();
                        for (int c : s.codes) {
                            sca.put(c);
                        }
                        so.put("codes", sca);
                        sa.put(so);
                    }
                    eo.put("slots", sa);
                    ea.put(eo);
                }
                po.put("entries", ea);
                arr.put(po);
            }
            root.put("profiles", arr);
            FileOutputStream out = new FileOutputStream(file);
            out.write(root.toString().getBytes(StandardCharsets.UTF_8));
            out.close();
        } catch (IOException | JSONException e) {
            Log.w(TAG, "Failed to save key mapping", e);
        }
    }
}
