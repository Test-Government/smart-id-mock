package ee.testgov.smartidmock.config;

import java.time.Duration;

/**
 * Runtime configuration, bound from environment variables (then system properties, then defaults).
 * Values mirror the Smart-ID DEMO environment.
 */
public record MockConfig(
        int port,
        String pkiBaseUrl,
        String relyingPartyUuid,
        String relyingPartyName,
        Duration completionDelay,
        Duration sessionTtl,
        String schemeName,
        String deviceLinkBase,
        boolean callbackTlsInsecure
) {

    /** RP API v3 base path the mock serves under, matching the real DEMO service. */
    public static final String V3_BASE_PATH = "/smart-id-rp/v3";

    /** DEMO relying party credentials and scheme name (public, from the Smart-ID docs). */
    public static final String DEMO_RP_UUID = "00000000-0000-4000-8000-000000000000";
    public static final String DEMO_RP_NAME = "DEMO";
    public static final String DEMO_SCHEME_NAME = "smart-id-demo";

    /**
     * Default base for the device link returned in device-link init responses. Points at the mock
     * itself (not the real Smart-ID site) so the link is self-consistent; override with
     * {@code DEVICE_LINK_BASE} when the mock is deployed behind another host/port/proxy.
     */
    public static final String DEFAULT_DEVICE_LINK_BASE = "http://localhost:8080/device-link";

    /** Defaults suitable for local/test use without any environment configuration. */
    public static MockConfig defaults() {
        return new MockConfig(
                8080,
                "http://eid-test-pki:8082",
                DEMO_RP_UUID,
                DEMO_RP_NAME,
                Duration.ofSeconds(1),
                Duration.ofMinutes(5),
                DEMO_SCHEME_NAME,
                DEFAULT_DEVICE_LINK_BASE,
                false
        );
    }

    /** Configuration resolved from the environment, overriding {@link #defaults()}. */
    public static MockConfig fromEnv() {
        MockConfig d = defaults();
        return new MockConfig(
                intValue("PORT", d.port()),
                value("PKI_BASE_URL", d.pkiBaseUrl()),
                value("RP_UUID", d.relyingPartyUuid()),
                value("RP_NAME", d.relyingPartyName()),
                Duration.ofMillis(longValue("COMPLETION_DELAY_MS", d.completionDelay().toMillis())),
                Duration.ofMinutes(longValue("SESSION_TTL_MINUTES", d.sessionTtl().toMinutes())),
                value("SCHEME_NAME", d.schemeName()),
                value("DEVICE_LINK_BASE", d.deviceLinkBase()),
                boolValue("CALLBACK_TLS_INSECURE", d.callbackTlsInsecure())
        );
    }

    private static String value(String key, String fallback) {
        String env = System.getenv(key);
        if (env != null && !env.isBlank()) {
            return env;
        }
        return System.getProperty(key, fallback);
    }

    private static int intValue(String key, int fallback) {
        return Integer.parseInt(value(key, Integer.toString(fallback)));
    }

    private static long longValue(String key, long fallback) {
        return Long.parseLong(value(key, Long.toString(fallback)));
    }

    private static boolean boolValue(String key, boolean fallback) {
        String raw = value(key, Boolean.toString(fallback)).trim();
        return switch (raw.toLowerCase()) {
            case "true", "1", "yes", "on" -> true;
            case "false", "0", "no", "off" -> false;
            default -> throw new IllegalArgumentException(
                    key + " must be a boolean (true/false/1/0/yes/no/on/off), got: " + raw);
        };
    }
}
