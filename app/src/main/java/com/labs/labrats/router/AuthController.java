package com.labs.labrats.router;

import android.content.Context;
import android.util.Base64;

import com.labs.labrats.FirebaseConfig;
import com.labs.labrats.WorkManager_Sync;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import fi.iki.elonen.NanoHTTPD;
import fi.iki.elonen.NanoHTTPD.IHTTPSession;
import fi.iki.elonen.NanoHTTPD.Response;

/**
 * Controller handling C2 Authentication, Login, and Logout sessions.
 */
public class AuthController {

    private static final int MAX_FAILED_ATTEMPTS = 5;
    private static final long LOCKOUT_DURATION_MS = 15 * 60 * 1000L; // 15 minutes
    private static final ConcurrentHashMap<String, AttemptState> failedAttempts = new ConcurrentHashMap<>();

    private static final NanoHTTPD.Response.IStatus STATUS_TOO_MANY_REQUESTS = new NanoHTTPD.Response.IStatus() {
        @Override
        public String getDescription() {
            return "429 Too Many Requests";
        }

        @Override
        public int getRequestStatus() {
            return 429;
        }
    };

    private static final class AttemptState {
        int count;
        long lockedUntilMs;
    }

    private final Context context;
    private final FirebaseConfig server;

    public AuthController(Context context, FirebaseConfig server) {
        this.context = context;
        this.server = server;
    }

    private String resolveClientKey(IHTTPSession session) {
        Map<String, String> headers = session.getHeaders();
        if (headers != null) {
            String fwd = headers.get("x-forwarded-for");
            if (fwd != null && !fwd.trim().isEmpty()) {
                int comma = fwd.indexOf(',');
                return (comma > 0 ? fwd.substring(0, comma) : fwd).trim();
            }
        }
        String remote = session.getRemoteIpAddress();
        return (remote != null && !remote.isEmpty()) ? remote : "unknown";
    }

    public Response handleLogin(IHTTPSession session, String loginHtml) {
        if (session.getMethod() != NanoHTTPD.Method.POST) {
            return server.serveGzippedProxy(session, "text/html", loginHtml);
        }

        try {
            session.parseBody(new HashMap<>());
            String pass = session.getParms().get("password");
            boolean isJson = "true".equals(session.getParms().get("json"));

            String clientKey = resolveClientKey(session);
            long now = System.currentTimeMillis();
            AttemptState state = failedAttempts.get(clientKey);
            if (state != null && state.lockedUntilMs > now) {
                long retrySec = Math.max(1L, (state.lockedUntilMs - now) / 1000L);
                FirebaseConfig.logActivity("SECURITY_ALERT: Brute-force lockout active for " + clientKey + " (" + retrySec + "s remaining)");
                if (isJson) {
                    return NanoHTTPD.newFixedLengthResponse(STATUS_TOO_MANY_REQUESTS, "application/json",
                            "{\"success\": false, \"locked\": true, \"retryAfterSeconds\": " + retrySec + "}");
                }
                Response lockedResp = server.serveGzippedProxy(session, "text/html",
                        loginHtml.replace("RESTRICTED_ACCESS", "LOCKED_15M_TOO_MANY_ATTEMPTS"));
                lockedResp.setStatus(STATUS_TOO_MANY_REQUESTS);
                return lockedResp;
            }

            // De-obfuscate payload if masked
            if (pass != null && pass.startsWith("0x_")) {
                try {
                    byte[] decoded = Base64.decode(pass.substring(3), Base64.DEFAULT);
                    pass = new StringBuilder(new String(decoded, "UTF-8")).reverse().toString();
                } catch (Exception ignored) {}
            }

            boolean isAuthenticated = PasswordHasher.verifyPassword(context, pass);

            if (isAuthenticated) {
                failedAttempts.remove(clientKey);
                FirebaseConfig.logActivity("AUTHENTICATION_SUCCESS: Uplink established");

                Response response;
                if (isJson) {
                    response = NanoHTTPD.newFixedLengthResponse(Response.Status.OK, "application/json", "{\"success\": true}");
                } else {
                    response = NanoHTTPD.newFixedLengthResponse(Response.Status.FOUND, "text/html", "");
                    response.addHeader("Location", "/");
                }

                String token = WorkManager_Sync.activeSessionToken;
                if (token == null || token.isEmpty()) {
                    token = UUID.randomUUID().toString();
                    WorkManager_Sync.activeSessionToken = token;
                }
                context.getSharedPreferences("StabilityConfig", Context.MODE_PRIVATE)
                        .edit().putString("session_token", token).apply();

                response.addHeader("Set-Cookie", "token=" + token + "; Path=/; Max-Age=31536000; SameSite=Lax");
                return response;
            } else {
                AttemptState updated = failedAttempts.computeIfAbsent(clientKey, k -> new AttemptState());
                synchronized (updated) {
                    if (updated.lockedUntilMs > 0 && updated.lockedUntilMs <= now) {
                        updated.count = 0;
                        updated.lockedUntilMs = 0;
                    }
                    updated.count++;
                    if (updated.count >= MAX_FAILED_ATTEMPTS) {
                        updated.lockedUntilMs = now + LOCKOUT_DURATION_MS;
                        FirebaseConfig.logActivity("SECURITY_ALERT: Brute-force lockout triggered for " + clientKey + " after " + updated.count + " failed attempts");
                    } else {
                        FirebaseConfig.logActivity("UPLINK_DENIED: Invalid credentials (" + updated.count + "/" + MAX_FAILED_ATTEMPTS + ")");
                    }
                }
                if (isJson) {
                    return NanoHTTPD.newFixedLengthResponse(Response.Status.OK, "application/json", "{\"success\": false}");
                } else {
                    return server.serveGzippedProxy(session, "text/html", loginHtml.replace("RESTRICTED_ACCESS", "INVALID_CREDENTIALS"));
                }
            }
        } catch (Exception e) {
            return server.serveErrorProxy("Login Authentication Exception: " + e.getMessage());
        }
    }

    public Response handleLogout(IHTTPSession session, String logoutHtml) {
        FirebaseConfig.logActivity("AUTHENTICATION_TERMINATED: Session closed");
        WorkManager_Sync.activeSessionToken = "";
        context.getSharedPreferences("StabilityConfig", Context.MODE_PRIVATE)
                .edit().remove("session_token").apply();

        Response response = server.serveGzippedProxy(session, "text/html", logoutHtml);
        response.addHeader("Set-Cookie", "token=; Path=/; Expires=Thu, 01 Jan 1970 00:00:01 GMT; HttpOnly; SameSite=Lax");
        response.addHeader("Set-Cookie", "c2_auth_token=; Path=/; Expires=Thu, 01 Jan 1970 00:00:01 GMT; HttpOnly; SameSite=Lax");
        response.addHeader("Set-Cookie", "access_token=; Path=/; Expires=Thu, 01 Jan 1970 00:00:01 GMT; HttpOnly; SameSite=Lax");
        response.addHeader("Set-Cookie", "refresh_token=; Path=/; Expires=Thu, 01 Jan 1970 00:00:01 GMT; HttpOnly; SameSite=Lax");
        return response;
    }
}
