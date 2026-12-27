package org.arguslog.api.characterisation.support;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Local OpenID issuer (discovery plus JWKS) with an RSA key generated for this run. */
public final class TestIssuer implements AutoCloseable {

  private static final String REALM = "/realms/characterisation";

  private final HttpServer server;
  private final KeyPair keys = newKeys();
  private final String issuer;

  public TestIssuer() {
    try {
      server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
    issuer = "http://localhost:" + server.getAddress().getPort() + REALM;
    serve(
        REALM + "/.well-known/openid-configuration",
        Map.of(
            "issuer",
            issuer,
            "jwks_uri",
            issuer + "/certs",
            "authorization_endpoint",
            issuer + "/auth",
            "token_endpoint",
            issuer + "/token",
            "response_types_supported",
            List.of("code"),
            "subject_types_supported",
            List.of("public"),
            "id_token_signing_alg_values_supported",
            List.of("RS256")));
    serve(REALM + "/certs", Map.of("keys", List.of(jwk((RSAPublicKey) keys.getPublic()))));
    server.start();
  }

  public String uri() {
    return issuer;
  }

  /** A valid access token for the user, expiring in ten minutes. */
  public String token(UUID subject, String email, String name) {
    Map<String, Object> claims = claims(subject, email, Instant.now().plusSeconds(600));
    claims.put("name", name);
    return sign(claims, keys.getPrivate());
  }

  public Map<String, Object> claims(UUID subject, String email, Instant expiresAt) {
    Map<String, Object> claims = new LinkedHashMap<>();
    claims.put("iss", issuer);
    claims.put("sub", subject.toString());
    claims.put("email", email);
    claims.put("iat", expiresAt.minusSeconds(600).getEpochSecond());
    claims.put("exp", expiresAt.getEpochSecond());
    return claims;
  }

  public String sign(Map<String, Object> claims) {
    return sign(claims, keys.getPrivate());
  }

  /** Same header and claims, signed with a key the issuer never published. */
  public String signWithUnknownKey(Map<String, Object> claims) {
    return sign(claims, newKeys().getPrivate());
  }

  @Override
  public void close() {
    server.stop(0);
  }

  private void serve(String path, Map<String, Object> document) {
    byte[] body = Json.write(document).getBytes(StandardCharsets.UTF_8);
    server.createContext(
        path,
        exchange -> {
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, body.length);
          try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
          }
        });
  }

  private static String sign(Map<String, Object> claims, PrivateKey key) {
    String header = Json.write(Map.of("alg", "RS256", "typ", "JWT", "kid", "test-key"));
    String signed =
        encode(header.getBytes(StandardCharsets.UTF_8))
            + "."
            + encode(Json.write(claims).getBytes(StandardCharsets.UTF_8));
    try {
      Signature signature = Signature.getInstance("SHA256withRSA");
      signature.initSign(key);
      signature.update(signed.getBytes(StandardCharsets.US_ASCII));
      return signed + "." + encode(signature.sign());
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  private static Map<String, Object> jwk(RSAPublicKey key) {
    return Map.of(
        "kty", "RSA",
        "use", "sig",
        "alg", "RS256",
        "kid", "test-key",
        "n", encode(unsigned(key.getModulus())),
        "e", encode(unsigned(key.getPublicExponent())));
  }

  private static byte[] unsigned(BigInteger number) {
    byte[] bytes = number.toByteArray();
    return bytes[0] == 0 ? Arrays.copyOfRange(bytes, 1, bytes.length) : bytes;
  }

  private static String encode(byte[] bytes) {
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  private static KeyPair newKeys() {
    try {
      KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
      generator.initialize(2048);
      return generator.generateKeyPair();
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }
}
