package com.example.oauthapi.config;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Sends real signed tokens through the real decoder. A small local server stands in for Keycloak: it
 * publishes the issuer metadata and the public key. The other tests use a ready-made token and so
 * never reach the signature, expiry, issuer and audience checks.
 */
@SpringBootTest
@AutoConfigureMockMvc
class TokenValidationTest {

    private static final RSAKey KEYCLOAK_KEY = newKey();
    private static final HttpServer KEYCLOAK = startKeycloak();
    private static final String ISSUER = "http://localhost:" + KEYCLOAK.getAddress().getPort() + "/realms/learning";

    @Autowired
    MockMvc mvc;

    @DynamicPropertySource
    static void issuer(DynamicPropertyRegistry registry) {
        registry.add("KEYCLOAK_ISSUER_URI", () -> ISSUER);
    }

    @AfterAll
    static void stopKeycloak() {
        KEYCLOAK.stop(0);
    }

    @Test
    void acceptsATokenIssuedByKeycloakForThisApi() throws Exception {
        call(sign(validClaims(), KEYCLOAK_KEY)).andExpect(status().isOk());
    }

    @Test
    void rejectsATokenForAnotherAudience() throws Exception {
        rejects(sign(validClaims().audience("another-api"), KEYCLOAK_KEY), "aud claim is not valid");
    }

    @Test
    void rejectsATokenFromAnotherIssuer() throws Exception {
        rejects(sign(validClaims().issuer("http://evil.example/realms/learning"), KEYCLOAK_KEY), "iss claim is not valid");
    }

    @Test
    void rejectsAnExpiredToken() throws Exception {
        // Spring allows 60 seconds of clock difference, so the token has to be older than that.
        rejects(sign(validClaims().expirationTime(Date.from(Instant.now().minusSeconds(120))), KEYCLOAK_KEY), "Jwt expired");
    }

    @Test
    void rejectsATokenSignedWithAnotherKey() throws Exception {
        rejects(sign(validClaims(), newKey()), "Invalid signature");
    }

    private void rejects(String token, String reason) throws Exception {
        call(token)
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", Matchers.containsString(reason)));
    }

    private ResultActions call(String token) throws Exception {
        return mvc.perform(get("/api/greeting").header("Authorization", "Bearer " + token));
    }

    private static JWTClaimsSet.Builder validClaims() {
        return new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .audience("oauth-keycloak")
                .subject("demo-id")
                .claim("preferred_username", "demo")
                .claim("realm_access", Map.of("roles", List.of("api-user")))
                .issueTime(Date.from(Instant.now().minusSeconds(600)))
                .expirationTime(Date.from(Instant.now().plusSeconds(300)));
    }

    private static String sign(JWTClaimsSet.Builder claims, RSAKey key) throws JOSEException {
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(), claims.build());
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    private static RSAKey newKey() {
        try {
            return new RSAKeyGenerator(2048).keyID("test").generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static HttpServer startKeycloak() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            String issuer = "http://localhost:" + server.getAddress().getPort() + "/realms/learning";
            respond(server, "/realms/learning/.well-known/openid-configuration",
                    """
                    {"issuer": "%s", "jwks_uri": "%s/certs"}""".formatted(issuer, issuer));
            respond(server, "/realms/learning/certs", new JWKSet(KEYCLOAK_KEY.toPublicJWK()).toString());
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void respond(HttpServer server, String path, String json) {
        server.createContext(path, exchange -> {
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
    }
}
