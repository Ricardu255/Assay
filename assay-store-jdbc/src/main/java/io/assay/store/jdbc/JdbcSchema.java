package io.assay.store.jdbc;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;

/** Creates the JDBC schema used by {@link JdbcResultStore} (H2/MySQL/PostgreSQL compatible). */
final class JdbcSchema {

    private JdbcSchema() {
    }

    static void create(JdbcConnectionFactory connections) {
        try (Connection connection = connections.open(); Statement statement = connection.createStatement()) {
            statement.execute("""
                    create table if not exists assay_run (
                      run_id varchar(128) primary key,
                      adapter varchar(256) not null,
                      suite varchar(128) not null,
                      source varchar(32) not null,
                      status varchar(32) not null,
                      started_at timestamp not null,
                      finished_at timestamp,
                      metadata_json text not null
                    )
                    """);
            statement.execute("""
                    create table if not exists assay_case (
                      run_id varchar(128) not null,
                      case_id varchar(256) not null,
                      payload_json text not null,
                      hard_pass boolean not null,
                      soft_warning_count int not null,
                      updated_at timestamp not null,
                      primary key (run_id, case_id)
                    )
                    """);
            statement.execute("""
                    create table if not exists assay_case_manifest (
                      run_id varchar(128) not null,
                      case_id varchar(256) not null,
                      content_sha256 varchar(64) not null,
                      primary key (run_id, case_id)
                    )
                    """);
            statement.execute("""
                    create table if not exists assay_review (
                      id varchar(64) primary key,
                      run_id varchar(128) not null,
                      case_id varchar(256) not null,
                      decision varchar(64) not null,
                      final_conclusion text not null,
                      reviewed_at timestamp not null
                    )
                    """);
            statement.execute("""
                    create table if not exists assay_evolution (
                      experiment_id varchar(128) primary key,
                      candidate_id varchar(256) not null,
                      decision varchar(32) not null,
                      result_json text not null,
                      created_at timestamp not null
                    )
                    """);
            statement.execute("""
                    create table if not exists assay_lock (
                      run_id varchar(128) primary key,
                      acquired_at timestamp not null,
                      holder_id varchar(64) not null
                    )
                    """);
            // Lock rows written before holder-based takeover predate holder_id; add it without a reset.
            // Metadata checks keep the DDL valid on H2, PostgreSQL and MySQL (which rejects
            // ADD COLUMN IF NOT EXISTS).
            ensureColumn(connection, statement, "assay_lock", "holder_id", "varchar(64)");
        } catch (SQLException error) {
            throw new IllegalStateException("cannot initialize JDBC store schema", error);
        }
    }

    /** Only pass table and column names from the schema definitions. */
    static void ensureColumn(
            Connection connection, Statement statement, String table, String column, String definition)
            throws SQLException {
        if (!hasColumn(connection, table, column)) {
            statement.execute("alter table " + table + " add column " + column + " " + definition);
        }
    }

    private static boolean hasColumn(Connection connection, String table, String column) throws SQLException {
        try (Statement probe = connection.createStatement();
                ResultSet rows = probe.executeQuery("select * from " + table + " where 1 = 0")) {
            ResultSetMetaData meta = rows.getMetaData();
            for (int index = 1; index <= meta.getColumnCount(); index++) {
                if (column.equalsIgnoreCase(meta.getColumnName(index))) {
                    return true;
                }
            }
            return false;
        }
    }
}
