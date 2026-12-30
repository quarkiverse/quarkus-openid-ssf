# Transmitter examples

Three applications with the transmitter extension, ported from the examples of easyssf's Spring
Boot starter. No Docker, no Keycloak: Quarkus applications on one machine. Like the extension
they are a testbed: built with `-Ptransmitter` only, against a local install of easyssf, and not
published.

| | Port | |
|---|---|---|
| [`example-transmitter/`](example-transmitter) | 9003 | The place to start: the extension, one receiver and a database. Stands on its own. |
| [`example-multi-tenant-transmitter/`](example-multi-tenant-transmitter) | 9002 | One application, a transmitter for each tenant, added and removed while it runs. Stands on its own. |
| [`example-relay/`](example-relay) | 9004 | A receiver and a transmitter in one: it hears from `example-transmitter` and tells the services behind it. |

Build all of them from the root of the repository:

```sh
mvn -Ptransmitter install -DskipTests
```

## Just a transmitter

`example-transmitter` is what the extension makes of an application without anything else: an
issuer, the events it supports and one receiver under `quarkus.openid-ssf.transmitter` in
[`application.properties`](example-transmitter/src/main/resources/application.properties), and one
class, [`EventResource`](example-transmitter/src/main/java/io/quarkiverse/ssf/transmitter/example/transmitter/EventResource.java),
which stands for whatever in an application knows that something happened to a user and calls
`SsfTransmitter.publish`. Because the application has a datasource, streams and SETs that were not
delivered are kept in its database, a file of H2 under `target`; with `quarkus-smallrye-health` and
Micrometer the transmitter has a health check and metrics.

```sh
cd transmitter/examples/example-transmitter
java -jar target/quarkus-app/quarkus-run.jar
```

A receiver finds the transmitter, creates a stream it will poll, and fetches what happens:

```sh
T=http://localhost:9003
curl -s $T/.well-known/ssf-configuration | jq '{issuer, configuration_endpoint, delivery_methods_supported}'

# the receiver "demo" of the configuration, with its token
STREAM=$(curl -s -X POST $T/streams -H 'Authorization: Bearer demo-token' -H 'Content-Type: application/json' \
  -d '{"delivery":{"method":"urn:ietf:rfc:8936"},"events_requested":["https://schemas.openid.net/secevent/caep/event-type/session-revoked"]}')
POLL=$(echo "$STREAM" | jq -r .delivery.endpoint_url)

# something happens to a user
curl -s -X POST $T/users/alice/revoke-sessions | jq

# the receiver fetches the SET and looks into it
SETS=$(curl -s -X POST "$POLL" -H 'Authorization: Bearer demo-token' -H 'Content-Type: application/json' -d '{}')
echo "$SETS" | jq -r '.sets[]' | cut -d. -f2 | jq -R 'gsub("-";"+") | gsub("_";"/") | @base64d | fromjson'

# and acknowledges it
JTI=$(echo "$SETS" | jq -r '.sets | keys[0]')
curl -s -X POST "$POLL" -H 'Authorization: Bearer demo-token' -H 'Content-Type: application/json' \
  -d "{\"ack\":[\"$JTI\"]}" | jq
```

What the application says about its transmitter:

```sh
curl -s $T/q/health/well | jq '.checks[] | select(.name == "SSF transmitter")'
curl -s $T/q/metrics | grep easyssf_transmitter
```

Stop the application and start it again: the stream is still there
(`curl -s $T/streams -H 'Authorization: Bearer demo-token' | jq`), and so is a SET that was not
fetched yet. For a stream that is pushed to, give `delivery` the method `urn:ietf:rfc:8935` and an
`endpoint_url`. A transmitter pushes over https only; this example lets it push to any `http` URL
(`insecure-push-endpoint-urls=http://*`), which is for trying things out. The signing key is
generated on every start, as the log says; an application sets `signing.jwk-location`.

## Several tenants

`example-multi-tenant-transmitter` has nothing under `quarkus.openid-ssf.transmitter`. Its
[`TenantDirectory`](example-multi-tenant-transmitter/src/main/java/io/quarkiverse/ssf/transmitter/example/multitenant/TenantDirectory.java)
is two beans the extension asks with the issuer of a request: an `SsfTransmitterResolver` (which
transmitter is that?) and an `SsfReceiverAuthenticator` (which receiver of that tenant is
calling?). The transmitters are built by the application with the stores and the pusher of the
extension. The issuer of a tenant is the base URL and `/tenants/<name>`.

```sh
cd transmitter/examples/example-multi-tenant-transmitter
java -jar target/quarkus-app/quarkus-run.jar
```

```sh
T=http://localhost:9002
curl -s $T/admin/tenants | jq
curl -s $T/.well-known/ssf-configuration/tenants/acme | jq '{issuer, configuration_endpoint}'

# the token of a receiver of one tenant is no token at another
curl -s -o /dev/null -w '%{http_code}\n' $T/tenants/acme/streams -H 'Authorization: Bearer acme-token'    # 200
curl -s -o /dev/null -w '%{http_code}\n' $T/tenants/globex/streams -H 'Authorization: Bearer acme-token'  # 401

# a tenant is added while the application runs; its token is shown this once
TOKEN=$(curl -s -X POST $T/admin/tenants/initech | jq -r .receiver_token)
POLL=$(curl -s -X POST $T/tenants/initech/streams -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"delivery":{"method":"urn:ietf:rfc:8936"},"events_requested":["https://schemas.openid.net/secevent/caep/event-type/session-revoked"]}' | jq -r .delivery.endpoint_url)
curl -s -X POST $T/admin/tenants/initech/users/alice/revoke-sessions | jq
curl -s -X POST "$POLL" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d '{}' \
  | jq -r '.sets[]' | cut -d. -f2 | jq -R 'gsub("-";"+") | gsub("_";"/") | @base64d | fromjson | {iss, aud}'

# and removed: its endpoints are gone with it
curl -s -X DELETE $T/admin/tenants/initech
curl -s -o /dev/null -w '%{http_code}\n' $T/.well-known/ssf-configuration/tenants/initech   # 404
```

## Receiver and transmitter in one

`example-relay` has both extensions. Upstream it is the receiver `demo` of `example-transmitter`:
it creates a stream there when it starts and has SETs pushed to `/ssf/push`. Downstream it is a
transmitter with an issuer of its own, for the services behind it.
[`EventRelay`](example-relay/src/main/java/io/quarkiverse/ssf/transmitter/example/relay/EventRelay.java)
is an `SsfEventHandler` that publishes every event it receives again, under the idempotency key of
the SET it came in.

Start `example-transmitter` first, then:

```sh
cd transmitter/examples/example-relay
java -jar target/quarkus-app/quarkus-run.jar
```

```sh
T=http://localhost:9003
R=http://localhost:9004

# the relay has its stream at the transmitter
curl -s $T/streams -H 'Authorization: Bearer demo-token' | jq '.[].delivery'

# a service behind the relay creates a stream there, with the token the relay knows it by
POLL=$(curl -s -X POST $R/streams -H 'Authorization: Bearer example-service-token' -H 'Content-Type: application/json' \
  -d '{"delivery":{"method":"urn:ietf:rfc:8936"},"events_requested":["https://schemas.openid.net/secevent/caep/event-type/session-revoked"]}' | jq -r .delivery.endpoint_url)

# something happens at the transmitter
curl -s -X POST $T/users/alice/revoke-sessions | jq

# the service gets a SET of the relay about the same user
curl -s -X POST "$POLL" -H 'Authorization: Bearer example-service-token' -H 'Content-Type: application/json' -d '{}' \
  | jq -r '.sets[]' | cut -d. -f2 | jq -R 'gsub("-";"+") | gsub("_";"/") | @base64d | fromjson'
```

The SET the service gets has the issuer `http://localhost:9004` and a `jti` of its own; its
`sub_id` still names the user as the transmitter does (`iss` `http://localhost:9003`, `sub`
`alice`).

Both sides of easyssf have a class named `SsfTransmitter`. The one `EventRelay` injects is
`org.easyssf.transmitter.SsfTransmitter`, the transmitter the application is.

## What is left out

The Spring examples also have an authorization server that is a transmitter and an OAuth 2.0
client that logs users in with it. Quarkus has no authorization server; the counterpart would be
an application with `quarkus-oidc` whose receivers are clients of its tenant
(`receivers.<name>.oidc-tenant`), which needs an identity provider to run against.
