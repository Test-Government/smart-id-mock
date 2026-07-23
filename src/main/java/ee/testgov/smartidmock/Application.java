package ee.testgov.smartidmock;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import ee.testgov.smartidmock.config.MockConfig;
import ee.testgov.smartidmock.devicelink.CallbackClient;
import ee.testgov.smartidmock.http.AdminRoutes;
import ee.testgov.smartidmock.http.ApiError;
import ee.testgov.smartidmock.http.AuthenticationRoutes;
import ee.testgov.smartidmock.http.CertificateChoiceRoutes;
import ee.testgov.smartidmock.http.CertificateRoutes;
import ee.testgov.smartidmock.http.DeviceLinkRoutes;
import ee.testgov.smartidmock.http.ForbiddenException;
import ee.testgov.smartidmock.http.NotFoundException;
import ee.testgov.smartidmock.http.MockDeviceLinkRoutes;
import ee.testgov.smartidmock.http.SessionStatusRoutes;
import ee.testgov.smartidmock.http.SignatureRoutes;
import ee.testgov.smartidmock.outcome.OutcomeEngine;
import ee.testgov.smartidmock.outcome.TestAccounts;
import ee.testgov.smartidmock.pki.CertificateProvider;
import ee.testgov.smartidmock.pki.EidTestPkiCertificateProvider;
import ee.testgov.smartidmock.session.InMemorySessionStore;
import ee.testgov.smartidmock.session.SessionService;
import ee.testgov.smartidmock.session.SessionStore;
import ee.testgov.smartidmock.signature.Signer;
import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.json.JavalinJackson;
import io.javalin.openapi.HttpMethod;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiResponse;
import io.javalin.openapi.plugin.OpenApiPlugin;
import io.javalin.openapi.plugin.swagger.SwaggerPlugin;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.security.Security;

/**
 * Entry point for the Smart-ID v3 mock service.
 */
public final class Application {

    private static final Logger log = LoggerFactory.getLogger(Application.class);

    private Application() {
    }

    static void main() {
        Security.addProvider(new BouncyCastleProvider());

        MockConfig config = MockConfig.fromEnv();
        Javalin app = create(config);
        app.start(config.port());

        log.info("smart-id-mock listening on :{} serving RP API v3 under {}",
                config.port(), MockConfig.V3_BASE_PATH);
        log.info("Relying party: {} ({})", config.relyingPartyName(), config.relyingPartyUuid());
        log.info("Using ee-eid-test-pki at {}", config.pkiBaseUrl());
    }

    /** Builds the Javalin application without starting it, so tests can drive it with {@code JavalinTest}. */
    public static Javalin create(MockConfig config) {
        return create(config, new EidTestPkiCertificateProvider(config.pkiBaseUrl()));
    }

    /** Overload allowing a substitute {@link CertificateProvider} (used by tests). */
    public static Javalin create(MockConfig config, CertificateProvider certificateProvider) {
        SessionStore store = new InMemorySessionStore(config.sessionTtl());
        SessionService sessions = new SessionService(store, config, certificateProvider, new Signer(),
                new CallbackClient(config.callbackTlsInsecure()));
        OutcomeEngine outcome = new OutcomeEngine(new TestAccounts());

        return Javalin.create(cfg -> {
            cfg.startup.showJavalinBanner = false;
            cfg.startup.showOldJavalinVersionWarning = false;
            cfg.concurrency.useVirtualThreads = true;
            cfg.jsonMapper(jsonMapper());

            // Access log: one line per interaction, keyed by matched route template rather than the
            // concrete path — the document number is already logged (with its outcome) by SessionService,
            // so this stays a clean per-route line instead of repeating the identifier.
            cfg.requestLogger.http((ctx, ms) -> {
                // ctx.endpoint() throws for unmatched routes (404s), so fall back to the concrete path.
                String route;
                try {
                    route = ctx.endpoint().path;
                } catch (RuntimeException e) {
                    route = ctx.path();
                }
                log.info("{} {} -> {} ({} ms)", ctx.method(), route, ctx.statusCode(), Math.round(ms));
            });

            // A configured port of 0 means "bind a random free port" (used by tests); document the
            // default port instead so the served/exported spec never advertises http://localhost:0.
            int docPort = config.port() == 0 ? MockConfig.defaults().port() : config.port();
            cfg.registerPlugin(new OpenApiPlugin(openApi -> openApi
                    .withDocumentationPath("/openapi.json")
                    .withDefinitionConfiguration((_, definition) -> definition
                            .info(info -> info
                                    .title("smart-id-mock")
                                    .version("0.1.0")
                                    .description("Mock of the Smart-ID RP API v3."))
                            .server(server -> server.url("http://localhost:" + docPort)))));
            cfg.registerPlugin(new SwaggerPlugin(swagger -> swagger
                    .withUiPath("/docs")
                    .withDocumentationPath("/openapi.json")));

            cfg.routes.exception(IllegalArgumentException.class,
                    (e, ctx) -> ctx.status(400).json(new ApiError(400, e.getMessage())));
            cfg.routes.exception(ForbiddenException.class,
                    (e, ctx) -> ctx.status(403).json(new ApiError(403, e.getMessage())));
            cfg.routes.exception(NotFoundException.class,
                    (e, ctx) -> ctx.status(404).json(new ApiError(404, e.getMessage())));

            cfg.routes.get("/health", Application::health);

            SessionStatusRoutes.register(cfg.routes, sessions);
            AuthenticationRoutes.register(cfg.routes, sessions, outcome);
            SignatureRoutes.register(cfg.routes, sessions, outcome);
            CertificateChoiceRoutes.register(cfg.routes, sessions, outcome);
            CertificateRoutes.register(cfg.routes, sessions, outcome);
            DeviceLinkRoutes.register(cfg.routes, sessions, outcome);
            MockDeviceLinkRoutes.register(cfg.routes, sessions, outcome);
            AdminRoutes.register(cfg.routes, sessions, outcome);
        });
    }

    @OpenApi(summary = "Liveness probe", path = "/health", methods = HttpMethod.GET, tags = "Health",
            responses = @OpenApiResponse(status = "200", content = @OpenApiContent(from = Health.class)))
    private static void health(Context ctx) {
        ctx.json(new Health("ok"));
    }

    public record Health(String status) {
    }

    private static JavalinJackson jsonMapper() {
        ObjectMapper mapper = JsonMapper.builder()
                .addModule(new JavaTimeModule())
                .defaultPropertyInclusion(JsonInclude.Value.construct(JsonInclude.Include.NON_NULL, JsonInclude.Include.USE_DEFAULTS))
                .build();
        return new JavalinJackson(mapper, false);
    }
}
