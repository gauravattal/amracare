package in.amracare.documents;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

/** The multipart call Gotenberg receives, against a stand-in server. */
class GotenbergClientTest {
    @Test void sendsHtmlFontsAndPaperSize() {
        RestClient.Builder b = RestClient.builder().baseUrl("http://gotenberg.test");
        var server = MockRestServiceServer.bindTo(b).build();
        var client = new GotenbergClient(b.build());
        server.expect(requestTo("http://gotenberg.test/forms/chromium/convert/html"))
            .andExpect(content().contentTypeCompatibleWith(MediaType.MULTIPART_FORM_DATA))
            .andExpect(content().string(org.hamcrest.Matchers.allOf(
                org.hamcrest.Matchers.containsString("filename=\"index.html\""),
                org.hamcrest.Matchers.containsString("filename=\"noto-sans-devanagari-devanagari-400-normal.woff2\""),
                org.hamcrest.Matchers.containsString("name=\"paperWidth\""),
                org.hamcrest.Matchers.containsString("5.83"),
                org.hamcrest.Matchers.containsString("name=\"printBackground\""))))
            .andRespond(withSuccess("%PDF-1.7 fake", MediaType.APPLICATION_PDF));
        byte[] pdf = client.htmlToPdf("<html><body>नमस्ते</body></html>", DocumentTemplate.Paper.A5);
        assertThat(new String(pdf)).startsWith("%PDF");
        server.verify();
    }

    @Test void refusesAnythingThatIsNotAPdf() {
        RestClient.Builder b = RestClient.builder().baseUrl("http://gotenberg.test");
        var server = MockRestServiceServer.bindTo(b).build();
        var client = new GotenbergClient(b.build());
        server.expect(requestTo("http://gotenberg.test/forms/chromium/convert/html")).andRespond(withSuccess("<html>error</html>", MediaType.TEXT_HTML));
        assertThatThrownBy(() -> client.htmlToPdf("<html></html>", DocumentTemplate.Paper.A4)).isInstanceOf(IllegalStateException.class);
    }
}
