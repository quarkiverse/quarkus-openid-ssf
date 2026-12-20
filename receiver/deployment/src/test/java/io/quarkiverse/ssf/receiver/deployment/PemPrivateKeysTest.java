package io.quarkiverse.ssf.receiver.deployment;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.quarkiverse.ssf.receiver.runtime.auth.PemPrivateKeys;

/** The private key of {@code oauth2.private-key-jwt.private-key}: PKCS#8 in PEM, by location or content. */
public class PemPrivateKeysTest {

    /** A key made for this test: {@code openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-384}. */
    private static final String TEST_KEY = """
            -----BEGIN PRIVATE KEY-----
            MIG2AgEAMBAGByqGSM49AgEGBSuBBAAiBIGeMIGbAgEBBDA0bHacXV8PPn55pb6Y
            S2IbQyO8zyoyZShjeJz6oUaSt4OO2R1iqb7d4oJ3OTJlILKhZANiAAQ4xh8xOgZ3
            pRWVinHZN8k3OlPoawK8MKWd/IK6ax8qT3sFTu86oEA4Wz9XT4+8lz630EyE85Jt
            wVdV76XVWSE33J5iuvwj0O24odWtywOS8OBE/R+c/rbpvBidhLqhRPI=
            -----END PRIVATE KEY-----
            """;

    /**
     * {@link #TEST_KEY} with the password {@code changeit}:
     * {@code openssl pkcs8 -topk8 -v2 aes-256-cbc -v2prf hmacWithSHA256} (PBES2).
     */
    private static final String ENCRYPTED_TEST_KEY = """
            -----BEGIN ENCRYPTED PRIVATE KEY-----
            MIIBJDBfBgkqhkiG9w0BBQ0wUjAxBgkqhkiG9w0BBQwwJAQQw97JqgJsGiI+xrUE
            /5hWqgICCAAwDAYIKoZIhvcNAgkFADAdBglghkgBZQMEASoEEOHJJa0Jep93tnWP
            J7IUm9sEgcDPeY7GRm+KIxAsoocU3EB72P22EV7ynj2uVjqOS8Ogl3gEgAuuzXmE
            ZL/AsMCs4HYtoplE74tet0Lz6pmX0bw1d0f0LFEcbWVYkhCbUZw7+2lVJuu0nT/m
            pVXiMWrKjDrzOXY4xE/yzAo5pD0VHbbRTTh4or3FTLjbIOX8jN+pWwdvM+IA0gWJ
            ipU9Ov+RT9VdGa5wr2BJjIXPP6HUDVyG8wul8OAXngU5mIjJFTq5LThfQEBjJ07Y
            s4k6q2MI4io=
            -----END ENCRYPTED PRIVATE KEY-----
            """;

    private static PrivateKey rsaKey() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair().getPrivate();
    }

    private static PrivateKey ecKey() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp384r1"));
        return generator.generateKeyPair().getPrivate();
    }

    private static String pem(String type, byte[] der) {
        return "-----BEGIN " + type + "-----\n" + Base64.getMimeEncoder(64, new byte[] { '\n' }).encodeToString(der)
                + "\n-----END " + type + "-----\n";
    }

    @Test
    @DisplayName("An RSA and an EC key are read from PEM content")
    void pemContent() throws Exception {
        PrivateKey rsa = rsaKey();
        assertThat(PemPrivateKeys.read(pem("PRIVATE KEY", rsa.getEncoded()), null), equalTo(rsa));
        PrivateKey ec = ecKey();
        PrivateKey read = PemPrivateKeys.read(pem("PRIVATE KEY", ec.getEncoded()), null);
        assertThat(read.getAlgorithm(), equalTo("EC"));
        assertThat(read, equalTo(ec));
    }

    @Test
    @DisplayName("A key is read from a file, with or without the file: prefix, after a certificate")
    void file(@TempDir Path directory) throws Exception {
        PrivateKey key = rsaKey();
        Path file = directory.resolve("receiver.key");
        Files.writeString(file, pem("CERTIFICATE", new byte[] { 1, 2, 3 }) + pem("PRIVATE KEY", key.getEncoded()));
        assertThat(PemPrivateKeys.read(file.toString(), null), equalTo(key));
        assertThat(PemPrivateKeys.read("file:" + file, null), equalTo(key));
    }

    @Test
    @DisplayName("An encrypted key, as openssl writes it, is read with its password")
    void encrypted() throws Exception {
        PrivateKey key = PemPrivateKeys.read(TEST_KEY, null);
        assertThat(PemPrivateKeys.read(ENCRYPTED_TEST_KEY, "changeit"), equalTo(key));
        assertThat(assertThrows(IllegalArgumentException.class, () -> PemPrivateKeys.read(ENCRYPTED_TEST_KEY, null))
                .getMessage(), containsString("password"));
        assertThrows(GeneralSecurityException.class, () -> PemPrivateKeys.read(ENCRYPTED_TEST_KEY, "wrong"));
    }

    @Test
    @DisplayName("A key that is not PKCS#8 is refused with the command that converts it")
    void otherFormats() {
        String message = assertThrows(IllegalArgumentException.class,
                () -> PemPrivateKeys.read(pem("RSA PRIVATE KEY", new byte[] { 1, 2, 3 }), null)).getMessage();
        assertThat(message, containsString("RSA PRIVATE KEY"));
        assertThat(message, containsString("openssl pkcs8"));
    }

    @Test
    @DisplayName("What is neither PEM nor a file is not repeated in the message: it may be the key")
    void neitherPemNorFile() {
        String value = "MIIEvQIBADANBgkqhkiG9w0BAQEFAASCBKcwggSj";
        String message = assertThrows(IOException.class, () -> PemPrivateKeys.read(value, null)).getMessage();
        assertThat(message, not(containsString(value)));
    }
}
