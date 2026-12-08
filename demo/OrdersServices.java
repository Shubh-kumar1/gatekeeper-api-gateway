import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

public class OrdersServices {
    public static void main(String[] args) throws Exception {
        start(18901, "orders-v1");
        start(18902, "orders-v2");
    }

    static void start(int port, String service) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/orders", exchange -> {
            byte[] body = ("{\"service\":\"" + service + "\",\"orders\":[{\"id\":\"ORD-101\"}]}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) { output.write(body); }
        });
        server.start();
    }
}
