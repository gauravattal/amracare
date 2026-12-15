package in.amracare.api;

import in.amracare.identity.*;
import in.amracare.shared.UserError;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;

import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Each kind of failure leaves the API with the right status and an RFC 9457 body carrying code and requestId. */
class ProblemHandlerTest {
    record Form(@NotBlank(message = "Enter the patient's name") String name) {}

    @RestController
    static class Probe {
        @GetMapping("/denied") String denied() {
            var u = new CurrentUser("u", UUID.randomUUID(), Set.of(UUID.randomUUID()), Set.of(Role.NURSE));
            Access.require(u, Permission.PRESCRIPTION_WRITE, UUID.randomUUID());
            return "never";
        }
        @GetMapping("/token") String token() { return TokenClaims.toUser(java.util.Map.of("sub", "x")).userId(); }
        @GetMapping("/rule") String rule() { throw new UserError("series-not-set-up", "The bill number series is not set up for this branch."); }
        @GetMapping("/boom") String boom() { throw new IllegalStateException("SELECT * FROM secret"); }
        @PostMapping("/form") String form(@Valid @RequestBody Form f) { return f.name(); }
        @GetMapping("/ok") String ok() { return "ok"; }
    }

    MockMvc mvc;

    @BeforeEach void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new Probe())
            .setControllerAdvice(new ProblemHandler())
            .addFilters(new RequestIdFilter())
            .build();
    }

    @Test void deniedIs403WithPermission() throws Exception {
        mvc.perform(get("/denied")).andExpect(status().isForbidden())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.type").value("https://amracare.in/problems/forbidden"))
            .andExpect(jsonPath("$.code").value("forbidden"))
            .andExpect(jsonPath("$.permission").value("PRESCRIPTION_WRITE"))
            .andExpect(jsonPath("$.requestId").isNotEmpty());
    }

    @Test void badTokenIs401() throws Exception {
        mvc.perform(get("/token")).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("sign-in-again"));
    }

    @Test void businessRuleIs422WithItsCodeAndMessage() throws Exception {
        mvc.perform(get("/rule")).andExpect(status().isUnprocessableContent())
            .andExpect(jsonPath("$.code").value("series-not-set-up"))
            .andExpect(jsonPath("$.detail").value("The bill number series is not set up for this branch."));
    }

    @Test void unexpectedIs500WithoutInternals() throws Exception {
        mvc.perform(get("/boom")).andExpect(status().isInternalServerError())
            .andExpect(jsonPath("$.code").value("server-error"))
            .andExpect(content().string(not(containsString("SELECT"))));
    }

    @Test void invalidFormIs400WithFieldMessages() throws Exception {
        mvc.perform(post("/form").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\" \"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("invalid-input"))
            .andExpect(jsonPath("$.fields.name").value("Enter the patient's name"));
    }

    @Test void unknownPathIs404InTheSameFormat() throws Exception {
        mvc.perform(get("/nowhere")).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("http-404"));
    }

    @Test void requestIdIsKeptIfSafeAndReplacedIfNot() throws Exception {
        mvc.perform(get("/ok").header("X-Request-Id", "abc-123")).andExpect(header().string("X-Request-Id", "abc-123"));
        mvc.perform(get("/ok").header("X-Request-Id", "bad id\r\nInjected: 1"))
            .andExpect(header().string("X-Request-Id", matchesPattern("[0-9a-f-]{36}")));
        mvc.perform(get("/rule").header("X-Request-Id", "trace-7")).andExpect(jsonPath("$.requestId").value("trace-7"));
    }
}
