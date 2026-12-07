package com.example.sso;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** Talks to the SSO server (SAML SP). Plain Java 8, no libraries. */
public class SsoClient {
    private final String baseUrl;
    private final String clientSecret;
    private final int timeoutMs;

    public SsoClient(String ssoBaseUrl, String clientSecret, int timeoutMs) {
        this.baseUrl = ssoBaseUrl.replaceAll("/+$", "");
        this.clientSecret = clientSecret;
        this.timeoutMs = timeoutMs;
    }

    /** URL to send the browser to. After login the SSO server redirects back to returnTo?ticket=... */
    public String loginUrl(String returnTo) {
        return baseUrl + "/saml/login?mode=ticket&returnTo=" + enc(returnTo);
    }

    /** URL that ends the SSO session at the IdP too (single logout) and then returns the browser to returnTo. */
    public String logoutUrl(String returnTo) {
        return baseUrl + "/saml/logout?returnTo=" + enc(returnTo);
    }

    /**
     * Exchange a one-time ticket for the user (server-to-server).
     * @return user attributes (id, email, name, employeeId, department, title, manager, groups), or null if the
     *         ticket is invalid, expired or already used.
     * @throws IOException if the SSO server is unreachable or rejects this client's secret.
     */
    public Map<String, String> verify(String ticket) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(baseUrl + "/api/sso/verify").openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(timeoutMs);
        c.setReadTimeout(timeoutMs);
        c.setDoOutput(true);
        c.setRequestProperty("Authorization", "Bearer " + clientSecret);
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        byte[] body = ("ticket=" + enc(ticket) + "&format=form").getBytes(StandardCharsets.UTF_8);
        try (OutputStream out = c.getOutputStream()) {
            out.write(body);
        }
        int code = c.getResponseCode();
        if (code == 400) return null;
        if (code != 200) throw new IOException("SSO verify failed: HTTP " + code);
        return parseForm(read(c.getInputStream()));
    }

    static Map<String, String> parseForm(String s) throws IOException {
        Map<String, String> m = new LinkedHashMap<String, String>();
        for (String pair : s.split("&")) {
            if (pair.isEmpty()) continue;
            int i = pair.indexOf('=');
            String k = i < 0 ? pair : pair.substring(0, i);
            String v = i < 0 ? "" : pair.substring(i + 1);
            m.put(URLDecoder.decode(k, "UTF-8"), URLDecoder.decode(v, "UTF-8"));
        }
        return m;
    }

    private static String read(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int n;
            while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
            return new String(buf.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            in.close();
        }
    }

    private static String enc(String v) {
        try {
            return URLEncoder.encode(v, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
