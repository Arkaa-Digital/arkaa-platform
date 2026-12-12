package com.arkaa.auth.adapter.in.web;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.text.ParseException;
import java.time.Clock;
import java.util.Base64;
import java.util.Date;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

@Component
final class FacilityTokens {
  private final Clock clock;
  private final MACSigner signer;
  private final MACVerifier verifier;

  FacilityTokens(@Value("${arkaa.auth.facility-key}") String secret, Clock clock)
      throws JOSEException {
    this.clock = clock;
    var key = Base64.getDecoder().decode(secret);
    signer = new MACSigner(key);
    verifier = new MACVerifier(key);
  }

  boolean expired(Jwt bearer) {
    return !Objects.requireNonNull(bearer.getExpiresAt()).isAfter(clock.instant());
  }

  String issue(Jwt bearer, UUID facility) {
    var limit = clock.instant().plusSeconds(300);
    var expiry = Objects.requireNonNull(bearer.getExpiresAt());
    var claims =
        new JWTClaimsSet.Builder()
            .subject(bearer.getSubject())
            .claim("tenant_id", bearer.getClaimAsString("tenant_id"))
            .claim("facility_id", facility.toString())
            .claim("ath", binding(bearer))
            .expirationTime(Date.from(expiry.isBefore(limit) ? expiry : limit))
            .build();
    var signed = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
    try {
      signed.sign(signer);
      return signed.serialize();
    } catch (JOSEException failure) {
      throw new IllegalStateException("Could not sign selection", failure);
    }
  }

  boolean matches(String token, Jwt bearer, UUID facility) {
    if (token == null || token.length() > 2048) return false;
    try {
      var signed = SignedJWT.parse(token);
      if (!JWSAlgorithm.HS256.equals(signed.getHeader().getAlgorithm()) || !signed.verify(verifier))
        return false;
      var claims = signed.getJWTClaimsSet();
      return claims.getExpirationTime() != null
          && claims.getExpirationTime().toInstant().isAfter(clock.instant())
          && Objects.requireNonNull(bearer.getSubject()).equals(claims.getSubject())
          && Objects.requireNonNull(bearer.getClaimAsString("tenant_id"))
              .equals(claims.getStringClaim("tenant_id"))
          && facility.toString().equals(claims.getStringClaim("facility_id"))
          && binding(bearer).equals(claims.getStringClaim("ath"));
    } catch (ParseException | JOSEException | IllegalArgumentException failure) {
      return false;
    }
  }

  private static String binding(Jwt bearer) {
    try {
      return Base64.getUrlEncoder()
          .withoutPadding()
          .encodeToString(
              java.security.MessageDigest.getInstance("SHA-256")
                  .digest(
                      bearer.getTokenValue().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    } catch (java.security.NoSuchAlgorithmException failure) {
      throw new IllegalStateException(failure);
    }
  }
}
