package sibms;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** Password hashing (PBKDF2) and in-memory login sessions. */
final class Auth {
    private static final int ITERATIONS = 120_000;
    private static final long SESSION_MILLIS = 8L * 60 * 60 * 1000; // 8 hours
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String DUMMY_HASH = hashPassword("not-a-real-password");

    static final class Session {
        final int userId;
        final String username;
        final String fullName;
        final String role;
        final String department;
        final String cardStatus;
        final long expires;

        Session(int userId, String username, String fullName, String role, String department, String cardStatus) {
            this.userId = userId;
            this.username = username;
            this.fullName = fullName;
            this.role = role;
            this.department = department != null ? department : "General";
            this.cardStatus = cardStatus != null ? cardStatus : "active";
            this.expires = System.currentTimeMillis() + SESSION_MILLIS;
        }
    }

    private final ConcurrentHashMap<String, Session> sessions = new ConcurrentHashMap<>();

    String createSession(Session s) {
        sessions.values().removeIf(x -> x.expires < System.currentTimeMillis());
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        sessions.put(token, s);
        return token;
    }

    Session find(String token) {
        if (token == null) return null;
        Session s = sessions.get(token);
        if (s == null) return null;
        if (s.expires < System.currentTimeMillis()) {
            sessions.remove(token);
            return null;
        }
        return s;
    }

    void removeAllFor(String username) {
        sessions.values().removeIf(s -> s.username.equals(username));
    }

    void remove(String token) {
        if (token != null) sessions.remove(token);
    }

    // ---------------------------------------------------------------- passwords

    static String hashPassword(String password) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        byte[] hash = pbkdf2(password, salt, ITERATIONS);
        return "pbkdf2$" + ITERATIONS + "$" + Base64.getEncoder().encodeToString(salt)
            + "$" + Base64.getEncoder().encodeToString(hash);
    }

    /** Pass storedHash = null when the user does not exist (keeps timing similar). */
    static boolean verify(String password, String storedHash) {
        String h = storedHash == null ? DUMMY_HASH : storedHash;
        try {
            String[] p = h.split("\\$");
            int iter = Integer.parseInt(p[1]);
            byte[] salt = Base64.getDecoder().decode(p[2]);
            byte[] expected = Base64.getDecoder().decode(p[3]);
            boolean ok = MessageDigest.isEqual(expected, pbkdf2(password, salt, iter));
            return ok && storedHash != null;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static byte[] pbkdf2(String password, byte[] salt, int iterations) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, 256);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
