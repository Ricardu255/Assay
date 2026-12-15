package io.assay.store.jdbc;

import io.assay.store.Results;
import io.assay.support.Names;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Human review persistence for {@link JdbcResultStore}. */
final class JdbcReviewRepository {

    private final JdbcConnectionFactory connections;
    private final JdbcCaseRepository cases;

    JdbcReviewRepository(JdbcConnectionFactory connections, JdbcCaseRepository cases) {
        this.connections = connections;
        this.cases = cases;
    }

    void saveReview(String runId, String caseId, String decision, String finalConclusion) {
        String safe = Names.safeName(runId, "run_id");
        if (!cases.hasCase(safe, caseId)) {
            throw new IllegalArgumentException("cannot review missing result: " + runId + "/" + caseId);
        }
        try (Connection connection = connections.open();
                PreparedStatement insert = connection.prepareStatement(
                        "insert into assay_review(id, run_id, case_id, decision, final_conclusion, reviewed_at) "
                                + "values (?, ?, ?, ?, ?, ?)")) {
            insert.setString(1, UUID.randomUUID().toString());
            insert.setString(2, safe);
            insert.setString(3, caseId);
            insert.setString(4, decision);
            insert.setString(5, finalConclusion);
            insert.setTimestamp(6, Timestamp.from(Instant.now()));
            insert.executeUpdate();
        } catch (SQLException error) {
            throw new IllegalStateException("cannot save review for " + runId + "/" + caseId, error);
        }
    }

    List<Map<String, Object>> listReviewedResults(String decision) {
        List<Map<String, Object>> reviews = new ArrayList<>();
        try (Connection connection = connections.open();
                PreparedStatement select = connection.prepareStatement(
                        "select run_id, case_id, decision, final_conclusion, reviewed_at from assay_review "
                                + "order by reviewed_at, case_id")) {
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) {
                    Map<String, Object> review = new LinkedHashMap<>();
                    review.put("run_id", rows.getString(1));
                    review.put("case_id", rows.getString(2));
                    review.put("decision", rows.getString(3));
                    review.put("final_conclusion", rows.getString(4));
                    review.put("reviewed_at", rows.getTimestamp(5).toInstant().toString());
                    reviews.add(review);
                }
            }
        } catch (SQLException error) {
            throw new IllegalStateException("cannot list reviews", error);
        }
        return Results.joinReviews(reviews, decision, cases::findCase);
    }
}
