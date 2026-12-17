package ee.testgov.smartidmock.pki;

import ee.testgov.smartidmock.outcome.DocumentNumber;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Enumeration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntPredicate;

/**
 * {@link CertificateProvider} backed by the {@code ee-eid-test-pki} management API: issues a leaf per
 * identity, downloads the PKCS#12 (password {@code test}), and caches the loaded {@link CertAndKey}.
 * Qualified ({@code -Q}) identities map to {@code community-eidq2024e}, non-qualified ({@code -NQ}) to
 * {@code community-eidnq2021e}; the personal code is the identity segment with separators removed.
 */
public final class EidTestPkiCertificateProvider implements CertificateProvider {

    private static final String P12_PASSWORD = "test";
    private static final String QUALIFIED_CA = "community-eidq2024e";
    private static final String NON_QUALIFIED_CA = "community-eidnq2021e";

    private final String baseUrl;
    private final HttpClient http;
    private final PkiRequests requests;
    private final Map<String, CertAndKey> cache = new ConcurrentHashMap<>();

    public EidTestPkiCertificateProvider(String baseUrl) {
        this(baseUrl, PkiRequests.NONE);
    }

    /** @param requests is told of every request to the PKI: what the mock's metrics count */
    public EidTestPkiCertificateProvider(String baseUrl, PkiRequests requests) {
        this.requests = requests;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.http = HttpClient.newHttpClient();
    }

    @Override
    public CertAndKey forIdentity(DocumentNumber documentNumber, LeafType type, PersonName name) {
        boolean qualified = documentNumber.certLevel() == DocumentNumber.CertLevel.QUALIFIED;
        String ca = qualified ? QUALIFIED_CA : NON_QUALIFIED_CA;
        String certificateLevel = qualified ? "QUALIFIED" : "ADVANCED";
        String code = documentNumber.identity().replaceAll("\\D", "");
        String country = documentNumber.country();
        // The same code is reused across countries (e.g. PNOEE-40404040009 and PNOLT-40404040009), and the
        // PKI keeps a distinct leaf per country — so country must be part of both the cache key and the fetch.
        String cacheKey = ca + "/" + country + "/" + code + "/" + type.path();

        return cache.computeIfAbsent(cacheKey, _ -> {
            ensureIssued(ca, country, code, name);
            byte[] p12 = fetchP12(ca, country, code, type);
            return load(p12, certificateLevel);
        });
    }

    private void ensureIssued(String ca, String country, String code, PersonName name) {
        String body = "{\"code\":\"" + code + "\",\"surname\":\"" + name.surname()
                + "\",\"given\":\"" + name.givenName() + "\",\"type\":\"both\"}";
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/cas/" + ca + "/leaves?country=" + country))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        // 201 created, 200 already-present, 409 conflict are all acceptable (issuance is idempotent for us).
        HttpResponse<String> response = send(PkiRequests.ISSUE, request, HttpResponse.BodyHandlers.ofString(),
                status -> status == 201 || status == 200 || status == 409);
        int status = response.statusCode();
        if (status != 201 && status != 200 && status != 409) {
            throw new IllegalStateException("Failed to issue leaf for " + code + " under " + ca + ": HTTP " + status);
        }
    }

    private byte[] fetchP12(String ca, String country, String code, LeafType type) {
        URI uri = URI.create(baseUrl + "/cas/" + ca + "/leaves/" + code + "/" + type.path()
                + ".p12?password=" + P12_PASSWORD + "&country=" + country);
        HttpResponse<byte[]> response = send(PkiRequests.FETCH, HttpRequest.newBuilder(uri).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray(), status -> status == 200);
        if (response.statusCode() != 200) {
            throw new IllegalStateException("Failed to fetch PKCS#12 for " + code + " under " + ca + ": HTTP " + response.statusCode());
        }
        return response.body();
    }

    private CertAndKey load(byte[] p12, String certificateLevel) {
        try {
            KeyStore keyStore = KeyStore.getInstance("PKCS12");
            keyStore.load(new ByteArrayInputStream(p12), P12_PASSWORD.toCharArray());
            String alias = firstKeyAlias(keyStore);
            PrivateKey privateKey = (PrivateKey) keyStore.getKey(alias, P12_PASSWORD.toCharArray());
            X509Certificate certificate = (X509Certificate) keyStore.getCertificate(alias);
            return new CertAndKey(certificate, privateKey, certificateLevel);
        } catch (GeneralSecurityException | IOException e) {
            throw new IllegalStateException("Failed to load PKCS#12 key material", e);
        }
    }

    private static String firstKeyAlias(KeyStore keyStore) throws GeneralSecurityException {
        Enumeration<String> aliases = keyStore.aliases();
        while (aliases.hasMoreElements()) {
            String alias = aliases.nextElement();
            if (keyStore.isKeyEntry(alias)) {
                return alias;
            }
        }
        throw new IllegalStateException("PKCS#12 contains no key entry");
    }

    /** Sends a request and tells {@link PkiRequests} how it went; {@code usable} says which statuses the mock goes on with. */
    private <T> HttpResponse<T> send(String operation, HttpRequest request, HttpResponse.BodyHandler<T> handler,
                                     IntPredicate usable) {
        long started = System.nanoTime();
        String outcome = PkiRequests.ERROR;
        try {
            HttpResponse<T> response = http.send(request, handler);
            if (usable.test(response.statusCode())) {
                outcome = PkiRequests.SUCCESS;
            }
            return response;
        } catch (HttpTimeoutException e) {
            outcome = PkiRequests.TIMEOUT;
            throw new IllegalStateException("ee-eid-test-pki request timed out: " + request.uri(), e);
        } catch (IOException e) {
            throw new IllegalStateException("ee-eid-test-pki request failed: " + request.uri(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("ee-eid-test-pki request interrupted: " + request.uri(), e);
        } finally {
            requests.requested(operation, outcome, System.nanoTime() - started);
        }
    }
}
