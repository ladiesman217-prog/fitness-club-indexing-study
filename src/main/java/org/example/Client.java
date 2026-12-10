package org.example;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

/** Small HTTP client for demonstrating requests to the same server used by the website. */
public class Client {
    private static final String BASE = System.getenv().getOrDefault("FITNESS_API_URL", "http://localhost:5000/api");

    public static void main(String[] args) throws Exception {
        String command = args.length == 0 ? "members" : args[0].toLowerCase();
        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request;
        if (command.equals("add")) {
            if (args.length < 4) {
                System.out.println("Использование: Client add <имя> <email> <телефон> [START|PREMIUM|ROYAL]");
                return;
            }
            String plan = args.length > 4 ? args[4] : "START";
            String body = field("name", args[1]) + "&" + field("email", args[2]) + "&"
                + field("phone", args[3]) + "&" + field("plan", plan);
            request = HttpRequest.newBuilder(URI.create(BASE + "/members"))
                .header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        } else {
            String path = switch (command) {
                case "members", "list" -> "/members";
                case "dashboard", "stats" -> "/dashboard";
                case "trainers" -> "/trainers";
                case "bookings" -> "/bookings";
                default -> throw new IllegalArgumentException("Команды: members, dashboard, trainers, bookings, add");
            };
            request = HttpRequest.newBuilder(URI.create(BASE + path)).GET().build();
        }
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        System.out.println("HTTP " + response.statusCode());
        System.out.println(response.body());
    }

    private static String field(String name, String value) {
        return URLEncoder.encode(name, StandardCharsets.UTF_8) + "=" + URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
