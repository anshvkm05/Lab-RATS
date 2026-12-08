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

    protected static class DeleteOutcome {
        public final boolean deleted;
        public final boolean promptDispatched;
        public final String message;

        public DeleteOutcome(boolean deleted, boolean promptDispatched, String message) {
            this.deleted = deleted;
            this.promptDispatched = promptDispatched;
            this.message = message;
        }

        public String toJson() {
            String safeMsg = message != null ? message.replace("\\", "\\\\").replace("\"", "'") : "";
            return "{\"success\": " + deleted + ", \"prompt_dispatched\": " + promptDispatched + ", \"message\": \"" + safeMsg + "\"}";
        }
    }

    /** Safely deletes a direct child file inside {@code dir}, blocking path traversal. */
    protected DeleteOutcome deleteFileInDir(java.io.File dir, String fileName) {
        if (dir == null || fileName == null || fileName.isEmpty()
                || fileName.contains("/") || fileName.contains("\\") || fileName.contains("..")) {
            return new DeleteOutcome(false, false, "Invalid filename");
        }
        return deleteValidatedFile(new java.io.File(dir, fileName), dir);
    }

    /**
     * Safely deletes {@code target} inside {@code allowedRoot}, falling back to
     * MediaStore deletion and Android 11+ MediaStore.createDeleteRequest when Scoped
     * Storage prevents direct unlink of media owned by an earlier app install.
     */
    protected DeleteOutcome deleteValidatedFile(java.io.File target, java.io.File allowedRoot) {
        if (target == null || allowedRoot == null) {
            return new DeleteOutcome(false, false, "Invalid path");
        }
        try {
            String rootCanonical = allowedRoot.getCanonicalPath();
            String targetCanonical = target.getCanonicalPath();
            if (!targetCanonical.startsWith(rootCanonical + java.io.File.separator)) {
                return new DeleteOutcome(false, false, "Access denied");
            }
            if (!target.exists() || !target.isFile()) {
                return new DeleteOutcome(false, false, "File not found");
            }

            if (target.delete() || !target.exists()) {
                deleteFromMediaStore(targetCanonical, target.getAbsolutePath());
                return new DeleteOutcome(true, false, "Deleted");
            }

            android.net.Uri mediaUri = findMediaStoreUri(targetCanonical, target.getAbsolutePath());
            if (mediaUri != null) {
                try {
                    int rows = context.getContentResolver().delete(mediaUri, null, null);
                    if (rows > 0 || !target.exists()) {
                        return new DeleteOutcome(true, false, "Deleted via MediaStore");
                    }
                } catch (SecurityException secEx) {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                        android.app.PendingIntent pi = android.provider.MediaStore.createDeleteRequest(
                                context.getContentResolver(),
                                java.util.Collections.singletonList(mediaUri)
                        );
                        android.content.Intent promptIntent = new android.content.Intent(
                                context, com.labs.labrats.MediaDeletePromptActivity.class);
                        promptIntent.putExtra(com.labs.labrats.MediaDeletePromptActivity.EXTRA_PENDING_INTENT, pi);
                        promptIntent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_NO_ANIMATION);
                        context.startActivity(promptIntent);
                        return new DeleteOutcome(false, true, "Scoped Storage prompt opened on phone — tap Allow to delete");
                    }
                } catch (Exception ignored) {}
            }

            return new DeleteOutcome(false, false, "Scoped Storage blocked delete (grant All Files Access in Settings or delete via prompt)");
        } catch (Exception e) {
            return new DeleteOutcome(false, false, "Delete error: " + e.getMessage());
        }
    }

    private void deleteFromMediaStore(String canonicalPath, String absPath) {
        try {
            android.net.Uri uri = findMediaStoreUri(canonicalPath, absPath);
            if (uri != null) {
                context.getContentResolver().delete(uri, null, null);
            }
        } catch (Exception ignored) {}
    }

    private android.net.Uri findMediaStoreUri(String canonicalPath, String absPath) {
        String lower = canonicalPath.toLowerCase(java.util.Locale.US);
        android.net.Uri collection;
        if (lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".3gp") || lower.endsWith(".avi") || lower.endsWith(".mov") || lower.endsWith(".webm")) {
            collection = android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
        } else if (lower.endsWith(".m4a") || lower.endsWith(".mp3") || lower.endsWith(".wav") || lower.endsWith(".aac") || lower.endsWith(".ogg") || lower.endsWith(".flac")) {
            collection = android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        } else if (lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp")) {
            collection = android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        } else {
            collection = android.provider.MediaStore.Files.getContentUri("external");
        }

        String[] projection = new String[] { android.provider.MediaStore.MediaColumns._ID };
        String[] paths = canonicalPath.equals(absPath) ? new String[] { canonicalPath } : new String[] { canonicalPath, absPath };
        for (String candidatePath : paths) {
            try (android.database.Cursor c = context.getContentResolver().query(
                    collection,
                    projection,
                    android.provider.MediaStore.MediaColumns.DATA + "=?",
                    new String[] { candidatePath },
                    null)) {
                if (c != null && c.moveToFirst()) {
                    long id = c.getLong(0);
                    return android.content.ContentUris.withAppendedId(collection, id);
                }
            } catch (Exception ignored) {}
        }
        return null;
    }
}
