package com.cloudflow.cicd.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Remembers processed GitHub webhook deliveries so redelivered events are handled once. */
@Repository
public class WebhookDeliveryRepository {

  private final JdbcTemplate jdbc;

  public WebhookDeliveryRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * @return true if this delivery id is new (and is now recorded), false if it was seen before
   */
  public boolean recordIfNew(String deliveryId, String event, String action) {
    return jdbc.update(
            "INSERT INTO github_webhook_deliveries (delivery_id, event, action) VALUES (?, ?, ?)"
                + " ON CONFLICT (delivery_id) DO NOTHING",
            deliveryId,
            event,
            action)
        == 1;
  }

  /** Forgets deliveries older than the retention window. */
  public int deleteOlderThanDays(int days) {
    return jdbc.update(
        "DELETE FROM github_webhook_deliveries WHERE received_at < now() - make_interval(days => ?)",
        days);
  }
}
