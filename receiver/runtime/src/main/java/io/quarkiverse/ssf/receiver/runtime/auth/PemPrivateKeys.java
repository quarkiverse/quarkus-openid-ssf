package io.quarkiverse.ssf.receiver.runtime.auth;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.EncryptedPrivateKeyInfo;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * Reads the private key of {@code oauth2.private-key-jwt.private-key}: an RSA or EC key
 * in PEM format, PKCS#8, with or without a password. The JDK reads nothing else without
 * further libraries, so a key in the format of its algorithm (PKCS#1
 * {@code RSA PRIVATE KEY}, SEC 1 {@code EC PRIVATE KEY}) is refused with the command
 * that converts it.
 */
public final class PemPrivateKeys {

    private static final Pattern PEM_BLOCK = Pattern
            .compile("-----BEGIN ([A-Z0-9 ]+)-----(.*?)-----END \\1-----", Pattern.DOTALL);

    private static final String CLASSPATH_PREFIX = "classpath:";

    private static final String FILE_PREFIX = "file:";

    /** The object identifier of PBES2 (RFC 8018), under which the JDK does not find the cipher. */
    private static final List<String> PBES2 = List.of("PBES2", "1.2.840.113549.1.5.13");

    private PemPrivateKeys() {
    }

    /**
     * @param locationOrPem the path of a file ({@code file:} is optional), a resource of
     *        the application ({@code classpath:...}) or the PEM content itself
     * @param password the password of an encrypted key, {@code null} for none
     * @throws IOException if the file or resource cannot be read
     * @throws GeneralSecurityException if the key cannot be decrypted or is not a key
     * @throws IllegalArgumentException if there is no private key in a format that is
     *         read
     */
    public static PrivateKey read(String locationOrPem, String password) throws IOException, GeneralSecurityException {
        return parse(isPem(locationOrPem) ? locationOrPem : load(locationOrPem.strip()), password);
    }

    static boolean isPem(String text) {
        return text.contains("-----BEGIN ");
    }

    private static String load(String location) throws IOException {
        if (location.startsWith(CLASSPATH_PREFIX)) {
            String resource = location.substring(CLASSPATH_PREFIX.length());
            while (resource.startsWith("/")) {
                resource = resource.substring(1);
            }
            try (InputStream input = Thread.currentThread().getContextClassLoader().getResourceAsStream(resource)) {
                if (input == null) {
                    throw new IOException("There is no resource " + resource);
                }
                return new String(input.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        String file = location.startsWith(FILE_PREFIX) ? location.substring(FILE_PREFIX.length()) : location;
        try {
            return Files.readString(Path.of(file));
        } catch (NoSuchFileException | InvalidPathException e) {
            // without the value: it may be key material that lacks the PEM lines
            throw new IOException("It is neither PEM content nor the location of an existing file or resource");
        }
    }

    static PrivateKey parse(String pem, String password) throws GeneralSecurityException {
        Matcher blocks = PEM_BLOCK.matcher(pem);
        while (blocks.find()) {
            String type = blocks.group(1);
            if ("PRIVATE KEY".equals(type)) {
                return privateKey(new PKCS8EncodedKeySpec(decode(blocks.group(2))));
            }
            if ("ENCRYPTED PRIVATE KEY".equals(type)) {
                return privateKey(decrypt(decode(blocks.group(2)), password));
            }
            if (type.endsWith(" PRIVATE KEY")) {
                throw new IllegalArgumentException("It is in the format '" + type + "', only PKCS#8 is read "
                        + "('PRIVATE KEY' or 'ENCRYPTED PRIVATE KEY'). Convert it with: "
                        + "openssl pkcs8 -topk8 -nocrypt -in <key> -out <key in PKCS#8>");
            }
        }
        throw new IllegalArgumentException("It holds no private key in PEM format");
    }

    private static byte[] decode(String base64) {
        return Base64.getMimeDecoder().decode(base64.strip());
    }

    private static PKCS8EncodedKeySpec decrypt(byte[] encrypted, String password) throws GeneralSecurityException {
        if (password == null || password.isEmpty()) {
            throw new IllegalArgumentException("It is encrypted and needs its password");
        }
        EncryptedPrivateKeyInfo info;
        try {
            info = new EncryptedPrivateKeyInfo(encrypted);
        } catch (IOException e) {
            throw new IllegalArgumentException("It is not an encrypted PKCS#8 key", e);
        }
        String algorithm = info.getAlgName();
        if (PBES2.contains(algorithm)) {
            // the parameters name the key derivation and the cipher: PBEWithHmacSHA256AndAES_256
            algorithm = info.getAlgParameters().toString();
        }
        SecretKey key = SecretKeyFactory.getInstance(algorithm).generateSecret(new PBEKeySpec(password.toCharArray()));
        Cipher cipher = Cipher.getInstance(algorithm);
        cipher.init(Cipher.DECRYPT_MODE, key, info.getAlgParameters());
        return info.getKeySpec(cipher);
    }

    private static PrivateKey privateKey(PKCS8EncodedKeySpec spec) {
        for (String algorithm : List.of("RSA", "EC")) {
            try {
                return KeyFactory.getInstance(algorithm).generatePrivate(spec);
            } catch (GeneralSecurityException e) {
                if (!(e instanceof InvalidKeySpecException)) {
                    throw new IllegalStateException(e);
                }
                // not a key of that algorithm
            }
        }
        throw new IllegalArgumentException("It is neither an RSA nor an EC key");
    }
}
