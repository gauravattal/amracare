package in.amracare.identity;

import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * GET /api/patient/me: who is signed in to the patient app and whose records they can open.
 * profiles is what the app's profile picker shows. Today it holds only the account holder (self = true);
 * family members sharing the phone (spouse, children, parents) are added by the patient module later.
 */
public record PatientMeResponse(@NotNull String userId, @NotNull String phone, String name, @NotNull List<Profile> profiles) {
    /** One person whose records the signed-in patient may open. */
    public record Profile(@NotNull String id, String name, @NotNull Boolean self) {}

    static PatientMeResponse of(PatientUser u) {
        return new PatientMeResponse(u.userId(), u.phone(), u.name(), List.of(new Profile(u.userId(), u.name(), true)));
    }
}
