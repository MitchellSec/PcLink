package dev.pclink.backend.common;

import java.net.URI;
import java.util.Map;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;

/** Builds RFC 9457 problem details carrying the stable PC Link {@code code}. */
public final class Problems {
    private Problems() {
    }

    public static ProblemDetail of(ErrorCode code, HttpStatusCode status, String detail, Map<String, String> errors) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setType(URI.create("https://pclink.dev/errors/" + code.name()));
        pd.setTitle(titleFor(code));
        pd.setProperty("code", code.name());
        if (errors != null && !errors.isEmpty()) {
            pd.setProperty("errors", errors);
        }
        return pd;
    }

    private static String titleFor(ErrorCode code) {
        String s = code.name().replace('_', ' ').toLowerCase();
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
