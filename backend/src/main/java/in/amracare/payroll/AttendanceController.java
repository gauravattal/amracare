package in.amracare.payroll;

import in.amracare.api.Idempotent;
import in.amracare.identity.*;
import in.amracare.payroll.AttendanceDtos.*;
import in.amracare.shared.UserError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** DEV-078 attendance from the phone. Attendance checks the permissions (ROSTER_VIEW for one's own punches; ROSTER_MANAGE for supervisors). */
@RestController
@Tag(name = "attendance", description = "Checking in and out with location and selfie; supervisors confirm missing check-outs")
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
class AttendanceController {
    private final Attendance attendance;
    private final CurrentUserProvider users;
    private final WorkingBranch branch;

    AttendanceController(Attendance attendance, CurrentUserProvider users, WorkingBranch branch) { this.attendance = attendance; this.users = users; this.branch = branch; }

    private CurrentUser user() { return users.current().orElseThrow(() -> new TokenClaims.InvalidToken("no signed-in user")); }

    @GetMapping("/api/attendance/settings")
    @Operation(operationId = "getAttendanceSetting", summary = "The branch's place, radius and whether a selfie is needed")
    Setting setting() { CurrentUser u = user(); return attendance.setting(u, branch.current(u)); }

    @PutMapping(value = "/api/attendance/settings", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "saveAttendanceSetting", summary = "Set the branch's place, radius, accuracy and selfie rule (ROSTER_MANAGE)")
    Setting save(@Valid @RequestBody SaveSetting in) { CurrentUser u = user(); return attendance.saveSetting(u, branch.current(u), in); }

    @GetMapping("/api/attendance/me")
    @Operation(operationId = "getMyAttendance", summary = "Whether I am checked in, and my last 14 days")
    Mine mine() { CurrentUser u = user(); return attendance.mine(u, branch.current(u)); }

    @PostMapping(value = "/api/attendance/punch", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(operationId = "punchAttendance", summary = "Check in or out with the phone's location and a selfie (JPEG, at most 1 MB); the same uploadId saves once")
    Mine punch(@RequestParam String kind, @RequestParam BigDecimal latitude, @RequestParam BigDecimal longitude, @RequestParam int accuracyM,
               @RequestParam String uploadId, @RequestPart(value = "selfie", required = false) MultipartFile selfie) throws IOException {
        if (latitude.abs().compareTo(BigDecimal.valueOf(90)) > 0 || longitude.abs().compareTo(BigDecimal.valueOf(180)) > 0 || accuracyM < 0)
            throw new UserError("bad-location", "The phone's location could not be read.");
        if (selfie != null && selfie.getSize() > Attendance.MAX_SELFIE) throw new UserError("selfie-size", "The selfie must be at most 1 MB.");
        CurrentUser u = user();
        return attendance.punch(u, branch.current(u), kind, latitude.setScale(6, java.math.RoundingMode.HALF_UP), longitude.setScale(6, java.math.RoundingMode.HALF_UP),
            accuracyM, uploadId, selfie == null || selfie.isEmpty() ? null : selfie.getBytes());
    }

    @GetMapping("/api/attendance")
    @Operation(operationId = "listAttendance", summary = "A day's attendance at the branch (ROSTER_MANAGE)")
    List<Day> day(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day) { CurrentUser u = user(); return attendance.forDay(u, branch.current(u), day); }

    @GetMapping("/api/attendance/flagged")
    @Operation(operationId = "listFlaggedAttendance", summary = "EC-52: check-ins left open past the next morning, waiting for a supervisor")
    List<Day> flagged() { CurrentUser u = user(); return attendance.flagged(u, branch.current(u)); }

    @PostMapping(value = "/api/attendance/{id}/confirm", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Idempotent
    @Operation(operationId = "confirmAttendance", summary = "EC-52: confirm when a flagged day ended (not one's own)")
    Day confirm(@PathVariable UUID id, @Valid @RequestBody Confirm in) { CurrentUser u = user(); return attendance.confirm(u, branch.current(u), id, in); }

    @GetMapping(value = "/api/attendance/punches/{id}/selfie", produces = MediaType.IMAGE_JPEG_VALUE)
    @Operation(operationId = "getAttendanceSelfie", summary = "A punch's selfie (ROSTER_MANAGE; audited; erased after 90 days)")
    ResponseEntity<byte[]> selfie(@PathVariable UUID id) {
        CurrentUser u = user();
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).header("Cache-Control", "no-store").body(attendance.selfie(u, branch.current(u), id).bytes());
    }
}
