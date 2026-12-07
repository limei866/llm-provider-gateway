package io.llmgw.upstream;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MockUpstreamServerTest {

    @Test
    void rejectsWrongMethodAndInvalidProtocolInput() throws Exception {
        try (var server = new MockUpstreamServer(0, MockUpstreamServer.Mode.NORMAL, 0)) {
            server.start();
            var client = HttpClient.newHttpClient();
            URI endpoint = URI.create("http://127.0.0.1:" + server.port() + "/v1/completions");
            assertEquals(405, client.send(HttpRequest.newBuilder(endpoint).GET().build(),
                    HttpResponse.BodyHandlers.ofString()).statusCode());
            for (String invalid : java.util.List.of("{bad", "{}", "null",
                    "{\"prompt\":\"hello\",\"model\":\"local\",\"max_tokens\":0}")) {
                assertEquals(400, client.send(HttpRequest.newBuilder(endpoint)
                        .POST(HttpRequest.BodyPublishers.ofString(invalid)).build(),
                        HttpResponse.BodyHandlers.ofString()).statusCode());
            }
        }
    }
}
