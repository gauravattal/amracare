package in.amracare;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

/** DEV-004: fails the build when one module reaches into another's internals. */
class ModuleStructureTest {
    @Test void modulesRespectTheirBoundaries() {
        ApplicationModules.of(AmraCareApplication.class).verify();
    }
}
