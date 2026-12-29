package io.quarkiverse.ssf.transmitter.runtime.oidc;

import java.util.Objects;

import io.quarkus.oidc.TenantIdentityProvider;

/**
 * A tenant of {@code quarkus-oidc} other than the default one whose clients are SSF
 * receivers ({@code quarkus.openid-ssf.transmitter.receivers.<name>.oidc-tenant}).
 * {@code quarkus-oidc} makes the {@link TenantIdentityProvider} of a tenant for the
 * injection points an application has at build time, so the application declares it:
 *
 * <pre>
 * &#64;Produces
 * &#64;Singleton
 * SsfOidcTenant partners(&#64;Tenant("partners") TenantIdentityProvider provider) {
 *     return new SsfOidcTenant("partners", provider);
 * }
 * </pre>
 *
 * The default tenant needs no such bean.
 *
 * @param name the name of the tenant, as in {@code quarkus.oidc.<name>.*}
 * @param provider verifies the tokens of the provider of that tenant
 */
public record SsfOidcTenant(String name, TenantIdentityProvider provider) {

    public SsfOidcTenant {
        Objects.requireNonNull(name, "name must not be null");
        Objects.requireNonNull(provider, "provider must not be null");
    }
}
