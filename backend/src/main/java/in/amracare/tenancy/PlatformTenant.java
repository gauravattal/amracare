package in.amracare.tenancy;

import java.util.UUID;

/** AmraCare's own tenant (V7): owner of anything that belongs to no hospital, e.g. patient login codes. */
public final class PlatformTenant {
    public static final UUID ID = UUID.fromString("00000000-0000-7000-8000-000000000001");
    private PlatformTenant() {}
}
