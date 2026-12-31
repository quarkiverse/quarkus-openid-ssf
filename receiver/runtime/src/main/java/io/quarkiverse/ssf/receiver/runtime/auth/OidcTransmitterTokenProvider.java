package io.quarkiverse.ssf.receiver.runtime.auth;

import java.time.Duration;

import org.easyssf.receiver.transmitter.SsfTransmitterTokenProvider;
import org.easyssf.receiver.transmitter.SsfTransmitterUnavailableException;
import org.jboss.logging.Logger;

import io.quarkus.oidc.client.OidcClient;
import io.quarkus.oidc.client.Tokens;

/**
 * Obtains access tokens from a Quarkus {@link OidcClient}, configured by the application
 * with {@code quarkus.oidc-client.*} (auth server, client id, credentials, grant). Every
 * call fetches a token; the client is expected to be configured with the
 * {@code client} (client credentials) grant.
 */
public final class OidcTransmitterTokenProvider implements SsfTransmitterTokenProvider {

    private static final Logger LOG = Logger.getLogger(OidcTransmitterTokenProvider.class);

    private final OidcClient oidcClient;

    private final String clientName;

    private final Duration timeout;

    public OidcTransmitterTokenProvider(OidcClient oidcClient, String clientName, Duration timeout) {
        this.oidcClient = oidcClient;
        this.clientName = clientName;
        this.timeout = timeout;
    }

    @Override
    public String getAccessToken() {
        try {
            Tokens tokens = oidcClient.getTokens().await().atMost(timeout);
            return (tokens != null) ? tokens.getAccessToken() : null;
        } catch (RuntimeException e) {
            // by its type: the words are those of the OIDC client, which may quote the token endpoint or
            // the answer of the authorization server. Logged here, as easyssf says of the provider of an
            // integration no more than the type of what it threw
            String reason = "Could not obtain an access token from the OIDC client '" + clientName + "': "
                    + e.getClass().getName();
            LOG.warn(reason);
            throw new SsfTransmitterUnavailableException(reason, e);
        }
    }

    @Override
    public String toString() {
        return "OidcTransmitterTokenProvider(" + clientName + ")";
    }
}
