package org.arguslog.worker.alert.adapter.out.crypto;

import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Value;
import jakarta.inject.Singleton;
import org.arguslog.crypto.AesGcmSecretCipher;
import org.arguslog.crypto.SecretCipher;

/**
 * Wires the shared {@link AesGcmSecretCipher} (in {@code :lib:crypto-aes-gcm}) as the worker's
 * {@link SecretCipher} bean. Same env var ({@code arguslog.alerts.secret-key}) as api — a single
 * master key serves both services. Worker only ever decrypts; encryption stays in api.
 */
@Factory
class CipherConfig {

  @Singleton
  SecretCipher secretCipher(@Value("${arguslog.alerts.secret-key:}") String base64Key) {
    return new AesGcmSecretCipher(base64Key);
  }
}
