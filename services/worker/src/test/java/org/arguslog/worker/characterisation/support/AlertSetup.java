package org.arguslog.worker.characterisation.support;

import java.nio.charset.StandardCharsets;
import org.arguslog.crypto.AesGcmSecretCipher;

/** Writes alert destinations and rules the way api stores them. */
public final class AlertSetup {

  private AlertSetup() {}

  public static long webhookDestination(
      WorkerService worker, long orgId, String url, String signingSecret) {
    String config = "{\"url\":\"" + url + "\",\"secret\":\"" + signingSecret + "\"}";
    byte[] encrypted =
        new AesGcmSecretCipher(worker.secretKey()).encrypt(config.getBytes(StandardCharsets.UTF_8));
    return worker
        .database()
        .insert(
            "INSERT INTO alert_destinations (org_id, kind, name, config_encrypted)"
                + " VALUES (?, 'webhook', ?, ?) RETURNING id",
            orgId,
            url,
            encrypted);
  }

  /** An unthrottled rule that matches every event of the project. */
  public static long ruleForEveryEvent(Database database, long projectId, long destinationId) {
    return database.insert(
        "INSERT INTO alert_rules (project_id, name, conditions, actions, throttle_seconds)"
            + " VALUES (?, 'every event', '{}'::jsonb, ?::jsonb, 0) RETURNING id",
        projectId,
        "{\"destinationIds\":[" + destinationId + "]}");
  }
}
