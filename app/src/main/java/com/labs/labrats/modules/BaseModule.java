package com.labs.labrats.modules;

import android.content.Context;
import com.labs.labrats.FirebaseConfig;
import fi.iki.elonen.NanoHTTPD;
import fi.iki.elonen.NanoHTTPD.Response;

public abstract class BaseModule {
    protected final Context context;
    protected final FirebaseConfig server;

    public BaseModule(Context context, FirebaseConfig server) {
        this.context = context;
        this.server = server;
    }

    protected String getHeader(String uri) {
        return server.getHeaderProxy(uri);
    }

    protected String getFooter() {
        return server.getFooter();
    }

    protected Response newResponse(Response.Status status, String mimeType, String data) {
        return NanoHTTPD.newFixedLengthResponse(status, mimeType, data);
    }

    protected String escapeHtml(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    /** Safely deletes a direct child file inside {@code dir}, blocking path traversal. */
    protected boolean deleteFileInDir(java.io.File dir, String fileName) {
        if (dir == null || fileName == null || fileName.isEmpty()
                || fileName.contains("/") || fileName.contains("\\") || fileName.contains("..")) {
            return false;
        }
        try {
            java.io.File target = new java.io.File(dir, fileName);
            String dirCanonical = dir.getCanonicalPath();
            String targetCanonical = target.getCanonicalPath();
            if (!targetCanonical.startsWith(dirCanonical + java.io.File.separator)) {
                return false;
            }
            return target.exists() && target.isFile() && target.delete();
        } catch (Exception e) {
            return false;
        }
    }
}
