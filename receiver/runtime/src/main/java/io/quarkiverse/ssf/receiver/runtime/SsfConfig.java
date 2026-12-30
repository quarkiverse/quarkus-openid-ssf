package io.quarkiverse.ssf.receiver.runtime;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.easyssf.core.SsfSettings;
import org.easyssf.core.SsfSettingsException;

import io.quarkus.runtime.annotations.ConfigDocMapKey;
import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.quarkus.runtime.configuration.ConfigurationException;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithParentName;

/**
 * What an application settles once at {@code quarkus.openid-ssf.*} for its receiver and
 * its transmitter alike: the event types of its own, as easyssf keeps what is registered
 * once for both ({@link SsfSettings}). The transmitter extension maps the same properties
 * with an interface of its own, so that neither needs the other.
 */
@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "quarkus.openid-ssf")
public interface SsfConfig {

    /**
     * Families of event types of the application, or of a profile that is still a draft,
     * by the name they are referred to with. A family is given by its namespace alone, or
     * by {@code namespace} and {@code event-types}:
     *
     * <pre>
     *   quarkus.openid-ssf.event-families.acme=https://events.acme.example/
     *   quarkus.openid-ssf.event-families.wise.namespace=https://schemas.openid.net/secevent/wise/event-type/
     *   quarkus.openid-ssf.event-families.wise.event-types=workload-disabled,credential-issued
     * </pre>
     *
     * <p>
     * A family that is named here can be named where {@code caep}, {@code risc},
     * {@code scim} and {@code ssf} can: for the age of its SETs
     * ({@code quarkus.openid-ssf.receiver.set-validation.event-max-age}), and for all its
     * event types where event types are listed. The name or the namespace of another
     * family, or a name that is an alias of an event type, fails the start.
     */
    @ConfigDocMapKey("family")
    Map<String, EventFamily> eventFamilies();

    /**
     * Aliases for event type URIs, usable wherever an event type is named, by the
     * receiver and by the transmitter:
     *
     * <pre>
     *   quarkus.openid-ssf.event-aliases.AcmeLogin=https://events.acme.example/login
     * </pre>
     *
     * <p>
     * They add to the built-in aliases of the SSF, CAEP, RISC and SCIM event types (for
     * example {@code CaepSessionRevoked}, {@code RiscAccountDisabled},
     * {@code ScimProvCreateFull}) and cannot redefine one; a conflicting alias fails the
     * start.
     */
    @ConfigDocMapKey("alias")
    Map<String, String> eventAliases();

    /** A family of event types: its namespace alone as the value of the family, or these two. */
    interface EventFamily {

        /**
         * What the URIs of the event types of the family start with, ending in {@code /}
         * or {@code :}, as the value of the family itself.
         */
        @WithParentName
        Optional<String> value();

        /**
         * What the URIs of the event types of the family start with, ending in {@code /}
         * or {@code :}.
         */
        Optional<String> namespace();

        /**
         * The event types of the family, each by what follows the namespace in its URI,
         * {@code workload-disabled} for instance. Each gets an alias, the name of the
         * family and its own in Pascal case ({@code WiseWorkloadDisabled}), and all of
         * them are named together by the name of the family where event types are
         * listed.
         */
        Optional<List<String>> eventTypes();
    }

    /**
     * Registers the families and the aliases with easyssf, which has to happen before
     * anything resolves an event type or reads a property that names a family. What is
     * registered already with the same value, by the transmitter extension for instance, is
     * left as it is.
     *
     * @throws ConfigurationException for what easyssf refuses, with the name of its property
     */
    default void apply() {
        try {
            SsfSettings.Builder settings = SsfSettings.builder().eventAliases(eventAliases());
            eventFamilies().forEach((name, family) -> {
                if (family.value().isPresent() == family.namespace().isPresent()) {
                    throw new ConfigurationException("quarkus.openid-ssf.event-families." + name + ": a family is "
                            + "given by its namespace, either as its value or as quarkus.openid-ssf.event-families."
                            + name + ".namespace");
                }
                settings.eventFamily(name, family.value().or(family::namespace).orElseThrow(),
                        family.eventTypes().orElse(List.of()));
            });
            settings.build().apply();
        } catch (SsfSettingsException e) {
            String property = switch (e.setting()) {
                case EVENT_FAMILY -> "quarkus.openid-ssf.event-families.";
                case EVENT_ALIAS -> "quarkus.openid-ssf.event-aliases.";
            };
            throw new ConfigurationException(property + e.name() + "=" + e.value() + ": " + e.getMessage(), e);
        }
    }
}
