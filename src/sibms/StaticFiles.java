package sibms;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

/** Serves the website files (HTML/CSS/JS) from the public folder. */
final class StaticFiles implements HttpHandler {
    private static final Map<String, String> TYPES = Map.of(
        "html", "text/html; charset=utf-8",
        "css", "text/css; charset=utf-8",
        "js", "application/javascript; charset=utf-8",
        "json", "application/json; charset=utf-8",
        "svg", "image/svg+xml",
        "png", "image/png",
        "jpg", "image/jpeg",
        "jpeg", "image/jpeg",
        "gif", "image/gif",
        "ico", "image/x-icon");

    /** Short, easy-to-type addresses for the main pages. */
    private static final Map<String, String> ALIASES = Map.ofEntries(
        Map.entry("/register", "/student-register.html"),
        Map.entry("/signup", "/student-register.html"),
        Map.entry("/forgot", "/forgot-password.html"),
        Map.entry("/forgot-password", "/forgot-password.html"),
        Map.entry("/login", "/student-login.html"),
        Map.entry("/student", "/student-login.html"),
        Map.entry("/admin", "/admin-login.html"),
        Map.entry("/coordinator", "/admin-login.html"),
        Map.entry("/staff", "/admin-login.html"),
        Map.entry("/benefits", "/benefits.html"),
        Map.entry("/catalog", "/benefits.html"));

    /** Only these file types may be served from the project folder itself. */
    private static final Set<String> ROOT_TYPES = Set.of("html", "css", "js", "png", "jpg", "jpeg", "gif", "svg", "ico");

    private final Path root = Path.of(Config.PUBLIC_DIR).toAbsolutePath().normalize();
    private final Path projectDir = Path.of("").toAbsolutePath().normalize();

    boolean exists() {
        return Files.isDirectory(root);
    }

    Path root() {
        return root;
    }

    boolean has(String fileName) {
        return Files.isRegularFile(root.resolve(fileName));
    }

    private static String extOf(String name) {
        return name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase() : "";
    }

    private static Path resolveIn(Path base, String rel) {
        try {
            Path f = base.resolve(rel).normalize();
            if (f.startsWith(base) && Files.isRegularFile(f)) return f;
        } catch (InvalidPathException ignored) {
        }
        return null;
    }

    /** public/ first; then name + ".html"; then (safe file types only) the project folder itself. */
    private Path find(String path) {
        String rel = path.substring(1);
        Path f = resolveIn(root, rel);
        if (f == null && !rel.contains(".")) f = resolveIn(root, rel + ".html");
        if (f == null && rel.indexOf('/') < 0 && ROOT_TYPES.contains(extOf(rel))) f = resolveIn(projectDir, rel);
        return f;
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        try {
            String method = ex.getRequestMethod();
            if (!method.equals("GET") && !method.equals("HEAD")) {
                ex.sendResponseHeaders(405, -1);
                return;
            }
            String path = ex.getRequestURI().getPath();
            if (path.equals("/")) path = "/index.html";
            String key = path.length() > 1 && path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
            if (ALIASES.containsKey(key)) path = ALIASES.get(key);

            Path file = find(path);
            if (file == null) {
                notFound(ex);
                return;
            }
            String ext = extOf(file.getFileName().toString());
            byte[] data = Files.readAllBytes(file);
            ex.getResponseHeaders().set("Content-Type", TYPES.getOrDefault(ext, "application/octet-stream"));
            ex.getResponseHeaders().set("Cache-Control", "no-cache");
            ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            if (method.equals("HEAD")) {
                ex.getResponseHeaders().set("Content-Length", String.valueOf(data.length));
                ex.sendResponseHeaders(200, -1);
            } else {
                ex.sendResponseHeaders(200, data.length);
                try (OutputStream os = ex.getResponseBody()) {
                    os.write(data);
                }
            }
        } finally {
            ex.close();
        }
    }

    private static void notFound(HttpExchange ex) throws IOException {
        byte[] msg = "<h1>404 - Page not found</h1><p><a href=\"/\">Back to home</a></p>"
            .getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        ex.sendResponseHeaders(404, msg.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(msg);
        }
    }
}
