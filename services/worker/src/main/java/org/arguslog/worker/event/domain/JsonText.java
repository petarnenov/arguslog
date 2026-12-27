package org.arguslog.worker.event.domain;

import tools.jackson.databind.JsonNode;

/** Reads a JSON node as text the same lenient way for every shape a sender may use. */
public final class JsonText {

  private JsonText() {}

  /**
   * @return the fallback for a missing or null node, the empty string for an object or an array
   */
  public static String of(JsonNode node, String fallback) {
    if (node.isMissingNode() || node.isNull()) {
      return fallback;
    }
    return node.isValueNode() ? node.asString() : "";
  }
}
