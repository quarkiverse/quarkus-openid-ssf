package io.quarkiverse.ssf.transmitter.runtime.oidc;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;

import org.easyssf.transmitter.auth.oauth2.SsfAccessTokenVerifier;
import org.jboss.logging.Logger;

import io.quarkus.oidc.AccessTokenCredential;
import io.quarkus.oidc.TenantIdentityProvider;
import io.quarkus.security.AuthenticationFailedException;
import io.vertx.core.json.DecodeException;
import io.vertx.core.json.JsonObject;

/**
 * Verifies the access tokens of the OpenID provider of a tenant with {@code quarkus-oidc}:
 * signature, issuer, expiry and whatever else the tenant is configured to demand of a
 * token. Whether a token that is good is one of a receiver decides easyssf from its
 * claims, which are read from the token once {@code quarkus-oidc} has accepted it.
 *
 * <p>
 * For tokens that are signed JWTs. Called on a worker thread, as the endpoints of the
 * transmitter are: the keys of the provider may have to be read.
 */
public final class OidcSsfAccessTokenVerifier implements SsfAccessTokenVerifier {

    private static final Logger LOG = Logger.getLogger(OidcSsfAccessTokenVerifier.class);

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private final TenantIdentityProvider provider;

    public OidcSsfAccessTokenVerifier(TenantIdentityProvider provider) {
        this.provider = provider;
    }

    @Override
    public Map<String, Object> verify(String token) {
        String[] parts = token.split("\\.", -1);
        if (parts.length != 3) {
            // opaque or encrypted: its claims cannot be read here
            return null;
        }
        try {
            provider.authenticate(new AccessTokenCredential(token)).await().atMost(TIMEOUT);
        } catch (AuthenticationFailedException e) {
            // a bad token, and nothing that is wrong with the provider
            LOG.debugf("The OIDC tenant refused an access token: %s", e.getMessage());
            return null;
        }
        try {
            return new JsonObject(new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8)).getMap();
        } catch (IllegalArgumentException | DecodeException e) {
            return null;
        }
    }
}
