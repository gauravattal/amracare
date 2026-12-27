package in.amracare.documents;

/**
 * Every printable template and its current version. A template file is never changed once documents have been
 * printed from it: a new layout is a new file (v2.html) and a new version here, so any old document can be printed
 * again exactly as the patient first received it (RenderedDocument records the version used).
 *
 * Files: resources/documents/templates/{name}/v{version}.html, labels in resources/documents/labels/{name}_{lang}.properties
 */
public enum DocumentTemplate {
    PRESCRIPTION("prescription", 2, Paper.A5),   // v1: PrescriptionData (DEV-012); v2: RxSheet (DEV-032)
    DISCHARGE("discharge", 1, Paper.A4),         // DEV-059: v1: DischargeSheet, one file for every discharge document kind
    LAB_REPORT("lab-report", 1, Paper.A4);       // DEV-096: v1: LabReportSheet, a result sent by a lab analyser

    public final String templateName;
    public final int currentVersion;
    public final Paper paper;

    DocumentTemplate(String name, int version, Paper paper) { this.templateName = name; this.currentVersion = version; this.paper = paper; }

    /** Paper sizes in inches (Gotenberg's unit). Margins are set in the template's CSS @page rule. */
    public enum Paper {
        A4(8.27, 11.69), A5(5.83, 8.27);
        public final double width, height;
        Paper(double w, double h) { width = w; height = h; }
    }
}
