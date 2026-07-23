package ee.testgov.smartidmock.outcome;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A parsed Smart-ID document number {@code PNO<CC>-<identity>-<tag>-<Q|NQ>}, e.g.
 * {@code PNOEE-40404040009-MOCK-Q}. The identity may contain a dash (Latvian codes like
 * {@code 040404-10003}), so the 4-char mock tag and {@code Q}/{@code NQ} suffix are matched explicitly.
 */
public record DocumentNumber(String country, String identity, CertLevel certLevel) {

    public enum CertLevel {QUALIFIED, NON_QUALIFIED}

    private static final Pattern PATTERN = Pattern.compile("^PNO([A-Z]{2})-(.+)-([A-Za-z0-9]{4})-(NQ|Q)$");
    private static final Pattern SEMANTICS = Pattern.compile("^PNO([A-Z]{2})-(.+)$");

    /** Tag + level appended to a bare semantics identifier to form the canonical mock document number. */
    public static final String DEFAULT_MOCK_SUFFIX = "-MOCK-Q";

    public static DocumentNumber parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException("documentNumber is required");
        }
        Matcher matcher = PATTERN.matcher(value);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("Invalid document number: " + value);
        }
        CertLevel level = matcher.group(4).equals("NQ") ? CertLevel.NON_QUALIFIED : CertLevel.QUALIFIED;
        return new DocumentNumber(matcher.group(1), matcher.group(2), level);
    }

    /** The ETSI semantics identifier ({@code PNO<CC>-<identity>}) for this document number. */
    public String semanticsIdentifier() {
        return "PNO" + country + "-" + identity;
    }

    public static boolean isValidSemanticsIdentifier(String value) {
        return value != null && SEMANTICS.matcher(value).matches();
    }

    /**
     * Normalizes an identifier to a full document number: unchanged if it already is a valid document
     * number, or a bare semantics identifier ({@code PNO<CC>-<identity>}) with {@link #DEFAULT_MOCK_SUFFIX}
     * appended. Throws {@link IllegalArgumentException} if it is neither.
     */
    public static String toDocumentNumber(String identifier) {
        if (identifier != null && PATTERN.matcher(identifier).matches()) {
            return identifier;
        }
        if (isValidSemanticsIdentifier(identifier)) {
            return identifier + DEFAULT_MOCK_SUFFIX;
        }
        throw new IllegalArgumentException("Invalid document number or semantics identifier: " + identifier);
    }
}
