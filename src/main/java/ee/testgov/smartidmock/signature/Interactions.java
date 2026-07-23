package ee.testgov.smartidmock.signature;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Base64;

/**
 * Helper for the request's {@code interactions} field: a Base64-encoded JSON array of interaction
 * objects. Used to derive {@code interactionTypeUsed}.
 */
public final class Interactions {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private Interactions() {
    }

    /** The {@code type} of the first interaction, or {@code fallback} if absent/unparseable. */
    public static String firstType(String base64Interactions, String fallback) {
        if (base64Interactions == null || base64Interactions.isBlank()) {
            return fallback;
        }
        try {
            byte[] json = Base64.getDecoder().decode(base64Interactions);
            JsonNode array = MAPPER.readTree(json);
            if (array.isArray() && !array.isEmpty()) {
                JsonNode type = array.get(0).get("type");
                if (type != null && !type.asText().isBlank()) {
                    return type.asText();
                }
            }
        } catch (Exception ignored) {
            // fall through to fallback
        }
        return fallback;
    }
}
