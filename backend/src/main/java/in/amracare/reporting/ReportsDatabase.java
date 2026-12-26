package in.amracare.reporting;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Function;

/**
 * DEV-062 (handbook 9au): where reports read. With {@code amracare.reports.db-url} set (production with db-2), the
 * replica, through a small read-only pool of its own; without it, the primary. If the replica cannot be reached, or
 * is more than {@link #MAX_LAG} behind, the read runs on the primary and the replica is left alone for a minute:
 * reports stay available, only slower. Writes never come here (the dashboard's refresh writes on the primary).
 * Not a Spring {@code DataSource} bean, so the app's own database settings, health and Flyway see only the primary.
 */
@Component
class ReportsDatabase implements DisposableBean {
    private static final Logger log = LoggerFactory.getLogger(ReportsDatabase.class);
    static final Duration MAX_LAG = Duration.ofMinutes(5);
    static final Duration REST = Duration.ofMinutes(1);

    enum Source { REPLICA, PRIMARY }

    private final JdbcClient primary;
    private final TransactionTemplate primaryTx;
    private final HikariDataSource replicaPool;
    private final JdbcClient replica;
    private final TransactionTemplate replicaTx;
    private final Clock clock;
    private volatile Instant restUntil = Instant.MIN;
    private volatile Source last = Source.PRIMARY;

    ReportsDatabase(JdbcClient primary, PlatformTransactionManager txm, Clock clock,
                    @Value("${amracare.reports.db-url:}") String replicaUrl,
                    @Value("${spring.datasource.username:amracare_app}") String user,
                    @Value("${spring.datasource.password:}") String password) {
        this.primary = primary;
        this.primaryTx = readOnly(new TransactionTemplate(txm));
        this.clock = clock;
        if (replicaUrl == null || replicaUrl.isBlank()) {
            replicaPool = null; replica = null; replicaTx = null;
            return;
        }
        HikariConfig c = new HikariConfig();
        c.setPoolName("reports-replica");
        c.setJdbcUrl(replicaUrl);
        c.setUsername(user);
        c.setPassword(password);
        c.setMaximumPoolSize(5);
        c.setMinimumIdle(0);
        c.setReadOnly(true);
        c.setConnectionTimeout(3_000);
        c.setInitializationFailTimeout(-1);   // the app starts even when the replica is down
        replicaPool = new HikariDataSource(c);
        replica = JdbcClient.create(replicaPool);
        replicaTx = readOnly(new TransactionTemplate(new DataSourceTransactionManager(replicaPool)));
        log.info("reports read from the replica at {}", replicaUrl.replaceAll("\\?.*", ""));
    }

    private static TransactionTemplate readOnly(TransactionTemplate t) { t.setReadOnly(true); return t; }

    /** Runs a read in one read-only transaction on the replica, or on the primary (see the class comment). */
    <T> T read(Function<JdbcClient, T> work) {
        if (replica != null && clock.instant().isAfter(restUntil)) {
            try {
                T out = replicaTx.execute(s -> {
                    Duration lag = lag();
                    if (lag.compareTo(MAX_LAG) > 0) throw new Behind(lag);
                    return work.apply(replica);
                });
                last = Source.REPLICA;
                return out;
            } catch (Behind b) {
                rest("is " + b.lag.toSeconds() + " seconds behind");
            } catch (DataAccessException | TransactionException e) {
                if (!unreachable(e)) throw e;   // a mistake in the query: the same on the primary, so report it
                rest("cannot be reached (" + e.getMostSpecificCause().getMessage() + ")");
            }
        }
        T out = primaryTx.execute(s -> work.apply(primary));
        last = Source.PRIMARY;
        return out;
    }

    /** How far the replica is behind: 0 when it has replayed all it received, or when it is not a replica (promoted). */
    private Duration lag() {
        double seconds = replica.sql("""
                SELECT CASE WHEN pg_is_in_recovery() AND pg_last_wal_receive_lsn() IS DISTINCT FROM pg_last_wal_replay_lsn()
                            THEN coalesce(extract(epoch FROM now() - pg_last_xact_replay_timestamp()), 0) ELSE 0 END""")
            .query(Double.class).single();
        return Duration.ofMillis((long) (seconds * 1000));
    }

    private static boolean unreachable(Exception e) {
        for (Throwable t = e; t != null; t = t.getCause())
            if (t instanceof java.sql.SQLTransientConnectionException || t instanceof java.net.ConnectException
                || (t instanceof java.sql.SQLException s && s.getSQLState() != null && s.getSQLState().startsWith("08"))
                || t instanceof org.springframework.jdbc.CannotGetJdbcConnectionException
                || t instanceof org.springframework.transaction.CannotCreateTransactionException) return true;
        return false;
    }

    private void rest(String why) {
        restUntil = clock.instant().plus(REST);
        log.warn("reports replica {}; reading from the primary for {} seconds", why, REST.toSeconds());
    }

    /** Where the last read ran (for tests and the support screen). */
    Source lastSource() { return last; }

    boolean hasReplica() { return replica != null; }

    @Override public void destroy() { if (replicaPool != null) replicaPool.close(); }

    private static final class Behind extends RuntimeException {
        final Duration lag;
        Behind(Duration lag) { super(null, null, false, false); this.lag = lag; }
    }
}
