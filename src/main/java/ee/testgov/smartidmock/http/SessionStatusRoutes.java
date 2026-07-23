package ee.testgov.smartidmock.http;

import ee.testgov.smartidmock.config.MockConfig;
import ee.testgov.smartidmock.session.SessionService;
import ee.testgov.smartidmock.session.SessionStatusView;
import io.javalin.config.RoutesConfig;
import io.javalin.http.Context;
import io.javalin.openapi.HttpMethod;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiParam;
import io.javalin.openapi.OpenApiResponse;

/**
 * Long-poll session status endpoint. Returns {@code RUNNING} until the session completes
 * (or {@code timeoutMs} elapses), then {@code COMPLETE}; unknown sessions yield 404.
 */
public final class SessionStatusRoutes {

    private SessionStatusRoutes() {
    }

    public static void register(RoutesConfig routes, SessionService sessions) {
        routes.get(MockConfig.V3_BASE_PATH + "/session/{sessionId}", ctx -> status(ctx, sessions));
    }

    @OpenApi(summary = "Get session status", tags = "Session",
            path = "/smart-id-rp/v3/session/{sessionId}", methods = HttpMethod.GET,
            pathParams = @OpenApiParam(name = "sessionId", required = true),
            queryParams = @OpenApiParam(name = "timeoutMs"),
            responses = {
                    @OpenApiResponse(status = "200", content = @OpenApiContent(from = SessionStatusView.class)),
                    @OpenApiResponse(status = "400", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "404", content = @OpenApiContent(from = ApiError.class))
            })
    private static void status(Context ctx, SessionService sessions) {
        String sessionId = ctx.pathParam("sessionId");
        long timeoutMs = SessionService.clampTimeout(ctx.queryParam("timeoutMs"));

        SessionStatusView view = sessions.awaitStatus(sessionId, timeoutMs);
        if (view == null) {
            ctx.status(404).json(new ApiError(404, "Session not found"));
            return;
        }
        ctx.json(view);
    }
}
