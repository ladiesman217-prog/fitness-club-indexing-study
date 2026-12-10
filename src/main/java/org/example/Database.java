package org.example;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;

/** PostgreSQL connection and first-run schema setup. Credentials come from the environment. */
final class Database {
    private Database() { }

    static Connection connect() throws Exception {
        String url = setting("FITNESS_DB_URL", "jdbc:postgresql://localhost:5432/fitness_club");
        String user = setting("FITNESS_DB_USER", "postgres");
        String password = System.getenv().getOrDefault("FITNESS_DB_PASSWORD", "");
        return DriverManager.getConnection(url, user, password);
    }

    static void initialize() throws Exception {
        StringBuilder sql = new StringBuilder();
        try (var stream = Database.class.getResourceAsStream("/schema.sql")) {
            if (stream == null) throw new IllegalStateException("Не найден файл schema.sql в ресурсах проекта");
            try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) sql.append(line).append('\n');
            }
        }
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            for (String command : sql.toString().split(";")) {
                if (!command.isBlank()) statement.execute(command);
            }
            seed(connection);
        }
    }

    private static void seed(Connection connection) throws Exception {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                INSERT INTO trainers (full_name, specialty, experience_years, accent)
                SELECT 'Алексей Иванов', 'Силовые тренировки', 8, 'lime'
                WHERE NOT EXISTS (SELECT 1 FROM trainers)
                """);
            statement.executeUpdate("""
                INSERT INTO trainers (full_name, specialty, experience_years, accent)
                SELECT 'Елена Смирнова', 'Йога и мобильность', 6, 'violet'
                WHERE (SELECT count(*) FROM trainers) < 2
                """);
            statement.executeUpdate("""
                INSERT INTO trainers (full_name, specialty, experience_years, accent)
                SELECT 'Дмитрий Волков', 'Бокс и функциональный тренинг', 10, 'orange'
                WHERE (SELECT count(*) FROM trainers) < 3
                """);
            statement.executeUpdate("""
                INSERT INTO members (full_name, email, phone, plan, status, start_date, end_date)
                SELECT 'Арман Касымов', 'arman@example.com', '+7 700 000 00 01', 'ROYAL', 'ACTIVE', CURRENT_DATE - 12, CURRENT_DATE + 353
                WHERE NOT EXISTS (SELECT 1 FROM members)
                """);
            statement.executeUpdate("""
                INSERT INTO members (full_name, email, phone, plan, status, start_date, end_date)
                SELECT 'Дана Алиева', 'dana@example.com', '+7 700 000 00 02', 'PREMIUM', 'ACTIVE', CURRENT_DATE - 32, CURRENT_DATE + 148
                WHERE (SELECT count(*) FROM members) < 2
                """);
            statement.executeUpdate("""
                INSERT INTO members (full_name, email, phone, plan, status, start_date, end_date)
                SELECT 'Азамат Искаков', 'azamat@example.com', '+7 700 000 00 03', 'START', 'EXPIRED', CURRENT_DATE - 62, CURRENT_DATE - 2
                WHERE (SELECT count(*) FROM members) < 3
                """);
        }
    }

    private static String setting(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
