# Changelog

## 0.9.0 (unreleased)

easyssf 0.9.0 (currently built against 0.9.0-SNAPSHOT): the events of a
transmitter are scoped to the issuers it is responsible for, the receiver can
authenticate at the token endpoint without a secret, and every transmitter can
have a push endpoint of its own.

### Security

- The events of a transmitter only take effect on the sessions and access
  tokens of the issuers it is responsible for: its own, the `iss` of its SETs,
  and those of the new property `subject-issuers`. easyssf's
  `SsfSessionTerminationEventHandler` and `SsfTokenRevocationEventHandler`
  ignore an event whose subject names another issuer, with a warning, and match
  a subject that names no issuer (`email`, `phone_number`, `opaque`, `scim`)
  within the issuers of the transmitter. Before, a transmitter was trusted for
  every subject it named, so with several transmitters the one of a tenant
  could end the sessions and revoke the tokens of the users of another.
  **Changed behaviour:** a transmitter that is not the issuer of the tokens and
  sessions, an SSF service next to the identity provider, has to be given that
  issuer with `quarkus.openid-ssf.receiver.subject-issuers`
  (`quarkus.openid-ssf.receiver.<name>.subject-issuers`); its events are
  ignored otherwise. A `SsfSessionTerminator` of the application that only
  implements `terminateSessions(SsfSubject)` keeps working, but still matches
  subjects without issuer across issuers: implement
  `terminateSessions(SsfSubject, Set<String>)` and pass the issuers to
  `SsfSubjectClaimsMatcher.matches`. Handlers read them with
  `SsfEventContext.subjectIssuers()`.
- `oauth2.token-endpoint` has to pass the URI policy of the transmitter like
  the other endpoints: `https`, or `http` on loopback addresses, unless
  `allow-insecure-http` is set. The application does not start otherwise.
- The push endpoint checks the `Authorization` header before it reads the
  body, so a caller without the expected header no longer makes it read up to
  256 KiB: always at the endpoint of a transmitter (see Added), and at the
  shared endpoint of a receiver with a single transmitter. With several
  transmitters the shared endpoint still reads the SET first, as its issuer
  tells which header to expect.
- The `Authorization` header of the push endpoint can no longer end up in the
  log and the health details (`streamRegistrationError`) when a transmitter
  echoes a rejected stream configuration: the message of an
  `SsfStreamException` carries the error code and description of the
  transmitter only, not its response body.
- The `transmitter` tag of `easyssf.receiver.sets` is `unknown` for a rejected
  SET whose `iss` is not a transmitter of the receiver. It took the unverified
  `iss` as it was, so every caller of the push endpoint could create meters.

### Added

- `push.endpoints`: `per-transmitter` gives every transmitter that delivers by
  PUSH an endpoint at the endpoint path followed by its name
  (`/ssf/push/default`, `/ssf/push/<name>`), `both` keeps the shared endpoint
  as well, `shared` (the default) changes nothing. The endpoint of a
  transmitter checks its `push.expected-auth-header` before the body is read,
  rejects a valid SET of another transmitter as `invalid_issuer` and answers
  another name with `404`.
- `oauth2.client-auth-method=private-key-jwt` (`private_key_jwt`, RFC 7523):
  the receiver authenticates with a JWT signed with the RSA or EC key of
  `oauth2.private-key-jwt.private-key`, a PEM file, a `classpath:` resource or
  the PEM content in PKCS#8, with `private-key-password`, `key-id`,
  `algorithm` and `audience`.
- `oauth2.client-auth-method=client-assertion` (RFC 7523, section 2.2): the
  receiver authenticates with a JWT the platform issued for it, such as the
  projected service account token of a Kubernetes pod, read from
  `oauth2.client-assertion.file` with every token request or provided by a
  `SsfClientAssertionProvider` bean. `oauth2.client-id` is optional there.
- `oauth2.client-auth-method=tls-client-auth` (RFC 8705): the receiver
  authenticates with its TLS client certificate.
- `http.tls-configuration-name`: the TLS configuration (`quarkus.tls.<name>.*`)
  of all calls to the transmitters and the token endpoint, for the client
  certificate of mutual TLS, certificate-bound access tokens and a trust store
  of one's own. The extension depends on `quarkus-tls-registry` for it.
- `poll.allow-empty-response`, for a transmitter that answers a poll without
  SETs with an empty body or without `sets`, see Changed.

### Changed

- The extension is built and tested against easyssf 0.9.0 (was 0.8.0).
- The default of `set-validation.accepted-algorithms` is `RS256`, `RS384`,
  `RS512`, `PS256`, `PS384`, `PS512`, `ES384` and `ES512` (was `RS256` only),
  the default of easyssf: the CAEP Interoperability Profile no longer asks for
  `RS256`. Set `RS256` for the former behaviour. Algorithms on 256-bit elliptic
  curves (`ES256`, `EdDSA`, ...) still have to be configured and are logged
  with a warning, as they are being deprecated for JOSE.
- A poll response has to be one (RFC 8936, section 2.3): a JSON object with a
  `sets` object. A `200` with an empty body, another document or no `sets`
  fails the poll like a failed request and turns the health check `DOWN`,
  where it counted as a poll without SETs before; `poll.allow-empty-response`
  accepts an answer without `sets`.
- A SET of a poll response that fails unexpectedly, in a store for instance,
  no longer fails the poll: it is left unacknowledged and shown as `pollError`
  in the health check, and the SETs that came with it are handled.
- A SET whose `jti` is longer than 255 characters is rejected as
  `invalid_request`.
- `client_secret_basic` form-urlencodes client id and secret before they are
  Base64-encoded (RFC 6749, section 2.3.1). Nothing changes for credentials of
  letters, digits, `-`, `_`, `.` and `*`.
- A stream the receiver manages with PUSH delivery and
  `push.expected-auth-header` is updated at the transmitter on every start,
  unless the transmitter returns that header in the stream configuration, so
  that a changed header reaches an existing stream.
- A configured `transmitter-access-token` is no longer sent a second time
  after a `401`.
- A user event such as `CaepCredentialChange` given to easyssf's
  `SsfTokenRevocationEventHandler` revokes all tokens of the user, also when
  its subject names a session.
- The conformance tests run `release-v5.3.5` of the OpenID conformance suite
  (was `release-v5.3.2`), the default of easyssf 0.9.0.

### Fixed

- SETs are no longer rejected with `invalid_key` while the JWK Set of the
  transmitter cannot be retrieved; they are left for a redelivery (`503` on
  PUSH, unacknowledged on POLL).
- The timeout of calls to the transmitters covers the whole response, not only
  its head, so a transmitter that sends the body late no longer holds up the
  poller or the shutdown.
- On shutdown the poller sends all pending acknowledgements, not only the
  first 1000, within 5 seconds, and a failing acknowledgement store no longer
  keeps the other transmitters from stopping.
- With long polling, a SET that could not be handled no longer makes the
  poller send the next request at once, again and again.
- A verification SET that is delivered again is no longer rejected with
  `invalid_state`, and a verification request that was never answered is
  forgotten after 5 minutes instead of blocking later verifications.

## 0.8.0

easyssf 0.8.0: a release of maintenance. The protocol behaviour, the API, the
properties and the database tables are those of 0.7.0.

### Changed

- The extension is built and tested against easyssf 0.8.0 (was 0.7.0) and
  Quarkus 3.27.6.1 (was 3.27.6).
- The Keycloak of the examples is 26.8.2-3 (was 26.8.0).

## 0.7.0

easyssf 0.7.0: the receiver is hardened after a review of the Go and Python
ports of easyssf.

### Security

- The poll endpoint is held to the URI policy of the transmitter before the
  access token is sent to it: `https`, or `http` on loopback addresses only,
  unless `allow-insecure-http` is set. A configured `poll.endpoint-url` that
  breaks the rule fails the start; one taken from the stream is checked before
  every request (`SsfPoller.setUriPolicy`).
- A host name that merely starts with `127.`, such as `127.attacker.example`, no
  longer counts as a loopback address for plain `http`; only `localhost` and
  names under it, `127.0.0.0/8` and `::1` do.
- Response bodies read from a transmitter are bounded by the new
  `http.max-response-size` (`4M`); a larger response fails the call as if the
  transmitter were unavailable instead of being buffered.

### Changed

- The issuer of every stream configuration the transmitter returns is checked,
  not only of a created one (`SsfStreamIssuerMismatchException`).
- `receiver-managed.delete-on-shutdown` is documented as being for a single
  instance only, and the docs explain how several instances share a stream.

### Fixed

- A polled SET listed under a key other than its `jti` is reported as
  `invalid_request` instead of being handled.
- Stopping and starting the poller or the stream registrar again no longer
  leaves a second polling thread or an orphaned stream behind; a registration
  that completes after the stop publishes nothing.
- The `easyssf.receiver.poll.pending-acks` gauge no longer turns `NaN` after a
  garbage collection.
- The conformance tests start again on GitHub's current Ubuntu runners: the
  suite's MongoDB is 9.0.4 now, the default of easyssf 0.7.0. MongoDB 8.0 and
  newer exit at startup on a Linux kernel from 6.19 up to 7.0.13, and before
  9.0.4 they took Ubuntu's 7.0 kernels for 7.0.0 (SERVER-121912, SERVER-131779), so the suite found no database and
  the nightly run failed since the runner image of 2026-10-18.

## 0.6.0

easyssf 0.6.0: a receiver has to know the audience of its SETs, and a handler
that runs longer than `dedup.lease` keeps its SET. An application that
configured neither `expected-audience` nor a stream of its own
(`stream-management=TRANSMITTER` without `stream-id`) no longer starts until it
names one of the two, or `set-validation.allow-any-audience=true`.

### New

- `set-validation.allow-any-audience` (`false`): accepts SETs whatever their
  `aud` when neither `expected-audience` nor a registered or looked-up stream
  tells the audience, with a warning on startup. Only for a transmitter that
  sends no `aud`.
- The claim of a SET is renewed every third of `dedup.lease` while its handlers
  run (`SsfJtiDedupStore.renew`, `SsfSetProcessor.setClaimRenewal` of easyssf
  0.6.0), so the lease no longer has to be longer than the longest handler. The
  renewals run on a daemon thread the processor stops with the application.

### Changed

- **A receiver has to know the audience of its SETs.** Without
  `expected-audience` and without a stream it registers or looks up
  (`stream-management=RECEIVER`, the default, or `stream-id`) the start fails
  instead of warning, naming the three ways out: the property, the stream, or
  `set-validation.allow-any-audience=true`. Where the audience comes from the
  stream, a SET that arrives before the stream is known is no longer accepted
  unchecked: a pushed one is answered with `503`, a polled one left
  unacknowledged, and the transmitter delivers it again. A stream without `aud`
  rejects SETs as `invalid_audience` unless the option is set.
- easyssf 0.6.0. Its conformance tests run `release-v5.3.2` of the OpenID
  conformance suite, pinned by digest in `ConformanceSettings`, which
  `receiver/conformance` follows; the `Conformance` workflow runs every night.

## 0.5.0

Two easyssf releases, with nothing to change in an application: easyssf 0.5.0
makes the first poll follow the registration of the stream at once instead of up
to an interval later, and easyssf 0.4.0 renames the column `PROCESSED_AT` of
`EASYSSF_PROCESSED_SET` to `STATE_CHANGED_AT`, which the receiver applies on
startup where it may change the schema.

### Changed

- easyssf 0.5.0: the first poll follows the registration of the stream at once.
  The registrar wakes the poller up, and a poller that starts before the stream
  is registered looks again after a second instead of waiting `poll.interval`.
- easyssf 0.4.0: the column `PROCESSED_AT` of `EASYSSF_PROCESSED_SET` is now
  `STATE_CHANGED_AT`, as it has recorded the time of the claim as well as that of
  the completion since 0.3.0. Existing tables are renamed on startup with
  `jdbc.initialize-schema=true`
  (`ALTER TABLE EASYSSF_PROCESSED_SET RENAME COLUMN PROCESSED_AT TO STATE_CHANGED_AT`,
  the migration script `V0_4_0__state_changed_at.sql`); with `false` the start
  names the statement.

## 0.4.0

POLL delivery that survives restarts and runs on several instances, through
easyssf 0.3.0: the acknowledgements a poller owes its transmitter wait in a
store, in the database with a datasource; long polling keeps one request
outstanding; a SET is claimed while its handlers run so that two instances never
acknowledge a SET one of them failed on. The JDBC schema gained a column and a
table, with migration scripts and startup upgrades. Nothing changes for an
application that delivers by PUSH without a datasource.

### New

- `SsfPollAckStore`: a handled SET is acknowledged with the request that follows,
  and the acknowledgement waits in a store until a request carried it. In
  memory by default; with `quarkus-agroal` and a datasource in the table
  `EASYSSF_POLL_ACK` (`jdbc.ack-retention`, `jdbc.ack-delete-batch-size`), so a
  SET handled right before a restart is acknowledged afterwards instead of being
  delivered again. On shutdown the poller sends the pending acknowledgements
  with a last request. An `SsfPollAckStore` bean of the application replaces the
  built-in stores.
- Long polling (RFC 8936, section 2.5): `poll.long-polling=true` keeps one
  request outstanding that the transmitter holds for up to
  `poll.long-polling-hold` (30s); a SET arrives at once instead of at the next
  `poll.interval`. The request timeout of a long poll replaces
  `http.read-timeout`. Both names are those of the Spring Boot starter.
- `dedup.lease` (60s): how long a SET stays claimed while its handlers run. A
  SET another instance is handling is left to it (PUSH answers `500`, POLL does
  not acknowledge, metrics outcome `in_progress`); a claim older than the lease
  counts as abandoned by a crashed instance.
- Schema upgrades: with `jdbc.initialize-schema=true` a `PROCESSED_SET` table of
  an earlier release gets the `STATE` column on startup; with `false` the start
  fails naming the `ALTER TABLE` and the migration scripts of
  `easyssf-receiver-jdbc` (`classpath:org/easyssf/receiver/jdbc/migration/`,
  Flyway naming, plain SQL), which `quarkus.flyway.locations` can list.
- The gauge `easyssf.receiver.poll.pending-acks` (tag `transmitter`), the health
  details `polling` (`periodic`, `long`, `manual`) and `pendingAcks`, and a
  "Polling" section of the Dev UI stream page (`pollStatus()`): mode, last poll,
  error, pause, pending acknowledgements per transmitter.
- Typed CAEP and RISC events from easyssf 0.3.0: `SsfCaepEventHandler` and
  `SsfRiscEventHandler` dispatch the events of a SET to a method per event type,
  `SsfEventContext.idempotencyKey()` is the key for the side effects of a
  handler.

### Changed

- easyssf 0.3.0.
- The poller of a transmitter runs on a virtual thread of its own named
  `ssf-poller-<name>` (easyssf's loop, started and stopped by
  `SsfPollScheduler`) instead of a Vert.x periodic timer. `poll.auto-start=false`
  and `SsfPollScheduler.pollNow()` work as before. The pollers are stopped ahead
  of the stream registrars on shutdown.
- The table `EASYSSF_PROCESSED_SET` gained the column `STATE VARCHAR(16) NOT NULL`
  (`'PROCESSED'` or `'IN_PROGRESS'`); existing tables need
  `ALTER TABLE EASYSSF_PROCESSED_SET ADD STATE VARCHAR(16) DEFAULT 'PROCESSED' NOT NULL`
  (the migration script `V0_3_0__dedup_state_and_poll_acks.sql`), applied on
  startup with `jdbc.initialize-schema=true`. The schema has a third table,
  `EASYSSF_POLL_ACK`, created on startup the same way; `schema.sql` of
  `easyssf-receiver-jdbc` is the current schema for a fresh installation.
- `jdbc.cleanup-interval` purges the acknowledgement table as well.
- `SsfTransmitterFactory.poller(...)` and `builder(...)` take the
  `SsfPollAckStore`.
- No `synchronized` in the extension: locks are `ReentrantLock`, as the
  extension runs on virtual threads.

## 0.3.0

SCIM Events (RFC 9967) through easyssf 0.2.0: a SET that reports a change of a
SCIM resource is verified like any other, its event types have aliases, and
`SsfScimEventHandler` hands the events to a method per operation. A new example
mirrors SCIM users into a local directory. Nothing changes for existing
applications.

### New

- SCIM Events (RFC 9967) via easyssf 0.2.0: the event types under
  `urn:ietf:params:scim:event:` with the built-in aliases `ScimFeedAdd`,
  `ScimFeedRemove`, `ScimProvCreateNotice`, `ScimProvCreateFull`,
  `ScimProvPatchNotice`, `ScimProvPatchFull`, `ScimProvPutNotice`, `ScimProvPutFull`,
  `ScimProvDelete`, `ScimProvActivate`, `ScimProvDeactivate` and
  `ScimMiscAsyncResponse`, the `scim` subject identifier, `SsfScimEvent` for the
  typed payload and `SsfScimEventHandler`, which dispatches the SCIM Events of a
  SET to a method per operation. Nothing has to be configured.
- `example-scim-provisioning`: mirrors SCIM `Users` into a local directory with
  `SsfScimEventHandler`, driven by a demo SCIM service provider over easyssf's
  `TestTransmitter`, because Keycloak does not emit SCIM Events.

### Changed

- easyssf 0.2.0.

## 0.2.0

The receiver is built on [easyssf](https://github.com/easyssf/easyssf)
(`org.easyssf:easyssf-receiver`), the SSF receiver library shared with its Spring
Boot starter. The protocol code of the extension (verification, metadata, stream
management, push, poll, de-duplication, OAuth2 client credentials) is replaced by
easyssf; the extension keeps configuration, CDI wiring, the Vert.x push route,
the poll scheduler, the token providers, Micrometer, the Dev UI and the
build-time processor.

### New

- Built and tested against Quarkus 3.27.x (LTS); the floor moves from 3.35 to 3.27.
- Several transmitters: `quarkus.openid-ssf.receiver.<name>.*` configures a further
  transmitter next to the default one, with its own stream, push authorization
  header, token provider and poller. `SsfTransmitters` gives them all.
- `quarkus.openid-ssf.receiver.allow-insecure-http`: the transmitter issuer must use
  `https`, or `http` on loopback addresses; this lifts the rule for test setups.
- `set-validation.require-type-header` (SETs must be typed `secevent+jwt`) and
  `set-validation.clock-skew`.
- `set-validation.subject-compatibility`: `strict-ssf-1-0` (the default) requires the
  top-level `sub_id` claim of SSF 1.0, `legacy` accepts SETs of transmitters that
  follow earlier drafts and put the subject into the event payload.
- `understood-subject-members`: the members of a complex subject the application
  interprets. A SET whose subject has a member the transmitter declared critical
  (`critical_subject_members`) that is not listed is rejected as `invalid_request`.
- `http.connect-timeout`, `http.read-timeout` and `http.user-agent` for all calls
  to the transmitters.
- A JDBC de-duplication store over the default Agroal datasource (`jdbc.*`,
  `dedup.retention`), so that all instances of an application share the
  processed SETs.
- A SmallRye Health wellness check (`/q/health/well`) with `quarkus-smallrye-health`.
- Stream verification events are validated against the state the receiver sent.
- The registrar updates a stream whose requested events changed, and handles a
  transmitter that allows a single stream per receiver.
- `SsfTransmitterCustomizer` beans customize every transmitter before it is built.
- `oidc.client-name` picks a named `quarkus.oidc-client.<name>` for a transmitter.
- Tests of applications can use `org.easyssf:easyssf-test` (`TestTransmitter`).
- `receiver/conformance`: a receiver under test for the OpenID conformance suite
  and tests that run the suite's four SSF receiver plans against it, with
  `org.easyssf:easyssf-test-conformance` (Docker; `mvn -Pconformance verify`).
- Two more examples, modelled on the easyssf Spring Boot examples: a resource
  server that rejects the access tokens of revoked sessions and a web application
  that ends revoked sessions, with a Keycloak Docker Compose setup.

### Migrating to 0.2.0

**Event handler SPI.** `SsfEventHandler`, `SsfEventContext` and `SsfEventToken` are
the types of easyssf: `org.easyssf.receiver.event.SsfEventHandler`,
`org.easyssf.receiver.event.SsfEventContext`, `org.easyssf.core.event.SsfEventToken`.
`SsfEventContext.issAlias()`, `eventTypeAlias()` and `eventsByAlias()` are gone:
use `SsfEventTypes.aliasOf(uri)` and `SsfTransmitters.nameOf(issuer)`.
`SsfEventToken.additionalProperties()` is `claims()` (all claims).
`eventContext.subject()` / `subjectFor(eventType)` give a typed `SsfSubject`.

**Push semantics.** Handlers run before the response. A handler that throws yields
`500` and the transmitter delivers the SET again (RFC 8935); before, the SET was
acknowledged with `202` and the failure only logged. Error responses carry the
RFC 8935 documents (`{"err":"authentication_failed"}`, `{"err":"invalid_request"}`,
...). Handlers have to be idempotent.

**Poll semantics.** A handled SET is acknowledged right away instead of with the
next poll; an invalid SET is reported in `setErrs`. `SsfPoller` and the
`SsfPollAckStore` SPI are gone, polling is driven by `SsfPollScheduler.pollNow()`.

**Stream client.** `SsfStreamClient` of the extension is replaced by
`SsfReceiverStreamClient` (the stream of the default transmitter: `configuration()`,
`status()`, `updateStatus(String, String)`, `addSubject(Map, boolean)`,
`removeSubject(Map)`, `requestVerification()`, `listStreams()`, `deleteStream()`)
and easyssf's `SsfStreamClient` on every `SsfTransmitter` for arbitrary streams.
`StreamConfiguration`, `StreamStatus` and the DTOs are replaced by the
`SsfStreamConfiguration` and `SsfStreamStatus` records of easyssf (map based,
`claims()` is the JSON of the transmitter). `ReceiverManagedStreamState` is
`SsfTransmitter.getReceiverStream()`.

**Token providers.** The choice is made at runtime instead of at build time, per
transmitter, in the same order: static token, `oauth2.token-endpoint`,
`quarkus-oidc-client`, none. `TransmitterTokenProvider` is replaced by easyssf's
`SsfTransmitterTokenProvider`; `Oauth2TransmitterTokenProvider` by
`ClientCredentialsSsfTransmitterTokenProvider`.

**Metrics.** `ssf.receiver.*` is replaced by the meters of easyssf:
`easyssf.receiver.sets` (tags `transmitter`, `delivery`, `outcome`),
`easyssf.receiver.events` (`transmitter`, `delivery`, `event`),
`easyssf.receiver.poll` (`transmitter`, `outcome`) and `easyssf.receiver.dedup.size`.
The `iss` tag is now `transmitter`, the name of the transmitter; the `receiver`
tag is gone.

**Removed configuration properties.**

| Property | Replacement |
|---|---|
| `poll.return-immediately` | none, easyssf never long-polls |
| `poll.drain-on-poll` | none, a poll always fetches while `moreAvailable` |
| `poll.timeout` | `http.read-timeout` |
| `receiver-managed.register-stream` | `stream-management=TRANSMITTER` without a `stream-id` |
| `transmitter-managed.probe-on-startup` | none, a configured `stream-id` is always looked up (with retries) |
| `oauth2.grant-type` | none, an `SsfTransmitterTokenProvider` bean for other grants |
| `oauth2.timeout` | `http.connect-timeout` / `http.read-timeout` |
| `issuer-aliases.*` | the name of the transmitter (`quarkus.openid-ssf.receiver.<name>.*`) |
| `alias` | none |

`transmitter-issuer` is no longer required when `enabled=false`. The `stream-id`
is no longer required with `stream-management=TRANSMITTER`: without it, the
receiver does not call the stream management API on startup.

**Dependencies.** `quarkus-rest-client-jackson` is no longer pulled in; the
transmitters are called with the JDK HTTP client. `nimbus-jose-jwt` and
`slf4j-api` come with easyssf.

**Tests.** `JwksWireMock` and `TokenEndpointWireMock` are replaced by easyssf's
`TestTransmitter`; WireMock is no longer a test dependency.

## 0.1.0

The first release.
