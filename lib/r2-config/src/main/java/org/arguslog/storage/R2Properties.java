package org.arguslog.storage;

/**
 * S3-compatible connection config. {@code endpoint} points at the bundled object storage of the
 * chart in development, or at any S3-compatible storage the operator configures. Buckets are
 * addressed path-style.
 *
 * <p>Shared between api (presigns uploads) and worker (fetches sourcemaps) so the env namespace
 * {@code arguslog.r2.*} resolves to the same bucket on both sides. Drift here would silently break
 * "sourcemap not found" with no clear error message.
 */
public record R2Properties(String endpoint, String bucket, String accessKey, String secretKey) {

  public R2Properties {
    if (endpoint == null || endpoint.isBlank()) endpoint = "http://localhost:9000";
    if (bucket == null || bucket.isBlank()) bucket = "arguslog-sourcemaps";
    if (accessKey == null) accessKey = "";
    if (secretKey == null) secretKey = "";
  }
}
