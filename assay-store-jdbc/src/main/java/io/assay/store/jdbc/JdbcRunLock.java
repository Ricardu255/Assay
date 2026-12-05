package io.assay.store.jdbc;

import io.assay.store.Results;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Exclusive run lock held on a dedicated JDBC connection.
 *
 * <p>The lock row carries {@code acquired_at}, refreshed by a background heartbeat, and the
 * {@code holder_id} of the owner. A process that dies stops refreshing, so {@link JdbcResultStore}
 * can tell a live holder from an orphaned row and reclaim the latter — the JDBC counterpart of an
 * OS releasing a file lock when a process exits. Heartbeat and release are scoped to the holder id,
 * so a reclaimed lock cannot be disturbed by the process it replaced.
 */
final class JdbcRunLock implements Results.RunLock {

    static final long REFRESH_SECONDS = 15;

    private static final ScheduledExecutorService REFRESHER =
            Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "assay-jdbc-lock-refresh");
                thread.setDaemon(true);
                return thread;
            });

    private final Connection connection;
    private final String runId;
    private final String holderId;
    private final ScheduledFuture<?> refresh;
    private boolean closed;

    JdbcRunLock(Connection connection, String runId, String holderId) {
        this.connection = connection;
        this.runId = runId;
        this.holderId = holderId;
        this.refresh = REFRESHER.scheduleWithFixedDelay(
                this::refreshAcquiredAt, REFRESH_SECONDS, REFRESH_SECONDS, TimeUnit.SECONDS);
    }

    private void refreshAcquiredAt() {
        try (PreparedStatement update = connection.prepareStatement(
                "update assay_lock set acquired_at = ? where run_id = ? and holder_id = ?")) {
            update.setTimestamp(1, Timestamp.from(Instant.now()));
            update.setString(2, runId);
            update.setString(3, holderId);
            update.executeUpdate();
            connection.commit();
        } catch (SQLException | RuntimeException ignored) {
            // A missed refresh only makes the lock look stale after several intervals; the next
            // beat normally recovers, and a dead connection fails the run on its own.
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        refresh.cancel(false);
        try (PreparedStatement delete = connection.prepareStatement(
                "delete from assay_lock where run_id = ? and holder_id = ?")) {
            delete.setString(1, runId);
            delete.setString(2, holderId);
            delete.executeUpdate();
            connection.commit();
        } catch (SQLException ignored) {
            // A stale lock row is preferable to masking the completion of the run.
        } finally {
            JdbcSupport.closeQuietly(connection);
        }
    }
}
