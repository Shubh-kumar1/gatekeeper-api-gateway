import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

public class TimeService {
    public static void main(String[] args) throws IOException {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", args.length == 0 ? 18083 : Integer.parseInt(args[0])), 0);
        server.createContext("/v1/time", TimeService::time);
        server.start();
    }

    private static void time(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!exchange.getRequestURI().getPath().equals("/v1/time")) {
                reply(exchange, 404, "{\"error\":\"Unknown endpoint\"}");
                return;
            }
            if (!exchange.getRequestMethod().equals("GET")) {
                exchange.getResponseHeaders().set("Allow", "GET");
                reply(exchange, 405, "{\"error\":\"Use GET\"}");
                return;
            }
            String name = "UTC";
            try {
                String query = exchange.getRequestURI().getRawQuery();
                if (query != null) {
                    for (String field : query.split("&")) {
                        if (field.startsWith("zone=")) {
                            name = URLDecoder.decode(field.substring(5), StandardCharsets.UTF_8);
                        }
                    }
                }
                ZoneId zone = ZoneId.of(name);
                Instant now = Instant.now();
                String local = DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(now.atZone(zone));
                reply(exchange, 200, """
                        {"service":"time-service","zone":"%s","localTime":"%s","epochMillis":%d}
                        """.formatted(zone.getId(), local, now.toEpochMilli()));
            } catch (DateTimeException | IllegalArgumentException invalidZone) {
                reply(exchange, 400, "{\"error\":\"Provide a valid zone such as Asia/Kolkata\"}");
            }
        }
    }

    private static void reply(HttpExchange exchange, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Upstream-Service", "time-service");
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
    }
}