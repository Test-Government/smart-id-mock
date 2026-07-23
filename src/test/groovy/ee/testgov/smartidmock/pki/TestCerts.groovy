package ee.testgov.smartidmock.pki

import org.bouncycastle.asn1.x500.X500NameBuilder
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.cert.X509Certificate
import java.time.Instant
import java.time.temporal.ChronoUnit

/** Test helper that mints self-signed RSA-2048 leaves and packages them as PKCS#12. */
class TestCerts {

    static {
        if (Security.getProvider("BC") == null) {
            Security.addProvider(new BouncyCastleProvider())
        }
    }

    static CertAndKey selfSigned(String certificateLevel) {
        def generator = KeyPairGenerator.getInstance("RSA")
        generator.initialize(2048)
        def keyPair = generator.generateKeyPair()

        // Mirror the DEMO test-account subject: surname TEST, given OK.
        def subject = new X500NameBuilder(BCStyle.INSTANCE)
                .addRDN(BCStyle.C, "EE")
                .addRDN(BCStyle.SERIALNUMBER, "PNOEE-40404040009")
                .addRDN(BCStyle.SURNAME, "TEST")
                .addRDN(BCStyle.GIVENNAME, "OK")
                .addRDN(BCStyle.CN, "TEST,OK")
                .build()
        def from = Date.from(Instant.now().minus(1, ChronoUnit.DAYS))
        def to = Date.from(Instant.now().plus(365, ChronoUnit.DAYS))
        def serial = new BigInteger(64, new SecureRandom())

        def builder = new JcaX509v3CertificateBuilder(subject, serial, from, to, subject, keyPair.public)
        def signer = new JcaContentSignerBuilder("SHA256withRSA").build(keyPair.private)
        def cert = (X509Certificate) new JcaX509CertificateConverter().getCertificate(builder.build(signer))

        new CertAndKey(cert, keyPair.private, certificateLevel)
    }

    static byte[] toPkcs12(CertAndKey certAndKey, String password) {
        def keyStore = KeyStore.getInstance("PKCS12")
        keyStore.load(null, null)
        keyStore.setKeyEntry("leaf", certAndKey.privateKey(), password.toCharArray(),
                [certAndKey.certificate()] as Certificate[])
        def out = new ByteArrayOutputStream()
        keyStore.store(out, password.toCharArray())
        out.toByteArray()
    }
}
