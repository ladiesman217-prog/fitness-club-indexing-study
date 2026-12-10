package org.example;

/** IntelliJ IDEA entry point. */
public class Main {
    public static void main(String[] args) throws Exception {
        try {
            Server.main(args);
        } catch (Exception error) {
            System.err.println("Не удалось запустить FORMA: проверьте PostgreSQL, базу fitness_club и переменные FITNESS_DB_URL / FITNESS_DB_USER / FITNESS_DB_PASSWORD.");
            System.err.println("Причина: " + error.getMessage());
            System.exit(1);
        }
    }
}
