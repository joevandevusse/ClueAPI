package org.clueapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.javalin.Javalin;
import io.javalin.testtools.JavalinTest;
import org.clueapi.db.Database;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;

class ClueApiTest {

  private HikariDataSource ds;
  private Javalin app;

  @BeforeEach
  void setUp() throws Exception {
    HikariConfig config = new HikariConfig();
    config.setJdbcUrl("jdbc:h2:mem:clueapi_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
    config.setUsername("sa");
    config.setPassword("");
    ds = new HikariDataSource(config);

    try (Connection conn = ds.getConnection(); Statement st = conn.createStatement()) {
      st.execute("""
          CREATE TABLE IF NOT EXISTS clues_java (
            id           VARCHAR PRIMARY KEY,
            category     VARCHAR,
            round        VARCHAR,
            category_number INT,
            clue_value   VARCHAR,
            question     TEXT,
            answer       TEXT,
            is_daily_double BOOLEAN,
            game_id      INT,
            game_date    VARCHAR,
            date_added   VARCHAR
          )
          """);
      st.execute("""
          CREATE TABLE IF NOT EXISTS category_mappings (
            jeopardy_category VARCHAR PRIMARY KEY,
            canonical_topic   VARCHAR NOT NULL
          )
          """);
      st.execute("""
          CREATE TABLE IF NOT EXISTS user_stats (
            id              SERIAL PRIMARY KEY,
            canonical_topic VARCHAR NOT NULL,
            passed          BOOLEAN NOT NULL,
            recorded_at     TIMESTAMP NOT NULL DEFAULT now(),
            clue_id           VARCHAR,
            jeopardy_category VARCHAR,
            response_ms       INT,
            source            VARCHAR NOT NULL DEFAULT 'web',
            client_uuid       UUID UNIQUE
          )
          """);

      // Seed data
      st.execute("""
          INSERT INTO category_mappings (jeopardy_category, canonical_topic)
          VALUES ('SCIENCE', 'Science & Nature'), ('HISTORY', 'World History')
          """);
      st.execute("""
          INSERT INTO clues_java
            (id, category, round, category_number, clue_value, question, answer,
             is_daily_double, game_id, game_date, date_added)
          VALUES
            ('c1', 'SCIENCE', 'Jeopardy!', 1, '$200', 'It orbits the Sun', 'Earth',
             false, 1, '2020-01-01', '2020-01-02'),
            ('c2', 'SCIENCE', 'Jeopardy!', 1, '$400', 'Smallest planet', 'Mercury',
             false, 1, '2020-01-01', '2020-01-02'),
            ('c3', 'HISTORY', 'Double Jeopardy!', 2, '$800', 'First US president', 'Washington',
             false, 2, '2020-02-01', '2020-02-02')
          """);
    }

    app = ClueApi.createApp(new Database(ds));
  }

  @AfterEach
  void tearDown() throws Exception {
    try (Connection conn = ds.getConnection(); Statement st = conn.createStatement()) {
      st.execute("DROP TABLE IF EXISTS user_stats");
      st.execute("DROP TABLE IF EXISTS clues_java");
      st.execute("DROP TABLE IF EXISTS category_mappings");
    }
    ds.close();
  }

  // ── GET /api/topics ──────────────────────────────────────────────────────

  @Test
  void getTopics_returnsAllTopicsSorted() {
    JavalinTest.test(app, (server, client) -> {
      var response = client.get("/api/topics");
      assertEquals(200, response.code());
      String body = response.body().string();
      assertTrue(body.contains("Science & Nature"), "should contain 'Science & Nature'");
      assertTrue(body.contains("World History"),    "should contain 'World History'");
      // Alphabetical: Science & Nature < World History
      assertTrue(body.indexOf("Science") < body.indexOf("World"), "should be sorted");
    });
  }

  @Test
  void getTopics_emptyTable_returnsEmptyArray() throws Exception {
    try (Connection conn = ds.getConnection(); Statement st = conn.createStatement()) {
      st.execute("DELETE FROM category_mappings");
    }
    JavalinTest.test(app, (server, client) -> {
      var response = client.get("/api/topics");
      assertEquals(200, response.code());
      assertEquals("[]", response.body().string().trim());
    });
  }

  // ── GET /api/clues ───────────────────────────────────────────────────────

  @Test
  void getClues_validTopic_returnsClues() {
    // Use "World History" — no special characters that OkHttp might mishandle
    JavalinTest.test(app, (server, client) -> {
      var response = client.get("/api/clues?topic=World%20History");
      assertEquals(200, response.code());
      String body = response.body().string();
      assertTrue(body.contains("Washington"), "should return history clues");
    });
  }

  @Test
  void getClues_allTopics_returnsCluesFromAnyTopic() {
    // No topic param → all-topics mode, should return clues from any seeded topic
    JavalinTest.test(app, (server, client) -> {
      var response = client.get("/api/clues");
      assertEquals(200, response.code());
      String body = response.body().string();
      assertFalse(body.equals("[]"), "should return at least some clues");
    });
  }

  @Test
  void getClues_blankTopic_treatedAsAllTopics() {
    // Blank topic is equivalent to no topic — all-topics mode
    JavalinTest.test(app, (server, client) -> {
      var response = client.get("/api/clues?topic=");
      assertEquals(200, response.code());
    });
  }

  @Test
  void getClues_unknownTopic_returnsEmptyArray() {
    JavalinTest.test(app, (server, client) -> {
      var response = client.get("/api/clues?topic=NoSuchTopic");
      assertEquals(200, response.code());
      assertEquals("[]", response.body().string().trim());
    });
  }

  @Test
  void getClues_responseContainsExpectedFields() {
    JavalinTest.test(app, (server, client) -> {
      var response = client.get("/api/clues?topic=World%20History");
      assertEquals(200, response.code());
      String body = response.body().string();
      assertTrue(body.contains("\"id\":\"c3\""), "should have the clue's id");
      assertTrue(body.contains("question"),      "should have 'question' field");
      assertTrue(body.contains("answer"),        "should have 'answer' field");
      assertTrue(body.contains("clueValue"),     "should have 'clueValue' field");
      assertTrue(body.contains("round"),         "should have 'round' field");
      assertTrue(body.contains("gameDate"),      "should have 'gameDate' field");
      assertTrue(body.contains("canonicalTopic"),"should have 'canonicalTopic' field");
    });
  }

  // ── POST /api/stats ──────────────────────────────────────────────────────

  @Test
  void postStats_validEntry_returns201() {
    JavalinTest.test(app, (server, client) -> {
      var response = client.post("/api/stats",
          "{\"canonicalTopic\":\"Science & Nature\",\"passed\":true}");
      assertEquals(201, response.code());
    });
  }

  @Test
  void postStats_persistsToDatabase() throws Exception {
    JavalinTest.test(app, (server, client) -> {
      client.post("/api/stats",
          "{\"canonicalTopic\":\"World History\",\"passed\":false}");
    });

    try (Connection conn = ds.getConnection();
         var rs = conn.createStatement().executeQuery(
             "SELECT canonical_topic, passed FROM user_stats")) {
      assertTrue(rs.next(), "should have one row");
      assertEquals("World History", rs.getString("canonical_topic"));
      assertFalse(rs.getBoolean("passed"));
    }
  }

  @Test
  void postStats_savesClueDetails() throws Exception {
    JavalinTest.test(app, (server, client) -> {
      var response = client.post("/api/stats", """
          {"canonicalTopic":"World History","passed":true,"clueId":"c3",
           "jeopardyCategory":"HISTORY","responseMs":4200}""");
      assertEquals(201, response.code());
    });
    try (Connection conn = ds.getConnection();
         var rs = conn.createStatement().executeQuery("SELECT * FROM user_stats")) {
      assertTrue(rs.next());
      assertEquals("c3",      rs.getString("clue_id"));
      assertEquals("HISTORY", rs.getString("jeopardy_category"));
      assertEquals(4200,      rs.getInt("response_ms"));
      assertEquals("web",     rs.getString("source"));
      assertNull(rs.getObject("client_uuid"));
    }
  }

  @Test
  void postStats_missingPassed_returns400() {
    JavalinTest.test(app, (server, client) ->
        assertEquals(400, client.post("/api/stats", "{\"canonicalTopic\":\"World History\"}").code()));
  }

  // ── POST /api/stats/batch ────────────────────────────────────────────────

  private static final String U1 = "11111111-1111-1111-1111-111111111111";
  private static final String U2 = "22222222-2222-2222-2222-222222222222";
  private static final long   AT = 1_767_000_000_000L;

  private static String phoneResult(String uuid, String clueId, String topic, boolean passed) {
    return """
        {"clientUuid":"%s","clueId":"%s","canonicalTopic":"%s","jeopardyCategory":"X",
         "passed":%s,"responseMs":3000,"recordedAt":%d,"source":"android"}"""
        .formatted(uuid, clueId, topic, passed, AT);
  }

  private int statCount() throws Exception {
    try (Connection conn = ds.getConnection();
         var rs = conn.createStatement().executeQuery("SELECT COUNT(*) FROM user_stats")) {
      rs.next();
      return rs.getInt(1);
    }
  }

  @Test
  void postBatch_sentTwice_storedOnceAndAcceptedBothTimes() throws Exception {
    String body = "[" + phoneResult(U1, "c1", "Science & Nature", true) + ","
        + phoneResult(U2, "c3", "World History", false) + "]";
    JavalinTest.test(app, (server, client) -> {
      for (int i = 0; i < 2; i++) {
        var response = client.post("/api/stats/batch", body);
        assertEquals(200, response.code());
        JsonNode accepted = new ObjectMapper().readTree(response.body().string()).get("accepted");
        assertEquals(2, accepted.size());
        assertEquals(U1, accepted.get(0).asText());
      }
    });
    assertEquals(2, statCount());
  }

  @Test
  void postBatch_mixOfOldAndNew_addsOnlyNew() throws Exception {
    JavalinTest.test(app, (server, client) -> {
      client.post("/api/stats/batch", "[" + phoneResult(U1, "c1", "Science & Nature", true) + "]");
      client.post("/api/stats/batch", "[" + phoneResult(U1, "c1", "Science & Nature", true) + ","
          + phoneResult(U2, "c3", "World History", false) + "]");
    });
    assertEquals(2, statCount());
  }

  @Test
  void postBatch_keepsPhoneTimeAndUsesCurrentTopic() throws Exception {
    JavalinTest.test(app, (server, client) ->
        assertEquals(200, client.post("/api/stats/batch",
            "[" + phoneResult(U1, "c1", "Old Topic", true) + "]").code()));
    try (Connection conn = ds.getConnection();
         var rs = conn.createStatement().executeQuery("SELECT * FROM user_stats")) {
      assertTrue(rs.next());
      assertEquals("Science & Nature", rs.getString("canonical_topic"));
      assertEquals(AT, rs.getTimestamp("recorded_at").getTime());
      assertEquals("android", rs.getString("source"));
    }
  }

  @Test
  void postBatch_unknownClue_keepsSentTopic() throws Exception {
    JavalinTest.test(app, (server, client) ->
        assertEquals(200, client.post("/api/stats/batch",
            "[" + phoneResult(U1, "gone", "World History", true) + "]").code()));
    assertEquals(1, statCount());
  }

  @Test
  void postBatch_onlyRequiredFields_isAccepted() throws Exception {
    JavalinTest.test(app, (server, client) ->
        assertEquals(200, client.post("/api/stats/batch",
            "[{\"clientUuid\":\"" + U1 + "\",\"canonicalTopic\":\"World History\",\"passed\":true}]").code()));
    assertEquals(1, statCount());
  }

  @Test
  void postBatch_oneInvalid_savesNothing() throws Exception {
    JavalinTest.test(app, (server, client) ->
        assertEquals(400, client.post("/api/stats/batch",
            "[" + phoneResult(U1, "c1", "Science & Nature", true)
                + ",{\"canonicalTopic\":\"World History\",\"passed\":true}]").code()));
    assertEquals(0, statCount());
  }

  @Test
  void postBatch_malformed_returns400() {
    JavalinTest.test(app, (server, client) -> {
      assertEquals(400, client.post("/api/stats/batch", "[{\"clientUuid\":\"not-a-uuid\"}]").code());
      assertEquals(400, client.post("/api/stats/batch", "not json").code());
    });
  }

  // ── GET /api/health ──────────────────────────────────────────────────────

  @Test
  void getHealth_returnsOk() {
    JavalinTest.test(app, (server, client) -> {
      var response = client.get("/api/health");
      assertEquals(200, response.code());
      assertTrue(response.body().string().contains("clue-api"));
    });
  }

  // ── GET /api/stats/bubble ─────────────────────────────────────────────────

  @Test
  void getBubble_returnsAllTopicsWithExpectedFields() {
    JavalinTest.test(app, (server, client) -> {
      var response = client.get("/api/stats/bubble");
      assertEquals(200, response.code());
      String body = response.body().string();
      assertTrue(body.contains("Science & Nature"), "should contain Science & Nature");
      assertTrue(body.contains("World History"),    "should contain World History");
      assertTrue(body.contains("canonicalTopic"),   "should have canonicalTopic field");
      assertTrue(body.contains("clueCount"),        "should have clueCount field");
      assertTrue(body.contains("meanValue"),        "should have meanValue field");
      assertTrue(body.contains("attemptCount"),     "should have attemptCount field");
      assertTrue(body.contains("accuracy"),         "should have accuracy field");
    });
  }

  @Test
  void getBubble_nullAccuracyForTopicsWithNoStats() {
    JavalinTest.test(app, (server, client) -> {
      var response = client.get("/api/stats/bubble");
      assertEquals(200, response.code());
      String body = response.body().string();
      // Both seeded topics have no user_stats rows — both should serialize as "accuracy":null
      int first  = body.indexOf("\"accuracy\":null");
      int second = first >= 0 ? body.indexOf("\"accuracy\":null", first + 1) : -1;
      assertTrue(first  >= 0, "first topic should have null accuracy");
      assertTrue(second >= 0, "second topic should also have null accuracy");
    });
  }

  @Test
  void getBubble_accuracyComputedCorrectly() throws Exception {
    // Seed 3 stats for Science & Nature: 2 passes, 1 fail → accuracy = 2/3 ≈ 0.667
    JavalinTest.test(app, (server, client) -> {
      client.post("/api/stats", "{\"canonicalTopic\":\"Science & Nature\",\"passed\":true}");
      client.post("/api/stats", "{\"canonicalTopic\":\"Science & Nature\",\"passed\":true}");
      client.post("/api/stats", "{\"canonicalTopic\":\"Science & Nature\",\"passed\":false}");

      var response = client.get("/api/stats/bubble");
      assertEquals(200, response.code());
      String body = response.body().string();

      JsonNode arr = new ObjectMapper().readTree(body);
      JsonNode scienceNode = null;
      for (JsonNode node : arr) {
        if ("Science & Nature".equals(node.get("canonicalTopic").asText())) {
          scienceNode = node;
          break;
        }
      }
      assertNotNull(scienceNode, "should find Science & Nature in response");
      assertEquals(3,       scienceNode.get("attemptCount").asLong());
      assertFalse(scienceNode.get("accuracy").isNull(), "accuracy should not be null");
      assertEquals(2.0 / 3.0, scienceNode.get("accuracy").asDouble(), 0.01);
    });
  }

  @Test
  void postStats_multipleEntries_allPersisted() throws Exception {
    JavalinTest.test(app, (server, client) -> {
      client.post("/api/stats", "{\"canonicalTopic\":\"Science & Nature\",\"passed\":true}");
      client.post("/api/stats", "{\"canonicalTopic\":\"Science & Nature\",\"passed\":false}");
      client.post("/api/stats", "{\"canonicalTopic\":\"World History\",\"passed\":true}");
    });

    try (Connection conn = ds.getConnection();
         var rs = conn.createStatement().executeQuery(
             "SELECT COUNT(*) AS cnt FROM user_stats")) {
      rs.next();
      assertEquals(3, rs.getInt("cnt"));
    }
  }
}
