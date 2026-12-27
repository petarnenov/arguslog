package org.arguslog.worker.symbolication.application.port;

import org.arguslog.worker.symbolication.domain.ParsedSourceMap;

/** Turns the text of an uploaded sourcemap into its queryable form. */
public interface SourceMapParser {

  /**
   * @throws IllegalArgumentException when the text is not a supported sourcemap
   */
  ParsedSourceMap parse(String json);
}
