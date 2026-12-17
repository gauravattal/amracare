package in.amracare.patient;

import in.amracare.support.DatabaseIT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The SQL function amracare_name_key (V8) behind duplicate checks and search: the same name in Devanagari and in
 * English letters, spelt the usual different ways, in either word order, gives the same key.
 */
@EnabledIf("in.amracare.support.DatabaseIT#available")
class PatientNameKeyIT extends DatabaseIT {
    static JdbcClient db() {
        // Flyway has run in the Spring tests of this run; run it here too in case this class runs first.
        org.flywaydb.core.Flyway.configure().dataSource(jdbcUrl(), "amracare_owner", "amracare").load().migrate();
        return JdbcClient.create(new DriverManagerDataSource(jdbcUrl(), "amracare_app", "amracare"));
    }
    static String key(String name) { return db().sql("SELECT amracare_name_key(?)").param(name).query(String.class).single(); }

    @ParameterizedTest(name = "{0} = {1}")
    @CsvSource(delimiter = '|', textBlock = """
        वानखडे                | Wankhede
        Sunita Deshmukh       | सुनीता देशमुख
        Sunita Deshmukh       | Deshmukh Sunita
        Pooja Agrawal         | पूजा अग्रवाल
        Pooja Agrawal         | Puja Aggarwal
        ज्ञानेश्वर इंगळे        | Dnyaneshwar Ingle
        Shaikh Imran          | इमरान शेख
        Rutuja Thakre         | ऋतुजा ठाकरे
        Sanjay Patil          | संजय पाटील
        Kusum Raut            | कुसुम राऊत
        Shubhangi Bhagat      | शुभांगी भगत
        Ganesh Gawande        | गणेश गावंडे
        """)
    void sameNameSameKey(String a, String b) {
        assertThat(key(a)).isEqualTo(key(b.strip()));
    }

    @Test void differentNamesStayApart() {
        assertThat(key("Sanjay Patil")).isNotEqualTo(key("Sangita Patil"));
        assertThat(key("Wankhede")).isEqualTo("vnkd");
        assertThat(key("Sunita Deshmukh")).isEqualTo("dsmk snt");
    }

    @Test void emptyAndOddInput() {
        assertThat(key("  ")).isEmpty();
        assertThat(key("R. K. Laxman-Rao")).isNotBlank();
    }
}
