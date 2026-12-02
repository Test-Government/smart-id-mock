package ee.testgov.smartidmock.devicelink;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedTrustManager;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.cert.X509Certificate;

/**
 * Fires the same-device callback GET to the relying party's final callback URL (carrying the
 * {@code userChallengeVerifier} and {@code sessionSecretDigest}, plus the optional browser cookie),
 * simulating the automatic redirect that happens after the user completes the flow in the app.
 * Best-effort and asynchronous — a failing RP callback must not fail the trigger.
 */
public final class CallbackClient {

    private static final Logger log = LoggerFactory.getLogger(CallbackClient.class);

    private final HttpClient http;

    /**
     * @param tlsInsecure when {@code true}, the callback client skips TLS certificate and hostname
     *                    verification. Intended for local/CI where the RP callback endpoint serves a
     *                    self-signed or private cert; controlled by {@code CALLBACK_TLS_INSECURE}.
     */
    public CallbackClient(boolean tlsInsecure) {
        this.http = tlsInsecure ? insecureClient() : HttpClient.newHttpClient();
        if (tlsInsecure) {
            log.warn("Callback TLS verification is DISABLED (CALLBACK_TLS_INSECURE=true) — for test use only");
        }
    }

    private static HttpClient insecureClient() {
        try {
            SSLContext ssl = SSLContext.getInstance("TLS");
            ssl.init(null, new TrustManager[]{TRUST_ALL}, null);
            return HttpClient.newBuilder().sslContext(ssl).build();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to build insecure callback HTTP client", e);
        }
    }

    /** A no-op trust manager; a no-op {@link X509ExtendedTrustManager} bypasses hostname checks too. */
    private static final X509ExtendedTrustManager TRUST_ALL = new X509ExtendedTrustManager() {
        @Override public void checkClientTrusted(X509Certificate[] chain, String authType) {}
        @Override public void checkServerTrusted(X509Certificate[] chain, String authType) {}
        @Override public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket) {}
        @Override public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket) {}
        @Override public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {}
        @Override public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {}
        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    };

    /** Fires a GET to the final callback URL (already carrying the verifier/digest, see {@link DeviceLink#callbackUrl}). */
    public void fire(String callbackUrl, String browserCookie) {
        if (callbackUrl == null || callbackUrl.isBlank()) {
            return;
        }
        HttpRequest request;
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(callbackUrl)).GET();
            if (browserCookie != null && !browserCookie.isBlank()) {
                builder.header("Cookie", browserCookie);
            }
            request = builder.build();
        } catch (IllegalArgumentException e) {
            // An unusable URL or cookie (e.g. the initialCallbackUrl the RP gave at init) is a failed callback too.
            log.warn("Same-device callback to {} could not be built: {}", callbackUrl, e.toString());
            return;
        }

        http.sendAsync(request, HttpResponse.BodyHandlers.discarding())
                .exceptionally(ex -> {
                    log.warn("Same-device callback to {} failed: {}", callbackUrl, ex.toString());
                    return null;
                });
    }
}
