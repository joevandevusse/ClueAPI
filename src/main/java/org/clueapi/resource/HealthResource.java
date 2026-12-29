package org.clueapi.resource;

import io.javalin.http.Context;
import org.clueapi.db.Database;

import java.sql.Connection;
import java.sql.Statement;
import java.util.Map;

public class HealthResource {

  private final Database db;

  public HealthResource(Database db) {
    this.db = db;
  }

  /** 200 when both the API and the database answer, so the phone knows it can sync. */
  public void check(Context ctx) throws Exception {
    try (Connection conn = db.getConnection(); Statement st = conn.createStatement()) {
      st.execute("SELECT 1");
    }
    ctx.json(Map.of("service", "clue-api", "status", "ok"));
  }
}
