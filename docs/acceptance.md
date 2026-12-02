# Acceptance testing

The mock is validated against SK's own [`smart-id-java-client`](https://github.com/SK-EID/smart-id-java-client)
v3 (`3.2`, Maven Central), wired in as a test dependency.

## Covered by `./gradlew build`

- **`ClientAcceptanceSpec`** — verifies the mock's ACSP_V2 signature with SK's own
  `SignatureValueValidatorImpl` + `RsaSsaPssSignatureFactory` (and rejects tampering).
- **`AcspFlowValidationSpec` / `DeviceLinkFlowSpec`** — independently verify the signature by
  reconstructing the payload (notification + QR).
- Outcomes, both flow families, the `/mock/device-link` trigger and its callback-url endpoint
  (`disableCallbackGetRequest`, `replacementInitialCallbackUrl`), same-device callback digests,
  admin overrides, 400/403, and the PKI client's PKCS#12 handling (`EidTestPkiCertificateProviderSpec`).

Tests use a local `CertificateProvider`, so they cover everything except certificate
**trust-chain / OCSP** validation (which needs real PKI certs).

## Live end-to-end (manual)

Only cert trust + OCSP needs the **`ee-eid-test-pki` Smart-ID image**. Until it's published, build
from the `develop` branch of
[`Test-Government/ee-eid-test-pki`](https://github.com/Test-Government/ee-eid-test-pki):

```bash
docker build -t ee-eid-test-pki:latest .   # in the ee-eid-test-pki checkout
docker compose up --build                  # here: mock + PKI
# then run smart-id-java-client's full validators against http://localhost:8080/smart-id-rp/v3/
```

Leaves are issued on demand, so OCSP/CRL resolves against the PKI. Negative cases (revoked leaf,
OCSP outage) are driven via the PKI management API on `:8082`.
