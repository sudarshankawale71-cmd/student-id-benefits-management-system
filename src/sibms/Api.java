package sibms;

import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** All /api/* endpoints for the Student ID Benefits Management System. */
final class Api {
    private static final int MAX_BODY = 64 * 1024;
    private static final SecureRandom RANDOM = new SecureRandom();

    static final class ApiException extends RuntimeException {
        final int status;

        ApiException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    private static final class Resp {
        final int status;
        final Object body;

        Resp(int status, Object body) {
            this.status = status;
            this.body = body;
        }
    }

    private static final long LOCK_MILLIS = 10 * 60 * 1000;
    private static final int MAX_RESET_FAILS = 5;

    private final Db db;
    private final Auth auth;
    private final java.util.concurrent.ConcurrentHashMap<String, long[]> resetFails =
        new java.util.concurrent.ConcurrentHashMap<>();

    Api(Db db, Auth auth) {
        this.db = db;
        this.auth = auth;
    }

    // ------------------------------------------------------------------ plumbing

    void handle(HttpExchange ex) throws IOException {
        long t0 = System.nanoTime();
        int status = 500;
        String method = ex.getRequestMethod();
        String path = ex.getRequestURI().getPath();
        try {
            ex.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
            ex.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type, Authorization");
            ex.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS");
            if ("OPTIONS".equals(method)) {
                status = 204;
                ex.sendResponseHeaders(204, -1);
                return;
            }
            Resp r = route(ex, method, path);
            status = r.status;
            send(ex, r.status, r.body);
        } catch (ApiException e) {
            status = e.status;
            send(ex, e.status, error(e.getMessage()));
        } catch (SQLException e) {
            String state = e.getSQLState() == null ? "" : e.getSQLState();
            if (state.startsWith("08") || state.startsWith("57")) {
                status = 503;
                System.err.println("Database unavailable: " + e.getMessage());
                send(ex, 503, error("The database is not reachable right now. Please try again in a moment."));
            } else {
                status = 500;
                e.printStackTrace();
                send(ex, 500, error("Something went wrong on the server: " + e.getMessage()));
            }
        } catch (Exception e) {
            status = 500;
            e.printStackTrace();
            send(ex, 500, error("Something went wrong on the server. Please try again."));
        } finally {
            ex.close();
            System.out.printf("%s %s -> %d (%d ms)%n", method, path, status, (System.nanoTime() - t0) / 1_000_000);
        }
    }

    private Resp route(HttpExchange ex, String method, String path) throws Exception {
        String[] seg = path.split("/"); // "/api/benefits/5/claim" -> ["", "api", "benefits", "5", "claim"]
        if (seg.length < 3) throw new ApiException(404, "Not found");
        switch (seg[2]) {
            case "health":
                requireMethod(method, "GET");
                db.with(c -> {
                    try (Statement st = c.createStatement()) {
                        st.execute("SELECT 1");
                    }
                    return null;
                });
                return ok(map("status", "ok", "database", "connected", "system", "Student ID Benefits Management System"));

            case "login":
                requireMethod(method, "POST");
                return login(ex);

            case "register":
                requireMethod(method, "POST");
                return register(ex);

            case "forgot-password":
                requireMethod(method, "POST");
                return forgotPassword(ex);

            case "logout":
                requireMethod(method, "POST");
                auth.remove(bearer(ex));
                return ok(map("ok", true));

            case "me": {
                requireMethod(method, "GET");
                Auth.Session s = session(ex);
                return ok(map("user", getUserDetails(s.userId)));
            }

            case "benefits":
                return handleBenefits(ex, method, seg);

            case "members":
                return handleMembers(ex, method, seg);

            case "student":
                return handleStudent(ex, method, seg);

            case "admin":
                return handleAdmin(ex, method, seg);

            case "claims":
                return handleClaims(ex, method, seg);

            default:
                break;
        }
        throw new ApiException(404, "Not found");
    }

    // ------------------------------------------------------------------ auth routes

    private Resp login(HttpExchange ex) throws Exception {
        Map<String, Object> req = readJson(ex);
        String roleReq = str(req, "role");
        String username = str(req, "username");
        String pass = str(req, "password");
        if (username.isBlank() || pass.isBlank()) {
            throw new ApiException(400, "Username (Student ID) and password are required.");
        }

        return db.with(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id, username, full_name, department, role, password_hash, email, card_status, card_expiry FROM users WHERE lower(username) = lower(?)")) {
                ps.setString(1, username);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        Auth.verify(pass, null);
                        throw new ApiException(401, "Invalid Student ID or password.");
                    }
                    String actualRole = rs.getString("role");
                    if ("coordinator".equalsIgnoreCase(roleReq) || "admin".equalsIgnoreCase(roleReq)) {
                        if (!"coordinator".equalsIgnoreCase(actualRole) && !"admin".equalsIgnoreCase(actualRole)) {
                            throw new ApiException(403, "Access denied. Staff/Coordinator credentials required.");
                        }
                    } else if ("student".equalsIgnoreCase(roleReq)) {
                        if (!"student".equalsIgnoreCase(actualRole)) {
                            throw new ApiException(403, "Access denied. Student credentials required.");
                        }
                    }
                    String hash = rs.getString("password_hash");
                    if (!Auth.verify(pass, hash)) {
                        throw new ApiException(401, "Invalid Student ID or password.");
                    }

                    int id = rs.getInt("id");
                    String uname = rs.getString("username");
                    String name = rs.getString("full_name");
                    String dept = rs.getString("department");
                    String cardStatus = rs.getString("card_status");
                    Date expiry = rs.getDate("card_expiry");
                    String email = rs.getString("email");

                    Auth.Session s = new Auth.Session(id, uname, name, actualRole, dept, cardStatus);
                    String token = auth.createSession(s);

                    Map<String, Object> u = new LinkedHashMap<>();
                    u.put("id", id);
                    u.put("username", uname);
                    u.put("fullName", name);
                    u.put("department", dept);
                    u.put("role", actualRole);
                    u.put("email", email);
                    u.put("cardStatus", cardStatus);
                    u.put("cardExpiry", expiry != null ? expiry.toString() : "");

                    return ok(map("token", token, "user", u));
                }
            }
        });
    }

    private Resp register(HttpExchange ex) throws Exception {
        Map<String, Object> req = readJson(ex);
        String name = str(req, "fullName");
        String username = str(req, "username").toLowerCase().trim();
        String dept = str(req, "department");
        String email = str(req, "email").toLowerCase().trim();
        String pass = str(req, "password");

        if (name.isBlank() || username.isBlank() || email.isBlank() || pass.isBlank()) {
            throw new ApiException(400, "Full Name, Student ID, Email, and Password are all required.");
        }
        if (dept.isBlank()) dept = "General Studies";
        if (pass.length() < 6) {
            throw new ApiException(400, "Password must be at least 6 characters.");
        }
        if (!email.contains("@") || !email.contains(".")) {
            throw new ApiException(400, "Please provide a valid email address.");
        }

        final String finalDept = dept;
        return db.with(c -> {
            try (PreparedStatement check = c.prepareStatement(
                    "SELECT 1 FROM users WHERE lower(username) = lower(?) OR lower(email) = lower(?)")) {
                check.setString(1, username);
                check.setString(2, email);
                try (ResultSet rs = check.executeQuery()) {
                    if (rs.next()) {
                        throw new ApiException(409, "A student with that Student ID or email already exists.");
                    }
                }
            }

            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO users(username, full_name, department, role, password_hash, email, card_status, card_expiry) "
                        + "VALUES (?, ?, ?, 'student', ?, ?, 'active', CURRENT_DATE + 365) RETURNING id, card_expiry")) {
                ps.setString(1, username);
                ps.setString(2, name);
                ps.setString(3, finalDept);
                ps.setString(4, Auth.hashPassword(pass));
                ps.setString(5, email);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    int id = rs.getInt(1);
                    Date exp = rs.getDate(2);

                    Auth.Session s = new Auth.Session(id, username, name, "student", finalDept, "active");
                    String token = auth.createSession(s);

                    Map<String, Object> u = new LinkedHashMap<>();
                    u.put("id", id);
                    u.put("username", username);
                    u.put("fullName", name);
                    u.put("department", finalDept);
                    u.put("role", "student");
                    u.put("email", email);
                    u.put("cardStatus", "active");
                    u.put("cardExpiry", exp != null ? exp.toString() : "");

                    return ok(map("token", token, "user", u));
                }
            }
        });
    }

    private Resp forgotPassword(HttpExchange ex) throws Exception {
        Map<String, Object> req = readJson(ex);
        String username = str(req, "username").toLowerCase().trim();
        String email = str(req, "email").toLowerCase().trim();
        String newPass = str(req, "newPassword");

        if (username.isBlank() || email.isBlank() || newPass.isBlank()) {
            throw new ApiException(400, "Student ID, registered email, and new password are required.");
        }
        if (newPass.length() < 6) {
            throw new ApiException(400, "New password must be at least 6 characters.");
        }

        long now = System.currentTimeMillis();
        long[] fails = resetFails.get(username);
        if (fails != null && fails[0] >= MAX_RESET_FAILS && (now - fails[1]) < LOCK_MILLIS) {
            long remainingMins = Math.max(1, (LOCK_MILLIS - (now - fails[1])) / 60000);
            throw new ApiException(429, "Too many failed attempts. Try again in " + remainingMins + " minute(s).");
        }

        boolean reset = db.with(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE users SET password_hash = ? WHERE lower(username) = lower(?) AND lower(email) = lower(?)")) {
                ps.setString(1, Auth.hashPassword(newPass));
                ps.setString(2, username);
                ps.setString(3, email);
                return ps.executeUpdate() > 0;
            }
        });

        if (!reset) {
            resetFails.compute(username, (k, v) -> {
                if (v == null || (now - v[1]) >= LOCK_MILLIS) return new long[] {1, now};
                v[0]++;
                return v;
            });
            throw new ApiException(404, "No account matched that Student ID and email.");
        }

        resetFails.remove(username);
        auth.removeAllFor(username);
        return ok(map("ok", true, "message", "Password reset successful. Please sign in with your new password."));
    }

    private Map<String, Object> getUserDetails(int userId) throws SQLException {
        return db.with(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id, username, full_name, department, role, email, card_status, card_expiry FROM users WHERE id = ?")) {
                ps.setInt(1, userId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new ApiException(404, "User not found.");
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", rs.getInt("id"));
                    m.put("username", rs.getString("username"));
                    m.put("fullName", rs.getString("full_name"));
                    m.put("department", rs.getString("department"));
                    m.put("role", rs.getString("role"));
                    m.put("email", rs.getString("email"));
                    m.put("cardStatus", rs.getString("card_status"));
                    Date exp = rs.getDate("card_expiry");
                    m.put("cardExpiry", exp != null ? exp.toString() : "");
                    return m;
                }
            }
        });
    }

    // ------------------------------------------------------------------ benefits

    private Resp handleBenefits(HttpExchange ex, String method, String[] seg) throws Exception {
        // GET /api/benefits?q=&category=
        if (seg.length == 3 && "GET".equals(method)) {
            Map<String, String> query = query(ex);
            String q = query.getOrDefault("q", "").trim().toLowerCase();
            String cat = query.getOrDefault("category", "").trim();
            Auth.Session s = auth.find(bearer(ex));
            boolean isStaff = s != null && ("coordinator".equalsIgnoreCase(s.role) || "admin".equalsIgnoreCase(s.role));

            return db.with(c -> {
                StringBuilder sql = new StringBuilder(
                    "SELECT b.id, b.title, b.provider, b.category, b.discount_value, b.estimated_savings, "
                        + "b.description, b.terms, b.status, b.created_at, "
                        + "(SELECT count(*) FROM claims c WHERE c.benefit_id = b.id) AS claims_count "
                        + "FROM benefits b WHERE 1=1 ");

                List<Object> params = new ArrayList<>();
                if (!isStaff) {
                    sql.append("AND b.status = 'active' ");
                }
                if (!q.isEmpty()) {
                    sql.append("AND (lower(b.title) LIKE ? OR lower(b.provider) LIKE ? OR lower(b.description) LIKE ?) ");
                    String term = "%" + q + "%";
                    params.add(term);
                    params.add(term);
                    params.add(term);
                }
                if (!cat.isEmpty() && !"all".equalsIgnoreCase(cat)) {
                    sql.append("AND lower(b.category) = lower(?) ");
                    params.add(cat);
                }
                sql.append("ORDER BY b.id ASC");

                try (PreparedStatement ps = c.prepareStatement(sql.toString())) {
                    for (int i = 0; i < params.size(); i++) {
                        ps.setObject(i + 1, params.get(i));
                    }
                    try (ResultSet rs = ps.executeQuery()) {
                        List<Map<String, Object>> list = new ArrayList<>();
                        while (rs.next()) {
                            Map<String, Object> b = new LinkedHashMap<>();
                            b.put("id", rs.getInt("id"));
                            b.put("title", rs.getString("title"));
                            b.put("provider", rs.getString("provider"));
                            b.put("category", rs.getString("category"));
                            b.put("discountValue", rs.getString("discount_value"));
                            b.put("estimatedSavings", rs.getDouble("estimated_savings"));
                            b.put("description", rs.getString("description"));
                            b.put("terms", rs.getString("terms"));
                            b.put("status", rs.getString("status"));
                            b.put("claimsCount", rs.getInt("claims_count"));
                            list.add(b);
                        }
                        return ok(map("benefits", list));
                    }
                }
            });
        }

        // POST /api/benefits (add benefit - staff only)
        if (seg.length == 3 && "POST".equals(method)) {
            requireRole(ex, "coordinator", "admin");
            Map<String, Object> req = readJson(ex);
            String title = str(req, "title");
            String provider = str(req, "provider");
            String category = str(req, "category");
            String discountValue = str(req, "discountValue");
            double estSavings = num(req, "estimatedSavings");
            String desc = str(req, "description");
            String terms = str(req, "terms");

            if (title.isBlank() || provider.isBlank() || category.isBlank() || discountValue.isBlank()) {
                throw new ApiException(400, "Title, Provider, Category, and Discount Value are required.");
            }
            if (terms.isBlank()) terms = "Requires valid University Student ID";

            final String finalTerms = terms;
            return db.with(c -> {
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO benefits(title, provider, category, discount_value, estimated_savings, description, terms, status) "
                            + "VALUES (?,?,?,?,?,?,?,'active') RETURNING id")) {
                    ps.setString(1, title);
                    ps.setString(2, provider);
                    ps.setString(3, category);
                    ps.setString(4, discountValue);
                    ps.setDouble(5, estSavings);
                    ps.setString(6, desc);
                    ps.setString(7, finalTerms);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        int newId = rs.getInt(1);
                        return ok(map("ok", true, "id", newId, "message", "Benefit added successfully."));
                    }
                }
            });
        }

        // Single benefit operations: /api/benefits/{id}
        if (seg.length >= 4) {
            int benefitId;
            try {
                benefitId = Integer.parseInt(seg[3]);
            } catch (NumberFormatException e) {
                throw new ApiException(400, "Invalid benefit ID");
            }

            // POST /api/benefits/{id}/claim (student claims a benefit)
            if (seg.length == 5 && "claim".equals(seg[4])) {
                requireMethod(method, "POST");
                Auth.Session s = requireRole(ex, "student");
                return claimBenefit(s, benefitId);
            }

            // PUT /api/benefits/{id} (update benefit - staff only)
            if (seg.length == 4 && "PUT".equals(method)) {
                requireRole(ex, "coordinator", "admin");
                Map<String, Object> req = readJson(ex);
                String title = str(req, "title");
                String provider = str(req, "provider");
                String category = str(req, "category");
                String discountValue = str(req, "discountValue");
                double estSavings = num(req, "estimatedSavings");
                String desc = str(req, "description");
                String terms = str(req, "terms");
                String status = str(req, "status");
                final String finalStatus = status.isBlank() ? "active" : status;

                return db.with(c -> {
                    try (PreparedStatement ps = c.prepareStatement(
                            "UPDATE benefits SET title=?, provider=?, category=?, discount_value=?, estimated_savings=?, description=?, terms=?, status=? WHERE id=?")) {
                        ps.setString(1, title);
                        ps.setString(2, provider);
                        ps.setString(3, category);
                        ps.setString(4, discountValue);
                        ps.setDouble(5, estSavings);
                        ps.setString(6, desc);
                        ps.setString(7, terms);
                        ps.setString(8, finalStatus);
                        ps.setInt(9, benefitId);
                        int count = ps.executeUpdate();
                        if (count == 0) throw new ApiException(404, "Benefit not found.");
                        return ok(map("ok", true, "message", "Benefit updated successfully."));
                    }
                });
            }

            // DELETE /api/benefits/{id} (delete benefit - staff only)
            if (seg.length == 4 && "DELETE".equals(method)) {
                requireRole(ex, "coordinator", "admin");
                return db.with(c -> {
                    try (PreparedStatement ps = c.prepareStatement("DELETE FROM benefits WHERE id = ?")) {
                        ps.setInt(1, benefitId);
                        int count = ps.executeUpdate();
                        if (count == 0) throw new ApiException(404, "Benefit not found.");
                        return ok(map("ok", true, "message", "Benefit deleted successfully."));
                    }
                });
            }
        }

        throw new ApiException(404, "Not found");
    }

    private Resp claimBenefit(Auth.Session s, int benefitId) throws Exception {
        return db.with(c -> {
            // Check student card status and expiry
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT card_status, card_expiry FROM users WHERE id = ?")) {
                ps.setInt(1, s.userId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new ApiException(404, "Student record not found.");
                    String status = rs.getString("card_status");
                    Date expiry = rs.getDate("card_expiry");
                    if (!"active".equalsIgnoreCase(status)) {
                        throw new ApiException(403, "Your Student ID card is " + status + ". Please contact the campus perks office to reactivate.");
                    }
                    if (expiry != null && expiry.before(new java.util.Date())) {
                        throw new ApiException(403, "Your Student ID card has expired on " + expiry + ". Please renew your card to claim benefits.");
                    }
                }
            }

            // Check benefit existence and status
            String benefitTitle, benefitProvider, discountValue;
            double savings;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT title, provider, discount_value, estimated_savings, status FROM benefits WHERE id = ?")) {
                ps.setInt(1, benefitId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new ApiException(404, "Benefit not found.");
                    if (!"active".equalsIgnoreCase(rs.getString("status"))) {
                        throw new ApiException(400, "This benefit is currently inactive.");
                    }
                    benefitTitle = rs.getString("title");
                    benefitProvider = rs.getString("provider");
                    discountValue = rs.getString("discount_value");
                    savings = rs.getDouble("estimated_savings");
                }
            }

            // Check if already actively claimed
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT voucher_code FROM claims WHERE user_id = ? AND benefit_id = ? AND status = 'active'")) {
                ps.setInt(1, s.userId);
                ps.setInt(2, benefitId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        String existingCode = rs.getString("voucher_code");
                        throw new ApiException(409, "You already have an active voucher for this perk: " + existingCode);
                    }
                }
            }

            // Generate voucher code: BEN-XXXX-STU
            String voucherCode = String.format("BEN-%04d-STU", RANDOM.nextInt(9000) + 1000);
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO claims(voucher_code, user_id, benefit_id, claimed_at, status, notes) "
                        + "VALUES (?, ?, ?, now(), 'active', ?) RETURNING id, claimed_at")) {
                ps.setString(1, voucherCode);
                ps.setInt(2, s.userId);
                ps.setInt(3, benefitId);
                ps.setString(4, "Claimed via Student ID Portal");
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    int claimId = rs.getInt(1);
                    Map<String, Object> result = new LinkedHashMap<>();
                    result.put("claimId", claimId);
                    result.put("voucherCode", voucherCode);
                    result.put("title", benefitTitle);
                    result.put("provider", benefitProvider);
                    result.put("discountValue", discountValue);
                    result.put("estimatedSavings", savings);
                    return ok(map("ok", true, "claim", result, "message", "Benefit claimed successfully! Voucher: " + voucherCode));
                }
            }
        });
    }

    // ------------------------------------------------------------------ student routes

    private Resp handleStudent(HttpExchange ex, String method, String[] seg) throws Exception {
        Auth.Session s = requireRole(ex, "student");

        // GET /api/student/dashboard
        if (seg.length == 4 && "dashboard".equals(seg[3])) {
            requireMethod(method, "GET");
            return db.with(c -> {
                // Card details
                Map<String, Object> card = new LinkedHashMap<>();
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT username, full_name, department, email, card_status, card_expiry, created_at FROM users WHERE id = ?")) {
                    ps.setInt(1, s.userId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            card.put("studentId", rs.getString("username"));
                            card.put("fullName", rs.getString("full_name"));
                            card.put("department", rs.getString("department"));
                            card.put("email", rs.getString("email"));
                            card.put("cardStatus", rs.getString("card_status"));
                            Date exp = rs.getDate("card_expiry");
                            card.put("cardExpiry", exp != null ? exp.toString() : "");
                        }
                    }
                }

                // Student claims
                List<Map<String, Object>> claimsList = new ArrayList<>();
                int activeCount = 0;
                int redeemedCount = 0;
                double totalSavings = 0.0;

                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT c.id, c.voucher_code, c.status, c.claimed_at, c.redeemed_at, "
                            + "b.id AS benefit_id, b.title, b.provider, b.category, b.discount_value, b.estimated_savings, b.terms "
                            + "FROM claims c JOIN benefits b ON c.benefit_id = b.id "
                            + "WHERE c.user_id = ? ORDER BY c.claimed_at DESC")) {
                    ps.setInt(1, s.userId);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            Map<String, Object> cl = new LinkedHashMap<>();
                            cl.put("id", rs.getInt("id"));
                            cl.put("voucherCode", rs.getString("voucher_code"));
                            String st = rs.getString("status");
                            cl.put("status", st);
                            cl.put("claimedAt", rs.getTimestamp("claimed_at").toString());
                            java.sql.Timestamp red = rs.getTimestamp("redeemed_at");
                            cl.put("redeemedAt", red != null ? red.toString() : null);

                            cl.put("benefitId", rs.getInt("benefit_id"));
                            cl.put("title", rs.getString("title"));
                            cl.put("provider", rs.getString("provider"));
                            cl.put("category", rs.getString("category"));
                            cl.put("discountValue", rs.getString("discount_value"));
                            double sv = rs.getDouble("estimated_savings");
                            cl.put("estimatedSavings", sv);
                            cl.put("terms", rs.getString("terms"));

                            if ("active".equalsIgnoreCase(st)) activeCount++;
                            if ("redeemed".equalsIgnoreCase(st)) {
                                redeemedCount++;
                                totalSavings += sv;
                            }
                            claimsList.add(cl);
                        }
                    }
                }

                // Available perks count
                int availableCount = 0;
                try (Statement st = c.createStatement();
                     ResultSet rs = st.executeQuery("SELECT count(*) FROM benefits WHERE status = 'active'")) {
                    if (rs.next()) availableCount = rs.getInt(1);
                }

                Map<String, Object> resp = new LinkedHashMap<>();
                resp.put("card", card);
                resp.put("activeClaimsCount", activeCount);
                resp.put("redeemedCount", redeemedCount);
                resp.put("totalSavings", totalSavings);
                resp.put("availablePerksCount", availableCount);
                resp.put("claims", claimsList);
                return ok(resp);
            });
        }

        // POST /api/student/claims/{id}/cancel
        if (seg.length == 5 && "claims".equals(seg[3]) && "POST".equals(method)) {
            int claimId = Integer.parseInt(seg[4]);
            return db.with(c -> {
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE claims SET status = 'cancelled' WHERE id = ? AND user_id = ? AND status = 'active'")) {
                    ps.setInt(1, claimId);
                    ps.setInt(2, s.userId);
                    int count = ps.executeUpdate();
                    if (count == 0) throw new ApiException(400, "Could not cancel voucher. It may have already been redeemed or cancelled.");
                    return ok(map("ok", true, "message", "Benefit voucher cancelled."));
                }
            });
        }

        throw new ApiException(404, "Not found");
    }

    // ------------------------------------------------------------------ admin routes

    private Resp handleAdmin(HttpExchange ex, String method, String[] seg) throws Exception {
        requireRole(ex, "coordinator", "admin");

        // GET /api/admin/stats
        if (seg.length == 4 && "stats".equals(seg[3])) {
            requireMethod(method, "GET");
            return db.with(c -> {
                int totalBenefits = 0;
                int activeCards = 0;
                int totalClaims = 0;
                double totalSavings = 0.0;

                try (Statement st = c.createStatement();
                     ResultSet rs = st.executeQuery("SELECT count(*) FROM benefits")) {
                    if (rs.next()) totalBenefits = rs.getInt(1);
                }

                try (Statement st = c.createStatement();
                     ResultSet rs = st.executeQuery("SELECT count(*) FROM users WHERE role = 'student' AND card_status = 'active'")) {
                    if (rs.next()) activeCards = rs.getInt(1);
                }

                try (Statement st = c.createStatement();
                     ResultSet rs = st.executeQuery("SELECT count(*), coalesce(sum(b.estimated_savings), 0) "
                         + "FROM claims c JOIN benefits b ON c.benefit_id = b.id WHERE c.status = 'redeemed'")) {
                    if (rs.next()) {
                        totalClaims = rs.getInt(1);
                        totalSavings = rs.getDouble(2);
                    }
                }

                // System alerts: expiring student cards within 30 days & inactive benefits
                List<Map<String, Object>> alerts = new ArrayList<>();
                try (Statement st = c.createStatement();
                     ResultSet rs = st.executeQuery("SELECT count(*) FROM users WHERE role = 'student' AND card_status = 'active' AND card_expiry <= CURRENT_DATE + 30")) {
                    if (rs.next() && rs.getInt(1) > 0) {
                        alerts.add(map(
                            "type", "warning",
                            "message", rs.getInt(1) + " student ID card(s) are expiring within the next 30 days."
                        ));
                    }
                }

                try (Statement st = c.createStatement();
                     ResultSet rs = st.executeQuery("SELECT count(*) FROM users WHERE role = 'student' AND card_status = 'suspended'")) {
                    if (rs.next() && rs.getInt(1) > 0) {
                        alerts.add(map(
                            "type", "danger",
                            "message", rs.getInt(1) + " student account(s) currently suspended."
                        ));
                    }
                }

                try (Statement st = c.createStatement();
                     ResultSet rs = st.executeQuery("SELECT b.title, count(c.id) AS cnt FROM benefits b JOIN claims c ON b.id = c.benefit_id GROUP BY b.title ORDER BY cnt DESC LIMIT 1")) {
                    if (rs.next()) {
                        alerts.add(map(
                            "type", "info",
                            "message", "Most popular perk: '" + rs.getString("title") + "' with " + rs.getInt("cnt") + " student redemptions."
                        ));
                    }
                }

                Map<String, Object> resp = new LinkedHashMap<>();
                resp.put("totalBenefits", totalBenefits);
                resp.put("activeCards", activeCards);
                resp.put("totalClaims", totalClaims);
                resp.put("totalSavings", totalSavings);
                resp.put("alerts", alerts);
                return ok(resp);
            });
        }

        throw new ApiException(404, "Not found");
    }

    // ------------------------------------------------------------------ members (students)

    private Resp handleMembers(HttpExchange ex, String method, String[] seg) throws Exception {
        requireRole(ex, "coordinator", "admin");

        // GET /api/members?q=
        if (seg.length == 3 && "GET".equals(method)) {
            String q = query(ex).getOrDefault("q", "").trim().toLowerCase();
            return db.with(c -> {
                StringBuilder sql = new StringBuilder(
                    "SELECT u.id, u.username, u.full_name, u.department, u.role, u.email, u.card_status, u.card_expiry, u.created_at, "
                        + "(SELECT count(*) FROM claims c WHERE c.user_id = u.id) AS total_claims, "
                        + "(SELECT count(*) FROM claims c WHERE c.user_id = u.id AND c.status = 'active') AS active_claims "
                        + "FROM users u WHERE u.role = 'student' ");

                List<Object> params = new ArrayList<>();
                if (!q.isEmpty()) {
                    sql.append("AND (lower(u.username) LIKE ? OR lower(u.full_name) LIKE ? OR lower(u.department) LIKE ? OR lower(u.email) LIKE ?) ");
                    String term = "%" + q + "%";
                    params.add(term);
                    params.add(term);
                    params.add(term);
                    params.add(term);
                }
                sql.append("ORDER BY u.id DESC");

                try (PreparedStatement ps = c.prepareStatement(sql.toString())) {
                    for (int i = 0; i < params.size(); i++) {
                        ps.setObject(i + 1, params.get(i));
                    }
                    try (ResultSet rs = ps.executeQuery()) {
                        List<Map<String, Object>> members = new ArrayList<>();
                        while (rs.next()) {
                            Map<String, Object> m = new LinkedHashMap<>();
                            m.put("id", rs.getInt("id"));
                            m.put("username", rs.getString("username"));
                            m.put("fullName", rs.getString("full_name"));
                            m.put("department", rs.getString("department"));
                            m.put("role", rs.getString("role"));
                            m.put("email", rs.getString("email"));
                            m.put("cardStatus", rs.getString("card_status"));
                            Date exp = rs.getDate("card_expiry");
                            m.put("cardExpiry", exp != null ? exp.toString() : "");
                            m.put("totalClaims", rs.getInt("total_claims"));
                            m.put("activeClaims", rs.getInt("active_claims"));
                            members.add(m);
                        }
                        return ok(map("members", members));
                    }
                }
            });
        }

        // POST /api/members (create student)
        if (seg.length == 3 && "POST".equals(method)) {
            Map<String, Object> req = readJson(ex);
            String name = str(req, "fullName");
            String username = str(req, "username").toLowerCase().trim();
            String dept = str(req, "department");
            String email = str(req, "email").toLowerCase().trim();
            String pass = str(req, "password");

            if (name.isBlank() || username.isBlank() || email.isBlank() || pass.isBlank()) {
                throw new ApiException(400, "Full Name, Student ID, Email, and Password are required.");
            }
            if (dept.isBlank()) dept = "General Studies";

            final String finalDept = dept;
            return db.with(c -> {
                try (PreparedStatement check = c.prepareStatement(
                        "SELECT 1 FROM users WHERE lower(username) = lower(?) OR lower(email) = lower(?)")) {
                    check.setString(1, username);
                    check.setString(2, email);
                    try (ResultSet rs = check.executeQuery()) {
                        if (rs.next()) throw new ApiException(409, "A student with that ID or email already exists.");
                    }
                }

                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO users(username, full_name, department, role, password_hash, email, card_status, card_expiry) "
                            + "VALUES (?, ?, ?, 'student', ?, ?, 'active', CURRENT_DATE + 365) RETURNING id")) {
                    ps.setString(1, username);
                    ps.setString(2, name);
                    ps.setString(3, finalDept);
                    ps.setString(4, Auth.hashPassword(pass));
                    ps.setString(5, email);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        int id = rs.getInt(1);
                        return ok(map("ok", true, "id", id, "message", "Student created successfully."));
                    }
                }
            });
        }

        // Single member operations: /api/members/{id}
        if (seg.length >= 4) {
            int memberId = Integer.parseInt(seg[3]);

            // POST /api/members/{id}/renew-card (renew student ID card for 1 year)
            if (seg.length == 5 && "renew-card".equals(seg[4]) && "POST".equals(method)) {
                return db.with(c -> {
                    try (PreparedStatement ps = c.prepareStatement(
                            "UPDATE users SET card_status = 'active', card_expiry = CURRENT_DATE + 365 WHERE id = ? AND role = 'student'")) {
                        ps.setInt(1, memberId);
                        int count = ps.executeUpdate();
                        if (count == 0) throw new ApiException(404, "Student record not found.");
                        return ok(map("ok", true, "message", "Student ID card renewed successfully for 1 year."));
                    }
                });
            }

            // PUT /api/members/{id}
            if (seg.length == 4 && "PUT".equals(method)) {
                Map<String, Object> req = readJson(ex);
                String name = str(req, "fullName");
                String username = str(req, "username").toLowerCase().trim();
                String dept = str(req, "department");
                String email = str(req, "email").toLowerCase().trim();
                String cardStatus = str(req, "cardStatus");
                String pass = str(req, "password");

                if (name.isBlank() || username.isBlank() || email.isBlank()) {
                    throw new ApiException(400, "Full Name, Student ID, and Email are required.");
                }
                if (cardStatus.isBlank()) cardStatus = "active";

                final String finalCardStatus = cardStatus;
                return db.with(c -> {
                    // Check duplicate username/email among other users
                    try (PreparedStatement check = c.prepareStatement(
                            "SELECT 1 FROM users WHERE (lower(username) = lower(?) OR lower(email) = lower(?)) AND id <> ?")) {
                        check.setString(1, username);
                        check.setString(2, email);
                        check.setInt(3, memberId);
                        try (ResultSet rs = check.executeQuery()) {
                            if (rs.next()) throw new ApiException(409, "Another account already uses that ID or email.");
                        }
                    }

                    if (!pass.isBlank()) {
                        try (PreparedStatement ps = c.prepareStatement(
                                "UPDATE users SET full_name=?, username=?, department=?, email=?, card_status=?, password_hash=? WHERE id=?")) {
                            ps.setString(1, name);
                            ps.setString(2, username);
                            ps.setString(3, dept);
                            ps.setString(4, email);
                            ps.setString(5, finalCardStatus);
                            ps.setString(6, Auth.hashPassword(pass));
                            ps.setInt(7, memberId);
                            ps.executeUpdate();
                        }
                    } else {
                        try (PreparedStatement ps = c.prepareStatement(
                                "UPDATE users SET full_name=?, username=?, department=?, email=?, card_status=? WHERE id=?")) {
                            ps.setString(1, name);
                            ps.setString(2, username);
                            ps.setString(3, dept);
                            ps.setString(4, email);
                            ps.setString(5, finalCardStatus);
                            ps.setInt(6, memberId);
                            ps.executeUpdate();
                        }
                    }
                    return ok(map("ok", true, "message", "Student profile updated successfully."));
                });
            }

            // DELETE /api/members/{id}
            if (seg.length == 4 && "DELETE".equals(method)) {
                return db.with(c -> {
                    try (PreparedStatement ps = c.prepareStatement("DELETE FROM users WHERE id = ? AND role = 'student'")) {
                        ps.setInt(1, memberId);
                        int count = ps.executeUpdate();
                        if (count == 0) throw new ApiException(404, "Student record not found.");
                        return ok(map("ok", true, "message", "Student and their benefit history deleted successfully."));
                    }
                });
            }
        }

        throw new ApiException(404, "Not found");
    }

    // ------------------------------------------------------------------ claims & redemption

    private Resp handleClaims(HttpExchange ex, String method, String[] seg) throws Exception {
        requireRole(ex, "coordinator", "admin");

        // GET /api/claims?q=&status=
        if (seg.length == 3 && "GET".equals(method)) {
            Map<String, String> q = query(ex);
            String term = q.getOrDefault("q", "").trim().toLowerCase();
            String stFilter = q.getOrDefault("status", "").trim().toLowerCase();

            return db.with(c -> {
                StringBuilder sql = new StringBuilder(
                    "SELECT c.id, c.voucher_code, c.status, c.claimed_at, c.redeemed_at, "
                        + "u.username AS student_id, u.full_name AS student_name, u.department, "
                        + "b.title AS benefit_title, b.provider, b.category, b.discount_value, b.estimated_savings "
                        + "FROM claims c "
                        + "JOIN users u ON c.user_id = u.id "
                        + "JOIN benefits b ON c.benefit_id = b.id WHERE 1=1 ");

                List<Object> params = new ArrayList<>();
                if (!term.isEmpty()) {
                    sql.append("AND (lower(c.voucher_code) LIKE ? OR lower(u.username) LIKE ? OR lower(u.full_name) LIKE ? OR lower(b.title) LIKE ?) ");
                    String s = "%" + term + "%";
                    params.add(s);
                    params.add(s);
                    params.add(s);
                    params.add(s);
                }
                if (!stFilter.isEmpty() && !"all".equals(stFilter)) {
                    sql.append("AND lower(c.status) = lower(?) ");
                    params.add(stFilter);
                }
                sql.append("ORDER BY c.claimed_at DESC LIMIT 200");

                try (PreparedStatement ps = c.prepareStatement(sql.toString())) {
                    for (int i = 0; i < params.size(); i++) {
                        ps.setObject(i + 1, params.get(i));
                    }
                    try (ResultSet rs = ps.executeQuery()) {
                        List<Map<String, Object>> list = new ArrayList<>();
                        while (rs.next()) {
                            Map<String, Object> item = new LinkedHashMap<>();
                            item.put("id", rs.getInt("id"));
                            item.put("voucherCode", rs.getString("voucher_code"));
                            item.put("status", rs.getString("status"));
                            item.put("claimedAt", rs.getTimestamp("claimed_at").toString());
                            java.sql.Timestamp red = rs.getTimestamp("redeemed_at");
                            item.put("redeemedAt", red != null ? red.toString() : null);
                            item.put("studentId", rs.getString("student_id"));
                            item.put("studentName", rs.getString("student_name"));
                            item.put("department", rs.getString("department"));
                            item.put("benefitTitle", rs.getString("benefit_title"));
                            item.put("provider", rs.getString("provider"));
                            item.put("discountValue", rs.getString("discount_value"));
                            item.put("estimatedSavings", rs.getDouble("estimated_savings"));
                            list.add(item);
                        }
                        return ok(map("claims", list));
                    }
                }
            });
        }

        // POST /api/claims/redeem -> {voucherCode: "..."}
        if (seg.length == 4 && "redeem".equals(seg[3]) && "POST".equals(method)) {
            Map<String, Object> req = readJson(ex);
            String voucherCode = str(req, "voucherCode").trim().toUpperCase();
            if (voucherCode.isBlank()) throw new ApiException(400, "Voucher code is required.");

            return db.with(c -> {
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT c.id, c.status, u.username, u.full_name, b.title, b.discount_value, b.estimated_savings "
                            + "FROM claims c JOIN users u ON c.user_id = u.id JOIN benefits b ON c.benefit_id = b.id "
                            + "WHERE upper(c.voucher_code) = ?")) {
                    ps.setString(1, voucherCode);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new ApiException(404, "Voucher code not found: " + voucherCode);
                        int claimId = rs.getInt("id");
                        String currentStatus = rs.getString("status");
                        if ("redeemed".equalsIgnoreCase(currentStatus)) {
                            throw new ApiException(400, "Voucher " + voucherCode + " has already been redeemed.");
                        }
                        if ("cancelled".equalsIgnoreCase(currentStatus)) {
                            throw new ApiException(400, "Voucher " + voucherCode + " was cancelled by the student.");
                        }

                        String studentName = rs.getString("full_name");
                        String studentId = rs.getString("username");
                        String perk = rs.getString("title");
                        String discount = rs.getString("discount_value");
                        double savings = rs.getDouble("estimated_savings");

                        // Mark redeemed
                        try (PreparedStatement update = c.prepareStatement(
                                "UPDATE claims SET status = 'redeemed', redeemed_at = now() WHERE id = ?")) {
                            update.setInt(1, claimId);
                            update.executeUpdate();
                        }

                        Map<String, Object> data = new LinkedHashMap<>();
                        data.put("voucherCode", voucherCode);
                        data.put("studentName", studentName);
                        data.put("studentId", studentId);
                        data.put("perk", perk);
                        data.put("discountValue", discount);
                        data.put("estimatedSavings", savings);
                        return ok(map("ok", true, "message", "Voucher verified and redeemed successfully!", "claim", data));
                    }
                }
            });
        }

        throw new ApiException(404, "Not found");
    }

    // ------------------------------------------------------------------ helpers

    private Auth.Session session(HttpExchange ex) {
        String token = bearer(ex);
        if (token == null) throw new ApiException(401, "Please log in to continue.");
        Auth.Session s = auth.find(token);
        if (s == null) throw new ApiException(401, "Session expired or invalid. Please log in again.");
        return s;
    }

    private Auth.Session requireRole(HttpExchange ex, String... roles) {
        Auth.Session s = session(ex);
        for (String r : roles) {
            if (r.equalsIgnoreCase(s.role)) return s;
        }
        throw new ApiException(403, "Access denied. Insufficient permissions.");
    }

    private static String bearer(HttpExchange ex) {
        String h = ex.getRequestHeaders().getFirst("Authorization");
        if (h == null) return null;
        h = h.trim();
        if (h.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return h.substring(7).trim();
        }
        return null;
    }

    private static void requireMethod(String actual, String expected) {
        if (!expected.equalsIgnoreCase(actual)) {
            throw new ApiException(405, "Method " + actual + " not allowed. Expected " + expected);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> readJson(HttpExchange ex) throws IOException {
        byte[] bytes = ex.getRequestBody().readNBytes(MAX_BODY);
        if (bytes.length == 0) return Map.of();
        String text = new String(bytes, StandardCharsets.UTF_8);
        try {
            Object o = Json.parse(text);
            if (o instanceof Map) return (Map<String, Object>) o;
            throw new ApiException(400, "JSON body must be an object.");
        } catch (IllegalArgumentException e) {
            throw new ApiException(400, "Invalid JSON: " + e.getMessage());
        }
    }

    private static Map<String, String> query(HttpExchange ex) {
        Map<String, String> m = new HashMap<>();
        String raw = ex.getRequestURI().getRawQuery();
        if (raw == null || raw.isBlank()) return m;
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            if (eq < 0) {
                m.put(urlDecode(pair), "");
            } else {
                m.put(urlDecode(pair.substring(0, eq)), urlDecode(pair.substring(eq + 1)));
            }
        }
        return m;
    }

    private static String urlDecode(String s) {
        return URLDecoder.decode(s, StandardCharsets.UTF_8);
    }

    private static void send(HttpExchange ex, int status, Object body) throws IOException {
        byte[] bytes = Json.stringify(body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static Resp ok(Object body) {
        return new Resp(200, body);
    }

    private static Map<String, Object> error(String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("error", message);
        return m;
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    private static String str(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v == null ? "" : v.toString().trim();
    }

    private static double num(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (v instanceof Number) return ((Number) v).doubleValue();
        if (v != null) {
            try {
                return Double.parseDouble(v.toString().trim());
            } catch (NumberFormatException ignored) {}
        }
        return 0.0;
    }
}
