package ee.testgov.smartidmock.pki;

import ee.testgov.smartidmock.outcome.DocumentNumber;

/**
 * Supplies the certificate and private key for an identity. The only seam that touches the PKI;
 * production impl {@link EidTestPkiCertificateProvider} calls {@code ee-eid-test-pki}.
 */
public interface CertificateProvider {

    CertAndKey forIdentity(DocumentNumber documentNumber, LeafType type, PersonName name);
}
