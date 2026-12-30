package io.quarkiverse.ssf.receiver.runtime.delivery.push;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.interceptor.Interceptor;

import org.easyssf.core.support.SsfUris;
import org.easyssf.receiver.push.SsfPushHandler;
import org.easyssf.receiver.push.SsfPushResponse;
import org.easyssf.receiver.transmitter.SsfTransmitters;
import org.jboss.logging.Logger;

import io.quarkiverse.ssf.receiver.runtime.SsfReceiverConfig;
import io.quarkiverse.ssf.receiver.runtime.SsfTransmitterConfig;
import io.quarkus.runtime.StartupEvent;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpHeaders;
import io.vertx.ext.web.Router;
import io.vertx.ext.web.RoutingContext;
import io.vertx.ext.web.handler.BodyHandler;

/**
 * The push endpoints (RFC 8935): Vert.x routes that hand every request to easyssf's
 * {@link SsfPushHandler}, registered when a configured transmitter delivers by PUSH. By
 * {@code push.endpoints} there is one route at {@code push.endpoint-path} for all
 * transmitters, where the issuer of a SET tells its transmitter, one for each transmitter
 * at the endpoint path followed by its name, or both.
 *
 * <p>
 * The {@code Authorization} header is checked before the body is read, so only the
 * transmitter makes the endpoint read a SET: at the endpoint of a transmitter always, at
 * the shared one unless the transmitters expect different headers, which then depend on
 * the issuer of the SET. The endpoint of a transmitter rejects a SET of another
 * transmitter as {@code invalid_issuer} and answers a name that is not the one of a
 * transmitter that pushes with {@code 404}.
 *
 * <p>
 * A SET is verified and handled before the transmitter gets its {@code 202}: a failing
 * handler yields {@code 500} and the transmitter delivers the SET again. The handler runs
 * on a worker thread, as verifying a SET may fetch keys.
 */
@ApplicationScoped
public class SsfPushRoute {

    /** The path parameter with the name of the transmitter. */
    static final String TRANSMITTER_NAME = "ssfTransmitterName";

    /** Set by the header check of a transmitter endpoint: the issuer of its transmitter. */
    private static final String TRANSMITTER_ISSUER = SsfPushRoute.class.getName() + ".transmitterIssuer";

    private static final Logger LOG = Logger.getLogger(SsfPushRoute.class);

    @Inject
    SsfReceiverConfig config;

    @Inject
    Instance<SsfPushHandler> pushHandler;

    @Inject
    Instance<SsfTransmitters> transmitters;

    /**
     * The push handler, once a worker thread has created it and the transmitters it asks
     * for the expected headers. The header check runs on the event loop, which must not
     * create them: the stores of a transmitter may open the database. Until then, for a
     * request that arrives while the application starts, the header is checked with the
     * body.
     */
    private volatile SsfPushHandler initialized;

    /** The issuers of the transmitters that have an endpoint of their own, by their names. */
    private Map<String, String> issuersByName = Map.of();

    private boolean registered;

    public void registerRoute(@Observes Router router) {
        if (!config.enabled()) {
            return;
        }
        Map<String, SsfTransmitterConfig> pushing = new LinkedHashMap<>();
        config.configuredTransmitters().forEach((name, transmitter) -> {
            if (transmitter.deliveryMethod() == SsfTransmitterConfig.DeliveryMethod.PUSH) {
                pushing.put(name, transmitter);
            }
        });
        if (pushing.isEmpty()) {
            LOG.debug("No SSF transmitter delivers by PUSH, not registering the push endpoint");
            return;
        }
        registered = true;
        String path = config.push().endpointPath();
        SsfReceiverConfig.Endpoints endpoints = config.push().endpoints();
        if (endpoints.isShared()) {
            LOG.infof("Registering the SSF push endpoint at %s", path);
            // a route of its own: Vert.x takes no body handler after another handler of a route
            router.post(path).handler(this::authenticate);
            router.post(path)
                    .handler(BodyHandler.create().setBodyLimit(SsfPushHandler.MAX_SET_SIZE + 1L))
                    .blockingHandler(this::handle);
        }
        if (endpoints.isPerTransmitter()) {
            String transmitterPath = (path.endsWith("/") ? path : path + "/") + ":" + TRANSMITTER_NAME;
            Map<String, String> issuers = new LinkedHashMap<>();
            pushing.forEach((name, transmitter) -> {
                // a transmitter without issuer fails the start where the transmitters are built
                transmitter.transmitterIssuer().filter(issuer -> !issuer.isBlank())
                        .ifPresent(issuer -> issuers.put(name, issuer));
                warnIfStreamNamesAnotherEndpoint(name, transmitter, path, endpoints);
            });
            this.issuersByName = Map.copyOf(issuers);
            LOG.infof("Registering the SSF push endpoints at %s for the transmitters %s",
                    transmitterPath.replace(":" + TRANSMITTER_NAME, "<name>"), issuers.keySet());
            router.post(transmitterPath).handler(this::authenticateTransmitter);
            router.post(transmitterPath)
                    .handler(BodyHandler.create().setBodyLimit(SsfPushHandler.MAX_SET_SIZE + 1L))
                    .blockingHandler(this::handle);
        }
    }

    /**
     * A stream the receiver manages tells the transmitter where to push. Where only the
     * endpoints per transmitter exist, a URL that does not end with the path of the
     * transmitter is most likely the one of the shared endpoint, which is not there. A
     * warning and no error: a reverse proxy may map another path to this one.
     */
    private static void warnIfStreamNamesAnotherEndpoint(String name, SsfTransmitterConfig transmitter, String path,
            SsfReceiverConfig.Endpoints endpoints) {
        URI deliveryEndpointUrl = transmitter.push().deliveryEndpointUrl().orElse(null);
        if (endpoints.isShared() || deliveryEndpointUrl == null || deliveryEndpointUrl.getPath() == null) {
            return;
        }
        String expected = (path.endsWith("/") ? path : path + "/") + name;
        if (!deliveryEndpointUrl.getPath().endsWith(expected)) {
            LOG.warnf("The push delivery endpoint URL of the SSF transmitter '%s', %s, does not end with %s, the path "
                    + "of the push endpoint of that transmitter. The shared endpoint at %s is switched off "
                    + "(quarkus.openid-ssf.receiver.push.endpoints).", name, SsfUris.forMessage(deliveryEndpointUrl), expected,
                    path);
        }
    }

    /** The shared endpoint: the header is checked before the body is read where it does not depend on the SET. */
    void authenticate(RoutingContext ctx) {
        SsfPushHandler handler = initialized;
        SsfPushResponse rejected = (handler != null) ? handler.authenticate(authorization(ctx)) : null;
        if (rejected != null) {
            respond(ctx, rejected);
            return;
        }
        ctx.next();
    }

    /** The endpoint of a transmitter: its header is checked before the body is read. */
    void authenticateTransmitter(RoutingContext ctx) {
        String issuer = issuersByName.get(ctx.pathParam(TRANSMITTER_NAME));
        if (issuer == null) {
            ctx.response().setStatusCode(404).end();
            return;
        }
        SsfPushHandler handler = initialized;
        SsfPushResponse rejected = (handler != null) ? handler.authenticate(issuer, authorization(ctx)) : null;
        if (rejected != null) {
            respond(ctx, rejected);
            return;
        }
        ctx.put(TRANSMITTER_ISSUER, issuer);
        ctx.next();
    }

    void handle(RoutingContext ctx) {
        Buffer buffer = ctx.body().buffer();
        byte[] body = (buffer != null) ? buffer.getBytes() : new byte[0];
        String issuer = ctx.get(TRANSMITTER_ISSUER);
        SsfPushHandler handler = pushHandler();
        respond(ctx, (issuer != null) ? handler.handle(issuer, authorization(ctx), body)
                : handler.handle(authorization(ctx), body));
    }

    /** Called on a worker thread, or on startup. */
    private SsfPushHandler pushHandler() {
        SsfPushHandler handler = initialized;
        if (handler == null) {
            handler = pushHandler.get();
            transmitters.get();
            initialized = handler;
        }
        return handler;
    }

    /** After the receiver started its transmitters: the header is checked first from the first request on. */
    void initialize(@Observes @Priority(Interceptor.Priority.LIBRARY_AFTER) StartupEvent event) {
        if (registered) {
            pushHandler();
        }
    }

    private static String authorization(RoutingContext ctx) {
        return ctx.request().getHeader(HttpHeaders.AUTHORIZATION);
    }

    private static void respond(RoutingContext ctx, SsfPushResponse response) {
        ctx.response().setStatusCode(response.status());
        if (response.body() == null) {
            ctx.response().end();
            return;
        }
        byte[] content = response.body().getBytes(StandardCharsets.UTF_8);
        ctx.response()
                .putHeader(HttpHeaders.CONTENT_TYPE, SsfPushResponse.CONTENT_TYPE)
                .putHeader(HttpHeaders.CONTENT_LANGUAGE, SsfPushResponse.CONTENT_LANGUAGE)
                .end(Buffer.buffer(content));
    }
}
