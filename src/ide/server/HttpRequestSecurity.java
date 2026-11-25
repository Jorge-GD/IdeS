package ide.server;

import com.sun.net.httpserver.Headers;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * Token de sesion en memoria, cookie HttpOnly/SameSite=Strict y validacion estricta de Host y Origin.
 */
public final class HttpRequestSecurity {

    public static final String COOKIE_NAME = "idefalso_token";

    public enum AuthOutcome {
        AUTHENTICATED_VIA_QUERY,
        AUTHENTICATED_VIA_COOKIE,
        UNAUTHORIZED
    }

    private final String token;
    private final byte[] tokenBytes;

    public HttpRequestSecurity(String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("El token de sesion no puede estar vacio");
        }
        this.token = token;
        this.tokenBytes = token.getBytes(StandardCharsets.UTF_8);
    }

    public static HttpRequestSecurity generate() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return new HttpRequestSecurity(HexFormat.of().formatHex(bytes));
    }

    public String token() {
        return token;
    }

    public boolean isAllowedHost(Headers headers, int port) {
        if (headers == null) {
            return false;
        }
        List<String> hosts = headers.get("Host");
        if (hosts == null || hosts.size() != 1) {
            return false;
        }
        String host = hosts.get(0).trim().toLowerCase(Locale.ROOT);
        return host.equals("127.0.0.1:" + port) || host.equals("localhost:" + port);
    }

    public boolean isAllowedOrigin(String method, Headers headers, int port) {
        if ("GET".equalsIgnoreCase(method)) {
            return true;
        }
        if (headers == null) {
            return true;
        }
        List<String> origins = headers.get("Origin");
        if (origins == null || origins.isEmpty()) {
            return true;
        }
        if (origins.size() != 1) {
            return false;
        }
        String origin = origins.get(0).trim().toLowerCase(Locale.ROOT);
        return origin.equals("http://127.0.0.1:" + port) || origin.equals("http://localhost:" + port);
    }

    public AuthOutcome authenticate(String queryToken, Headers headers) {
        if (queryToken != null) {
            return constantTimeEquals(queryToken)
                    ? AuthOutcome.AUTHENTICATED_VIA_QUERY
                    : AuthOutcome.UNAUTHORIZED;
        }
        if (headers != null) {
            List<String> cookieHeaders = headers.get("Cookie");
            if (cookieHeaders != null) {
                for (String header : cookieHeaders) {
                    if (header == null || header.isBlank()) {
                        continue;
                    }
                    for (String part : header.split(";")) {
                        int eq = part.indexOf('=');
                        if (eq <= 0) {
                            continue;
                        }
                        String name = part.substring(0, eq).trim();
                        String value = part.substring(eq + 1).trim();
                        if (COOKIE_NAME.equals(name) && constantTimeEquals(value)) {
                            return AuthOutcome.AUTHENTICATED_VIA_COOKIE;
                        }
                    }
                }
            }
        }
        return AuthOutcome.UNAUTHORIZED;
    }

    public String buildSessionCookieHeader() {
        return COOKIE_NAME + "=" + token + "; Path=/; HttpOnly; SameSite=Strict";
    }

    private boolean constantTimeEquals(String candidate) {
        if (candidate == null) {
            return false;
        }
        return MessageDigest.isEqual(tokenBytes, candidate.getBytes(StandardCharsets.UTF_8));
    }
}
