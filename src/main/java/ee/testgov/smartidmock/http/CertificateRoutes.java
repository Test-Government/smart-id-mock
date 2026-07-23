package ee.testgov.smartidmock.http;

import ee.testgov.smartidmock.config.MockConfig;
import ee.testgov.smartidmock.dto.CertificateRequest;
import ee.testgov.smartidmock.dto.CertificateResponse;
import ee.testgov.smartidmock.outcome.OutcomeEngine;
import ee.testgov.smartidmock.pki.PersonName;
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
 * Synchronous certificate-by-document-number endpoint returning {@code {state, cert}}
 * for the identity, without creating a session.
 */
public final class CertificateRoutes {

    private CertificateRoutes() {
    }

    public static void register(RoutesConfig routes, SessionService sessions, OutcomeEngine outcome) {
        routes.post(MockConfig.V3_BASE_PATH + "/signature/certificate/{documentNumber}", ctx -> byDocument(ctx, sessions, outcome));
    }

    @OpenApi(summary = "Get certificate by document number", tags = "Certificate",
            path = "/smart-id-rp/v3/signature/certificate/{documentNumber}", methods = HttpMethod.POST,
            pathParams = @OpenApiParam(name = "documentNumber", required = true),
            requestBody = @OpenApiRequestBody(content = @OpenApiContent(from = CertificateRequest.class)),
            responses = {
                    @OpenApiResponse(status = "200", content = @OpenApiContent(from = CertificateResponse.class)),
                    @OpenApiResponse(status = "400", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "403", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "404", content = @OpenApiContent(from = ApiError.class))
            })
    private static void byDocument(Context ctx, SessionService sessions, OutcomeEngine outcome) {
        String documentNumber = ctx.pathParam("documentNumber");
        var resolution = outcome.resolveByDocumentNumber(documentNumber); // 404 if the identity has no Smart-ID account
        ctx.json(sessions.certificateByDocument(documentNumber, relyingPartyUuid(ctx),
                new PersonName(resolution.givenName(), resolution.surname())));
    }

    private static String relyingPartyUuid(Context ctx) {
        CertificateRequest request = ctx.body().isBlank() ? CertificateRequest.empty() : ctx.bodyAsClass(CertificateRequest.class);
        return request.relyingPartyUUID();
    }
}
