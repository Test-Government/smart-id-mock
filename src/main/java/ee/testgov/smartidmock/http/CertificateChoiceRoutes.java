package ee.testgov.smartidmock.http;

import ee.testgov.smartidmock.config.MockConfig;
import ee.testgov.smartidmock.dto.CertificateRequest;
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
 * Notification-based certificate-choice init endpoint; returns {@code {sessionID}}. See
 * {@link DeviceLinkRoutes} for the device-link variant and {@link CertificateRoutes} for by-document.
 */
public final class CertificateChoiceRoutes {

    private CertificateChoiceRoutes() {
    }

    public static void register(RoutesConfig routes, SessionService sessions, OutcomeEngine outcome) {
        String base = MockConfig.V3_BASE_PATH + "/signature/certificate-choice/notification";
        routes.post(base + "/etsi/{semanticsIdentifier}", ctx -> byEtsi(ctx, sessions, outcome));
    }

    @OpenApi(summary = "Start notification certificate choice by semantics identifier", tags = "Certificate choice",
            path = "/smart-id-rp/v3/signature/certificate-choice/notification/etsi/{semanticsIdentifier}", methods = HttpMethod.POST,
            pathParams = @OpenApiParam(name = "semanticsIdentifier", required = true),
            requestBody = @OpenApiRequestBody(content = @OpenApiContent(from = CertificateRequest.class)),
            responses = {
                    @OpenApiResponse(status = "200", content = @OpenApiContent(from = NotificationSessionResponse.class)),
                    @OpenApiResponse(status = "400", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "403", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "404", content = @OpenApiContent(from = ApiError.class))
            })
    private static void byEtsi(Context ctx, SessionService sessions, OutcomeEngine outcome) {
        var resolution = outcome.resolveBySemanticsIdentifier(ctx.pathParam("semanticsIdentifier"));
        String sessionId = sessions.initCertificateChoice(relyingPartyUuid(ctx), resolution);
        ctx.json(new NotificationSessionResponse(sessionId));
    }

    private static String relyingPartyUuid(Context ctx) {
        CertificateRequest request = ctx.body().isBlank() ? CertificateRequest.empty() : ctx.bodyAsClass(CertificateRequest.class);
        return request.relyingPartyUUID();
    }
}
