package com.chronicle.netflixprobe;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONObject;

/** Returns Netflix rows from the TV provider as base64 JSON in the broadcast result. */
public class Probe extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        JSONObject out = new JSONObject();
        read(context, "watch_next_program", "netflix", out);
        // the larger tables are only read on request (--ez all true)
        if (intent.getBooleanExtra("all", false)) {
            read(context, "preview_program", "preview", out);
            read(context, "channel", "channel", out);
        }
        setResultCode(1);
        setResultData(Base64.encodeToString(
                out.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
    }

    private void read(Context context, String table, String key, JSONObject out) {
        String suffix = key.equals("netflix") ? "" : key;
        try (Cursor q = context.getContentResolver().query(
                Uri.parse("content://android.media.tv/" + table), null, null, null, null)) {
            JSONArray rows = new JSONArray();
            JSONObject counts = new JSONObject();
            int pkg = q.getColumnIndex("package_name");
            while (q.moveToNext()) {
                String p = String.valueOf(pkg >= 0 ? q.getString(pkg) : null);
                counts.put(p, counts.optInt(p) + 1);
                if (!"com.netflix.ninja".equals(p) || rows.length() >= 120) continue;
                JSONObject row = new JSONObject();
                for (int n = 0; n < q.getColumnCount(); n++) {
                    int type = q.getType(n);
                    if (type != Cursor.FIELD_TYPE_NULL && type != Cursor.FIELD_TYPE_BLOB)
                        row.put(q.getColumnName(n), q.getString(n));
                }
                rows.put(row);
            }
            out.put(key, rows);
            out.put(suffix.isEmpty() ? "counts" : suffix + "Counts", counts);
        } catch (Exception e) {
            try { out.put(suffix.isEmpty() ? "error" : suffix + "Error", e.toString()); }
            catch (Exception ignored) { }
        }
    }
}
