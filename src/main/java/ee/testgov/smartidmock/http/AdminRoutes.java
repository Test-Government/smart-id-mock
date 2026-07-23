package ee.testgov.smartidmock.http;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import ee.testgov.smartidmock.outcome.DocumentNumber;
import ee.testgov.smartidmock.outcome.EndResult;
import ee.testgov.smartidmock.outcome.OutcomeEngine;
import ee.testgov.smartidmock.session.Session;
import ee.testgov.smartidmock.session.SessionService;
import io.javalin.config.RoutesConfig;
import io.javalin.http.Context;
import io.javalin.openapi.HttpMethod;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiParam;
import io.javalin.openapi.OpenApiRequestBody;
import io.javalin.openapi.OpenApiResponse;

import java.time.Instant;
import java.util.List;

/**
 * Test-only admin API: override/reset the outcome a document number produces and inspect
 * session state. Unauthenticated — this is a mock. The {@code /admin/accounts/{documentNumber}}
 * endpoints also accept a bare semantics identifier ({@code PNO<CC>-<identity>}); it is expanded to
 * the canonical {@code …-MOCK-Q} document number (see {@link DocumentNumber#toDocumentNumber}).
 */
public final class AdminRoutes {

    /** Default subject name for admin-created accounts when the request doesn't specify one. */
    private static final String DEFAULT_GIVEN_NAME = "TESTER";
    private static final String DEFAULT_SURNAME = "TESTING";

    /** Self-contained HTML page for {@code /admin/accounts.html}: filterable, click-to-sort account table. */
    private static final String ACCOUNTS_PAGE = """
            <!doctype html>
            <html lang="en">
            <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <title>smart-id-mock — accounts</title>
            <style>
              body { font: 14px/1.5 system-ui, -apple-system, sans-serif; margin: 2rem; color: #1a1a1a; }
              h1 { font-size: 1.2rem; margin: 0 0 .25rem; }
              .meta { color: #666; margin-bottom: 1rem; }
              #q { padding: .5rem .75rem; width: 340px; max-width: 100%; border: 1px solid #ccc;
                   border-radius: 6px; margin-bottom: 1rem; font-size: 14px; }
              table { border-collapse: collapse; width: 100%; }
              th, td { text-align: left; padding: .45rem .7rem; border-bottom: 1px solid #eee; }
              th { cursor: pointer; user-select: none; background: #f6f6f6; position: sticky; top: 0; white-space: nowrap; }
              th:hover { background: #ededed; }
              th::after { content: " ⇅"; color: #bbb; }
              tbody tr:nth-child(even) { background: #fafafa; }
              .mono { font-family: ui-monospace, "SFMono-Regular", Menlo, monospace; }
              .badge { padding: .1rem .5rem; border-radius: 10px; font-size: .8rem; white-space: nowrap; }
              .badge.ok { background: #e3f5e3; color: #1b6e1b; }
              .badge.notok { background: #fdecea; color: #b3261e; }
              .src.ov { color: #8a5a00; font-weight: 600; }
              .src.bi { color: #888; }
            </style>
            </head>
            <body>
            <h1>Configured accounts</h1>
            <div class="meta">{{count}} accounts · built-in test accounts + admin overrides · <a href="/docs">API docs</a></div>
            <input id="q" placeholder="Filter… (document number, name, outcome)" autofocus>
            <table>
              <thead><tr>
                <th>Document number</th><th>Semantics id</th><th>Given</th><th>Surname</th>
                <th>Outcome</th><th>Interaction</th><th>Source</th>
              </tr></thead>
              <tbody>{{rows}}</tbody>
            </table>
            <script>
              const q = document.getElementById('q');
              const tbody = document.querySelector('tbody');
              const rowsOf = () => Array.from(tbody.querySelectorAll('tr'));
              q.addEventListener('input', () => {
                const t = q.value.toLowerCase();
                rowsOf().forEach(r => { r.style.display = r.textContent.toLowerCase().includes(t) ? '' : 'none'; });
              });
              document.querySelectorAll('th').forEach((th, i) => {
                th.addEventListener('click', () => {
                  const asc = th.dataset.asc !== 'true';
                  th.dataset.asc = asc;
                  rowsOf().sort((a, b) =>
                    (asc ? 1 : -1) * a.children[i].textContent.trim().localeCompare(b.children[i].textContent.trim())
                  ).forEach(r => tbody.appendChild(r));
                });
              });
            </script>
            </body>
            </html>
            """;

    private AdminRoutes() {
    }

    public static void register(RoutesConfig routes, SessionService sessions, OutcomeEngine outcome) {
        routes.get("/admin/accounts", ctx -> listAccounts(ctx, outcome));
        routes.get("/admin/accounts.html", ctx -> accountsPage(ctx, outcome));
        routes.put("/admin/accounts/{identifier}", ctx -> setOverride(ctx, outcome));
        routes.delete("/admin/accounts/{identifier}", ctx -> removeOverride(ctx, outcome));
        routes.get("/admin/accounts/{identifier}", ctx -> getAccount(ctx, outcome));
        routes.post("/admin/accounts/reset", ctx -> resetOverrides(ctx, outcome));
        routes.get("/admin/sessions/{sessionId}", ctx -> getSession(ctx, sessions));
    }

    @OpenApi(summary = "List all configured accounts (built-in test accounts plus admin overrides)", tags = "Admin",
            path = "/admin/accounts", methods = HttpMethod.GET,
            responses = @OpenApiResponse(status = "200", content = @OpenApiContent(from = AccountList.class)))
    private static void listAccounts(Context ctx, OutcomeEngine outcome) {
        List<AccountView> accounts = outcome.configuredAccounts().stream()
                .map(a -> new AccountView(a.documentNumber(), a.semanticsIdentifier(), a.endResult().name(),
                        a.interaction() == null ? "" : a.interaction(), a.givenName(), a.surname(), a.overridden()))
                .toList();
        ctx.json(new AccountList(accounts));
    }

    @OpenApi(summary = "Browsable HTML table of all configured accounts", tags = "Admin",
            path = "/admin/accounts.html", methods = HttpMethod.GET,
            responses = @OpenApiResponse(status = "200", content = @OpenApiContent(mimeType = "text/html")))
    private static void accountsPage(Context ctx, OutcomeEngine outcome) {
        List<OutcomeEngine.ConfiguredAccount> accounts = outcome.configuredAccounts();
        StringBuilder rows = new StringBuilder();
        for (OutcomeEngine.ConfiguredAccount a : accounts) {
            String result = a.endResult().name();
            rows.append("<tr>")
                    .append(cell(a.documentNumber(), "mono"))
                    .append(cell(a.semanticsIdentifier(), "mono"))
                    .append(cell(a.givenName(), ""))
                    .append(cell(a.surname(), ""))
                    .append("<td><span class=\"badge ").append("OK".equals(result) ? "ok" : "notok")
                    .append("\">").append(esc(result)).append("</span></td>")
                    .append(cell(a.interaction() == null ? "" : a.interaction(), ""))
                    .append("<td><span class=\"src ").append(a.overridden() ? "ov" : "bi").append("\">")
                    .append(a.overridden() ? "override" : "built-in").append("</span></td>")
                    .append("</tr>");
        }
        ctx.html(ACCOUNTS_PAGE
                .replace("{{count}}", String.valueOf(accounts.size()))
                .replace("{{rows}}", rows.toString()));
    }

    private static String cell(String value, String cssClass) {
        return "<td" + (cssClass.isEmpty() ? "" : " class=\"" + cssClass + "\"") + ">" + esc(value) + "</td>";
    }

    private static String esc(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    @OpenApi(summary = "Add or override an account by document number or semantics identifier", tags = "Admin",
            description = "The path accepts a full document number or a bare semantics identifier "
                    + "(PNO<CC>-<identity>), which is expanded to the canonical …-MOCK-Q document number. "
                    + "The response reports the resulting document number.",
            path = "/admin/accounts/{identifier}", methods = HttpMethod.PUT,
            pathParams = @OpenApiParam(name = "identifier", required = true,
                    description = "Document number or bare semantics identifier (PNO<CC>-<identity>)"),
            requestBody = @OpenApiRequestBody(content = @OpenApiContent(from = OverrideRequest.class)),
            responses = {
                    @OpenApiResponse(status = "200", content = @OpenApiContent(from = OverrideResult.class)),
                    @OpenApiResponse(status = "400", content = @OpenApiContent(from = ApiError.class))
            })
    private static void setOverride(Context ctx, OutcomeEngine outcome) {
        String documentNumber = DocumentNumber.toDocumentNumber(ctx.pathParam("identifier"));
        OverrideRequest body = ctx.bodyAsClass(OverrideRequest.class);
        EndResult endResult = parseEndResult(body.endResult());
        String givenName = blankTo(body.givenName(), DEFAULT_GIVEN_NAME);
        String surname = blankTo(body.surname(), DEFAULT_SURNAME);
        outcome.setOverride(documentNumber, endResult, body.interaction(), givenName, surname);
        ctx.json(new OverrideResult(documentNumber, endResult.name(),
                body.interaction() == null ? "" : body.interaction(), givenName, surname));
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    @OpenApi(summary = "Remove an outcome override by document number or semantics identifier", tags = "Admin",
            path = "/admin/accounts/{identifier}", methods = HttpMethod.DELETE,
            pathParams = @OpenApiParam(name = "identifier", required = true,
                    description = "Document number or bare semantics identifier (PNO<CC>-<identity>)"),
            responses = {
                    @OpenApiResponse(status = "200", content = @OpenApiContent(from = RemovalResult.class)),
                    @OpenApiResponse(status = "400", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "404", content = @OpenApiContent(from = RemovalResult.class))
            })
    private static void removeOverride(Context ctx, OutcomeEngine outcome) {
        boolean removed = outcome.removeOverride(DocumentNumber.toDocumentNumber(ctx.pathParam("identifier")));
        ctx.status(removed ? 200 : 404).json(new RemovalResult(removed));
    }

    @OpenApi(summary = "Get the resolved outcome by document number or semantics identifier", tags = "Admin",
            path = "/admin/accounts/{identifier}", methods = HttpMethod.GET,
            pathParams = @OpenApiParam(name = "identifier", required = true,
                    description = "Document number or bare semantics identifier (PNO<CC>-<identity>)"),
            responses = {
                    @OpenApiResponse(status = "200", content = @OpenApiContent(from = AccountView.class)),
                    @OpenApiResponse(status = "400", content = @OpenApiContent(from = ApiError.class)),
                    @OpenApiResponse(status = "404", content = @OpenApiContent(from = ApiError.class))
            })
    private static void getAccount(Context ctx, OutcomeEngine outcome) {
        String documentNumber = DocumentNumber.toDocumentNumber(ctx.pathParam("identifier"));
        var resolution = outcome.resolveByDocumentNumber(documentNumber);
        boolean overridden = outcome.override(documentNumber).isPresent();
        ctx.json(new AccountView(
                resolution.documentNumber(),
                DocumentNumber.parse(resolution.documentNumber()).semanticsIdentifier(),
                resolution.endResult().name(),
                resolution.interaction() == null ? "" : resolution.interaction(),
                resolution.givenName(),
                resolution.surname(),
                overridden));
    }

    @OpenApi(summary = "Reset all outcome overrides", tags = "Admin",
            path = "/admin/accounts/reset", methods = HttpMethod.POST,
            responses = {
                    @OpenApiResponse(status = "200", content = @OpenApiContent(from = StatusResult.class))
            })
    private static void resetOverrides(Context ctx, OutcomeEngine outcome) {
        outcome.resetOverrides();
        ctx.json(new StatusResult("reset"));
    }

    @OpenApi(summary = "Inspect a session", tags = "Admin",
            path = "/admin/sessions/{sessionId}", methods = HttpMethod.GET,
            pathParams = @OpenApiParam(name = "sessionId", required = true),
            responses = {
                    @OpenApiResponse(status = "200", content = @OpenApiContent(from = SessionInspection.class)),
                    @OpenApiResponse(status = "404", content = @OpenApiContent(from = ApiError.class))
            })
    private static void getSession(Context ctx, SessionService sessions) {
        Session session = sessions.findSession(ctx.pathParam("sessionId")).orElse(null);
        if (session == null) {
            ctx.status(404).json(new ApiError(404, "Session not found"));
            return;
        }
        ctx.json(view(session));
    }

    private static SessionInspection view(Session session) {
        return new SessionInspection(
                session.sessionId(),
                session.isComplete(Instant.now()) ? "COMPLETE" : "RUNNING",
                session.type().name(),
                session.documentNumber() == null ? "" : session.documentNumber(),
                session.endResult() == null ? "" : session.endResult(),
                session.cert() != null,
                session.signature() != null,
                session.signatureProtocol() == null ? "" : session.signatureProtocol(),
                session.deviceLink() != null);
    }

    private static EndResult parseEndResult(String value) {
        if (value == null) {
            throw new IllegalArgumentException("endResult is required");
        }
        try {
            return EndResult.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown endResult: " + value);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OverrideRequest(String endResult, String interaction, String givenName, String surname) {
    }

    public record OverrideResult(String documentNumber, String endResult, String interaction,
                                 String givenName, String surname) {
    }

    public record AccountView(String documentNumber, String semanticsIdentifier, String endResult,
                              String interaction, String givenName, String surname, boolean overridden) {
    }

    public record AccountList(List<AccountView> accounts) {
    }

    public record RemovalResult(boolean removed) {
    }

    public record StatusResult(String status) {
    }

    public record SessionInspection(String sessionId, String state, String type, String documentNumber,
                                    String endResult, boolean hasCert, boolean hasSignature,
                                    String signatureProtocol, boolean deviceLink) {
    }
}
