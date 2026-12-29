package io.quarkiverse.ssf.transmitter.deployment;

import java.util.Base64;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.RSAKey;

/** The key of the OpenID provider of the tests with {@code quarkus-oidc}. */
final class OidcTestKey {

    static final RSAKey KEY = key();

    private OidcTestKey() {
    }

    /**
     * A key of the test, not a secret. A constant, as the configuration is made by
     * another class loader than the one the tests run in, and each would generate its own.
     */
    private static RSAKey key() {
        try {
            return RSAKey.parse(
                    ("{'p':'vSdu6E4lv_vieosFzem_sxGgKW3NnURWp2pnpupH2ed69E9owYfZjP9ufEBiXUZe6hUyc9gUhoyPzfYkYl-w1PDFMQdZax"
                            + "7V3tPMF3K8BFJAeruejydNTe_jObBodiRhX_fd6DBpNhSzAJJL7jM_7ugGwrCrTcx0kb_4FXLDq90','kty':'RSA','q':'wu6r"
                            + "6KGL-GEIjBjiq9Zm0zTlxJxynjEqbZWA5adkQVNLPRakJlBQoAHab-eGuarDAq425k540ARM8S38mjNGvuWs0YfBlXq2gOS6JACp"
                            + "IUFNvGgWnUpUOk-_5y7NitZAvZm9PRZlzw9ypUTHrZLbP7i6q5ZxqKhRD2v_SXwtdfk','d':'HZ4bziE8-ZW6qxA3tHR39NE5cT"
                            + "Wzk0SJY7xo_B2L-u3uvnWZOzHwue-mIzn__n_GRitkc4Lv9iAZXQ6CYGJbB-6cGVRfoRTq-GvD04k08SMtzjFAn0GQxnE68k1ydR"
                            + "LNYX1Rnuhat-WBKFqzAL1IA1_L2zBOJEKCofCcrAUDbvuoot3oZ7kq2b0Sg3j2kGzXft3fHFzmgQ2up5wk4J_ym0sB_8dIMxaJ1F"
                            + "SYWwd8bZcqAG58rmjO72gNxrjUOSNUw2VbR-uHTIjTsREgrkKwCMcomnE2baTDPohdGhlQ92Bs0EkYj0-2mseUBBipgATtCXkKYR"
                            + "lqA2DWm5xRDApdEQ','e':'AQAB','kid':'op-1','qi':'FrVc9_j6F00PwM-O2bNbI55-5uXeAeakLQ8He7FF3rPeE-rN3VOj"
                            + "dHkmUsFDXtok_bFhTSQ-v7xJfcimJDSSzlg9Hqaeb9faqLa9rB_IGDx8dyAxBq6H2TTH8dBEau68hxstdCmHl1rDy9xY1oufaTxB"
                            + "Cr1tMaAjsCccOrHVHAc','dp':'UvqPjt1pdhU7v2Jpg3F9pUKgLkx7HPizwvHM0s6IArGnoLGNVQkRiOctQtjDzgNm8-2kmmk6Z"
                            + "-QV2daXE4jC_Ec7WkzND08Rp5TmPYsZrBOhMbZI0qf9I6mO1unqiZlgFkeYU5mZLh5agG-tW6uj6lxjStlR7Ok6Yg4C-PXFnQk',"
                            + "'dq':'Edx2qgErZx3U_6lEE8S4dT_SkdpX8kDFB3d8cQ6OdCHisf1CGzSevpqM3lYTlS2dYsB9zUqBbWYHes3g6GwsXk-DL0vGJC"
                            + "EzWcobeDMLTD3Elq_e6pil8RXfmppCQSdylSziFxfXSkq7EYOk3DWpm0Qc7p4BWhfaHZSitqQHMlk','n':'kAg7umFgKf6eO6U2"
                            + "rIGZRl_NSfHc5Q5m6BvS6dUNQj87SNjG3ZKtJX7sYl0y3xDkhWv5yVY484e-09w9G7Nb4Tg4Jq9VI6zpkAhJdp8QFjCNgivglxkV"
                            + "uNwnAkvnUKcPSbB8FhxkV3_8nbPLckHMLBrr9-knb97ZkfEPzqRwMMU6azx95cx1XyYNKCEpEoP26CrX7HJD6U68rHR7rVsOAOBg"
                            + "AsXjeQvxKj-UePuIsQ0Y8y1FFP_kCIvsCLNZmNaA5yeWP7eqsQLFXdV4KPJ5LWEp_wNs4Cwpwik25aiW0FsEWJZ1zIvA6EZpfjne"
                            + "Srm-Of0Q5V15sh3p0jL5T7cq9Q'}").replace('\'', '"'));
        } catch (java.text.ParseException e) {
            throw new IllegalStateException(e);
        }
    }

    static String publicKey() {
        try {
            return Base64.getEncoder().encodeToString(KEY.toRSAPublicKey().getEncoded());
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }
}
