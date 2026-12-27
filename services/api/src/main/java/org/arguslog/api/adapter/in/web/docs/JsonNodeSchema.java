package org.arguslog.api.adapter.in.web.docs;

// The component clients know free-form JSON by. The generator would inline Jackson's JsonNode and
// no annotation declares a component on its own, so each such property references this one and
// PublishedApiDocument adds it.
public final class JsonNodeSchema {

  public static final String NAME = "JsonNode";
  public static final String REF = "#/components/schemas/" + NAME;

  private JsonNodeSchema() {}
}
