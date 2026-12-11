package cl.duoc.ventas.bff.soporte;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Access tokens con la forma de Entra ID v2, firmados con una clave RSA de prueba cuyo JWKS se sirve en un puerto
 * local. El BFF los verifica con el mismo código que usa contra Entra (firma, iss, aud, exp, scope).
 */
public final class TokensDePrueba {

    public static final String TENANT = "11111111-2222-4333-8444-555555555555";
    public static final String API = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee";
    public static final String SPA = "99999999-8888-4777-8666-555555555555";
    public static final String ISSUER = "https://login.microsoftonline.com/" + TENANT + "/v2.0";
    public static final String OID_A = "0a0a0a0a-0000-4000-8000-00000000000a";
    public static final String OID_B = "0b0b0b0b-0000-4000-8000-00000000000b";

    private static final RSAKey CLAVE = generar();
    /** Mismo kid, otra clave: un token firmado con ella tiene firma inválida. */
    private static final RSAKey AJENA = generar();
    private static final HttpServer JWKS = iniciar();

    private TokensDePrueba() { }

    public static String jwksUri() {
        return "http://localhost:" + JWKS.getAddress().getPort() + "/discovery/v2.0/keys";
    }

    public static Token token() {
        return new Token();
    }

    /** Valores por defecto = access token válido del cliente A con ambos scopes. */
    public static final class Token {
        private final Map<String, Object> claims = new HashMap<>();
        private final Set<String> quitar = new HashSet<>();
        private RSAKey firma = CLAVE;

        private Token() {
            Instant ahora = Instant.now().truncatedTo(ChronoUnit.SECONDS);
            claims.put("iss", ISSUER);
            claims.put("aud", API);
            claims.put("oid", OID_A);
            claims.put("tid", TENANT);
            claims.put("azp", SPA);
            claims.put("scp", "ventas.crear ventas.leer");
            claims.put("ver", "2.0");
            claims.put("iat", ahora.minusSeconds(60));
            claims.put("nbf", ahora.minusSeconds(60));
            claims.put("exp", ahora.plusSeconds(3600));
        }

        public Token oid(String oid) {
            claims.put("oid", oid);
            return this;
        }

        public Token scp(String scp) {
            claims.put("scp", scp);
            return this;
        }

        public Token aud(String aud) {
            claims.put("aud", aud);
            return this;
        }

        public Token iss(String iss) {
            claims.put("iss", iss);
            return this;
        }

        public Token vencido() {
            Instant hace = Instant.now().minus(2, ChronoUnit.HOURS);
            claims.put("iat", hace);
            claims.put("nbf", hace);
            claims.put("exp", hace.plusSeconds(3600));
            return this;
        }

        public Token sin(String claim) {
            quitar.add(claim);
            return this;
        }

        public Token firmaAjena() {
            firma = AJENA;
            return this;
        }

        public String bearer() {
            return "Bearer " + jwt();
        }

        public String jwt() {
            JWTClaimsSet.Builder b = new JWTClaimsSet.Builder();
            claims.forEach((k, v) -> {
                if (!quitar.contains(k)) {
                    b.claim(k, v instanceof Instant i ? Date.from(i) : v);
                }
            });
            try {
                SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256)
                        .keyID(firma.getKeyID()).type(JOSEObjectType.JWT).build(), b.build());
                jwt.sign(new RSASSASigner(firma));
                return jwt.serialize();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private static RSAKey generar() {
        try {
            return new RSAKeyGenerator(2048).keyID("clave-prueba-1").generate();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static HttpServer iniciar() {
        try {
            HttpServer servidor = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            byte[] jwks = new JWKSet(List.of(CLAVE.toPublicJWK())).toString().getBytes(StandardCharsets.UTF_8);
            servidor.createContext("/discovery/v2.0/keys", intercambio -> {
                intercambio.getResponseHeaders().set("Content-Type", "application/json");
                intercambio.sendResponseHeaders(200, jwks.length);
                try (OutputStream out = intercambio.getResponseBody()) {
                    out.write(jwks);
                }
            });
            servidor.start();
            return servidor;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
