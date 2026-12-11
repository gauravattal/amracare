package in.amracare.shared;

import java.net.URI;
import java.util.Map;

/** RFC 9457 problem details for every error the API returns. Messages are shown to staff, so keep them plain. */
public record ApiProblem(URI type, String title, int status, String detail, Map<String, Object> extra) {
    public static ApiProblem of(String code, String title, int status, String detail) {
        return new ApiProblem(URI.create("https://amracare.in/problems/" + code), title, status, detail, Map.of());
    }
}
