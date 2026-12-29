package io.quarkiverse.ssf.transmitter.runtime.oidc;

import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import org.easyssf.transmitter.auth.oauth2.SsfAccessTokenVerifier;

import io.quarkiverse.ssf.transmitter.runtime.SsfTenantVerifiers;
import io.quarkus.oidc.TenantIdentityProvider;
import io.quarkus.runtime.configuration.ConfigurationException;

/**
 * The tenants of {@code quarkus-oidc} whose clients can be SSF receivers: the default
 * tenant, and the ones the application declares as {@link SsfOidcTenant} beans.
 * Registered by the deployment processor when {@code quarkus-oidc} is present.
 */
@Singleton
public class OidcSsfTenantVerifiers implements SsfTenantVerifiers {

    /** The name the default tenant has in {@code receivers.<name>.oidc-tenant}. */
    public static final String DEFAULT_TENANT = "default";

    /** Without the {@code Tenant} qualifier: the default tenant. */
    @Inject
    TenantIdentityProvider defaultTenant;

    @Inject
    Instance<SsfOidcTenant> tenants;

    @Override
    public SsfAccessTokenVerifier verifier(String tenant) {
        if (DEFAULT_TENANT.equalsIgnoreCase(tenant)) {
            return new OidcSsfAccessTokenVerifier(defaultTenant);
        }
        return tenants.stream().filter(declared -> declared.name().equals(tenant)).findFirst()
                .map(declared -> new OidcSsfAccessTokenVerifier(declared.provider()))
                .orElseThrow(() -> new ConfigurationException("The OIDC tenant '" + tenant + "' of an SSF receiver is "
                        + "not known to the transmitter: declare an SsfOidcTenant bean for it, with an injected "
                        + "@Tenant(\"" + tenant + "\") TenantIdentityProvider"));
    }
}
