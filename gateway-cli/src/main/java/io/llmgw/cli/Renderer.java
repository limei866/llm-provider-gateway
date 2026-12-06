package io.llmgw.cli;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.llmgw.spi.ChatResponse;
import io.llmgw.spi.ErrorCode;
import io.llmgw.spi.GatewayException;
import io.llmgw.spi.ProviderInfo;
import io.llmgw.spi.Usage;

import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Renders command results. Everything produced here goes to the writer the command was given:
 * results on stdout, problems on stderr, and with {@code --json} exactly one line on stdout.
 */
final class Renderer {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String[] HEADERS = {"ID", "NAME", "CAPABILITIES", "SPI", "ENABLED"};

    private Renderer() {
    }

    static void renderProviders(PrintWriter out, List<ProviderInfo> providers, boolean json) {
        if (json) {
            out.println(writeJson(providerArray(providers)));
            return;
        }
        List<String[]> rows = new ArrayList<>();
        rows.add(HEADERS);
        for (ProviderInfo provider : providers) {
            rows.add(new String[]{
                    provider.id(),
                    text(provider.displayName()),
                    String.join(", ", provider.capabilities() == null ? List.of() : provider.capabilities()),
                    text(provider.spiVersion()),
                    "true"});
        }
        printTable(out, rows);
    }

    static void renderResponse(PrintWriter out, ChatResponse response, boolean json) {
        if (json) {
            out.println(writeJson(response));
            return;
        }
        Usage usage = response.usage();
        out.println("text: " + text(response.text()));
        out.println("provider: " + response.providerId());
        out.println("finishReason: " + response.finishReason());
        out.println("usage: prompt=" + usage.promptTokens() + " completion=" + usage.completionTokens());
        out.println("latencyMs: " + response.latencyMs());
        out.println("requestId: " + response.requestId());
    }

    static void renderError(PrintWriter err, boolean json, GatewayException error) {
        if (json) {
            err.println(writeJson(errorObject(error.code(), error.getMessage(),
                    error.retriable(), error.providerId())));
            return;
        }
        StringBuilder line = new StringBuilder("error: ").append(error.code())
                .append(": ").append(error.getMessage());
        if (error.providerId() != null) {
            line.append(" (provider ").append(error.providerId()).append(')');
        }
        if (error.retriable()) {
            line.append(" [retriable]");
        }
        err.println(line);
    }

    static void renderUnexpected(PrintWriter err, boolean json, RuntimeException error) {
        String message = "unexpected failure: " + error;
        if (json) {
            err.println(writeJson(errorObject(ErrorCode.INTERNAL, message, false, null)));
            return;
        }
        err.println("error: " + ErrorCode.INTERNAL + ": " + message);
    }

    private static List<Map<String, Object>> providerArray(List<ProviderInfo> providers) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (ProviderInfo provider : providers) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", provider.id());
            item.put("displayName", text(provider.displayName()));
            item.put("spiVersion", text(provider.spiVersion()));
            item.put("enabled", true);
            item.put("capabilities", new ArrayList<>(
                    provider.capabilities() == null ? List.of() : provider.capabilities()));
            items.add(item);
        }
        return items;
    }

    private static Map<String, Object> errorObject(ErrorCode code, String message,
                                                   boolean retriable, String providerId) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", code.name());
        error.put("message", message);
        error.put("retriable", retriable);
        error.put("providerId", providerId);
        return error;
    }

    private static void printTable(PrintWriter out, List<String[]> rows) {
        int columns = HEADERS.length;
        int[] widths = new int[columns];
        for (String[] row : rows) {
            for (int i = 0; i < columns; i++) {
                widths[i] = Math.max(widths[i], row[i].length());
            }
        }
        for (String[] row : rows) {
            StringBuilder line = new StringBuilder();
            for (int i = 0; i < columns; i++) {
                if (i > 0) {
                    line.append("  ");
                }
                line.append(row[i]);
                line.append(" ".repeat(widths[i] - row[i].length()));
            }
            out.println(line.toString().stripTrailing());
        }
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    private static String writeJson(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("cannot render JSON: " + e.getMessage(), e);
        }
    }
}
