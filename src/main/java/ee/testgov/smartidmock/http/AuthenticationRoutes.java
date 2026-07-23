package ee.testgov.smartidmock.http;

import ee.testgov.smartidmock.config.MockConfig;
import ee.testgov.smartidmock.dto.AuthenticationRequest;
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

/** Notification-based authentication init endpoints. */
public final class AuthenticationRoutes {

    private AuthenticationRoutes() {
    }

    public static void register(RoutesConfig routes, SessionService sessions, OutcomeEngine outcome) {
        String base = MockConfig.V3_BASE_PATH + "/authentication/notification";
        routes.post(base + "/document/{documentNumber}", ctx -> byDocument(ctx, sessions, outcome));
        routes.post(base + "/etsi/{semanticsIdentifier}", ctx -> byEtsi(ctx, sessions, outcome));
    }

    @OpenApi(summary = "Start notification authentication by document number", tags = "Authentication",
            path = "/smart-id-rp/v3/authentication/notification/document/{documentNumber}", methods = HttpMethod.POST,
            pathParams = @OpenApiParam(name = "documentNumber", required = true),
            requestBody = @OpenApiRequestBody(content = @OpenApiContent(from = AuthenticationRequest.class)),
            responses = {
                    @OpenApiResponse(status = "200", content = @OpenApiContent(from = NotificationSessionResponse.class)),
                    @OpenApiResponse(status = "400", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "403", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "404", content = @OpenApiContent(from = ApiError.class))
            })
    private static void byDocument(Context ctx, SessionService sessions, OutcomeEngine outcome) {
        var resolution = outcome.resolveByDocumentNumber(ctx.pathParam("documentNumber"));
        ctx.json(new NotificationSessionResponse(sessions.initAuthentication(body(ctx), resolution)));
    }

    @OpenApi(summary = "Start notification authentication by semantics identifier", tags = "Authentication",
            path = "/smart-id-rp/v3/authentication/notification/etsi/{semanticsIdentifier}", methods = HttpMethod.POST,
            pathParams = @OpenApiParam(name = "semanticsIdentifier", required = true),
            requestBody = @OpenApiRequestBody(content = @OpenApiContent(from = AuthenticationRequest.class)),
            responses = {
                    @OpenApiResponse(status = "200", content = @OpenApiContent(from = NotificationSessionResponse.class)),
                    @OpenApiResponse(status = "400", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "403", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "404", content = @OpenApiContent(from = ApiError.class))
            })
    private static void byEtsi(Context ctx, SessionService sessions, OutcomeEngine outcome) {
        var resolution = outcome.resolveBySemanticsIdentifier(ctx.pathParam("semanticsIdentifier"));
        ctx.json(new NotificationSessionResponse(sessions.initAuthentication(body(ctx), resolution)));
    }

    private static AuthenticationRequest body(Context ctx) {
        return ctx.body().isBlank() ? AuthenticationRequest.empty() : ctx.bodyAsClass(AuthenticationRequest.class);
    }
}
