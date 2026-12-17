package in.amracare.patient;

import com.fasterxml.jackson.annotation.JsonInclude;
import in.amracare.identity.PatientUser;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * GET /api/patient/me: who is signed in to the patient app and whose records they can open.
 * profiles is what the app's profile picker shows (EC-01): every hospital record carrying the verified number, so
 * family members who share the phone each appear. With no record yet, it holds only the account holder (self = true).
 */
public record PatientMeResponse(@NotNull String userId, @NotNull String phone, String name, @NotNull List<Profile> profiles) {
    /** One person whose records the signed-in patient may open. hospital and number are set for hospital records. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Profile(@NotNull String id, String name, @NotNull Boolean self, String hospital, String number) {}

    static PatientMeResponse of(PatientUser u, List<PatientRecords.PhoneRecord> records) {
        List<Profile> profiles = records.isEmpty()
            ? List.of(new Profile(u.userId(), u.name(), true, null, null))
            : records.stream().map(r -> new Profile(r.id().toString(), r.fullName(), false, r.hospital(), r.number())).toList();
        return new PatientMeResponse(u.userId(), u.phone(), u.name(), profiles);
    }
}
