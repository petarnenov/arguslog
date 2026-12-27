package org.arguslog.api.alerts.adapter.out.crypto;

import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Value;
import jakarta.inject.Singleton;
import org.arguslog.crypto.AesGcmSecretCipher;
import org.arguslog.crypto.SecretCipher;

/**
 * Wires the shared {@link AesGcmSecretCipher} (in {@code :lib:crypto-aes-gcm}) as the api's {@link
 * SecretCipher} bean. Reads {@code arguslog.alerts.secret-key} as a base64-encoded 32-byte AES-256
 * master key. An empty value falls back to a built-in dev key with a loud WARN at boot — DO NOT run
 * prod that way.
 */
@Factory
class CipherConfig {

  @Singleton
  SecretCipher secretCipher(@Value("${arguslog.alerts.secret-key:}") String base64Key) {
    return new AesGcmSecretCipher(base64Key);
  }
}
