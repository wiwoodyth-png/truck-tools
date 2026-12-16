package com.woody.trucktools.remote;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * What the channel offers, parsed from channel/manifest.json. Only ever built from bytes whose
 * signature (channel/manifest.json.sig) has already verified, so every field here is trusted.
 *
 * {
 *   "app": { "versionCode": 3, "versionName": "0.2.1", "apk": "apk/trucktools-3.apk",
 *            "sha256": "...", "notes": "..." },
 *   "token": "<report token sealed with the device secret, optional>",
 *   "commands": [ { "id": "2026-12-16-a", "op": "report", "args": { ... } } ]
 * }
 */
public final class Manifest {
    public int appVersionCode;
    public String appVersionName = "";
    public String apkPath = "";
    public String apkSha256 = "";
    /** Plan B build (normal app, own signing key), for units that refused the system build. */
    public String apkAltPath = "";
    public String apkAltSha256 = "";
    public String notes = "";
    /** Signed emergency flag: install without waiting for Woody's OK (a broken prompt must never trap a fix). */
    public boolean force;
    public String sealedToken;
    public final List<Command> commands = new ArrayList<>();

    public static final class Command {
        public String id;
        public String op;
        public JSONObject args;
    }

    public static Manifest parse(String json) throws Exception {
        JSONObject o = new JSONObject(json);
        Manifest m = new Manifest();
        JSONObject app = o.optJSONObject("app");
        if (app != null) {
            m.appVersionCode = app.optInt("versionCode", 0);
            m.appVersionName = app.optString("versionName", "");
            m.apkPath = app.optString("apk", "");
            m.apkSha256 = app.optString("sha256", "");
            m.apkAltPath = app.optString("apkAlt", "");
            m.apkAltSha256 = app.optString("sha256Alt", "");
            m.notes = app.optString("notes", "");
            m.force = app.optBoolean("force", false);
        }
        m.sealedToken = o.optString("token", null);
        // "commands" are read by every version. "moreCommands" are read from 0.3.0 on and ignored by
        // 0.2.0, so a manifest that upgrades 0.2.0 can carry commands that need the new version:
        // 0.2.0 runs "commands" and installs, then the new version runs "moreCommands".
        addCommands(m, o.optJSONArray("commands"));
        addCommands(m, o.optJSONArray("moreCommands"));
        return m;
    }

    private static void addCommands(Manifest m, JSONArray cmds) throws Exception {
        {
            if (cmds == null) return;
            for (int i = 0; i < cmds.length(); i++) {
                JSONObject c = cmds.getJSONObject(i);
                Command cmd = new Command();
                cmd.id = c.getString("id");
                cmd.op = c.getString("op");
                cmd.args = c.optJSONObject("args");
                if (cmd.args == null) cmd.args = new JSONObject();
                m.commands.add(cmd);
            }
        }
    }
}
