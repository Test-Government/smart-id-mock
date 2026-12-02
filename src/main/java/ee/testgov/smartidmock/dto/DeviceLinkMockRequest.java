package ee.testgov.smartidmock.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Body of {@code POST /mock/device-link} that simulates the user completing the flow. Matches SK's
 * DEMO automated testing interface contract ({@code documentNumber, deviceLink, browserCookie?,
 * replacementInitialCallbackUrl?, disableCallbackGetRequest?}). {@code documentNumber} is mandatory even
 * when the session already has one, and {@code browserCookie} is mandatory for Web2App/App2App. The flow
 * type is taken from the link's {@code deviceLinkType} query parameter.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DeviceLinkMockRequest(
        String documentNumber,
        String deviceLink,
        String browserCookie,
        String replacementInitialCallbackUrl,
        Boolean disableCallbackGetRequest) {
}
