package io.quarkiverse.ssf.transmitter.example.multitenant;

import org.easyssf.transmitter.SsfTransmitter;

/**
 * A tenant of the application.
 *
 * @param name the name of the tenant, the last segment of its issuer
 * @param transmitter the transmitter of the tenant
 * @param receiverToken the bearer token of its one receiver; an application would keep
 *        the clients of the tenant and validate their access tokens
 */
record Tenant(String name, SsfTransmitter transmitter, String receiverToken) {

    /**
     * The name of the receiver of the tenant. It is the same for every tenant on purpose:
     * a receiver is known for its transmitter only.
     */
    static final String RECEIVER = "receiver";

    String issuer() {
        return transmitter.getIssuer();
    }
}
