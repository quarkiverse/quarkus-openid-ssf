package io.quarkiverse.ssf.transmitter.runtime.http;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSession;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

import org.easyssf.transmitter.http.SsfEndpointRequest;
import org.easyssf.transmitter.http.SsfEndpointResponse;
import org.easyssf.transmitter.http.SsfTransmitterEndpoints;
import org.jboss.logging.Logger;

import io.quarkiverse.ssf.transmitter.runtime.SsfTransmitterConfig;
import io.quarkus.vertx.http.runtime.filters.Filters;
import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.ext.web.RoutingContext;

/**
 * Serves the {@link SsfTransmitterEndpoints endpoints} of the transmitters with Vert.x:
 * transmitter metadata, JWK Set, stream management and poll delivery. The counterpart of
 * easyssf's {@code SsfTransmitterMvcEndpoints} for Spring MVC.
 *
 * <p>
 * Where the endpoints are is not configured: a transmitter is reached below its issuer,
 * and transmitters may come and go. So this is a filter that sees every request and
 * takes the ones whose URL names an endpoint of a transmitter that is known; every other
 * request goes on to the application. It runs ahead of the authentication of Quarkus, as
 * the endpoints authenticate a receiver themselves, with the
 * {@code SsfReceiverAuthenticator}: a bearer token of a receiver is not one the security
 * of the application has to know.
 *
 * <p>
 * On the event loop a request is only looked at by its path
 * ({@link SsfTransmitterEndpoints#mayHandle(String)}), which every request of the
 * application is. Whether a transmitter is known for it
 * ({@link SsfTransmitterEndpoints#handles(URI)}) is asked on a worker thread, as an
 * {@code SsfTransmitterResolver} of the application may look into a database, and so is
 * the request handled. How large its body may be say the endpoints
 * ({@code endpoints.max-request-size}).
 */
@ApplicationScoped
public class SsfTransmitterRoute {

    /**
     * Ahead of CORS (300) and authentication (200) of
     * {@code io.quarkus.vertx.http.runtime.security.SecurityHandlerPriorities}; the higher
     * runs first. Ahead of CORS, as the CORS filter of the application
     * ({@code quarkus.http.cors}) is for the paths of the application: it would let a page
     * of an origin the application permits ask the endpoints that need a token, and
     * refuse the metadata to every other origin, which may be read from any. What a page
     * of another origin may ask of a transmitter is said by its endpoints. A request that
     * is none for a transmitter goes on to the CORS filter as before.
     */
    static final int PRIORITY = 350;

    private static final Logger LOG = Logger.getLogger(SsfTransmitterRoute.class);

    @Inject
    SsfTransmitterConfig config;

    @Inject
    Vertx vertx;

    /** Set once the application has started and built its transmitters, never on the event loop. */
    private volatile SsfTransmitterEndpoints endpoints;

    void register(@Observes Filters filters) {
        if (!config.enabled() || !config.endpoints().enabled()) {
            LOG.debug("The endpoints of the SSF transmitter are not served");
            return;
        }
        filters.register(this::handle, PRIORITY);
    }

    /** Called when the application has started. */
    public void serve(SsfTransmitterEndpoints endpoints) {
        if (config.endpoints().enabled()) {
            this.endpoints = endpoints;
        }
    }

    void handle(RoutingContext ctx) {
        SsfTransmitterEndpoints endpoints = this.endpoints;
        HttpServerRequest request = ctx.request();
        // by the path alone on the event loop; the transmitters are asked on a worker thread
        URI uri = (endpoints != null && SsfTransmitterEndpoints.mayHandle(request.path())) ? uri(request) : null;
        if (uri == null) {
            ctx.next();
            return;
        }
        vertx.executeBlocking(() -> endpoints.handles(uri), false)
                .onFailure(ctx::fail)
                .onSuccess(handles -> {
                    if (handles) {
                        read(ctx, endpoints, uri);
                    } else {
                        ctx.next();
                    }
                });
    }

    /**
     * Reads the body, one byte more than the endpoints take at most: they answer a body
     * that is too large with 413, and the rest of it is not kept.
     */
    private void read(RoutingContext ctx, SsfTransmitterEndpoints endpoints, URI uri) {
        HttpServerRequest request = ctx.request();
        int limit = endpoints.getMaxRequestSize() + 1;
        Buffer body = Buffer.buffer();
        // all on the event loop of the request
        boolean[] handedOver = { false };
        request.handler(chunk -> {
            if (handedOver[0]) {
                return;
            }
            body.appendBuffer(chunk);
            if (body.length() >= limit) {
                handedOver[0] = true;
                handle(ctx, endpoints, uri, body.slice(0, limit));
            }
        });
        request.endHandler(end -> {
            if (!handedOver[0]) {
                handedOver[0] = true;
                handle(ctx, endpoints, uri, body);
            }
        });
        request.exceptionHandler(ctx::fail);
        // Quarkus hands a request on paused, until a handler asks for its body
        request.resume();
    }

    private void handle(RoutingContext ctx, SsfTransmitterEndpoints endpoints, URI uri, Buffer body) {
        HttpServerRequest request = ctx.request();
        SsfEndpointRequest endpointRequest = new SsfEndpointRequest(request.method().name(), uri, headers(request),
                (body.length() > 0) ? body.toString(StandardCharsets.UTF_8) : null, clientCertificate(request));
        vertx.executeBlocking(() -> endpoints.handle(endpointRequest), false)
                .onFailure(ctx::fail)
                .onSuccess(response -> respond(ctx, response));
    }

    private static void respond(RoutingContext ctx, SsfEndpointResponse response) {
        ctx.response().setStatusCode(response.status());
        response.headers().forEach(ctx.response()::putHeader);
        if (response.body() == null) {
            ctx.response().end();
            return;
        }
        ctx.response().end(Buffer.buffer(response.body().getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * The URL as the receiver called it, {@code null} if it is none the transmitters
     * could be asked with. Behind a reverse proxy it is the URL of the forwarded headers,
     * where the application honours them ({@code quarkus.http.proxy.*}).
     */
    private static URI uri(HttpServerRequest request) {
        try {
            URI uri = URI.create(request.absoluteURI());
            return (uri.getHost() != null && uri.getRawPath() != null && !uri.getRawPath().isEmpty()) ? uri : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Of a header with several values the first. */
    private static Map<String, String> headers(HttpServerRequest request) {
        Map<String, String> headers = new LinkedHashMap<>();
        request.headers().forEach(header -> headers.putIfAbsent(header.getKey(), header.getValue()));
        return headers;
    }

    /**
     * The certificate of the TLS client, as Vert.x has it. Where a proxy ends TLS the
     * application does not see it, and a token bound to it is refused.
     */
    private static X509Certificate clientCertificate(HttpServerRequest request) {
        SSLSession session = request.sslSession();
        if (session == null) {
            return null;
        }
        try {
            Certificate[] chain = session.getPeerCertificates();
            return (chain.length > 0 && chain[0] instanceof X509Certificate certificate) ? certificate : null;
        } catch (SSLPeerUnverifiedException e) {
            return null;
        }
    }
}
