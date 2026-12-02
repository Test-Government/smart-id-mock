package ee.testgov.smartidmock.http;

import ee.testgov.smartidmock.devicelink.DeviceLink;
import ee.testgov.smartidmock.dto.DeviceLinkMockRequest;
import ee.testgov.smartidmock.outcome.OutcomeEngine;
import ee.testgov.smartidmock.session.PendingCallback;
import ee.testgov.smartidmock.session.Session;
import ee.testgov.smartidmock.session.SessionService;
import ee.testgov.smartidmock.session.SessionType;
import io.javalin.config.RoutesConfig;
import io.javalin.http.Context;
import io.javalin.openapi.HttpMethod;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiParam;
import io.javalin.openapi.OpenApiRequestBody;
import io.javalin.openapi.OpenApiResponse;

import java.net.URI;
import java.util.Map;

/**
 * Mock device-link endpoints, mirroring SK's DEMO automated testing interface:
 * <ul>
 *   <li>{@code POST /mock/device-link} simulates the user completing the flow. Looks up the pending session
 *       by the {@code sessionToken} in the submitted link, takes the flow type from its {@code deviceLinkType},
 *       resolves the outcome (the session's own document number, or the body's mandatory {@code documentNumber}
 *       for anonymous sessions), finalizes it, and fires
 *       the callback for successful same-device flows — or withholds it when {@code disableCallbackGetRequest}
 *       is set.</li>
 *   <li>{@code GET /mock/device-link/callback-url/{sessionToken}} long-polls for such a withheld callback,
 *       so the RP can call it itself.</li>
 * </ul>
 *
 * <p>The device link's structure is validated (see {@link DeviceLink#parse}), but its {@code authCode} value is
 * not verified — the mock simulates outcomes, not link integrity.
 */
public final class MockDeviceLinkRoutes {

    private MockDeviceLinkRoutes() {
    }

    public static void register(RoutesConfig routes, SessionService sessions, OutcomeEngine outcome) {
        routes.post("/mock/device-link", ctx -> trigger(ctx, sessions, outcome));
        routes.get("/mock/device-link/callback-url/{sessionToken}", ctx -> callbackUrl(ctx, sessions));
    }

    @OpenApi(summary = "Trigger a pending device-link session", tags = "Device-link (mock)",
            path = "/mock/device-link", methods = HttpMethod.POST,
            requestBody = @OpenApiRequestBody(content = @OpenApiContent(from = DeviceLinkMockRequest.class)),
            responses = {
                    @OpenApiResponse(status = "200", content = @OpenApiContent(from = TriggerResult.class)),
                    @OpenApiResponse(status = "400", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "404", content = @OpenApiContent(from = ApiError.class))
            })
    private static void trigger(Context ctx, SessionService sessions, OutcomeEngine outcome) {
        DeviceLinkMockRequest request = ctx.bodyAsClass(DeviceLinkMockRequest.class);
        boolean disableCallbackGet = Boolean.TRUE.equals(request.disableCallbackGetRequest());
        // Everything is validated before the session is touched, so a rejected trigger leaves it pending.
        if (ctx.bodyAsClass(Map.class).containsKey("initialCallbackUrl")) {
            // Accepted by earlier versions of the mock; ignoring it now would silently drop the callback.
            throw new IllegalArgumentException("Invalid parameter 'initialCallbackUrl': no longer supported, "
                    + "use 'replacementInitialCallbackUrl'");
        }
        if (isBlank(request.documentNumber())) {
            throw new IllegalArgumentException("Invalid parameter 'documentNumber': must not be empty");
        }
        DeviceLink.Parsed link = DeviceLink.parse(request.deviceLink());
        String flowType = link.flowType();
        if (DeviceLink.isSameDevice(flowType) && isBlank(request.browserCookie())) {
            throw new IllegalArgumentException("Invalid parameter 'browserCookie': mandatory for the "
                    + flowType + " flow");
        }
        requireHeaderSafe(request.browserCookie());
        requireHttpUrl(request.replacementInitialCallbackUrl(), !disableCallbackGet);

        Session session = sessions.findByDeviceLinkToken(link.sessionToken()).orElse(null);
        if (session == null) {
            ctx.status(404).json(new ApiError(404, "No pending device-link session for the submitted link"));
            return;
        }
        if (!link.sessionType().equals(linkSessionType(session.type()))) {
            throw new IllegalArgumentException("Invalid parameter 'deviceLink': device link query parameter "
                    + "'sessionType' does not match the session");
        }

        // A session started for a specific identity keeps it; only an anonymous one takes the body's number.
        String documentNumber = session.boundDocumentNumber() != null
                ? session.boundDocumentNumber() : request.documentNumber();
        var resolution = outcome.resolveByDocumentNumber(documentNumber);

        var completion = sessions.completeDeviceLink(session, resolution, flowType,
                request.replacementInitialCallbackUrl(), request.browserCookie(), disableCallbackGet);

        ctx.json(new TriggerResult("ok", completion.sessionID(), completion.value(), completion.sessionSecret(),
                completion.sessionSecretDigest(), completion.userChallengeVerifier(), completion.callbackUrl()));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String linkSessionType(SessionType type) {
        return switch (type) {
            case AUTHENTICATION -> DeviceLink.SESSION_TYPE_AUTH;
            case SIGNATURE -> DeviceLink.SESSION_TYPE_SIGN;
            case CERTIFICATE_CHOICE -> DeviceLink.SESSION_TYPE_CERT;
        };
    }

    /**
     * The cookie is replayed as a {@code Cookie} header, which can carry neither control characters nor
     * anything outside Latin-1 — the HTTP client would refuse to send the callback.
     */
    private static void requireHeaderSafe(String browserCookie) {
        if (browserCookie != null && browserCookie.chars().anyMatch(c -> (c < 0x20 && c != '\t') || c == 0x7f || c > 0xff)) {
            throw new IllegalArgumentException("Invalid parameter 'browserCookie': must not contain control "
                    + "or non-Latin-1 characters");
        }
    }

    /**
     * @param calledByMock whether the mock itself will GET the URL. If so the host must be one Java's HTTP
     *                     client can address, which excludes names with an underscore (e.g. some
     *                     docker-compose service names); an RP that fetches the URL from the callback-url
     *                     endpoint and calls it itself is not bound by that.
     */
    private static void requireHttpUrl(String replacementInitialCallbackUrl, boolean calledByMock) {
        if (isBlank(replacementInitialCallbackUrl)) {
            return;
        }
        URI uri;
        try {
            uri = URI.create(replacementInitialCallbackUrl);
        } catch (IllegalArgumentException e) {
            uri = null;
        }
        if (uri == null || uri.getRawAuthority() == null
                || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) {
            throw new IllegalArgumentException("Invalid parameter 'replacementInitialCallbackUrl': must be an http(s) URL");
        }
        if (calledByMock && uri.getHost() == null) {
            throw new IllegalArgumentException("Invalid parameter 'replacementInitialCallbackUrl': the mock cannot "
                    + "call host '" + uri.getRawAuthority() + "'; set 'disableCallbackGetRequest' and call it yourself");
        }
    }

    @OpenApi(summary = "Get the callback URL withheld by disableCallbackGetRequest", tags = "Device-link (mock)",
            description = "Long poll. Available only when the trigger set disableCallbackGetRequest, the flow was "
                    + "same-device (Web2App/App2App) and the result was OK; the RP should call the URL itself.",
            path = "/mock/device-link/callback-url/{sessionToken}", methods = HttpMethod.GET,
            pathParams = @OpenApiParam(name = "sessionToken", required = true),
            queryParams = @OpenApiParam(name = "timeoutMs", type = Integer.class,
                    description = "Long poll timeout, 0-30000 ms. If missing the request is answered immediately."),
            responses = {
                    @OpenApiResponse(status = "200", content = @OpenApiContent(from = PendingCallback.class)),
                    @OpenApiResponse(status = "400", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "404", content = @OpenApiContent(from = ApiError.class))
            })
    private static void callbackUrl(Context ctx, SessionService sessions) {
        long timeoutMs = SessionService.callbackTimeout(ctx.queryParam("timeoutMs"));
        PendingCallback callback = sessions.awaitCallback(ctx.pathParam("sessionToken"), timeoutMs).orElse(null);
        if (callback == null) {
            ctx.status(404).json(new ApiError(404, "Did not find a callback URL for the provided session token"));
            return;
        }
        ctx.json(callback);
    }

    /**
     * Trigger response body, carrying everything an RP test harness needs to continue the SK 3.1.7
     * same-device callback flow. Beyond {@code status}: the {@code sessionID} for the follow-up
     * {@code GET /session/{sessionID}} poll, the {@code value} query parameter of the URL the callback targets
     * (the replacement URL when one was submitted),
     * the session secret and its {@code base64url(SHA-256(...))} digest, the generated
     * {@code userChallengeVerifier}, and the final {@code callbackUrl} (null unless same-device with an OK
     * result) — so the harness can validate and build its next request without scraping the callback off the wire.
     * SK's own interface answers with an empty 200; these fields are a mock extension.
     */
    public record TriggerResult(String status, String sessionID, String value, String sessionSecret,
                                String sessionSecretDigest, String userChallengeVerifier, String callbackUrl) {
    }
}
