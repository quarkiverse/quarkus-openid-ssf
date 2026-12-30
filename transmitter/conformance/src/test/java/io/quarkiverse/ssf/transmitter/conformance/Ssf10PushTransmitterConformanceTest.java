package io.quarkiverse.ssf.transmitter.conformance;

import org.easyssf.test.conformance.transmitter.TransmitterConformancePlan;

import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class Ssf10PushTransmitterConformanceTest extends QuarkusTransmitterConformanceTest {

    @Override
    protected TransmitterConformancePlan plan() {
        return TransmitterConformancePlan.SSF_1_0_PUSH;
    }
}
