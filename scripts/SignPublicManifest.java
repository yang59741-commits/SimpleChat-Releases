import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Signature;
import java.util.Arrays;
import java.util.Base64;
import java.util.Properties;

// Only the local publisher invokes this JVM. Key material never crosses the process boundary.
public final class SignPublicManifest {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Expected payload and output paths");
        byte[] payload = Files.readAllBytes(Path.of(args[0]));
        var properties = new Properties();
        try (var in = Files.newInputStream(Path.of("keystore.properties"))) {
            properties.load(in);
        }
        char[] storePassword = properties.getProperty("storePassword").toCharArray();
        char[] keyPassword = properties.getProperty("keyPassword").toCharArray();
        byte[] signature;
        try {
            var store = KeyStore.getInstance(Path.of(properties.getProperty("storeFile")).toFile(), storePassword);
            var key = (PrivateKey) store.getKey(properties.getProperty("keyAlias"), keyPassword);
            var signer = Signature.getInstance("SHA256withRSA");
            signer.initSign(key);
            signer.update(payload);
            signature = signer.sign();
        } finally {
            Arrays.fill(storePassword, '\0');
            Arrays.fill(keyPassword, '\0');
            properties.clear();
        }
        var base64 = Base64.getEncoder();
        var envelope = "{\"payload\":\"" + base64.encodeToString(payload)
                + "\",\"signature\":\"" + base64.encodeToString(signature) + "\"}\n";
        Files.writeString(Path.of(args[1]), envelope, StandardCharsets.UTF_8);
    }
}
