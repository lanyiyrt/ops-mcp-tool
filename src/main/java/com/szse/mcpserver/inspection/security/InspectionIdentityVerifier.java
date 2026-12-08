package com.szse.mcpserver.inspection.security;

import com.szse.mcpserver.inspection.config.InspectionProperties;
import io.jsonwebtoken.Jwts;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;

@Component
@ConditionalOnProperty(name = "inspection.enabled", havingValue = "true")
@ConditionalOnExpression("'${inspection.api-version:4}' != '4'")
public class InspectionIdentityVerifier {
    private final InspectionProperties properties;
    private final RSAPublicKey key;
    public InspectionIdentityVerifier(InspectionProperties properties) {
        this.properties = properties;
        try {
            String pem = properties.getPublicKeyPem().replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "").replaceAll("\\s", "");
            key = (RSAPublicKey) KeyFactory.getInstance("RSA")
                    .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(pem)));
            if (key.getModulus().bitLength() < 2048) throw new IllegalArgumentException();
        } catch (Exception e) { throw new IllegalStateException("Inspection requires an RSA public key (2048+ bits)"); }
        if (properties.getServiceToken().isBlank()) throw new IllegalStateException("Inspection service token required");
    }
    public InspectionInvocationContext verify(Map<String, Object> arguments) {
        try {
            if (!(arguments.get("__mateclaw_token__") instanceof String token)) throw new IllegalArgumentException();
            var signed = Jwts.parser().verifyWith(key).requireIssuer(properties.getIssuer())
                    .requireAudience(properties.getAudience()).build().parseSignedClaims(token);
            var claims = signed.getPayload();
            if (!"RS256".equals(signed.getHeader().getAlgorithm()) || claims.getExpiration() == null
                    || claims.getIssuedAt() == null || claims.getId() == null
                    || !"authenticated".equals(claims.get("trust"))
                    || !"web".equals(claims.get("channel_type"))) throw new IllegalArgumentException();
            long now = System.currentTimeMillis();
            if (claims.getIssuedAt().getTime() > now + 5000
                    || claims.getExpiration().getTime() - claims.getIssuedAt().getTime() > 120000) {
                throw new IllegalArgumentException();
            }
            String subject = required(claims.getSubject());
            return new InspectionInvocationContext(subject, properties.getScopeId());
        } catch (Exception e) {
            // Do not include the JWT, request body or library parser error in logs/results.
            throw new SecurityException("Inspection caller context is missing, invalid or expired");
        }
    }
    private static String required(Object value) {
        if (!(value instanceof String s) || s.isBlank() || s.length() > 256) throw new IllegalArgumentException();
        return s;
    }
}
