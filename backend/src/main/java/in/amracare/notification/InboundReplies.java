package in.amracare.notification;

import in.amracare.shared.IndianMobile;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Set;

/**
 * Handles a patient's reply on a channel. STOP words opt the number out of SERVICE and MARKETING messages on that
 * channel; START words opt it back in. Anything else is ignored (no chat inbox yet).
 * Words: English, Marathi and Hindi, as a patient would type them.
 */
@Component
class InboundReplies {
    static final Set<String> STOP = Set.of("stop", "unsubscribe", "stop all", "बंद", "थांबवा", "थांबा", "रोकें", "रोको", "बंद करें", "बंद करा");
    static final Set<String> START = Set.of("start", "subscribe", "सुरू", "सुरू करा", "शुरू", "शुरू करें");

    private final OptOuts optOuts;
    InboundReplies(OptOuts optOuts) { this.optOuts = optOuts; }

    /** Returns what happened: "opted-out", "opted-in" or "ignored". */
    String handle(IndianMobile from, Channel channel, String text) {
        String t = text == null ? "" : text.strip().toLowerCase(Locale.ROOT).replaceAll("[.!।]+$", "");
        if (STOP.contains(t)) { optOuts.optOut(from, channel, "reply-stop"); return "opted-out"; }
        if (START.contains(t)) { optOuts.optIn(from, channel); return "opted-in"; }
        return "ignored";
    }
}
