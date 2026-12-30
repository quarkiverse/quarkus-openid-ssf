# Transmitter conformance

The transmitter plans of the [OpenID conformance suite](https://gitlab.com/openid/conformance-suite)
against a Quarkus application with the transmitter extension. The suite plays the receiver. Like
the extension it is a testbed: built with `-Ptransmitter` only and not published.

```sh
mvn -Ptransmitter,conformance test -pl transmitter/conformance   # needs Docker
```

The same plans with the streams and the outbox of the transmitter in a database, through the JDBC
stores. The Dev Services of Quarkus start the database for the run; `clean`, as Quarkus keeps the
class path of the tests in `target`:

```sh
mvn -Ptransmitter,conformance,store-postgresql clean test -pl transmitter/conformance
mvn -Ptransmitter,conformance,store-oracle clean test -pl transmitter/conformance
mvn -Ptransmitter,conformance,store-sqlserver clean test -pl transmitter/conformance
```

Each profile puts one JDBC driver on the class path of the tests, by which Quarkus knows the kind of
the datasource. The image of SQL Server needs its license accepted, which
`src/test/resources/container-license-acceptance.txt` does.

- The application under test is the extension and its configuration, see
  [`application.properties`](src/main/resources/application.properties). It adds one thing the suite
  needs and an application would not have:
  [`CaepEventsOnVerification`](src/main/java/io/quarkiverse/ssf/transmitter/conformance/CaepEventsOnVerification.java)
  publishes CAEP events when a verification is requested, as nobody triggers them.
- `ConformanceSuiteResource` starts the suite with Testcontainers and gives the application what
  depends on it: the issuer, the TLS port, and the certificate of the suite. The pushes trust that
  certificate through the TLS registry (`quarkus.openid-ssf.transmitter.push.tls-configuration-name`);
  there is no pusher of the application.
- Four classes, one per plan and delivery method: `openid-ssf-transmitter-test-plan` and
  `openid-ssf-transmitter-caep-test-plan`, each polled and pushed, with a fixed access token
  (`ssf_auth_mode=static`). The module that asks for a second stream ends as skipped: a receiver has
  one stream.
- The application is started once for all plans. Before every module the streams of the one before
  are deleted.

The tests are tagged `conformance` and skipped by the normal build, which runs no test of this
module.
