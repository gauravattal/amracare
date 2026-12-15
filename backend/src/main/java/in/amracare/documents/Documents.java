package in.amracare.documents;

import in.amracare.shared.Lang;
import org.springframework.stereotype.Service;

import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * The module's API: makes printable PDFs. It does not store them or check permissions; the calling module does both
 * (and audits who printed what). Rendering is CPU work in Gotenberg; call it outside database transactions.
 *
 *   RenderedDocument rx = documents.prescription(data, Lang.MR);
 */
@Service
public class Documents {
    private final HtmlRenderer html;
    private final GotenbergClient gotenberg;

    Documents(HtmlRenderer html, GotenbergClient gotenberg) { this.html = html; this.gotenberg = gotenberg; }

    /** The prescription in the patient's language, current template version. */
    public RenderedDocument prescription(PrescriptionData data, Lang lang) {
        return render(DocumentTemplate.PRESCRIPTION, DocumentTemplate.PRESCRIPTION.currentVersion, lang, data);
    }

    /** Re-prints with a given template version, e.g. the one recorded when the document was first made. */
    public RenderedDocument render(DocumentTemplate template, int version, Lang lang, Object data) {
        if (version < 1 || version > template.currentVersion) throw new IllegalArgumentException("no version " + version + " of " + template);
        byte[] pdf = gotenberg.htmlToPdf(html.render(template, version, lang, data), template.paper);
        return new RenderedDocument(pdf, template.templateName, version, lang.code(), sha256(pdf));
    }

    /** The HTML only, for on-screen previews in the apps. */
    public String previewHtml(DocumentTemplate template, Lang lang, Object data) {
        return html.render(template, template.currentVersion, lang, data);
    }

    static String sha256(byte[] b) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b)); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
