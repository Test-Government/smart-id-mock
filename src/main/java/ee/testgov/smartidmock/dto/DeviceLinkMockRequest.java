package ee.testgov.smartidmock.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Body of {@code POST /mock/device-link} that simulates the user completing the flow. Matches SK's
 * DEMO mock service contract ({@code documentNumber, deviceLink, flowType, browserCookie?, initialCallbackUrl?}).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DeviceLinkMockRequest(
        String documentNumber,
        String deviceLink,
        String flowType,
        String browserCookie,
        String initialCallbackUrl) {
}
