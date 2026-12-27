package org.arguslog.api.slack.adapter.in.web.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.Map;
import org.arguslog.api.slack.application.SlackReply;

/*
 * Slack slash-command response envelope. {@code response_type=ephemeral} means only the user who
 * ran the command sees the reply; {@code in_channel} broadcasts it.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SlackCommandResponse(
    String response_type, String text, List<Map<String, Object>> blocks) {

  public static SlackCommandResponse from(SlackReply reply) {
    String responseType =
        switch (reply.visibility()) {
          case EPHEMERAL -> "ephemeral";
          case IN_CHANNEL -> "in_channel";
        };
    return new SlackCommandResponse(responseType, reply.text(), reply.blocks());
  }
}
