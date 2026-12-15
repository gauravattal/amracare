package in.amracare.audit;

import in.amracare.identity.CurrentUser;
import in.amracare.identity.CurrentUserProvider;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.stereotype.Component;

import java.lang.annotation.Annotation;
import java.util.UUID;

/**
 * Writes the access_log row for @ClinicalRead methods, after the method returns.
 * A failed read (exception) is not logged as an access, because nothing was shown.
 * A read with no signed-in user is refused before the method runs.
 */
@Aspect
@Component
class ClinicalReadAspect {
    private final AuditSink sink;
    private final CurrentUserProvider users;

    ClinicalReadAspect(AuditSink sink, CurrentUserProvider users) { this.sink = sink; this.users = users; }

    @Around("@annotation(read)")
    Object logRead(ProceedingJoinPoint pjp, ClinicalRead read) throws Throwable {
        CurrentUser user = users.current().orElseThrow(() -> new IllegalStateException("clinical read without a signed-in user"));
        var method = ((MethodSignature) pjp.getSignature()).getMethod();
        UUID patient = argWith(method.getParameterAnnotations(), pjp.getArgs(), ClinicalRead.PatientId.class);
        if (patient == null) throw new IllegalStateException(method + " is @ClinicalRead but has no @PatientId UUID argument");
        UUID facility = argWith(method.getParameterAnnotations(), pjp.getArgs(), ClinicalRead.FacilityId.class);

        Object result = pjp.proceed();
        sink.write(new AccessEntry(user.tenantId(), facility, user.userId(), AuditLog.roleNames(user),
                patient, read.resource(), read.purpose(), RequestIds.current()));
        return result;
    }

    private static UUID argWith(Annotation[][] params, Object[] args, Class<? extends Annotation> marker) {
        for (int i = 0; i < params.length; i++)
            for (Annotation a : params[i])
                if (marker.isInstance(a) && args[i] instanceof UUID id) return id;
        return null;
    }
}
