package dev.pclink.backend.device;

import java.math.BigInteger;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import dev.pclink.backend.common.Tokens;

/** ECDSA P-256 helpers: SPKI parsing/validation, fingerprint, signature verification. */
public final class DeviceKeys {
    private static final ECParameterSpec P256;

    static {
        try {
            AlgorithmParameters params = AlgorithmParameters.getInstance("EC");
            params.init(new ECGenParameterSpec("secp256r1"));
            P256 = params.getParameterSpec(ECParameterSpec.class);
        } catch (GeneralSecurityException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private DeviceKeys() {
    }

    /**
     * Parses a base64 SPKI DER public key and checks that it is a valid point on NIST P-256.
     *
     * @throws IllegalArgumentException when the key is malformed or on another curve
     */
    public static ECPublicKey parseP256(String base64Spki) {
        byte[] der;
        try {
            der = Base64.getDecoder().decode(base64Spki.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("publicKey is not valid base64");
        }
        if (der.length < 59 || der.length > 200) {
            throw new IllegalArgumentException("publicKey has an invalid length");
        }
        PublicKey key;
        try {
            key = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(der));
        } catch (GeneralSecurityException | RuntimeException e) {
            throw new IllegalArgumentException("publicKey is not a valid EC SPKI key");
        }
        if (!(key instanceof ECPublicKey ec)) {
            throw new IllegalArgumentException("publicKey is not an EC key");
        }
        ECParameterSpec spec = ec.getParams();
        if (!spec.getCurve().equals(P256.getCurve()) || !spec.getGenerator().equals(P256.getGenerator())
                || !spec.getOrder().equals(P256.getOrder())) {
            throw new IllegalArgumentException("publicKey must be on curve P-256");
        }
        if (!isOnCurve(ec.getW())) {
            throw new IllegalArgumentException("publicKey point is not on P-256");
        }
        if (!Arrays.equals(ec.getEncoded(), der)) {
            throw new IllegalArgumentException("publicKey is not canonical SPKI DER");
        }
        return ec;
    }

    private static boolean isOnCurve(ECPoint w) {
        if (w == null || ECPoint.POINT_INFINITY.equals(w)) {
            return false;
        }
        BigInteger p = ((ECFieldFp) P256.getCurve().getField()).getP();
        BigInteger x = w.getAffineX();
        BigInteger y = w.getAffineY();
        if (x.signum() < 0 || y.signum() < 0 || x.compareTo(p) >= 0 || y.compareTo(p) >= 0) {
            return false;
        }
        BigInteger a = P256.getCurve().getA();
        BigInteger b = P256.getCurve().getB();
        BigInteger lhs = y.multiply(y).mod(p);
        BigInteger rhs = x.pow(3).add(a.multiply(x)).add(b).mod(p);
        return lhs.equals(rhs);
    }

    /** First 16 bytes of SHA-256(SPKI DER), uppercase hex, 8 groups of 4 separated by '-'. */
    public static String fingerprint(byte[] spkiDer) {
        String hex = HexFormat.of().withUpperCase().formatHex(Arrays.copyOf(Tokens.sha256(spkiDer), 16));
        StringBuilder sb = new StringBuilder(39);
        for (int i = 0; i < hex.length(); i += 4) {
            if (i > 0) {
                sb.append('-');
            }
            sb.append(hex, i, i + 4);
        }
        return sb.toString();
    }

    public static String fingerprint(ECPublicKey key) {
        return fingerprint(key.getEncoded());
    }

    /**
     * Verifies an ECDSA-SHA256 signature. DER (RFC 3279) is the contract format; a raw 64-byte IEEE P1363
     * signature (r||s, the .NET default) is also accepted and converted.
     */
    public static boolean verify(ECPublicKey key, byte[] message, byte[] signature) {
        try {
            byte[] der = signature.length == 64 && signature[0] != 0x30 ? p1363ToDer(signature) : signature;
            Signature verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(key);
            verifier.update(message);
            return verifier.verify(der);
        } catch (GeneralSecurityException | RuntimeException e) {
            return false;
        }
    }

    static byte[] p1363ToDer(byte[] raw) {
        byte[] r = derInteger(Arrays.copyOfRange(raw, 0, 32));
        byte[] s = derInteger(Arrays.copyOfRange(raw, 32, 64));
        byte[] out = new byte[2 + r.length + s.length];
        out[0] = 0x30;
        out[1] = (byte) (r.length + s.length);
        System.arraycopy(r, 0, out, 2, r.length);
        System.arraycopy(s, 0, out, 2 + r.length, s.length);
        return out;
    }

    private static byte[] derInteger(byte[] unsigned) {
        byte[] v = new BigInteger(1, unsigned).toByteArray();
        byte[] out = new byte[2 + v.length];
        out[0] = 0x02;
        out[1] = (byte) v.length;
        System.arraycopy(v, 0, out, 2, v.length);
        return out;
    }
}
