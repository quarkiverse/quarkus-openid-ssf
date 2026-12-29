package io.quarkiverse.ssf.transmitter.deployment;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusUnitTest;

/**
 * A receiver that names a tenant of {@code quarkus-oidc} the transmitter has no
 * {@code TenantIdentityProvider} for stops the start, with what the application has to
 * declare.
 */
public class SsfOidcTenantUnknownRefusedTest {

    @RegisterExtension
    static final QuarkusUnitTest TEST = Transmitters.test()
            .overrideConfigKey("quarkus.openid-ssf.transmitter.jdbc.enabled", "false")
            .overrideConfigKey("quarkus.openid-ssf.transmitter.receivers.acme.oidc-tenant", "nobody")
            .overrideConfigKey("quarkus.openid-ssf.transmitter.receivers.acme.issuer-uri", "https://login.example")
            .assertException(failure -> assertTrue(
                    messages(failure).contains("The OIDC tenant 'nobody'")
                            && messages(failure).contains("SsfOidcTenant"),
                    messages(failure)));

    private static String messages(Throwable failure) {
        StringBuilder messages = new StringBuilder();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            messages.append(cause.getMessage()).append('\n');
        }
        return messages.toString();
    }

    @Test
    @DisplayName("A tenant without an SsfOidcTenant bean is refused at the start")
    void refused() {
        fail("The application should not have started");
    }
}
