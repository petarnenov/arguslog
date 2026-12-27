package org.arguslog.worker.symbolication.adapter.out.r2;

import io.micronaut.context.annotation.Bean;
import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Property;
import jakarta.inject.Singleton;
import java.net.URI;
import org.arguslog.storage.R2Properties;
import org.jspecify.annotations.Nullable;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;

/**
 * Builds the {@link S3Client} the symbolicator uses to fetch {@code .map} bytes. Worker does not
 * need {@code S3Presigner} — only the api mints upload URLs.
 */
@Factory
public class R2Config {

  // R2 and the bundled object storage of the chart want path-style buckets; AWS SDK defaults to
  // virtual-host which breaks here.
  private static final S3Configuration S3_CONFIG =
      S3Configuration.builder().pathStyleAccessEnabled(true).build();

  // R2 ignores region but the SDK still requires one. "auto" matches Cloudflare's docs.
  private static final Region R2_REGION = Region.of("auto");

  @Singleton
  public R2Properties r2Properties(
      @Property(name = "arguslog.r2.endpoint") @Nullable String endpoint,
      @Property(name = "arguslog.r2.bucket") @Nullable String bucket,
      @Property(name = "arguslog.r2.access-key") @Nullable String accessKey,
      @Property(name = "arguslog.r2.secret-key") @Nullable String secretKey) {
    return new R2Properties(endpoint, bucket, accessKey, secretKey);
  }

  @Bean(preDestroy = "close")
  @Singleton
  public S3Client s3Client(R2Properties props) {
    return S3Client.builder()
        .endpointOverride(URI.create(props.endpoint()))
        .region(R2_REGION)
        .credentialsProvider(
            StaticCredentialsProvider.create(
                AwsBasicCredentials.create(props.accessKey(), props.secretKey())))
        .serviceConfiguration(S3_CONFIG)
        .build();
  }
}
