package in.amracare.documents;

import in.amracare.shared.Lang;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.web.client.RestClient;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.*;

import static org.assertj.core.api.Assertions.*;

/**
 * DEV-012 done-when: the Marathi prescription PDF matches the approved sample image.
 *
 * Renders the sample through a real Gotenberg (AMRACARE_TEST_GOTENBERG_URL, or a gotenberg/gotenberg:8 container),
 * draws page 1 at 100 dpi and compares it with src/test/resources/documents/approved/prescription-v1-mr.png.
 * Every run writes the new picture and PDF to build/approval/ (CI keeps them as the "document-samples" artifact).
 * To approve a new look: check build/approval/prescription-v1-mr.png by eye, copy it over the approved file, commit.
 */
@EnabledIf("available")
class PrescriptionPdfIT {
    static final String GOTENBERG = System.getenv("AMRACARE_TEST_GOTENBERG_URL");
    static final Path APPROVED = Path.of("src/test/resources/documents/approved/prescription-v1-mr.png");
    static final Path OUT = Path.of("build/approval");
    static GenericContainer<?> container;
    static Documents documents;

    static boolean available() {
        if (GOTENBERG != null && !GOTENBERG.isBlank()) return true;
        try { return DockerClientFactory.instance().isDockerAvailable(); } catch (Throwable t) { return false; }
    }

    @BeforeAll static void start() {
        String url = GOTENBERG;
        if (url == null || url.isBlank()) {
            container = new GenericContainer<>("gotenberg/gotenberg:8").withExposedPorts(3000)
                .waitingFor(Wait.forHttp("/health").forStatusCode(200));
            container.start();
            url = "http://" + container.getHost() + ":" + container.getMappedPort(3000);
        }
        documents = new Documents(new HtmlRenderer(), new GotenbergClient(RestClient.builder(), url, 60));
    }

    @Test void marathiPrescriptionMatchesTheApprovedSample() throws Exception {
        RenderedDocument doc = documents.prescription(SamplePrescription.marathi(), Lang.MR);
        assertThat(doc.version()).isEqualTo(1);
        matchesApproved(doc, "prescription-v1-mr");
    }

    /** DEV-032: layout version 2 (dose, how often, overrides, care and signing times, revision). */
    @Test void marathiVersion2MatchesTheApprovedSample() throws Exception {
        RenderedDocument doc = documents.prescription(SamplePrescription.marathiV2(), Lang.MR);
        assertThat(doc.version()).isEqualTo(2);
        matchesApproved(doc, "prescription-v2-mr");
    }

    @Test void englishAndHindiAlsoFitOnOnePage() throws Exception {
        for (Lang l : new Lang[]{Lang.EN, Lang.HI}) {
            for (RenderedDocument doc : java.util.List.of(documents.prescription(SamplePrescription.marathi(), l),
                    documents.prescription(SamplePrescription.marathiV2(), l))) {
                try (var pdf = Loader.loadPDF(doc.pdf())) { assertThat(pdf.getNumberOfPages()).as(l.code() + " v" + doc.version()).isEqualTo(1); }
                Files.createDirectories(OUT);
                Files.write(OUT.resolve("prescription-v" + doc.version() + "-" + l.code() + ".pdf"), doc.pdf());
            }
        }
    }

    void matchesApproved(RenderedDocument doc, String name) throws Exception {
        assertThat(doc.template()).isEqualTo("prescription");
        assertThat(doc.language()).isEqualTo("mr");
        assertThat(doc.sha256()).hasSize(64);
        BufferedImage page;
        try (var pdf = Loader.loadPDF(doc.pdf())) {
            assertThat(pdf.getNumberOfPages()).as("one A5 page").isEqualTo(1);
            var box = pdf.getPage(0).getMediaBox();
            assertThat(box.getWidth()).isCloseTo(419.8f, within(2f));      // A5 in points
            assertThat(box.getHeight()).isCloseTo(595.4f, within(2f));
            page = new PDFRenderer(pdf).renderImageWithDPI(0, 100, ImageType.RGB);
        }
        Files.createDirectories(OUT);
        Files.write(OUT.resolve(name + ".pdf"), doc.pdf());
        ImageIO.write(page, "png", OUT.resolve(name + ".png").toFile());
        Path approvedFile = APPROVED.resolveSibling(name + ".png");
        assertThat(approvedFile).as("No approved sample yet: check build/approval/" + name + ".png and copy it to " + approvedFile).exists();
        BufferedImage approved = ImageIO.read(approvedFile.toFile());
        assertThat(page.getWidth()).isEqualTo(approved.getWidth());
        assertThat(page.getHeight()).isEqualTo(approved.getHeight());
        long differ = 0, total = (long) page.getWidth() * page.getHeight();
        for (int y = 0; y < page.getHeight(); y++)
            for (int x = 0; x < page.getWidth(); x++)
                if (channelGap(page.getRGB(x, y), approved.getRGB(x, y)) > 48) differ++;
        double share = differ * 100.0 / total;
        assertThat(share).as("percent of pixels that differ from the approved sample (see build/approval/)").isLessThan(0.5);
    }

    static int channelGap(int a, int b) {
        int dr = Math.abs(((a >> 16) & 255) - ((b >> 16) & 255));
        int dg = Math.abs(((a >> 8) & 255) - ((b >> 8) & 255));
        int db = Math.abs((a & 255) - (b & 255));
        return Math.max(dr, Math.max(dg, db));
    }
}
