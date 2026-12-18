package calcite.wire;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.net.InetAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Random;

/** X25519/HKDF/HMAC/AES-CFB8 primitives used by the 26.4.1 login transcript. */
public final class SessionCrypto {
    private SessionCrypto() {}
    private static final byte[] X25519_SPKI = HexFormat.of().parseHex("302a300506032b656e032100");
    private static final char[] BASE32HEX = "0123456789ABCDEFGHIJKLMNOPQRSTUV".toCharArray();

    public static KeyPair generateKey() throws GeneralSecurityException {
        return KeyPairGenerator.getInstance("X25519").generateKeyPair();
    }

    public static Keys derive(int protocolVersion, long salt, boolean authenticate, boolean ownIsServer,
                              KeyPair own, String ownName, byte[] peerPublicDer, String peerName)
            throws GeneralSecurityException {
        byte[] local = own.getPublic().getEncoded();
        validatePublicDer(local);
        validatePublicDer(peerPublicDer);
        var peer = KeyFactory.getInstance("X25519").generatePublic(new X509EncodedKeySpec(peerPublicDer));
        var exchange = KeyAgreement.getInstance("X25519");
        exchange.init(own.getPrivate());
        exchange.doPhase(peer, true);
        byte[] shared = exchange.generateSecret();
        try {
            return fromShared(protocolVersion, salt, authenticate, ownIsServer ? ownName : peerName,
                    ownIsServer ? local : peerPublicDer, ownIsServer ? peerName : ownName,
                    ownIsServer ? peerPublicDer : local, shared);
        } finally {
            Arrays.fill(shared, (byte) 0);
        }
    }

    private static void validatePublicDer(byte[] der) throws GeneralSecurityException {
        if (der.length != 44 || !Arrays.equals(der, 0, X25519_SPKI.length, X25519_SPKI, 0, X25519_SPKI.length)) {
            throw new GeneralSecurityException("Invalid X25519 SubjectPublicKeyInfo");
        }
    }

    public static Keys fromShared(int protocolVersion, long salt, boolean authenticate,
                                  String serverName, byte[] serverDer, String clientName,
                                  byte[] clientDer, byte[] shared) throws GeneralSecurityException {
        if (shared.length != 32) throw new GeneralSecurityException("X25519 secret must contain 32 bytes");
        validatePublicDer(serverDer);
        validatePublicDer(clientDer);
        byte[] hkdfSalt = ByteBuffer.allocate(32).putLong(salt)
                .putLong(3195254534265565831L).putLong(8302438179253405948L)
                .putLong(6794457759077931664L).array();
        byte[] prk = hmac(hkdfSalt, shared);
        try {
            String authParams = "a=" + serverName + ";b=" + clientName;
            String connParams = authParams + ";protocol=" + protocolVersion;
            byte[] outbound = expand(prk, "a_to_b;" + connParams, 16);
            byte[] inbound = expand(prk, "b_to_a;" + connParams, 16);
            byte[] authSignature = expand(prk, "authenticate;" + authParams, 32);
            byte[] integritySignature = expand(prk, "verify;" + authParams, 32);
            byte[] integrityMessage = new PacketWriter().i32(protocolVersion).u8('+').i64(salt).u8('+')
                    .u8(authenticate ? 1 : 2).u8('+').raw(utf8(serverName)).u8('+').raw(serverDer)
                    .u8('+').raw(utf8(clientName)).u8('+').raw(clientDer).toByteArray();
            byte[] integrity = hmac(integritySignature, integrityMessage);
            byte[] authMessage = new PacketWriter().raw(serverDer).u8('+').raw(clientDer).toByteArray();
            String digest = base32hex(hmac(authSignature, authMessage), 25);
            Arrays.fill(authSignature, (byte) 0);
            Arrays.fill(integritySignature, (byte) 0);
            return new Keys(outbound, inbound, integrity, digest);
        } finally {
            Arrays.fill(prk, (byte) 0);
        }
    }

    private static byte[] utf8(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    private static byte[] hmac(byte[] key, byte[] message) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(message);
    }

    // The protocol's lengths are 16 or 32, requiring one HKDF-Expand block.
    private static byte[] expand(byte[] prk, String label, int n) throws GeneralSecurityException {
        byte[] info = utf8(label);
        byte[] block = Arrays.copyOf(info, info.length + 1);
        block[info.length] = 1;
        return Arrays.copyOf(hmac(prk, block), n);
    }

    private static String base32hex(byte[] src, int n) {
        var out = new StringBuilder(n * 8 / 5);
        int acc = 0, bits = 0;
        for (int i = 0; i < n; i++) {
            acc = (acc << 8) | Byte.toUnsignedInt(src[i]);
            bits += 8;
            while (bits >= 5) {
                out.append(BASE32HEX[(acc >>> (bits -= 5)) & 31]);
            }
        }
        if (bits != 0) out.append(BASE32HEX[(acc << (5 - bits)) & 31]);
        return out.toString();
    }

    public static final class Keys {
        private final byte[] outbound;
        private final byte[] inbound;
        private final byte[] integrityDigest;
        private final String authenticationDigest;
        private final byte[] outboundIv = new byte[16];
        private final byte[] inboundIv = new byte[16];
        private Keys(byte[] outbound, byte[] inbound, byte[] integrityDigest, String authenticationDigest) {
            this.outbound = outbound;
            this.inbound = inbound;
            this.integrityDigest = integrityDigest;
            this.authenticationDigest = authenticationDigest;
            // StreamCryptoUtils uses java.util.Random for IVs, seeded by the integrity digest hash.
            var random = new Random(Arrays.hashCode(integrityDigest));
            random.nextBytes(outboundIv);
            random.nextBytes(inboundIv);
        }
        public byte[] integrityDigest() { return integrityDigest.clone(); }
        public String authenticationDigest() { return authenticationDigest; }
        public boolean verifyIntegrity(byte[] signature) { return MessageDigest.isEqual(integrityDigest, signature); }

        /** New per-connection cipher for one direction. The caller must retain its stream state. */
        public Cipher cipher(boolean serverToClient, boolean encrypt) throws GeneralSecurityException {
            var cipher = Cipher.getInstance("AES/CFB8/NoPadding");
            cipher.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE,
                    new SecretKeySpec(serverToClient ? outbound : inbound, "AES"),
                    new IvParameterSpec(serverToClient ? outboundIv : inboundIv));
            return cipher;
        }
    }

    /** Fixed Mojang HTTPS endpoint. Building the URI does not execute authentication. */
    public static URI hasJoinedUri(String name, String digest, InetAddress optionalAddress) {
        if (name.isEmpty() || name.length() > 16) throw new IllegalArgumentException("invalid profile name");
        if (!digest.matches("[0-9A-V]{40}")) throw new IllegalArgumentException("invalid protocol authentication digest");
        return URI.create("https://sessionserver.mojang.com/session/minecraft/hasJoined?username=" +
                URLEncoder.encode(name, StandardCharsets.UTF_8) + "&serverId=" + digest +
                (optionalAddress == null ? "" : "&ip=" + URLEncoder.encode(optionalAddress.getHostAddress(), StandardCharsets.UTF_8)));
    }
}
