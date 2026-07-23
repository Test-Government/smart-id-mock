package ee.testgov.smartidmock.pki;

/**
 * The subject name to issue a leaf under: given name + surname. Passed to the {@link CertificateProvider}
 * so issued certs carry the right name (matching Smart-ID DEMO for built-in accounts, {@code TESTER/TESTING}
 * for admin-created ones). The date of birth is not here — the PKI derives it from the personal code.
 */
public record PersonName(String givenName, String surname) {
}
