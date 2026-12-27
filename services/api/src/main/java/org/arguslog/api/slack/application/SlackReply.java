package org.arguslog.api.slack.application;

import java.util.List;
import java.util.Map;

/**
 * Answer to a slash command. Read-only commands reply to the requester only; commands that change
 * something reply to the whole channel, so the team has an audit trail.
 *
 * <p>Block Kit blocks stay untyped: the structure is large and documented at
 * https://api.slack.com/reference/block-kit/blocks.
 */
public record SlackReply(Visibility visibility, String text, List<Map<String, Object>> blocks) {

  public enum Visibility {
    EPHEMERAL,
    IN_CHANNEL
  }

  public static SlackReply ephemeral(String text, List<Map<String, Object>> blocks) {
    return new SlackReply(Visibility.EPHEMERAL, text, blocks);
  }

  public static SlackReply inChannel(String text, List<Map<String, Object>> blocks) {
    return new SlackReply(Visibility.IN_CHANNEL, text, blocks);
  }

  public static SlackReply ephemeralText(String text) {
    return new SlackReply(Visibility.EPHEMERAL, text, null);
  }
}
