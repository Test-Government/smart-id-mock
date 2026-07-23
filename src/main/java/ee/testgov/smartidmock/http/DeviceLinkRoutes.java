package ee.testgov.smartidmock.http;

import ee.testgov.smartidmock.config.MockConfig;
import ee.testgov.smartidmock.dto.AuthenticationRequest;
import ee.testgov.smartidmock.dto.CertificateRequest;
import ee.testgov.smartidmock.dto.DeviceLinkSessionResponse;
import ee.testgov.smartidmock.dto.SignatureRequest;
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
 * Device-link init endpoints returning {@code {sessionID, sessionToken, sessionSecret, deviceLinkBase}};
 * the session is finalized later by the {@code /mock/device-link} trigger (see {@link MockDeviceLinkRoutes}).
 * Anonymous variants defer identity selection to the trigger; etsi/document variants resolve it here.
 */
public final class DeviceLinkRoutes {

    private DeviceLinkRoutes() {
    }

    public static void register(RoutesConfig routes, SessionService sessions, OutcomeEngine outcome) {
        String auth = MockConfig.V3_BASE_PATH + "/authentication/device-link";
        routes.post(auth + "/anonymous", ctx -> authAnonymous(ctx, sessions));
        routes.post(auth + "/document/{documentNumber}", ctx -> authByDocument(ctx, sessions, outcome));
        routes.post(auth + "/etsi/{semanticsIdentifier}", ctx -> authByEtsi(ctx, sessions, outcome));

        String signature = MockConfig.V3_BASE_PATH + "/signature/device-link";
        routes.post(signature + "/document/{documentNumber}", ctx -> signatureByDocument(ctx, sessions, outcome));
        routes.post(signature + "/etsi/{semanticsIdentifier}", ctx -> signatureByEtsi(ctx, sessions, outcome));

        routes.post(MockConfig.V3_BASE_PATH + "/signature/certificate-choice/device-link/anonymous",
                ctx -> certificateChoiceAnonymous(ctx, sessions));
    }

    @OpenApi(summary = "Start anonymous device-link authentication", tags = "Authentication",
            path = "/smart-id-rp/v3/authentication/device-link/anonymous", methods = HttpMethod.POST,
            requestBody = @OpenApiRequestBody(content = @OpenApiContent(from = AuthenticationRequest.class)),
            responses = {
                    @OpenApiResponse(status = "200", content = @OpenApiContent(from = DeviceLinkSessionResponse.class)),
                    @OpenApiResponse(status = "403", content = @OpenApiContent(from = ApiError.class))
            })
    private static void authAnonymous(Context ctx, SessionService sessions) {
        ctx.json(sessions.initDeviceLinkAuthentication(authBody(ctx), null));
    }

    @OpenApi(summary = "Start device-link authentication by document number", tags = "Authentication",
            path = "/smart-id-rp/v3/authentication/device-link/document/{documentNumber}", methods = HttpMethod.POST,
            pathParams = @OpenApiParam(name = "documentNumber", required = true),
            requestBody = @OpenApiRequestBody(content = @OpenApiContent(from = AuthenticationRequest.class)),
            responses = {
                    @OpenApiResponse(status = "200", content = @OpenApiContent(from = DeviceLinkSessionResponse.class)),
                    @OpenApiResponse(status = "400", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "403", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "404", content = @OpenApiContent(from = ApiError.class))
            })
    private static void authByDocument(Context ctx, SessionService sessions, OutcomeEngine outcome) {
        ctx.json(sessions.initDeviceLinkAuthentication(authBody(ctx),
                outcome.resolveByDocumentNumber(ctx.pathParam("documentNumber")).documentNumber()));
    }

    @OpenApi(summary = "Start device-link authentication by semantics identifier", tags = "Authentication",
            path = "/smart-id-rp/v3/authentication/device-link/etsi/{semanticsIdentifier}", methods = HttpMethod.POST,
            pathParams = @OpenApiParam(name = "semanticsIdentifier", required = true),
            requestBody = @OpenApiRequestBody(content = @OpenApiContent(from = AuthenticationRequest.class)),
            responses = {
                    @OpenApiResponse(status = "200", content = @OpenApiContent(from = DeviceLinkSessionResponse.class)),
                    @OpenApiResponse(status = "400", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "403", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "404", content = @OpenApiContent(from = ApiError.class))
            })
    private static void authByEtsi(Context ctx, SessionService sessions, OutcomeEngine outcome) {
        ctx.json(sessions.initDeviceLinkAuthentication(authBody(ctx),
                outcome.resolveBySemanticsIdentifier(ctx.pathParam("semanticsIdentifier")).documentNumber()));
    }

    @OpenApi(summary = "Start device-link signature by document number", tags = "Signature",
            path = "/smart-id-rp/v3/signature/device-link/document/{documentNumber}", methods = HttpMethod.POST,
            pathParams = @OpenApiParam(name = "documentNumber", required = true),
            requestBody = @OpenApiRequestBody(content = @OpenApiContent(from = SignatureRequest.class)),
            responses = {
                    @OpenApiResponse(status = "200", content = @OpenApiContent(from = DeviceLinkSessionResponse.class)),
                    @OpenApiResponse(status = "400", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "403", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "404", content = @OpenApiContent(from = ApiError.class))
            })
    private static void signatureByDocument(Context ctx, SessionService sessions, OutcomeEngine outcome) {
        ctx.json(sessions.initDeviceLinkSignature(signatureBody(ctx),
                outcome.resolveByDocumentNumber(ctx.pathParam("documentNumber")).documentNumber()));
    }

    @OpenApi(summary = "Start device-link signature by semantics identifier", tags = "Signature",
            path = "/smart-id-rp/v3/signature/device-link/etsi/{semanticsIdentifier}", methods = HttpMethod.POST,
            pathParams = @OpenApiParam(name = "semanticsIdentifier", required = true),
            requestBody = @OpenApiRequestBody(content = @OpenApiContent(from = SignatureRequest.class)),
            responses = {
                    @OpenApiResponse(status = "200", content = @OpenApiContent(from = DeviceLinkSessionResponse.class)),
                    @OpenApiResponse(status = "400", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "403", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "404", content = @OpenApiContent(from = ApiError.class))
            })
    private static void signatureByEtsi(Context ctx, SessionService sessions, OutcomeEngine outcome) {
        ctx.json(sessions.initDeviceLinkSignature(signatureBody(ctx),
                outcome.resolveBySemanticsIdentifier(ctx.pathParam("semanticsIdentifier")).documentNumber()));
    }

    @OpenApi(summary = "Start anonymous device-link certificate choice", tags = "Certificate choice",
            path = "/smart-id-rp/v3/signature/certificate-choice/device-link/anonymous", methods = HttpMethod.POST,
            requestBody = @OpenApiRequestBody(content = @OpenApiContent(from = CertificateRequest.class)),
            responses = {
                    @OpenApiResponse(status = "200", content = @OpenApiContent(from = DeviceLinkSessionResponse.class)),
                    @OpenApiResponse(status = "403", content = @OpenApiContent(from = ApiError.class))
            })
    private static void certificateChoiceAnonymous(Context ctx, SessionService sessions) {
        ctx.json(sessions.initDeviceLinkCertificateChoice(certificateBody(ctx).relyingPartyUUID()));
    }

    private static AuthenticationRequest authBody(Context ctx) {
        return ctx.body().isBlank() ? AuthenticationRequest.empty() : ctx.bodyAsClass(AuthenticationRequest.class);
    }

    private static SignatureRequest signatureBody(Context ctx) {
        return ctx.body().isBlank() ? SignatureRequest.empty() : ctx.bodyAsClass(SignatureRequest.class);
    }

    private static CertificateRequest certificateBody(Context ctx) {
        return ctx.body().isBlank() ? CertificateRequest.empty() : ctx.bodyAsClass(CertificateRequest.class);
    }
}
