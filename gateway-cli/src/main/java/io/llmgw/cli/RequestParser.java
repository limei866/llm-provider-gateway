package io.llmgw.cli;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.llmgw.spi.ChatRequest;
import io.llmgw.spi.ErrorCode;
import io.llmgw.spi.GatewayException;
import io.llmgw.spi.Message;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Turns {@code --message} and {@code --request} input into a {@link ChatRequest}. */
final class RequestParser {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final Logger LOG = LoggerFactory.getLogger(RequestParser.class);

    private static final Set<String> KNOWN_FIELDS =
            Set.of("messages", "maxTokens", "temperature", "timeoutMs", "metadata");

    private RequestParser() {
    }

    static ChatRequest fromMessage(String message) throws GatewayException {
        if (message == null || message.isBlank()) {
            throw invalid("--message must not be empty");
        }
        List<Message> messages = List.of(new Message(Message.Role.USER, message));
        return new ChatRequest(messages, null, null, null, Map.of());
    }

    static ChatRequest fromFile(Path file) throws GatewayException {
        if (file == null) {
            throw invalid("--request requires a file path");
        }
        JsonNode root;
        try {
            root = JSON.readTree(Files.readAllBytes(file.toAbsolutePath()));
        } catch (IOException e) {
            throw invalid("cannot read request file " + file + ": " + e.getMessage());
        }
        if (root == null || !root.isObject()) {
            throw invalid("request must be a JSON object");
        }
        warnUnknownFields(root);

        JsonNode messagesNode = root.get("messages");
        if (messagesNode == null || !messagesNode.isArray() || messagesNode.isEmpty()) {
            throw invalid("messages must be a non-empty array");
        }
        List<Message> messages = new ArrayList<>();
        for (int i = 0; i < messagesNode.size(); i++) {
            messages.add(parseMessage(messagesNode.get(i), i));
        }
        return new ChatRequest(messages,
                optionalInt(root, "maxTokens"),
                optionalDouble(root, "temperature"),
                optionalInt(root, "timeoutMs"),
                parseMetadata(root.get("metadata")));
    }

    private static Message parseMessage(JsonNode node, int index) throws GatewayException {
        if (node == null || !node.isObject()) {
            throw invalid("messages[" + index + "] must be an object");
        }
        JsonNode roleNode = node.get("role");
        if (roleNode == null || !roleNode.isTextual() || roleNode.textValue().isBlank()) {
            throw invalid("messages[" + index + "].role is required and must be a string");
        }
        Message.Role role = parseRole(roleNode.textValue(), index);
        JsonNode contentNode = node.get("content");
        if (contentNode == null || !contentNode.isTextual()) {
            throw invalid("messages[" + index + "].content is required and must be a string");
        }
        return new Message(role, contentNode.textValue());
    }

    private static Message.Role parseRole(String value, int index) throws GatewayException {
        return switch (value.trim().toUpperCase(Locale.ROOT)) {
            case "SYSTEM" -> Message.Role.SYSTEM;
            case "USER" -> Message.Role.USER;
            case "ASSISTANT" -> Message.Role.ASSISTANT;
            default -> throw invalid("messages[" + index + "].role must be one of system, user, assistant");
        };
    }

    private static Integer optionalInt(JsonNode root, String field) throws GatewayException {
        JsonNode node = root.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isIntegralNumber() || !node.canConvertToInt()) {
            throw invalid("field '" + field + "' must be an integer");
        }
        return node.intValue();
    }

    private static Double optionalDouble(JsonNode root, String field) throws GatewayException {
        JsonNode node = root.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isNumber()) {
            throw invalid("field '" + field + "' must be a number");
        }
        return node.doubleValue();
    }

    private static Map<String, String> parseMetadata(JsonNode node) throws GatewayException {
        if (node == null || node.isNull()) {
            return Map.of();
        }
        if (!node.isObject()) {
            throw invalid("field 'metadata' must be an object of scalars");
        }
        Map<String, String> metadata = new LinkedHashMap<>();
        var fields = node.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            if (!entry.getValue().isValueNode()) {
                throw invalid("field 'metadata." + entry.getKey() + "' must be a scalar");
            }
            metadata.put(entry.getKey(), entry.getValue().asText());
        }
        return Map.copyOf(metadata);
    }

    private static void warnUnknownFields(JsonNode root) {
        root.fieldNames().forEachRemaining(name -> {
            if (!KNOWN_FIELDS.contains(name)) {
                LOG.warn("unknown request field '{}' ignored", name);
            }
        });
    }

    private static GatewayException invalid(String message) {
        return new GatewayException(ErrorCode.INVALID_REQUEST, message, false, null);
    }
}
