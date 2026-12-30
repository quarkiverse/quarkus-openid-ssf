package io.quarkiverse.ssf.transmitter.conformance;

import org.easyssf.test.conformance.transmitter.TransmitterConformancePlan;

import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class CaepInterop10PollTransmitterConformanceTest extends QuarkusTransmitterConformanceTest {

    @Override
    protected TransmitterConformancePlan plan() {
        return TransmitterConformancePlan.CAEP_INTEROP_1_0_POLL;
    }
}
