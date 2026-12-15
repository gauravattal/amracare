package in.amracare.documents;

/** A finished PDF, the template and version it came from, and its SHA-256 (stored with the document record). */
public record RenderedDocument(byte[] pdf, String template, int version, String language, String sha256) {}
