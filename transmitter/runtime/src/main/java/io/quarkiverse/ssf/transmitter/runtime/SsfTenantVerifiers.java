package io.quarkiverse.ssf.transmitter.runtime;

import org.easyssf.transmitter.auth.oauth2.SsfAccessTokenVerifier;

/**
 * Verifies the access tokens of receivers that are clients of the OpenID provider of a
 * tenant of the application ({@code receivers.<name>.oidc-tenant}). The bean is there
 * when the application has {@code quarkus-oidc}; the producers of the transmitter know
 * this interface and nothing of {@code quarkus-oidc}.
 */
public interface SsfTenantVerifiers {

    /**
     * @param tenant the name of the tenant, {@code default} for the default tenant
     * @return what verifies the access tokens of the provider of that tenant
     * @throws io.quarkus.runtime.configuration.ConfigurationException if the tenant is not known
     */
    SsfAccessTokenVerifier verifier(String tenant);
}
