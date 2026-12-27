package org.arguslog.sdk.micronaut;

/** The exception the test applications throw. */
class TestFailure extends RuntimeException {

  private static final long serialVersionUID = 1L;

  TestFailure(String message) {
    super(message);
  }
}
