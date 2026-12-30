package io.quarkiverse.ssf.transmitter.example.multitenant;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.annotation.PreDestroy;
import jakarta.inject.Singleton;

import org.easyssf.transmitter.SsfTransmitter;
import org.easyssf.transmitter.auth.FixedTokenSsfReceiverAuthenticator;
import org.easyssf.transmitter.auth.SsfAuthenticationRequest;
import org.easyssf.transmitter.auth.SsfReceiverAuthenticator;
import org.easyssf.transmitter.delivery.push.SsfSetPusher;
import org.easyssf.transmitter.outbox.SsfOutboxStore;
import org.easyssf.transmitter.registry.SsfTransmitterResolver;
import org.easyssf.transmitter.set.NimbusSsfSetSigner;
import org.easyssf.transmitter.settings.SsfTransmitterSettings;
import org.easyssf.transmitter.stream.SsfStreamStore;
import org.easyssf.transmitter.stream.SsfStreamSubjectStore;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/**
 * The tenants of the application, in memory, and the two things the transmitter extension
 * asks about them with the issuer of a request:
 *
 * <ul>
 * <li>{@link SsfTransmitterResolver}: which transmitter is that? As a bean it takes the
 * place of the registry the extension would keep, so a tenant is served from the moment it
 * is in the directory and no longer when it is gone.</li>
 * <li>{@link SsfReceiverAuthenticator}: which receiver of <em>that tenant</em> is
 * calling? The token of a receiver of one tenant is no token at another.</li>
 * </ul>
 *
 * An application with a database would look the tenant up there, and cache it.
 *
 * <p>
 * The transmitters share what the extension provides for all of them: the stores of
 * streams and subject registrations, the outbox of undelivered SETs, the pusher. Each of
 * these is asked with the issuer, so the tenants do not see each other in them. What a
 * tenant has of its own is its settings and its signing key.
 */
@Singleton
public class TenantDirectory implements SsfTransmitterResolver, SsfReceiverAuthenticator {

    private static final Logger LOG = Logger.getLogger(TenantDirectory.class);

    private final Map<String, Tenant> tenantsByIssuer = new ConcurrentHashMap<>();

    private final String baseUrl;

    private final SsfStreamStore streamStore;

    private final SsfStreamSubjectStore subjectStore;

    private final SsfOutboxStore outboxStore;

    private final SsfSetPusher pusher;

    TenantDirectory(@ConfigProperty(name = "example.base-url") String baseUrl,
            @ConfigProperty(name = "example.tenants") Optional<List<String>> initialTenants, SsfStreamStore streamStore,
            SsfStreamSubjectStore subjectStore, SsfOutboxStore outboxStore, SsfSetPusher pusher) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.streamStore = streamStore;
        this.subjectStore = subjectStore;
        this.outboxStore = outboxStore;
        this.pusher = pusher;
        // a token one can guess, so that the README can name it; never outside a demo
        initialTenants.orElse(List.of()).forEach(name -> add(name, name + "-token"));
    }

    /**
     * Adds a tenant: from now on its transmitter metadata is published and its receiver
     * can create a stream.
     *
     * @throws IllegalStateException if there is a tenant of that name
     */
    Tenant add(String name, String receiverToken) {
        if (!name.matches("[a-z][a-z0-9-]{0,30}")) {
            throw new IllegalArgumentException("The name of a tenant is lower case letters, digits and '-'");
        }
        SsfTransmitterSettings settings = SsfTransmitterSettings.builder(baseUrl + "/tenants/" + name)
                .eventsSupported("CaepSessionRevoked", "CaepCredentialChange")
                // the SETs of a tenant name the receiver of that tenant
                .audience(receiver -> List.of(baseUrl + "/tenants/" + name + "/receivers/" + receiver))
                .build();
        Tenant tenant = new Tenant(name,
                SsfTransmitter.builder(settings, NimbusSsfSetSigner.generate())
                        .streamStore(streamStore)
                        .subjectStore(subjectStore)
                        .outboxStore(outboxStore)
                        .pusher(pusher)
                        .build(),
                receiverToken);
        if (tenantsByIssuer.putIfAbsent(tenant.issuer(), tenant) != null) {
            tenant.transmitter().close();
            throw new IllegalStateException("There is a tenant " + name + " already");
        }
        LOG.infof("Tenant %s is the transmitter %s", name, tenant.issuer());
        return tenant;
    }

    /**
     * Removes a tenant: its endpoints are gone with it. Its streams are deleted first, so
     * that nothing of it stays in the stores the tenants share.
     */
    Optional<Tenant> remove(String name) {
        Optional<Tenant> removed = find(name);
        removed.ifPresent(tenant -> {
            tenant.transmitter().streamManagementService().deleteStreams();
            tenantsByIssuer.remove(tenant.issuer());
            tenant.transmitter().close();
            LOG.infof("Tenant %s is gone", name);
        });
        return removed;
    }

    Optional<Tenant> find(String name) {
        return Optional.ofNullable(tenantsByIssuer.get(baseUrl + "/tenants/" + name));
    }

    Collection<Tenant> all() {
        return List.copyOf(tenantsByIssuer.values());
    }

    @Override
    public Optional<SsfTransmitter> resolve(String issuer) {
        return Optional.ofNullable(tenantsByIssuer.get(issuer)).map(Tenant::transmitter);
    }

    @Override
    public Result authenticate(SsfAuthenticationRequest request) {
        Tenant tenant = tenantsByIssuer.get(request.issuer());
        if (tenant == null) {
            return (request.authorization() != null) ? Result.rejected() : Result.missing();
        }
        // compares the token of this tenant, and of no other, in constant time; a
        // receiver with a token may do everything here
        return new FixedTokenSsfReceiverAuthenticator(Tenant.RECEIVER, tenant.receiverToken()).authenticate(request);
    }

    @PreDestroy
    void close() {
        tenantsByIssuer.values().forEach(tenant -> tenant.transmitter().close());
    }
}
