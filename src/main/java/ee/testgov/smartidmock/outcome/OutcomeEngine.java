package ee.testgov.smartidmock.outcome;

import ee.testgov.smartidmock.http.NotFoundException;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Resolves a session's outcome from its document number or semantics identifier.
 * Resolution order: admin override → known test account. A well-formed but unknown identifier has no
 * Smart-ID account and raises {@link NotFoundException} → HTTP 404 (as the real service does);
 * a malformed identifier raises {@link IllegalArgumentException} → HTTP 400.
 */
public final class OutcomeEngine {

    private final TestAccounts accounts;
    private final Map<String, Override> overrides = new ConcurrentHashMap<>();

    public OutcomeEngine(TestAccounts accounts) {
        this.accounts = accounts;
    }

    public Resolution resolveByDocumentNumber(String documentNumber) {
        Override override = overrides.get(documentNumber);
        if (override != null) {
            return new Resolution(documentNumber, override.endResult(), override.interaction(),
                    override.givenName(), override.surname());
        }
        return accounts.byDocumentNumber(documentNumber)
                .map(OutcomeEngine::toResolution)
                .orElseGet(() -> {
                    DocumentNumber.parse(documentNumber); // validates; throws IllegalArgumentException if malformed
                    throw new NotFoundException("No Smart-ID account for document number " + documentNumber);
                });
    }

    public Resolution resolveBySemanticsIdentifier(String semanticsIdentifier) {
        Optional<TestAccounts.Account> account = accounts.bySemanticsIdentifier(semanticsIdentifier);
        if (account.isPresent()) {
            return resolveByDocumentNumber(account.get().documentNumber());
        }
        if (!DocumentNumber.isValidSemanticsIdentifier(semanticsIdentifier)) {
            throw new IllegalArgumentException("Invalid semantics identifier: " + semanticsIdentifier);
        }
        // No known account for this identity: only an admin override on the canonical document number
        // yields a result; otherwise this resolves to a 404 (no Smart-ID account).
        return resolveByDocumentNumber(semanticsIdentifier + DocumentNumber.DEFAULT_MOCK_SUFFIX);
    }

    // ---- admin override management ----

    /** Sets (or replaces) the outcome for a document number. Validates the document number format. */
    public void setOverride(String documentNumber, EndResult endResult, String interaction,
                            String givenName, String surname) {
        DocumentNumber.parse(documentNumber);
        overrides.put(documentNumber, new Override(endResult, interaction, givenName, surname));
    }

    public boolean removeOverride(String documentNumber) {
        return overrides.remove(documentNumber) != null;
    }

    public void resetOverrides() {
        overrides.clear();
    }

    public Optional<Override> override(String documentNumber) {
        return Optional.ofNullable(overrides.get(documentNumber));
    }

    /**
     * The effective set of configured accounts: every built-in test account, with admin overrides
     * layered on top (an override replaces a built-in for the same document number, or adds a new one).
     * Sorted by document number for a stable listing.
     */
    public List<ConfiguredAccount> configuredAccounts() {
        Map<String, ConfiguredAccount> merged = new LinkedHashMap<>();
        accounts.all().forEach(a -> merged.put(a.documentNumber(), new ConfiguredAccount(
                a.documentNumber(), a.semanticsIdentifier(), a.endResult(), a.interaction(),
                a.givenName(), a.surname(), false)));
        overrides.forEach((documentNumber, override) -> merged.put(documentNumber, new ConfiguredAccount(
                documentNumber, DocumentNumber.parse(documentNumber).semanticsIdentifier(),
                override.endResult(), override.interaction(), override.givenName(), override.surname(), true)));
        return merged.values().stream()
                .sorted(Comparator.comparing(ConfiguredAccount::documentNumber))
                .toList();
    }

    private static Resolution toResolution(TestAccounts.Account account) {
        return new Resolution(account.documentNumber(), account.endResult(), account.interaction(),
                account.givenName(), account.surname());
    }

    /** The resolved document number, end result (and interaction, if any), and the subject name to issue under. */
    public record Resolution(String documentNumber, EndResult endResult, String interaction,
                             String givenName, String surname) {
    }

    /** An admin-set outcome override, including the subject name to issue the account's certificate under. */
    public record Override(EndResult endResult, String interaction, String givenName, String surname) {
    }

    /** A configured account in the effective listing: its outcome, subject name, and whether it is an admin override. */
    public record ConfiguredAccount(String documentNumber, String semanticsIdentifier, EndResult endResult,
                                    String interaction, String givenName, String surname, boolean overridden) {
    }
}
