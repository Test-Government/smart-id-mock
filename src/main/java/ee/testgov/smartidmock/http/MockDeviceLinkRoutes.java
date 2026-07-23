package ee.testgov.smartidmock.http;

import ee.testgov.smartidmock.devicelink.DeviceLink;
import ee.testgov.smartidmock.dto.DeviceLinkMockRequest;
import ee.testgov.smartidmock.outcome.OutcomeEngine;
import ee.testgov.smartidmock.session.Session;
import ee.testgov.smartidmock.session.SessionService;
import io.javalin.config.RoutesConfig;
import io.javalin.http.Context;
import io.javalin.openapi.HttpMethod;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiRequestBody;
import io.javalin.openapi.OpenApiResponse;

/**
 * Mock device-link trigger ({@code POST /mock/device-link}): simulates the user completing the flow.
 * Looks up the pending session by the {@code sessionToken} in the submitted link, resolves the outcome
 * (body's {@code documentNumber} for anonymous sessions), finalizes it, and fires the callback for
 * same-device flows.
 *
 * <p>The {@code authCode} in the device link is not verified — the mock simulates outcomes, not link integrity.
 */
public final class MockDeviceLinkRoutes {

    private MockDeviceLinkRoutes() {
    }

    public static void register(RoutesConfig routes, SessionService sessions, OutcomeEngine outcome) {
        routes.post("/mock/device-link", ctx -> trigger(ctx, sessions, outcome));
    }

    @OpenApi(summary = "Trigger a pending device-link session", tags = "Device-link (mock)",
            path = "/mock/device-link", methods = HttpMethod.POST,
            requestBody = @OpenApiRequestBody(content = @OpenApiContent(from = DeviceLinkMockRequest.class)),
            responses = {
                    @OpenApiResponse(status = "200", content = @OpenApiContent(from = TriggerResult.class)),
                    @OpenApiResponse(status = "404", content = @OpenApiContent(from = ApiError.class))
            })
    private static void trigger(Context ctx, SessionService sessions, OutcomeEngine outcome) {
        DeviceLinkMockRequest request = ctx.bodyAsClass(DeviceLinkMockRequest.class);
        String sessionToken = DeviceLink.extractSessionToken(request.deviceLink());

        Session session = sessions.findByDeviceLinkToken(sessionToken).orElse(null);
        if (session == null) {
            ctx.status(404).json(new ApiError(404, "No pending device-link session for the submitted link"));
            return;
        }

        String documentNumber = session.documentNumber() != null ? session.documentNumber() : request.documentNumber();
        var resolution = outcome.resolveByDocumentNumber(documentNumber);

        var completion = sessions.completeDeviceLink(session, resolution, request.flowType(),
                request.initialCallbackUrl(), request.browserCookie());

        ctx.json(new TriggerResult("ok", completion.sessionID(), completion.value(), completion.sessionSecret(),
                completion.sessionSecretDigest(), completion.userChallengeVerifier()));
    }

    /**
     * Trigger response body, carrying everything an RP test harness needs to continue the SK 3.1.7
     * same-device callback flow. Beyond {@code status}: the {@code sessionID} for the follow-up
     * {@code GET /session/{sessionID}} poll, the {@code value} query parameter from the RP's callback URL,
     * the session secret and its {@code base64url(SHA-256(...))} digest, and the generated
     * {@code userChallengeVerifier} — so the harness can validate and build its next request without
     * scraping the callback off the wire.
     */
    public record TriggerResult(String status, String sessionID, String value, String sessionSecret,
                                String sessionSecretDigest, String userChallengeVerifier) {
    }
}
