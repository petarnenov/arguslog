package org.arguslog.ingest.characterisation.support;

import java.net.http.HttpHeaders;
import java.util.List;
import java.util.Map;

public record Reply(int status, HttpHeaders headers, String body) {

  public String header(String name) {
    return headers.firstValue(name).orElse(null);
  }

  public String contentType() {
    return header("content-type");
  }

  public Object json() {
    return Json.parse(body);
  }

  @SuppressWarnings("unchecked")
  public Map<String, Object> object() {
    return (Map<String, Object>) json();
  }

  @SuppressWarnings("unchecked")
  public List<Map<String, Object>> objects() {
    return (List<Map<String, Object>>) json();
  }

  @Override
  public String toString() {
    return status + " " + headers.map() + " " + body;
  }
}
