package io.llmgw.upstream;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

/** Local protocol fixture. It is deliberately not a real language model. */
public final class Main {
    private Main() { }

    public static void main(String[] args) throws IOException {
        int port = 8099;
        String mode = "normal";
        for (int i = 0; i < args.length; i += 2) {
            if (i + 1 == args.length) { throw new IllegalArgumentException("option requires value"); }
            switch (args[i]) {
                case "--port" -> port = Integer.parseInt(args[i + 1]);
                case "--mode" -> mode = args[i + 1];
                default -> throw new IllegalArgumentException("unknown option: " + args[i]);
            }
        }
        if (!java.util.Set.of("normal", "slow", "malformed", "error500").contains(mode)) {
            throw new IllegalArgumentException("mode: normal/slow/malformed/error500");
        }
        String selected = mode;
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/v1/completions", exchange -> {
            try (exchange) {
                if (!"POST".equals(exchange.getRequestMethod())) {
                    exchange.sendResponseHeaders(405, -1);
                    return;
                }
                exchange.getRequestBody().readAllBytes();
                if ("slow".equals(selected)) {
                    try { Thread.sleep(5000); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                }
                String body = "malformed".equals(selected) ? "{bad json" : """
                        {"choices":[{"text":"[completion] local protocol response","finish_reason":"stop"}],
                         "usage":{"prompt_tokens":7,"completion_tokens":5}}
                        """;
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                exchange.sendResponseHeaders("error500".equals(selected) ? 500 : 200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));
        server.start();
        System.out.println("PORT=" + server.getAddress().getPort());
    }
}
