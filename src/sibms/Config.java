package sibms;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Settings. Priority: environment variable > config.properties > default. */
final class Config {
    private static final Properties FILE = new Properties();

    static {
        Path p = Path.of("config.properties");
        if (Files.exists(p)) {
            try (InputStream in = Files.newInputStream(p)) {
                FILE.load(in);
            } catch (IOException e) {
                System.err.println("Warning: could not read config.properties: " + e.getMessage());
            }
        }
    }

    static final int PORT = getInt("SERVER_PORT", "server.port", 8080);
    static final String DB_HOST = get("DB_HOST", "db.host", "localhost");
    static final int DB_PORT = getInt("DB_PORT", "db.port", 5432);
    static final String DB_NAME = get("DB_NAME", "db.name", "student_benefits_db");
    static final String DB_USER = get("DB_USER", "db.user", "postgres");
    static final String DB_PASSWORD = get("DB_PASSWORD", "db.password", "postgres");
    /** Set db.ssl=true for cloud databases (Neon, Supabase, Azure, Render...). */
    static final boolean DB_SSL = "true".equalsIgnoreCase(get("DB_SSL", "db.ssl", "false"));
    static final String PUBLIC_DIR = get("PUBLIC_DIR", "public.dir", "public");

    private Config() {}

    static String jdbcUrl(String database) {
        return "jdbc:postgresql://" + DB_HOST + ":" + DB_PORT + "/" + database + (DB_SSL ? "?sslmode=require" : "");
    }

    private static String get(String env, String key, String def) {
        String v = System.getenv(env);
        if (v == null || v.isBlank()) v = FILE.getProperty(key);
        return (v == null || v.isBlank()) ? def : v.trim();
    }

    private static int getInt(String env, String key, int def) {
        String v = get(env, key, null);
        if (v == null) return def;
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Setting " + key + " must be a number, got: " + v);
        }
    }
}
