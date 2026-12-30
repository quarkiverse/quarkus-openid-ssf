package io.quarkiverse.ssf.transmitter.example.multitenant;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.inject.Inject;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import org.easyssf.core.caep.SsfCaepEvent;
import org.easyssf.core.event.SsfEventTypes;
import org.easyssf.core.event.SsfInitiatingEntity;
import org.easyssf.core.event.SsfSubject;

/**
 * What the operator of the application does with its tenants, and what happens to the
 * users of a tenant. It is open to everybody: this is a demo, an application would put it
 * behind its own security.
 */
@Path("/admin/tenants")
@Produces(MediaType.APPLICATION_JSON)
public class TenantResource {

    @Inject
    TenantDirectory tenants;

    @GET
    public List<Map<String, Object>> list() {
        return tenants.all().stream().map(tenant -> describe(tenant, false)).toList();
    }

    /**
     * Adds a tenant while the application runs. The answer has the token of its receiver,
     * which is shown this once.
     */
    @POST
    @Path("/{name}")
    public Response add(@PathParam("name") String name) {
        try {
            Tenant tenant = tenants.add(name, UUID.randomUUID().toString());
            return Response.status(Response.Status.CREATED).entity(describe(tenant, true)).build();
        } catch (IllegalStateException e) {
            return Response.status(Response.Status.CONFLICT).entity(Map.of("error", e.getMessage())).build();
        } catch (IllegalArgumentException e) {
            return Response.status(Response.Status.BAD_REQUEST).entity(Map.of("error", e.getMessage())).build();
        }
    }

    @DELETE
    @Path("/{name}")
    public Response remove(@PathParam("name") String name) {
        return tenants.remove(name).isPresent() ? Response.noContent().build()
                : Response.status(Response.Status.NOT_FOUND).build();
    }

    /**
     * All sessions of a user of the tenant are ended: the transmitter of that tenant, and
     * of no other, tells its receivers (CAEP 1.0, section 3.1).
     */
    @POST
    @Path("/{name}/users/{user}/revoke-sessions")
    public Response revokeSessions(@PathParam("name") String name, @PathParam("user") String user) {
        return tenants.find(name).map(tenant -> {
            // one SET for each stream of the tenant that gets the event
            List<String> sets = tenant.transmitter()
                    .publish(SsfCaepEvent.builder(SsfEventTypes.CAEP_SESSION_REVOKED)
                            .eventTimestamp(Instant.now())
                            .initiatingEntity(SsfInitiatingEntity.ADMIN)
                            .reasonAdmin("en", "Sessions ended by the operator of " + name)
                            .build(), SsfSubject.issSub(tenant.issuer(), user));
            return Response.ok(Map.<String, Object> of("tenant", name, "user", user, "sets", sets)).build();
        }).orElseGet(() -> Response.status(Response.Status.NOT_FOUND).build());
    }

    private static Map<String, Object> describe(Tenant tenant, boolean withToken) {
        Map<String, Object> description = new LinkedHashMap<>();
        description.put("name", tenant.name());
        description.put("issuer", tenant.issuer());
        description.put("ssf_configuration",
                tenant.issuer().replaceFirst("(https?://[^/]+)(/.*)", "$1/.well-known/ssf-configuration$2"));
        description.put("streams", tenant.transmitter().streamReaderService().getStreams(Tenant.RECEIVER).size());
        if (withToken) {
            description.put("receiver_token", tenant.receiverToken());
        }
        return description;
    }
}
