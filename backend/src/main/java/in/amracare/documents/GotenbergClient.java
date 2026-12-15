package in.amracare.documents;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.util.List;

/**
 * Converts HTML to PDF with Gotenberg's Chromium route:
 *   POST {amracare.documents.gotenberg-url}/forms/chromium/convert/html   (multipart)
 *     files:  index.html + the four Noto font files (the HTML loads them by file name)
 *     fields: paperWidth, paperHeight (inches), margins 0 (the template's @page sets them), printBackground
 * Gotenberg is internal (not on the internet). A failure throws; callers retry (documents are made from saved data).
 */
@Component
class GotenbergClient {
    static final List<String> FONTS = List.of(
        "noto-sans-latin-400-normal.woff2", "noto-sans-latin-700-normal.woff2",
        "noto-sans-devanagari-devanagari-400-normal.woff2", "noto-sans-devanagari-devanagari-700-normal.woff2");

    private final RestClient http;

    @org.springframework.beans.factory.annotation.Autowired
    GotenbergClient(RestClient.Builder builder, @Value("${amracare.documents.gotenberg-url}") String url,
                    @Value("${amracare.documents.timeout-seconds:30}") int timeoutSeconds) {
        this(builder.baseUrl(url).requestFactory(timeouts(timeoutSeconds)).build());
    }

    /** For tests that bind a stand-in server to the RestClient. */
    GotenbergClient(RestClient http) { this.http = http; }

    private static SimpleClientHttpRequestFactory timeouts(int seconds) {
        var rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(5_000);
        rf.setReadTimeout(seconds * 1000);
        return rf;
    }

    byte[] htmlToPdf(String html, DocumentTemplate.Paper paper) {
        var parts = new LinkedMultiValueMap<String, Object>();
        parts.add("files", named("index.html", html.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        for (String f : FONTS) parts.add("files", named(f, font(f)));
        parts.add("paperWidth", String.valueOf(paper.width));
        parts.add("paperHeight", String.valueOf(paper.height));
        for (String side : List.of("marginTop", "marginBottom", "marginLeft", "marginRight")) parts.add(side, "0");
        parts.add("printBackground", "true");
        parts.add("preferCssPageSize", "false");
        byte[] pdf = http.post().uri("/forms/chromium/convert/html").contentType(MediaType.MULTIPART_FORM_DATA)
            .body(parts).retrieve().body(byte[].class);
        if (pdf == null || pdf.length < 5 || pdf[0] != '%' || pdf[1] != 'P') throw new IllegalStateException("Gotenberg did not return a PDF");
        return pdf;
    }

    private static ByteArrayResource named(String name, byte[] bytes) {
        return new ByteArrayResource(bytes) { @Override public String getFilename() { return name; } };
    }

    static byte[] font(String file) {
        try (var in = new ClassPathResource("documents/fonts/" + file).getInputStream()) { return in.readAllBytes(); }
        catch (IOException e) { throw new IllegalStateException("missing font " + file, e); }
    }
}
