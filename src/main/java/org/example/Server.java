package org.example;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;

/** HTTP application server: the browser client and PostgreSQL meet here. */
public class Server {
    private static final int PORT = Integer.parseInt(System.getenv().getOrDefault("FITNESS_PORT", "5000"));
    private static final Map<String, String> STATIC = Map.of(
        "/", "/index.html",
        "/style.css", "/style.css",
        "/app.js", "/app.js"
    );

    public static void main(String[] args) throws Exception {
        Database.initialize();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", PORT), 0);
        server.createContext("/api/", Server::api);
        server.createContext("/", Server::staticFile);
        server.setExecutor(Executors.newFixedThreadPool(Math.max(4, Runtime.getRuntime().availableProcessors())));
        server.start();
        System.out.println("Royal Fitness Club запущен: http://localhost:" + PORT);
        System.out.println("Подключение к PostgreSQL настроено через FITNESS_DB_URL / FITNESS_DB_USER / FITNESS_DB_PASSWORD.");
    }

    private static void api(HttpExchange exchange) throws IOException {
        try {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if (path.equals("/api/dashboard") && method.equals("GET")) {
                dashboard(exchange);
            } else if (path.equals("/api/members") && method.equals("GET")) {
                members(exchange);
            } else if (path.equals("/api/members") && method.equals("POST")) {
                addMember(exchange);
            } else if (path.equals("/api/trainers") && method.equals("GET")) {
                trainers(exchange);
            } else if (path.equals("/api/bookings") && method.equals("GET")) {
                bookings(exchange);
            } else if (path.equals("/api/bookings") && method.equals("POST")) {
                addBooking(exchange);
            } else if (path.matches("/api/members/\\d+/status") && method.equals("POST")) {
                toggleMember(exchange, idFrom(path, 3));
            } else if (path.matches("/api/members/\\d+") && method.equals("DELETE")) {
                deleteMember(exchange, idFrom(path, 3));
            } else {
                json(exchange, 404, "{\"error\":\"Маршрут не найден\"}");
            }
        } catch (IllegalArgumentException ex) {
            json(exchange, 400, object("error", ex.getMessage()));
        } catch (SQLException ex) {
            ex.printStackTrace();
            int status = "23505".equals(ex.getSQLState()) ? 409 : 500;
            String message = status == 409 ? "Клиент с таким email уже зарегистрирован" : "Ошибка базы данных. Проверьте подключение PostgreSQL.";
            json(exchange, status, object("error", message));
        } catch (Exception ex) {
            ex.printStackTrace();
            json(exchange, 500, "{\"error\":\"Внутренняя ошибка сервера\"}");
        }
    }

    private static void dashboard(HttpExchange exchange) throws Exception {
        String sql = """
            SELECT
              (SELECT count(*) FROM members) AS members_total,
              (SELECT count(*) FROM members WHERE status = 'ACTIVE' AND end_date >= CURRENT_DATE) AS members_active,
              (SELECT count(*) FROM trainers) AS trainers_total,
              (SELECT count(*) FROM bookings WHERE status = 'BOOKED' AND session_at >= now() AND session_at < now() + interval '7 days') AS bookings_week
            """;
        try (Connection c = Database.connect(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            json(exchange, 200, "{\"membersTotal\":" + rs.getLong("members_total")
                + ",\"membersActive\":" + rs.getLong("members_active")
                + ",\"trainersTotal\":" + rs.getLong("trainers_total")
                + ",\"bookingsWeek\":" + rs.getLong("bookings_week") + "}");
        }
    }

    private static void members(HttpExchange exchange) throws Exception {
        Map<String, String> query = decode(exchange.getRequestURI().getRawQuery());
        String search = query.getOrDefault("q", "").trim();
        String status = query.getOrDefault("status", "ALL");
        String sql = "SELECT id, full_name AS name, email, phone, plan, status, start_date, end_date "
            + "FROM members WHERE (lower(full_name) LIKE lower(?) OR lower(email) LIKE lower(?) OR phone LIKE ?) "
            + "AND (? = 'ALL' OR status = ?) ORDER BY id DESC";
        try (Connection c = Database.connect(); PreparedStatement ps = c.prepareStatement(sql)) {
            String pattern = "%" + search + "%";
            ps.setString(1, pattern); ps.setString(2, pattern); ps.setString(3, pattern);
            ps.setString(4, status); ps.setString(5, status);
            try (ResultSet rs = ps.executeQuery()) { json(exchange, 200, rows(rs)); }
        }
    }

    private static void trainers(HttpExchange exchange) throws Exception {
        try (Connection c = Database.connect(); Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT id, full_name AS name, specialty, experience_years AS experience, accent FROM trainers ORDER BY id")) {
            json(exchange, 200, rows(rs));
        }
    }

    private static void bookings(HttpExchange exchange) throws Exception {
        String sql = """
            SELECT b.id, b.session_at, b.status, b.note,
                   m.full_name AS member_name, t.full_name AS trainer_name, t.specialty
            FROM bookings b JOIN members m ON m.id=b.member_id JOIN trainers t ON t.id=b.trainer_id
            WHERE b.session_at >= now() - interval '1 day'
            ORDER BY b.session_at LIMIT 12
            """;
        try (Connection c = Database.connect(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            json(exchange, 200, rows(rs));
        }
    }

    private static void addMember(HttpExchange exchange) throws Exception {
        Map<String, String> form = decode(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        String name = required(form, "name");
        String email = required(form, "email").toLowerCase();
        String phone = required(form, "phone");
        String plan = required(form, "plan").toUpperCase();
        int days = switch (plan) { case "START" -> 30; case "PREMIUM" -> 183; case "ROYAL" -> 365; default -> throw new IllegalArgumentException("Выберите доступный абонемент"); };
        if (!email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) throw new IllegalArgumentException("Проверьте формат email");
        String sql = "INSERT INTO members(full_name,email,phone,plan,status,start_date,end_date) VALUES (?,?,?,?, 'ACTIVE', CURRENT_DATE, CURRENT_DATE + ?) RETURNING id";
        try (Connection c = Database.connect(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, name); ps.setString(2, email); ps.setString(3, phone); ps.setString(4, plan); ps.setInt(5, days);
            try (ResultSet rs = ps.executeQuery()) { rs.next(); json(exchange, 201, "{\"id\":" + rs.getLong(1) + "}"); }
        }
    }

    private static void toggleMember(HttpExchange exchange, long id) throws Exception {
        String sql = "UPDATE members SET status=CASE WHEN status='ACTIVE' THEN 'EXPIRED' ELSE 'ACTIVE' END WHERE id=? RETURNING status";
        try (Connection c = Database.connect(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) { json(exchange, 404, "{\"error\":\"Клиент не найден\"}"); return; }
                json(exchange, 200, object("status", rs.getString(1)));
            }
        }
    }

    private static void deleteMember(HttpExchange exchange, long id) throws Exception {
        try (Connection c = Database.connect(); PreparedStatement ps = c.prepareStatement("DELETE FROM members WHERE id=?")) {
            ps.setLong(1, id);
            if (ps.executeUpdate() == 0) { json(exchange, 404, "{\"error\":\"Клиент не найден\"}"); return; }
            json(exchange, 200, "{\"deleted\":true}");
        }
    }

    private static void addBooking(HttpExchange exchange) throws Exception {
        Map<String, String> form = decode(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        long memberId = Long.parseLong(required(form, "memberId"));
        long trainerId = Long.parseLong(required(form, "trainerId"));
        LocalDateTime local = LocalDateTime.parse(required(form, "sessionAt"), DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        if (local.isBefore(LocalDateTime.now())) throw new IllegalArgumentException("Выберите время в будущем");
        String note = form.getOrDefault("note", "").trim();
        String sql = "INSERT INTO bookings(member_id,trainer_id,session_at,note) "
            + "SELECT m.id,t.id,?,? FROM members m, trainers t WHERE m.id=? AND t.id=? AND m.status='ACTIVE' AND m.end_date >= CURRENT_DATE RETURNING id";
        try (Connection c = Database.connect(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setTimestamp(1, Timestamp.valueOf(local)); ps.setString(2, note);
            ps.setLong(3, memberId); ps.setLong(4, trainerId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new IllegalArgumentException("Для записи нужен активный клиент и доступный тренер");
                json(exchange, 201, "{\"id\":" + rs.getLong(1) + "}");
            }
        }
    }

    private static void staticFile(HttpExchange exchange) throws IOException {
        String resource = STATIC.get(exchange.getRequestURI().getPath());
        if (resource == null || !exchange.getRequestMethod().equals("GET")) {
            send(exchange, 404, "text/plain; charset=utf-8", "Страница не найдена".getBytes(StandardCharsets.UTF_8));
            return;
        }
        try (var input = Server.class.getResourceAsStream(resource)) {
            if (input == null) { send(exchange, 404, "text/plain; charset=utf-8", "Ресурс не найден".getBytes(StandardCharsets.UTF_8)); return; }
            String type = resource.endsWith(".css") ? "text/css; charset=utf-8" : resource.endsWith(".js") ? "text/javascript; charset=utf-8" : "text/html; charset=utf-8";
            send(exchange, 200, type, input.readAllBytes());
        }
    }

    private static String rows(ResultSet rs) throws SQLException {
        StringBuilder out = new StringBuilder("[");
        var metadata = rs.getMetaData(); int columns = metadata.getColumnCount(); boolean firstRow = true;
        while (rs.next()) {
            if (!firstRow) out.append(','); firstRow = false; out.append('{');
            for (int i = 1; i <= columns; i++) {
                if (i > 1) out.append(',');
                out.append(quote(metadata.getColumnLabel(i))).append(':');
                Object value = rs.getObject(i);
                if (value == null) out.append("null");
                else if (value instanceof Number || value instanceof Boolean) out.append(value);
                else out.append(quote(value.toString()));
            }
            out.append('}');
        }
        return out.append(']').toString();
    }

    private static String object(String key, String value) { return "{" + quote(key) + ":" + quote(value) + "}"; }
    private static String quote(String value) {
        StringBuilder out = new StringBuilder("\"");
        for (char ch : value.toCharArray()) {
            switch (ch) {
                case '"' -> out.append("\\\""); case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n"); case '\r' -> out.append("\\r"); case '\t' -> out.append("\\t");
                default -> { if (ch < 32) out.append(String.format("\\u%04x", (int) ch)); else out.append(ch); }
            }
        }
        return out.append('"').toString();
    }

    private static Map<String, String> decode(String encoded) {
        Map<String, String> values = new LinkedHashMap<>();
        if (encoded == null || encoded.isEmpty()) return values;
        for (String pair : encoded.split("&")) {
            int split = pair.indexOf('=');
            String key = split < 0 ? pair : pair.substring(0, split);
            String value = split < 0 ? "" : pair.substring(split + 1);
            values.put(URLDecoder.decode(key, StandardCharsets.UTF_8), URLDecoder.decode(value, StandardCharsets.UTF_8));
        }
        return values;
    }

    private static String required(Map<String, String> values, String key) {
        String value = values.getOrDefault(key, "").trim();
        if (value.isEmpty()) throw new IllegalArgumentException("Заполните поле: " + key);
        return value;
    }

    private static long idFrom(String path, int segment) { return Long.parseLong(path.split("/")[segment]); }
    private static void json(HttpExchange exchange, int status, String content) throws IOException {
        send(exchange, status, "application/json; charset=utf-8", content.getBytes(StandardCharsets.UTF_8));
    }
    private static void send(HttpExchange exchange, int status, String type, byte[] body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, body.length);
        try (var output = exchange.getResponseBody()) { output.write(body); }
    }
}
