package org.clueapi.resource;

import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import org.clueapi.db.Database;
import org.clueapi.model.BatchResult;
import org.clueapi.model.BubblePointDto;
import org.clueapi.model.StatEntry;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class StatsResource {

  private static final int MAX_BATCH = 500;

  private final Database db;

  public StatsResource(Database db) {
    this.db = db;
  }

  /**
   * When the clue is known, its current topic wins over the one sent: the phone's
   * clue pack may be older than the last topic re-sort.
   */
  private static final String INSERT = """
      INSERT INTO user_stats
        (canonical_topic, passed, clue_id, jeopardy_category, response_ms, source, client_uuid, recorded_at)
      VALUES (
        COALESCE((SELECT cm.canonical_topic
                  FROM clues_java c
                  JOIN category_mappings cm ON c.category = cm.jeopardy_category
                  WHERE c.id = ?), ?),
        ?, ?, ?, ?, ?, ?, ?)
      ON CONFLICT DO NOTHING
      """;

  public void record(Context ctx) throws Exception {
    StatEntry entry = ctx.bodyAsClass(StatEntry.class);
    requireValid(entry);
    save(List.of(entry));
    ctx.status(201);
  }

  /** All or nothing. Sending the same results again is safe: they're accepted but stored once. */
  public void recordBatch(Context ctx) throws Exception {
    StatEntry[] entries = ctx.bodyAsClass(StatEntry[].class);
    if (entries.length > MAX_BATCH) {
      throw new BadRequestResponse("At most " + MAX_BATCH + " results per batch");
    }
    for (StatEntry entry : entries) {
      requireValid(entry);
      if (entry.clientUuid() == null) {
        throw new BadRequestResponse("clientUuid is required in a batch");
      }
    }
    save(List.of(entries));
    ctx.json(new BatchResult(Arrays.stream(entries).map(StatEntry::clientUuid).distinct().toList()));
  }

  private static void requireValid(StatEntry entry) {
    if (entry == null || entry.canonicalTopic() == null || entry.canonicalTopic().isBlank()
        || entry.passed() == null) {
      throw new BadRequestResponse("canonicalTopic and passed are required");
    }
  }

  private void save(List<StatEntry> entries) throws SQLException {
    try (Connection conn = db.getConnection()) {
      conn.setAutoCommit(false);
      try (PreparedStatement ps = conn.prepareStatement(INSERT)) {
        for (StatEntry e : entries) {
          long recordedAt = e.recordedAt() != null ? e.recordedAt() : System.currentTimeMillis();
          ps.setString(1, e.clueId());
          ps.setString(2, e.canonicalTopic());
          ps.setBoolean(3, e.passed());
          ps.setString(4, e.clueId());
          ps.setString(5, e.jeopardyCategory());
          ps.setObject(6, e.responseMs(), Types.INTEGER);
          ps.setString(7, e.source() != null ? e.source() : "web");
          ps.setObject(8, e.clientUuid());
          ps.setTimestamp(9, new Timestamp(recordedAt));
          ps.addBatch();
        }
        ps.executeBatch();
        conn.commit();
      } catch (SQLException e) {
        conn.rollback();
        throw e;
      }
    }
  }

  public void getBubble(Context ctx) throws Exception {
    String sql = """
        SELECT
          t.canonical_topic,
          t.clue_count,
          t.mean_value,
          COALESCE(s.attempt_count, 0) AS attempt_count,
          s.accuracy
        FROM (
          SELECT
            cm.canonical_topic,
            COUNT(*) AS clue_count,
            AVG(
              CASE
                WHEN c.clue_value LIKE '$%'
                THEN CAST(REPLACE(REPLACE(c.clue_value, '$', ''), ',', '') AS INTEGER)
                ELSE NULL
              END
            ) AS mean_value
          FROM category_mappings cm
          JOIN clues_java c ON c.category = cm.jeopardy_category
          GROUP BY cm.canonical_topic
        ) t
        LEFT JOIN (
          SELECT canonical_topic,
                 COUNT(*) AS attempt_count,
                 AVG(CASE WHEN passed THEN 1.0 ELSE 0.0 END) AS accuracy
          FROM user_stats
          GROUP BY canonical_topic
        ) s ON s.canonical_topic = t.canonical_topic
        ORDER BY t.canonical_topic
        """;

    List<BubblePointDto> points = new ArrayList<>();
    try (Connection conn = db.getConnection();
         PreparedStatement ps = conn.prepareStatement(sql);
         ResultSet rs = ps.executeQuery()) {
      while (rs.next()) {
        long attempts = rs.getLong("attempt_count");
        Double accuracy = attempts > 0 ? rs.getDouble("accuracy") : null;
        points.add(new BubblePointDto(
            rs.getString("canonical_topic"),
            rs.getLong("clue_count"),
            rs.getDouble("mean_value"),
            attempts,
            accuracy
        ));
      }
    }
    ctx.json(points);
  }
}
