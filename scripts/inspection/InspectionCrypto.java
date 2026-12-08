import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;

/** JDK-only crypto bridge for Windows PowerShell 5.1; private material travels via stdin/stdout, not CLI arguments. */
public class InspectionCrypto {
    public static void main(String[] args) {
        try {
            if (args.length != 1) throw new IllegalArgumentException();
            if ("generate".equals(args[0])) {
                var generator=KeyPairGenerator.getInstance("RSA");generator.initialize(2048);
                var keys=generator.generateKeyPair();
                byte[] token=new byte[32];new SecureRandom().nextBytes(token);
                System.out.println("private="+Base64.getEncoder().encodeToString(keys.getPrivate().getEncoded()));
                System.out.println("public="+Base64.getEncoder().encodeToString(keys.getPublic().getEncoded()));
                System.out.println("token="+Base64.getEncoder().encodeToString(token));
            } else if ("sign".equals(args[0])) {
                var reader=new BufferedReader(new InputStreamReader(System.in,StandardCharsets.UTF_8));
                String encodedKey=reader.readLine(), input=reader.readLine();
                if (encodedKey==null || input==null || input.length()>100000) throw new IllegalArgumentException();
                var key=KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(encodedKey)));
                var signature=Signature.getInstance("SHA256withRSA");signature.initSign(key);
                signature.update(input.getBytes(StandardCharsets.UTF_8));
                System.out.println(Base64.getUrlEncoder().withoutPadding().encodeToString(signature.sign()));
            } else throw new IllegalArgumentException();
        } catch (Exception ex) {
            // Never include key contents or the signing input in diagnostics.
            System.err.println("Inspection crypto operation failed. Verify JDK 21 and local key configuration.");
            System.exit(1);
        }
    }
}
