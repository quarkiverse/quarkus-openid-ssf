package io.quarkiverse.ssf.receiver.runtime.event;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.easyssf.core.event.SsfEventTypes;
import org.easyssf.receiver.event.SsfEventAction;
import org.easyssf.receiver.event.SsfEventActionHandler;
import org.easyssf.receiver.event.SsfLoggingEventAction;

import io.quarkiverse.ssf.receiver.runtime.SsfReceiverConfig;
import io.quarkus.runtime.configuration.ConfigurationException;

/**
 * Makes the handler of {@code quarkus.openid-ssf.receiver.event-actions.*}: every event
 * type is mapped to the {@link SsfEventAction} of the name the configuration gives it.
 * The counterpart of what easyssf's Spring Boot starter does with
 * {@code easyssf.receiver.event-actions}, without its actions for the sessions of an
 * application that logs users in and without its defaults, as the extension has no
 * sessions of its own: such an action is a bean of the application here.
 */
public final class SsfEventActions {

    /** The name of the action that does nothing, to switch an entry of another source off. */
    public static final String IGNORE = "ignore";

    private static final String PREFIX = "quarkus.openid-ssf.receiver.event-actions.";

    private SsfEventActions() {
    }

    /**
     * @param config the configuration of the receiver
     * @param actions the actions of the application, the ones to prefer first: of two
     *        with one name the first is taken
     * @return the handler that applies to every event the action its type is mapped to
     * @throws ConfigurationException if a key is no event type or a value no action
     */
    public static SsfEventActionHandler handler(SsfReceiverConfig config, List<SsfEventAction> actions) {
        SsfEventAliases.register(config);
        Map<String, SsfEventAction> byName = new LinkedHashMap<>();
        actions.forEach(action -> byName.putIfAbsent(action.name(), action));
        byName.putIfAbsent(SsfLoggingEventAction.NAME, new SsfLoggingEventAction());
        Set<String> known = new TreeSet<>(byName.keySet());
        known.add(IGNORE);
        Map<String, SsfEventAction> mapped = new LinkedHashMap<>();
        resolve(config.eventActions()).forEach((eventType, name) -> {
            if (IGNORE.equals(name)) {
                return;
            }
            SsfEventAction action = byName.get(name);
            if (action == null) {
                throw new ConfigurationException(property(eventType) + "=" + name + ": there is no such action. Known "
                        + "are " + known + "; an application adds one as a SsfEventAction bean with that name");
            }
            mapped.put(eventType, action);
        });
        return new SsfEventActionHandler(mapped);
    }

    /**
     * The name of the action of each event type, by its URI and in lower case with
     * hyphens, as easyssf reads such a map: an alias is found whatever its case is, as an
     * environment variable does not keep it.
     */
    static Map<String, String> resolve(Map<String, String> eventActions) {
        try {
            return SsfEventActionHandler.resolveActionNames(eventActions);
        } catch (SsfEventActionHandler.UnknownEventTypeException e) {
            throw new ConfigurationException(PREFIX + quoted(e.eventType()) + ": " + e.getMessage()
                    + ". An alias of the application is declared with quarkus.openid-ssf.receiver.event-aliases", e);
        }
    }

    private static String property(String eventType) {
        String alias = SsfEventTypes.aliasOf(eventType);
        return PREFIX + ((alias != null && !alias.equals(eventType)) ? alias : quoted(eventType));
    }

    private static String quoted(String key) {
        return (key.indexOf('.') >= 0 || key.indexOf(':') >= 0) ? "\"" + key + "\"" : key;
    }
}
