package io.quarkiverse.ssf.receiver.runtime.event;

import org.easyssf.core.event.SsfEventTypes;

import io.quarkiverse.ssf.receiver.runtime.SsfConfig;
import io.quarkiverse.ssf.receiver.runtime.SsfReceiverConfig;
import io.quarkus.runtime.configuration.ConfigurationException;

/**
 * Registers the event families and aliases of {@code quarkus.openid-ssf.*}
 * ({@link SsfConfig}) with easyssf, where every part of it resolves them, and then the
 * aliases of {@code quarkus.openid-ssf.receiver.event-aliases.*}, the deprecated place
 * for them. Registering is idempotent, so it is done wherever an alias may be needed
 * first.
 */
public final class SsfEventAliases {

    private SsfEventAliases() {
    }

    @SuppressWarnings("removal")
    public static void register(SsfConfig shared, SsfReceiverConfig config) {
        shared.apply();
        config.eventAliases().forEach((alias, uri) -> {
            try {
                SsfEventTypes.registerAlias(alias, uri);
            } catch (IllegalArgumentException e) {
                throw new ConfigurationException(
                        "quarkus.openid-ssf.receiver.event-aliases." + alias + ": " + e.getMessage(), e);
            }
        });
    }
}
