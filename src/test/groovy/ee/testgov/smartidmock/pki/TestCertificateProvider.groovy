package ee.testgov.smartidmock.pki

import ee.testgov.smartidmock.outcome.DocumentNumber

/** A {@link CertificateProvider} backed by locally generated certs — no PKI needed in tests. */
class TestCertificateProvider implements CertificateProvider {

    private final CertAndKey qualified = TestCerts.selfSigned("QUALIFIED")
    private final CertAndKey nonQualified = TestCerts.selfSigned("ADVANCED")

    @Override
    CertAndKey forIdentity(DocumentNumber documentNumber, LeafType type, PersonName name) {
        documentNumber.certLevel() == DocumentNumber.CertLevel.QUALIFIED ? qualified : nonQualified
    }
}
