package org.arguslog.api.releases.adapter.out.r2;

import io.micronaut.context.annotation.Bean;
import io.micronaut.context.annotation.Factory;
import jakarta.inject.Singleton;
import java.net.URI;
import org.arguslog.storage.R2Properties;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@Factory
public class R2Config {

  // R2 and the bundled object storage of the chart want path-style buckets; the AWS SDK defaults to
  // virtual-host which breaks against non-AWS endpoints.
  private static final S3Configuration S3_CONFIG =
      S3Configuration.builder().pathStyleAccessEnabled(true).build();

  // R2 ignores the region but the SDK still requires one. "auto" matches Cloudflare's docs.
  private static final Region R2_REGION = Region.of("auto");

  @Singleton
  R2Properties r2Properties(R2Settings settings) {
    return new R2Properties(
        settings.endpoint(), settings.bucket(), settings.accessKey(), settings.secretKey());
  }

  @Singleton
  @Bean(preDestroy = "close")
  S3Client s3Client(R2Properties props) {
    return S3Client.builder()
        .endpointOverride(URI.create(props.endpoint()))
        .region(R2_REGION)
        .credentialsProvider(credentials(props))
        .serviceConfiguration(S3_CONFIG)
        .build();
  }

  // A presigned URL is valid only for the host it was signed for, so it is signed for the address
  // the uploading client uses.
  @Singleton
  @Bean(preDestroy = "close")
  S3Presigner s3Presigner(R2Properties props, R2Settings settings) {
    String uploadEndpoint = settings.uploadEndpoint();
    String signedEndpoint =
        uploadEndpoint == null || uploadEndpoint.isBlank() ? props.endpoint() : uploadEndpoint;
    return S3Presigner.builder()
        .endpointOverride(URI.create(signedEndpoint))
        .region(R2_REGION)
        .credentialsProvider(credentials(props))
        .serviceConfiguration(S3_CONFIG)
        .build();
  }

  private static StaticCredentialsProvider credentials(R2Properties props) {
    return StaticCredentialsProvider.create(
        AwsBasicCredentials.create(props.accessKey(), props.secretKey()));
  }
}
