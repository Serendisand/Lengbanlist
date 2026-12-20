package org.leng.web;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class WebAuthManager {

    private static final long TOKEN_EXP_MS = 86_400_000L;
    private static final int PBKDF2_ITERATIONS = 210_000;
    private static final int PBKDF2_KEY_BITS = 256;

    private static final class Credentials {
        final String secret;
        final String username;
        final byte[] passwordSalt;
        final byte[] passwordKey;

        Credentials(String secret, String username, String password) {
            this.secret = secret;
            this.username = username;
            this.passwordSalt = new byte[16];
            new SecureRandom().nextBytes(this.passwordSalt);
            this.passwordKey = pbkdf2(password, this.passwordSalt);
        }
    }

    private volatile Credentials credentials;

    private final Map<String, Long> revokedTokens = new ConcurrentHashMap<>();

    public WebAuthManager(String secret, String username, String password) {
        this.credentials = new Credentials(secret, username, password);
    }

    public void reload(String newSecret, String newUsername, String newPassword) {
        this.credentials = new Credentials(newSecret, newUsername, newPassword);
    }

    public String login(String user, String pass) {
        Credentials current = credentials;
        if (user == null || pass == null) return null;
        // 用户名错误时也跑一遍哈希比较，避免用响应耗时探测管理员用户名
        boolean passwordOk = MessageDigest.isEqual(pbkdf2(pass, current.passwordSalt), current.passwordKey);
        boolean userOk = MessageDigest.isEqual(user.getBytes(StandardCharsets.UTF_8),
                current.username.getBytes(StandardCharsets.UTF_8));
        if (!passwordOk || !userOk) return null;
        return createToken(current.username);
    }

    public boolean validateToken(String token) {
        if (token == null || revokedTokens.containsKey(token)) return false;
        return parseToken(token) != null;
    }

    public void revokeToken(String token) {
        if (token == null || token.isEmpty()) return;
        JsonObject payload = parseToken(token);
        long expiresAt = payload == null
                ? System.currentTimeMillis() / 1000 + TOKEN_EXP_MS / 1000
                : payload.get("exp").getAsLong();
        revokedTokens.put(token, expiresAt);
        pruneRevoked();
    }

    public String getUsernameFromToken(String token) {
        JsonObject payload = parseToken(token);
        return payload != null ? payload.get("sub").getAsString() : null;
    }

    public String resolveActor(String token) {
        String name = getUsernameFromToken(token);
        if (name == null || name.trim().isEmpty()) {
            return "CONSOLE";
        }
        return "admin".equals(name) ? "CONSOLE" : name.trim();
    }

    private String createToken(String subject) {
        JsonObject header = new JsonObject();
        header.addProperty("alg", "HS256");
        header.addProperty("typ", "JWT");

        JsonObject payload = new JsonObject();
        long now = System.currentTimeMillis() / 1000;
        payload.addProperty("sub", subject);
        payload.addProperty("iat", now);
        payload.addProperty("exp", now + TOKEN_EXP_MS / 1000);

        String encodedHeader = b64url(header.toString());
        String encodedPayload = b64url(payload.toString());
        String signingInput = encodedHeader + "." + encodedPayload;
        String signature = hmacSha256(signingInput, credentials.secret);

        return signingInput + "." + signature;
    }

    private JsonObject parseToken(String token) {
        try {
            String[] parts = token.split("\\.");
            if (parts.length != 3) return null;
            Credentials current = credentials;
            if (!MessageDigest.isEqual(
                    hmacSha256(parts[0] + "." + parts[1], current.secret).getBytes(StandardCharsets.UTF_8),
                    parts[2].getBytes(StandardCharsets.UTF_8))) return null;

            String json = new String(Base64.getUrlDecoder().decode(parts[1]));
            JsonObject payload = JsonParser.parseString(json).getAsJsonObject();
            if (System.currentTimeMillis() / 1000 > payload.get("exp").getAsLong()) return null;
            return payload;
        } catch (Exception e) {
            return null;
        }
    }

    private static String hmacSha256(String data, String key) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return b64url(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private void pruneRevoked() {
        long now = System.currentTimeMillis() / 1000;
        Iterator<Map.Entry<String, Long>> it = revokedTokens.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue() < now) {
                it.remove();
            }
        }
    }

    private static byte[] pbkdf2(String password, byte[] salt) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, PBKDF2_ITERATIONS, PBKDF2_KEY_BITS);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static String b64url(String data) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data.getBytes(StandardCharsets.UTF_8));
    }

    private static String b64url(byte[] data) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }
}
