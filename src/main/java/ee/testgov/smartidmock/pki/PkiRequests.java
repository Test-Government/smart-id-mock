package ee.testgov.smartidmock.pki;

/** Takes the measure of every request the mock makes to the PKI: the seam its metrics hang on. */
@FunctionalInterface
public interface PkiRequests {

    String FETCH = "fetch";
    String ISSUE = "issue";

    /** The PKI answered what the mock can go on with. */
    String SUCCESS = "success";
    /** The PKI answered something else, could not be reached, or the connection failed. */
    String ERROR = "error";
    /** The request timed out. The provider sets no timeout today, so nothing reports this yet. */
    String TIMEOUT = "timeout";

    /** Counts nothing. */
    PkiRequests NONE = (_, _, _) -> { };

    /**
     * @param operation {@link #FETCH} (the PKCS#12 of a leaf) or {@link #ISSUE} (both leaves of an identity)
     * @param outcome   {@link #SUCCESS}, {@link #ERROR} or {@link #TIMEOUT}
     * @param nanos     from sending the request to having its answer, or to the failure
     */
    void requested(String operation, String outcome, long nanos);
}
