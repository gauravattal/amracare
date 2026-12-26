package in.amracare.reporting;

import in.amracare.support.DatabaseIT;
import in.amracare.support.TestClock;
import in.amracare.support.TestData;
import in.amracare.support.TestTokens;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DEV-062 (handbook 9au): the dashboard reads through ReportsDatabase. With a replica URL it reads there (here the
 * test database stands in for db-2); when the replica cannot be reached it answers from the primary all the same.
 */
class ReportsReplicaIT {
    static int get(int port) throws Exception {
        var r = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/dashboard"))
            .header("Authorization", "Bearer omkar.owner").header("X-Facility-Id", TestData.FACILITY_A.toString()).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(r.body()).contains("totals");
        return r.statusCode();
    }

    @Nested
    @EnabledIf("in.amracare.support.DatabaseIT#available")
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    @Import({TestTokens.class, TestClock.class})
    class WithAReplica extends DatabaseIT {
        @DynamicPropertySource static void replica(DynamicPropertyRegistry r) { r.add("amracare.reports.db-url", DatabaseIT::jdbcUrl); }
        @LocalServerPort int port;
        @Autowired ReportsDatabase reports;

        @Test void theDashboardReadsFromTheReplica() throws Exception {
            TestData.ensureSeeded();
            assertThat(reports.hasReplica()).isTrue();
            assertThat(get(port)).isEqualTo(200);
            assertThat(reports.lastSource()).isEqualTo(ReportsDatabase.Source.REPLICA);
        }
    }

    @Nested
    @EnabledIf("in.amracare.support.DatabaseIT#available")
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    @Import({TestTokens.class, TestClock.class})
    class WhenTheReplicaIsDown extends DatabaseIT {
        @DynamicPropertySource static void replica(DynamicPropertyRegistry r) { r.add("amracare.reports.db-url", () -> "jdbc:postgresql://127.0.0.1:1/amracare"); }
        @LocalServerPort int port;
        @Autowired ReportsDatabase reports;

        @Test void theDashboardStillAnswersFromThePrimary() throws Exception {
            TestData.ensureSeeded();
            assertThat(get(port)).isEqualTo(200);
            assertThat(reports.lastSource()).isEqualTo(ReportsDatabase.Source.PRIMARY);
            assertThat(get(port)).isEqualTo(200);   // resting: straight to the primary, no 3-second wait
            assertThat(reports.lastSource()).isEqualTo(ReportsDatabase.Source.PRIMARY);
        }
    }

    @Nested
    @EnabledIf("in.amracare.support.DatabaseIT#available")
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    @Import({TestTokens.class, TestClock.class})
    class WithoutAReplica extends DatabaseIT {
        @LocalServerPort int port;
        @Autowired ReportsDatabase reports;

        @Test void theDashboardReadsThePrimary() throws Exception {
            TestData.ensureSeeded();
            assertThat(reports.hasReplica()).isFalse();
            assertThat(get(port)).isEqualTo(200);
            assertThat(reports.lastSource()).isEqualTo(ReportsDatabase.Source.PRIMARY);
        }
    }
}
