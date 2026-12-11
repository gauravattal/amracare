package in.amracare;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.modulith.Modulithic;

/** One deployable: a modular monolith. Each sub-package of in.amracare is a Spring Modulith module. */
@Modulithic(sharedModules = "shared")
@SpringBootApplication
public class AmraCareApplication {
    public static void main(String[] args) {
        SpringApplication.run(AmraCareApplication.class, args);
    }
}
