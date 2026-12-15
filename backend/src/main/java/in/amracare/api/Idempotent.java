package in.amracare.api;

import java.lang.annotation.*;

/**
 * Marks a controller method that must be called with an Idempotency-Key header, typically anything that
 * creates money or clinical records (a bill, a payment, a prescription). Without the header the call is
 * refused with 400 "idempotency-key-required". The replay itself is done by IdempotencyFilter for every
 * saving request that carries the header, marked or not.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Idempotent {}
