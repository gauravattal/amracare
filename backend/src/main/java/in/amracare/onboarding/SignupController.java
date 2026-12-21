package in.amracare.onboarding;

import in.amracare.onboarding.OnboardingDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** DEV-020: public signup of a new clinic (no sign-in; handbook 9ag). */
@RestController
@Tag(name = "signup", description = "A new clinic sets itself up: no sign-in; the owner's mobile is confirmed by a code")
@RequestMapping(value = "/api/signup", produces = MediaType.APPLICATION_JSON_VALUE)
class SignupController {
    private final Signup signup;

    SignupController(Signup signup) { this.signup = signup; }

    @PostMapping(value = "/start", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "startSignup", summary = "Start: the hospital is saved for 15 minutes and a code goes to the owner's mobile")
    SignupStarted start(@Valid @RequestBody StartSignup in) { return signup.start(in); }

    @PostMapping(value = "/{id}/finish", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "finishSignup", summary = "Finish with the code and the owner's password: the hospital, first branch and owner's login are made")
    SignupFinished finish(@PathVariable UUID id, @Valid @RequestBody FinishSignup in) { return signup.finish(id, in); }
}
