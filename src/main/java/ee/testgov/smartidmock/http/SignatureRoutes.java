package ee.testgov.smartidmock.http;

import ee.testgov.smartidmock.config.MockConfig;
import ee.testgov.smartidmock.dto.SignatureRequest;
import ee.testgov.smartidmock.dto.VerificationCode;
import ee.testgov.smartidmock.outcome.OutcomeEngine;
import ee.testgov.smartidmock.session.SessionService;
import io.javalin.config.RoutesConfig;
import io.javalin.http.Context;
import io.javalin.openapi.HttpMethod;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiParam;
import io.javalin.openapi.OpenApiRequestBody;
import io.javalin.openapi.OpenApiResponse;

/**
 * Notification-based signature init endpoints. Successful sessions compute a raw-digest signature
 * and certificate. {@code document}/{@code etsi} return {@code {sessionID, vc}} ({@code vc} only for
 * successful sessions); the {@code linked} flow (chained off a device-link certificate-choice session)
 * returns {@code {sessionID}} with no verification code.
 */
public final class SignatureRoutes {

    private SignatureRoutes() {
    }

    public static void register(RoutesConfig routes, SessionService sessions, OutcomeEngine outcome) {
        String base = MockConfig.V3_BASE_PATH + "/signature/notification";
        routes.post(base + "/document/{documentNumber}", ctx -> byDocument(ctx, sessions, outcome));
        routes.post(base + "/etsi/{semanticsIdentifier}", ctx -> byEtsi(ctx, sessions, outcome));
        routes.post(base + "/linked/{documentNumber}", ctx -> byLinked(ctx, sessions, outcome));
    }

    @OpenApi(summary = "Start notification signature by document number", tags = "Signature",
            path = "/smart-id-rp/v3/signature/notification/document/{documentNumber}", methods = HttpMethod.POST,
            pathParams = @OpenApiParam(name = "documentNumber", required = true),
            requestBody = @OpenApiRequestBody(content = @OpenApiContent(from = SignatureRequest.class)),
            responses = {
                    @OpenApiResponse(status = "200", content = @OpenApiContent(from = SignatureNotificationResponse.class)),
                    @OpenApiResponse(status = "400", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "403", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "404", content = @OpenApiContent(from = ApiError.class))
            })
    private static void byDocument(Context ctx, SessionService sessions, OutcomeEngine outcome) {
        var resolution = outcome.resolveByDocumentNumber(ctx.pathParam("documentNumber"));
        respond(ctx, sessions.initSignature(body(ctx), resolution));
    }

    @OpenApi(summary = "Start notification signature by semantics identifier", tags = "Signature",
            path = "/smart-id-rp/v3/signature/notification/etsi/{semanticsIdentifier}", methods = HttpMethod.POST,
            pathParams = @OpenApiParam(name = "semanticsIdentifier", required = true),
            requestBody = @OpenApiRequestBody(content = @OpenApiContent(from = SignatureRequest.class)),
            responses = {
                    @OpenApiResponse(status = "200", content = @OpenApiContent(from = SignatureNotificationResponse.class)),
                    @OpenApiResponse(status = "400", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "403", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "404", content = @OpenApiContent(from = ApiError.class))
            })
    private static void byEtsi(Context ctx, SessionService sessions, OutcomeEngine outcome) {
        var resolution = outcome.resolveBySemanticsIdentifier(ctx.pathParam("semanticsIdentifier"));
        respond(ctx, sessions.initSignature(body(ctx), resolution));
    }

    @OpenApi(summary = "Start linked notification signature (chained off a certificate-choice session)",
            tags = "Signature",
            path = "/smart-id-rp/v3/signature/notification/linked/{documentNumber}", methods = HttpMethod.POST,
            pathParams = @OpenApiParam(name = "documentNumber", required = true),
            requestBody = @OpenApiRequestBody(content = @OpenApiContent(from = SignatureRequest.class)),
            responses = {
                    @OpenApiResponse(status = "200", content = @OpenApiContent(from = LinkedSignatureNotificationResponse.class)),
                    @OpenApiResponse(status = "400", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "403", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "404", content = @OpenApiContent(from = ApiError.class))
            })
    private static void byLinked(Context ctx, SessionService sessions, OutcomeEngine outcome) {
        SignatureRequest request = body(ctx);
        if (request.linkedSessionID() == null || request.linkedSessionID().isBlank()) {
            throw new IllegalArgumentException("linkedSessionID is required");
        }
        var resolution = outcome.resolveByDocumentNumber(ctx.pathParam("documentNumber"));
        // Linked to a prior certificate-choice session: no new verification code is shown.
        ctx.json(new LinkedSignatureNotificationResponse(sessions.initSignature(request, resolution).sessionId()));
    }

    private static void respond(Context ctx, SessionService.SignatureInit init) {
        ctx.json(new SignatureNotificationResponse(init.sessionId(), init.vc()));
    }

    private static SignatureRequest body(Context ctx) {
        return ctx.body().isBlank() ? SignatureRequest.empty() : ctx.bodyAsClass(SignatureRequest.class);
    }

    /** Signature-notification init response: field names match the real RP API v3. */
    public record SignatureNotificationResponse(String sessionID, VerificationCode vc) {
    }

    /** Linked notification-signature init response: {@code {sessionID}} only — no verification code is shown. */
    public record LinkedSignatureNotificationResponse(String sessionID) {
    }
}
