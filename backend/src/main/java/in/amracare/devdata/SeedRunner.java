package in.amracare.devdata;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

/**
 * The "one command" (DEV-017): start the app with amracare.seed.run=true and it seeds, then exits.
 *   local:  ./gradlew bootRun --args='--amracare.seed.run=true --server.port=0'
 *   CI env: infra/ci-env/run.sh seed
 */
@Component
@ConditionalOnProperty(name = {"amracare.seed.enabled", "amracare.seed.run"}, havingValue = "true")
class SeedRunner implements ApplicationRunner {
    private final Seeder seeder;
    private final ConfigurableApplicationContext ctx;

    SeedRunner(Seeder seeder, ConfigurableApplicationContext ctx) { this.seeder = seeder; this.ctx = ctx; }

    @Override
    public void run(ApplicationArguments args) {
        int code = 0;
        try {
            seeder.seed();
        } catch (RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(SeedRunner.class).error("seed failed", e);
            code = 1;
        }
        int exit = code;
        System.exit(SpringApplication.exit(ctx, () -> exit));
    }
}
