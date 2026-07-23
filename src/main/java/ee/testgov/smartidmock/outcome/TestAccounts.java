package ee.testgov.smartidmock.outcome;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Registry of Smart-ID test accounts and the outcome each drives, from the official docs.
 * Looked up by full document number, or — for ETSI requests — by semantics identifier
 * ({@code PNO<CC>-<identity>}). All "OK" variants resolve to {@link EndResult#OK}.
 */
public final class TestAccounts {

    /** Subject name Smart-ID DEMO issues its test-account certificates under (given "OK", surname "TEST"). */
    public static final String DEMO_GIVEN_NAME = "OK";
    public static final String DEMO_SURNAME = "TEST";

    public record Account(String documentNumber, String semanticsIdentifier, EndResult endResult,
                          String interaction, String givenName, String surname) {
    }

    private final Map<String, Account> byDocumentNumber = new HashMap<>();
    private final Map<String, Account> bySemanticsIdentifier = new HashMap<>();

    public TestAccounts() {
        // --- Device-link flow accounts (all OK) ---
        ok("PNOEE-40404040009-MOCK-Q", "PNOLT-40404040009-MOCK-Q", "PNOLV-040404-10003-DEMO-Q", "PNOBE-04040400287-MOCK-Q");
        ok("PNOEE-61101019999-MOCK-Q", "PNOLT-61101019999-MOCK-Q", "PNOLV-010111-22341-MOCK-Q", "PNOLV-320000-00008-DEMO-Q", "PNOBE-11010199815-MOCK-Q");
        ok("PNOLT-61101019988-MOCK-NQ", "PNOLV-020211-12351-MOCK-NQ");

        // --- Notification flow accounts: OK variants ---
        ok("PNOEE-40504040001-DEM2-Q", "PNOLT-40504040001-DEM2-Q", "PNOLV-050405-10009-DEM0-Q", "PNOLV-320000-10003-DEMO-Q", "PNOBE-05040400211-DEMO-Q");
        ok("PNOLT-40504049999-MOCK-NQ", "PNOLV-050404-19993-DEMO-NQ");
        ok("PNOEE-50001029996-DEMO-Q", "PNOLT-50001029996-MOCK-Q", "PNOLV-020100-29990-DEM3-Q", "PNOBE-00010299944-MOCK-Q");
        ok("PNOEE-39901012239-MOCK-Q", "PNOLT-39901012239-DEM1-Q", "PNOLV-030303-10215-DEM1-Q", "PNOBE-99010199987-DEMO-Q");
        ok("PNOEE-61101012257-DEMO-Q", "PNOLT-61101012257-MOCK-Q", "PNOLV-010111-23474-DEME-Q", "PNOLV-320000-00032-DEMO-Q");
        ok("PNOLV-311299-19993-MOCK-Q", "PNOLV-329999-99901-MOCK-Q", "PNOLV-329999-99709-MOCK-Q");
        ok("PNOLT-49912318881-DEM1-NQ", "PNOLV-311299-18886-MOCK-NQ");

        // --- Notification flow accounts: refusals / errors ---
        refused("PNOEE-30403039917-MOCK-Q", "PNOLT-30403039917-MOCK-Q", "PNOLV-030403-10016-MOCK-Q", "PNOBE-00010238349-MOCK-Q");
        interaction("displayTextAndPIN", "PNOEE-30403039928-MOCK-Q", "PNOLT-30403039928-MOCK-Q", "PNOLV-030403-10024-MOCK-Q", "PNOBE-00010267350-MOCK-Q");
        interaction("verificationCodeChoice", "PNOEE-30403039939-MOCK-Q", "PNOLT-30403039939-MOCK-Q", "PNOLV-030403-10032-MOCK-Q", "PNOBE-00010266756-MOCK-Q");
        interaction("confirmationMessage", "PNOEE-30403039946-MOCK-Q", "PNOLT-30403039946-MOCK-Q", "PNOLV-030403-10040-MOCK-Q", "PNOBE-00010232708-MOCK-Q");
        interaction("confirmationMessageAndVerificationCodeChoice", "PNOEE-30403039950-MOCK-Q", "PNOLT-30403039950-MOCK-Q", "PNOLV-030403-10059-MOCK-Q", "PNOBE-00010211724-MOCK-Q");
        wrongVc("PNOEE-30403039972-MOCK-Q", "PNOLT-30403039972-MOCK-Q", "PNOLV-030403-10075-MOCK-Q", "PNOBE-00010216276-MOCK-Q");
        timeout("PNOEE-30403039983-MOCK-Q", "PNOLT-30403039983-MOCK-Q", "PNOLV-030403-10083-MOCK-Q", "PNOBE-00010220335-MOCK-Q");
    }

    /** All built-in test accounts, keyed by document number. */
    public java.util.Collection<Account> all() {
        return byDocumentNumber.values();
    }

    public Optional<Account> byDocumentNumber(String documentNumber) {
        return Optional.ofNullable(byDocumentNumber.get(documentNumber));
    }

    public Optional<Account> bySemanticsIdentifier(String semanticsIdentifier) {
        return Optional.ofNullable(bySemanticsIdentifier.get(semanticsIdentifier));
    }

    private void ok(String... documentNumbers) {
        for (String documentNumber : documentNumbers) {
            add(documentNumber, EndResult.OK, null);
        }
    }

    private void refused(String... documentNumbers) {
        for (String documentNumber : documentNumbers) {
            add(documentNumber, EndResult.USER_REFUSED, null);
        }
    }

    private void interaction(String interaction, String... documentNumbers) {
        for (String documentNumber : documentNumbers) {
            add(documentNumber, EndResult.USER_REFUSED_INTERACTION, interaction);
        }
    }

    private void wrongVc(String... documentNumbers) {
        for (String documentNumber : documentNumbers) {
            add(documentNumber, EndResult.WRONG_VC, null);
        }
    }

    private void timeout(String... documentNumbers) {
        for (String documentNumber : documentNumbers) {
            add(documentNumber, EndResult.TIMEOUT, null);
        }
    }

    private void add(String documentNumber, EndResult endResult, String interaction) {
        String semanticsIdentifier = DocumentNumber.parse(documentNumber).semanticsIdentifier();
        Account account = new Account(documentNumber, semanticsIdentifier, endResult, interaction, DEMO_GIVEN_NAME, DEMO_SURNAME);
        byDocumentNumber.put(documentNumber, account);
        // First account wins for a given semantics identifier (identities are unique across the set).
        bySemanticsIdentifier.putIfAbsent(semanticsIdentifier, account);
    }
}
