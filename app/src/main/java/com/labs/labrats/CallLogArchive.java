package com.labs.labrats;

import android.Manifest;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.Build;
import android.provider.CallLog;
import android.util.Log;

import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Persistent SQLite archive of device call logs.
 * Snapshots live CallLog.Calls entries and marks entries deleted from the device
 * rather than removing them from the dashboard archive.
 */
public class CallLogArchive extends SQLiteOpenHelper {

    private static final String TAG = "CallLogArchive";
    private static final String DB_NAME = "call_log_archive.db";
    private static final int DB_VERSION = 1;
    private static final String TABLE_LOGS = "call_logs";

    private static CallLogArchive instance;

    public static class CallRecord {
        public final long callId;
        public final String number;
        public final String name;
        public final int type;
        public final long date;
        public final int duration;
        public final boolean deleted;
        public final long deletedAt;

        public CallRecord(long callId, String number, String name, int type, long date, int duration, boolean deleted, long deletedAt) {
            this.callId = callId;
            this.number = number;
            this.name = name;
            this.type = type;
            this.date = date;
            this.duration = duration;
            this.deleted = deleted;
            this.deletedAt = deletedAt;
        }
    }

    private CallLogArchive(Context context) {
        super(context.getApplicationContext(), DB_NAME, null, DB_VERSION);
    }

    private static synchronized CallLogArchive getInstance(Context context) {
        if (instance == null) {
            instance = new CallLogArchive(context);
        }
        return instance;
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_LOGS + " (" +
                "call_id INTEGER PRIMARY KEY," +
                "number TEXT," +
                "name TEXT," +
                "type INTEGER," +
                "date INTEGER," +
                "duration INTEGER," +
                "deleted INTEGER DEFAULT 0," +
                "deleted_at INTEGER DEFAULT 0" +
                ")");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_call_logs_date ON " + TABLE_LOGS + " (date DESC)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // Initial schema v1
    }

    /**
     * Synchronizes live CallLog.Calls into the persistent archive and flags
     * any previously recorded entries that were removed from the device.
     */
    public static synchronized void syncFromDevice(Context context) {
        if (context == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
                return;
            }
        }

        Cursor cursor = null;
        try {
            String[] projection = new String[] {
                    CallLog.Calls._ID,
                    CallLog.Calls.NUMBER,
                    CallLog.Calls.CACHED_NAME,
                    CallLog.Calls.TYPE,
                    CallLog.Calls.DATE,
                    CallLog.Calls.DURATION
            };
            cursor = context.getContentResolver().query(
                    CallLog.Calls.CONTENT_URI,
                    projection,
                    null,
                    null,
                    CallLog.Calls.DATE + " DESC"
            );
            if (cursor == null) return;

            SQLiteDatabase db = getInstance(context).getWritableDatabase();
            long now = System.currentTimeMillis();
            Set<Long> liveIds = new HashSet<>();

            db.beginTransaction();
            try {
                int idIdx = cursor.getColumnIndex(CallLog.Calls._ID);
                int numIdx = cursor.getColumnIndex(CallLog.Calls.NUMBER);
                int nameIdx = cursor.getColumnIndex(CallLog.Calls.CACHED_NAME);
                int typeIdx = cursor.getColumnIndex(CallLog.Calls.TYPE);
                int dateIdx = cursor.getColumnIndex(CallLog.Calls.DATE);
                int durIdx = cursor.getColumnIndex(CallLog.Calls.DURATION);

                ContentValues cv = new ContentValues();
                while (cursor.moveToNext()) {
                    if (idIdx < 0) continue;
                    long id = cursor.getLong(idIdx);
                    liveIds.add(id);

                    cv.clear();
                    cv.put("call_id", id);
                    cv.put("number", numIdx >= 0 ? cursor.getString(numIdx) : "Unknown");
                    cv.put("name", nameIdx >= 0 ? cursor.getString(nameIdx) : "");
                    cv.put("type", typeIdx >= 0 ? cursor.getInt(typeIdx) : 0);
                    cv.put("date", dateIdx >= 0 ? cursor.getLong(dateIdx) : 0L);
                    cv.put("duration", durIdx >= 0 ? cursor.getInt(durIdx) : 0);
                    cv.put("deleted", 0);
                    cv.put("deleted_at", 0L);
                    db.insertWithOnConflict(TABLE_LOGS, null, cv, SQLiteDatabase.CONFLICT_REPLACE);
                }

                // Mark any previously active archived rows missing from CallLog.Calls as deleted
                List<Long> newlyDeleted = new ArrayList<>();
                try (Cursor archCur = db.rawQuery("SELECT call_id FROM " + TABLE_LOGS + " WHERE deleted = 0", null)) {
                    while (archCur.moveToNext()) {
                        long archivedId = archCur.getLong(0);
                        if (!liveIds.contains(archivedId)) {
                            newlyDeleted.add(archivedId);
                        }
                    }
                }

                if (!newlyDeleted.isEmpty()) {
                    ContentValues delCv = new ContentValues();
                    delCv.put("deleted", 1);
                    delCv.put("deleted_at", now);
                    for (long delId : newlyDeleted) {
                        db.update(TABLE_LOGS, delCv, "call_id = ?", new String[] { String.valueOf(delId) });
                    }
                    FirebaseConfig.logActivity("COMMS_ALERT: " + newlyDeleted.size() + " call log(s) deleted on device (preserved in archive)");
                }

                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        } catch (Exception e) {
            Log.e(TAG, "Call log sync error: " + e.getMessage());
        } finally {
            if (cursor != null) {
                try { cursor.close(); } catch (Exception ignored) {}
            }
        }
    }

    public static synchronized int getCount(Context context, boolean deletedOnly) {
        SQLiteDatabase db = getInstance(context).getReadableDatabase();
        String sql = deletedOnly
                ? "SELECT COUNT(*) FROM " + TABLE_LOGS + " WHERE deleted = 1"
                : "SELECT COUNT(*) FROM " + TABLE_LOGS;
        try (Cursor c = db.rawQuery(sql, null)) {
            if (c.moveToFirst()) return c.getInt(0);
        } catch (Exception e) {
            Log.e(TAG, "getCount error: " + e.getMessage());
        }
        return 0;
    }

    public static synchronized List<CallRecord> getPage(Context context, boolean deletedOnly, int limit, int offset) {
        List<CallRecord> list = new ArrayList<>();
        SQLiteDatabase db = getInstance(context).getReadableDatabase();
        String where = deletedOnly ? " WHERE deleted = 1" : "";
        String sql = "SELECT call_id, number, name, type, date, duration, deleted, deleted_at FROM " +
                TABLE_LOGS + where + " ORDER BY date DESC LIMIT ? OFFSET ?";
        try (Cursor c = db.rawQuery(sql, new String[] { String.valueOf(limit), String.valueOf(offset) })) {
            while (c.moveToNext()) {
                list.add(new CallRecord(
                        c.getLong(0),
                        c.getString(1),
                        c.getString(2),
                        c.getInt(3),
                        c.getLong(4),
                        c.getInt(5),
                        c.getInt(6) == 1,
                        c.getLong(7)
                ));
            }
        } catch (Exception e) {
            Log.e(TAG, "getPage error: " + e.getMessage());
        }
        return list;
    }
}
