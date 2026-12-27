package in.amracare.analyser;

import java.util.*;

/**
 * DEV-096: reads the results out of an analyser's message. Pure.
 *
 * HL7 v2 (ORU^R01, as Mindray BC-5150/BC-6000 and most haematology analysers send it): segments split by CR; MSH-10
 * is the control id; each OBR starts a specimen whose id is OBR-3 (filler order number), else OBR-2; the OBX that
 * follow are its results: OBX-3 code^name, OBX-5 value, OBX-6 units, OBX-7 range, OBX-8 flag. Only numeric (NM) and
 * string (ST) values are kept (histograms and images are not).
 *
 * ASTM E1394 (records from E1381 frames, as Erba/Transasia XL-series biochemistry analysers send them): H, P, O, R,
 * L records; each O record starts a specimen whose id is O-3, else O-4 (first component); each R is a result:
 * R-3 universal test id (^^^code), R-4 value, R-5 units, R-6 range, R-7 flag. The field delimiter is the H record's
 * fourth character, the component delimiter the sixth.
 */
final class AnalyserMessages {
    private AnalyserMessages() {}

    record Result(String code, String name, String value, String units, String range, String flag) {}
    record Specimen(String sampleId, List<Result> results) {}
    record Parsed(String controlId, List<Specimen> specimens) {}

    static Parsed parse(String protocol, String raw) {
        return protocol.equals("HL7") ? hl7(raw) : astm(raw);
    }

    static Parsed hl7(String raw) {
        String text = raw.replace("\u000b", "").replace("\u001c", "").replace("\r\n", "\r").replace('\n', '\r');
        String control = null;
        char field = '|', comp = '^';
        List<Specimen> out = new ArrayList<>();
        String sample = null;
        List<Result> results = null;
        for (String seg : text.split("\r")) {
            if (seg.length() < 3) continue;
            String type = seg.substring(0, 3);
            if (type.equals("MSH")) {
                field = seg.charAt(3);
                comp = seg.length() > 4 ? seg.charAt(4) : '^';
                String[] f = split(seg, field);
                control = f.length > 9 ? blank(f[9]) : null;   // MSH-10: MSH-1 is the separator itself
                continue;
            }
            String[] f = split(seg, field);
            if (type.equals("OBR")) {
                if (sample != null) out.add(new Specimen(sample, results));
                sample = first(at(f, 3), comp);
                if (sample == null) sample = first(at(f, 2), comp);
                results = new ArrayList<>();
            } else if (type.equals("OBX") && results != null) {
                String vt = at(f, 2);
                if (vt != null && !vt.equals("NM") && !vt.equals("ST")) continue;
                String[] id = split(Objects.requireNonNullElse(at(f, 3), ""), comp);
                String code = id.length > 0 ? blank(id[0]) : null;
                String name = id.length > 1 && blank(id[1]) != null ? id[1].strip() : code;
                if (name != null && code != null && code.matches("\\d+-\\d")) code = name;   // a LOINC code: show the analyser's short name
                String value = at(f, 5);
                if (code == null || value == null) continue;
                results.add(new Result(code, name, value, at(f, 6), at(f, 7), flag(at(f, 8))));
            }
        }
        if (sample != null) out.add(new Specimen(sample, results));
        return new Parsed(control, out);
    }

    static Parsed astm(String raw) {
        List<String> records = new ArrayList<>();
        for (String line : raw.replace("\r\n", "\r").replace('\n', '\r').split("\r")) {
            String l = line.replaceAll("^[\\x02]?\\d?", "").replaceAll("[\\x03\\x17].*$", "");   // tolerate frame number and ETX/ETB left by a bridge
            if (!l.isBlank()) records.add(l);
        }
        char field = '|', comp = '^';
        String control = null;
        List<Specimen> out = new ArrayList<>();
        String sample = null;
        List<Result> results = null;
        for (String r : records) {
            char type = r.charAt(0);
            if (type == 'H' && r.length() > 5) {
                field = r.charAt(1);
                comp = r.charAt(3);
                String[] f = split(r, field);
                control = at(f, 2);   // H-3 message control id, when the analyser sends one
                if (control == null && f.length > 13) control = blank(f[13]);   // H-14 date and time of the message
                continue;
            }
            String[] f = split(r, field);
            if (type == 'O') {
                if (sample != null) out.add(new Specimen(sample, results));
                sample = first(at(f, 2), comp);
                if (sample == null) sample = first(at(f, 3), comp);
                results = new ArrayList<>();
            } else if (type == 'R' && results != null) {
                String[] id = split(Objects.requireNonNullElse(at(f, 2), ""), comp);
                String code = null;
                for (String c : id) if (blank(c) != null) { code = c.strip(); break; }
                String value = at(f, 3);
                if (code == null || value == null) continue;
                results.add(new Result(code, code, value, at(f, 4), at(f, 5) == null ? null : at(f, 5).replace(comp, '-').strip(), flag(at(f, 6))));
            }
        }
        if (sample != null) out.add(new Specimen(sample, results));
        return new Parsed(control, out);
    }

    /** H/L (also HH, LL, &gt;, &lt;) and A; N, empty and anything else: none. */
    static String flag(String f) {
        if (f == null) return "";
        return switch (f.strip().toUpperCase(Locale.ROOT)) {
            case "H", "HH", ">" -> "H";
            case "L", "LL", "<" -> "L";
            case "A", "AA" -> "A";
            default -> "";
        };
    }

    /** "WBC 7.12 10*3/uL; HGB 10.2 g/dL (L)" within 500 characters. */
    static String summary(List<Result> results) {
        StringBuilder b = new StringBuilder();
        for (var r : results) {
            String one = r.name() + " " + r.value() + (r.units() == null ? "" : " " + r.units()) + (r.flag().isEmpty() ? "" : " (" + r.flag() + ")");
            if (b.length() + one.length() + 2 > 497) { b.append("; …"); break; }
            if (!b.isEmpty()) b.append("; ");
            b.append(one);
        }
        return b.toString();
    }

    /** An HL7 acknowledgement for the message (MSA-1 AA accepted, AE error). */
    static String hl7Ack(String controlId, boolean ok, String text) {
        String id = controlId == null ? "" : controlId;
        return "MSH|^~\\&|AMRACARE||ANALYSER||" + java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss").format(java.time.LocalDateTime.now(java.time.ZoneId.of("Asia/Kolkata")))
            + "||ACK^R01|A" + id + "|P|2.3.1\rMSA|" + (ok ? "AA" : "AE") + "|" + id + (text == null ? "" : "|" + text.replace('|', ' ')) + "\r";
    }

    private static String[] split(String s, char sep) { return s.split(java.util.regex.Pattern.quote(String.valueOf(sep)), -1); }
    private static String at(String[] f, int i) { return i < f.length ? blank(f[i]) : null; }
    private static String first(String s, char comp) { return s == null ? null : blank(split(s, comp)[0]); }
    private static String blank(String s) { return s == null || s.isBlank() ? null : s.strip(); }
}
