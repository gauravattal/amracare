package in.amracare.shared;

import java.util.Optional;

/**
 * An Indian mobile number in E.164 form, e.g. "+919822041112".
 * Accepts what staff type: "98220 41112", "098220-41112", "+91 98220 41112", "919822041112".
 * A valid number has 10 digits starting with 6, 7, 8 or 9 after the country code. Some landlines typed with their
 * STD code look the same (0721 2662233 reads as 7212662233), so the number is confirmed by OTP before it is trusted.
 */
public record IndianMobile(String e164) {
    public IndianMobile {
        if (e164 == null || !e164.matches("\\+91[6-9]\\d{9}")) throw new IllegalArgumentException("not an Indian mobile in E.164: " + e164);
    }

    public static Optional<IndianMobile> parse(String typed) {
        if (typed == null) return Optional.empty();
        String d = typed.replaceAll("[\\s().-]", "");
        if (d.startsWith("+91")) d = d.substring(3);
        else if (d.length() == 12 && d.startsWith("91")) d = d.substring(2);
        else if (d.length() == 11 && d.startsWith("0")) d = d.substring(1);
        return d.matches("[6-9]\\d{9}") ? Optional.of(new IndianMobile("+91" + d)) : Optional.empty();
    }

    /** Digits without "+", as WhatsApp and most SMS providers want them: "919822041112". */
    public String digits() { return e164.substring(1); }

    /** For logs and screens: "+91 98xxxxx112". Never log the full number. */
    public String masked() { return "+91 " + e164.substring(3, 5) + "xxxxx" + e164.substring(10); }

    @Override public String toString() { return masked(); }
}
