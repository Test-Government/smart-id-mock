package ee.testgov.smartidmock.session;

/**
 * A same-device callback the mock did not fire itself ({@code disableCallbackGetRequest}): the final
 * callback URL and the browser cookie the RP submitted with the trigger, for the RP to call on its own.
 */
public record PendingCallback(String callbackUrl, String browserCookie) {
}
