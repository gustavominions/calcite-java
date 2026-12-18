package calcite.wire;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import static calcite.wire.SignedChatValidation.*;

public final class SignedChatValidationTest {
    private static final UUID PLAYER=new UUID(0,2), SESSION=new UUID(0,101);
    private static final long NOW=1712345678901L;
    public static void main(String[] args) throws Exception {
        nativePayload();
        signatures();
        lastSeen();
        System.out.println("SignedChatValidationTest: native payload/checksum, trusted key binding, session message replay, timestamp, rolling ACK and caps");
    }
    private static void nativePayload() throws Exception {
        List<String> lines;
        try(var in=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                SignedChatValidationTest.class.getResourceAsStream("/wire/signed-chat-validation-779.txt")),StandardCharsets.US_ASCII))) {
            lines=in.lines().toList();
        }
        var seen=List.of(PlayChatPacketsTest.signature());
        check(lines.size()==2 && Arrays.equals(HexFormat.of().parseHex(lines.get(0)),
                messagePayload(PLAYER,SESSION,300,"héllo",-3001,-10,seen)),"original payload before Unix epoch");
        check(Integer.parseInt(lines.get(1))==checksum(seen),"original rolling checksum");
    }
    private static void signatures() throws Exception {
        var generator=KeyPairGenerator.getInstance("RSA"); generator.initialize(2048);
        var authority=generator.generateKeyPair(); var sender=generator.generateKeyPair();
        var authorities=List.of(authority.getPublic());
        var oldKey=new PlayPlayerListPacket.ChatSession(SESSION,NOW+1000,sender.getPublic().getEncoded(),new byte[0]);
        var certified=new PlayPlayerListPacket.ChatSession(SESSION,oldKey.expiryMs(),oldKey.publicKeyDer(),
                sign(authority.getPrivate(),"SHA1withRSA",certificatePayload(PLAYER,oldKey)));
        var sessionUpdate=new PlayChatPackets.SessionUpdate(certified);
        var raw=PlayChatPackets.writeInbound(sessionUpdate);
        check(Arrays.equals(raw,PlayChatPackets.writeInbound(PlayChatPackets.readInbound(raw))),"certificate packet can roundtrip");
        check(new SignedChatValidation(PLAYER,List.of()).offer(certified)==UpdateStatus.IGNORED_NO_TRUST_KEYS,"no insecure trust fallback");
        check(new SignedChatValidation(new UUID(0,3),authorities).offer(certified)==UpdateStatus.INVALID_CERTIFICATE,"cannot use other profile certificate");
        var chain=new SignedChatValidation(PLAYER,authorities);
        check(chain.offer(certified)==UpdateStatus.ACCEPTED,"bound trusted certificate");
        check(chain.offer(new PlayPlayerListPacket.ChatSession(new UUID(1,0),certified.expiryMs(),certified.publicKeyDer(),certified.keySignature()))
                ==UpdateStatus.UNCHANGED,"same profile key ignores new session ID");
        check(chain.offer(new PlayPlayerListPacket.ChatSession(SESSION,NOW,sender.getPublic().getEncoded(),new byte[0]))
                == UpdateStatus.OLDER_EXPIRY,"older key rejected");
        check(chain.verifyNext("example",NOW,42,Optional.empty(),List.of(),NOW).failure().orElseThrow()==Failure.MISSING_SIGNATURE,
                "unsigned chat is not accepted");
        var seen=List.of(PlayChatPacketsTest.signature());
        var first=new PlayChatPackets.Signature(sign(sender.getPrivate(),"SHA256withRSA",messagePayload(PLAYER,SESSION,0,"example",NOW,42,seen)));
        check(chain.verifyNext("example",NOW,42,Optional.of(first),seen,NOW).index()==0,"valid index zero");
        check(chain.verifyNext("example",NOW,42,Optional.of(first),seen,NOW).failure().orElseThrow()==Failure.INVALID_SIGNATURE,"replayed signed body rejected");
        check(chain.verifyNext("example",NOW,42,Optional.of(first),seen,NOW).failure().orElseThrow()==Failure.BROKEN_CHAIN,"replay breaks chain");
        var other=new SignedChatValidation(PLAYER,authorities); other.offer(certified);
        check(other.verifyNext("example",NOW,42,Optional.of(first),seen,NOW+1001).failure().orElseThrow()==Failure.EXPIRED_KEY,
                "expired key rejected");
        var backwards=new SignedChatValidation(PLAYER,authorities); backwards.offer(certified);
        check(backwards.verifyNext("example",NOW,42,Optional.of(first),seen,NOW).index()==0,"advance fresh chain");
        check(backwards.verifyNext("example",NOW-1,42,Optional.of(first),seen,NOW).failure().orElseThrow()==Failure.OUT_OF_ORDER,
                "out-of-order timestamp breaks chain");
    }
    private static void lastSeen() throws Exception {
        LastSeen delivered=new LastSeen();
        var first=PlayChatPacketsTest.signature();
        check(delivered.addPending(first) && delivered.addPending(first) && delivered.trackedCount()==21,"same pending signature is not tracked twice");
        var seen=new PlayChatPackets.Seen(1,1<<19,checksum(List.of(first)));
        check(delivered.apply(seen).size()==1 && delivered.apply(new PlayChatPackets.Seen(0,1<<19,(byte)0)).size()==1,
                "previously seen remains acknowledged");
        throwsProtocol(()->delivered.apply(new PlayChatPackets.Seen(0,0,(byte)0)),"cannot unsee");
        throwsProtocol(()->new LastSeen().apply(new PlayChatPackets.Seen(0,1,(byte)0)),"cannot acknowledge unseen");
        throwsProtocol(()->new LastSeen().applyOffset(1),"cannot go past pending");
        throwsProtocol(()->new LastSeen().apply(new PlayChatPackets.Seen(0,1<<20,(byte)0)),"last-seen high bits");
        var brokenChecksum=new LastSeen(); brokenChecksum.addPending(first);
        throwsProtocol(()->brokenChecksum.apply(new PlayChatPackets.Seen(1,1<<19,
                (byte)(checksum(List.of(first))==1?2:1))),"checksum");
        var flood=new LastSeen();
        for(int i=0;i<MAX_PENDING-WINDOW+1;i++) {
            byte[] signature=new byte[256]; signature[0]=(byte)i; signature[1]=(byte)(i>>>8);
            check(flood.addPending(new PlayChatPackets.Signature(signature))==(i<MAX_PENDING-WINDOW),"pending threshold");
        }
    }
    private static byte[] sign(PrivateKey key,String algorithm,byte[] payload) throws Exception {
        var signer=java.security.Signature.getInstance(algorithm); signer.initSign(key); signer.update(payload); return signer.sign();
    }
    @FunctionalInterface private interface Attempt {void run() throws Exception;}
    private static void throwsProtocol(Attempt f,String why) throws Exception {
        try { f.run(); } catch(ProtocolException good) { return; }
        throw new AssertionError("accepted "+why);
    }
    private static void check(boolean ok,String msg) { if(!ok) throw new AssertionError(msg); }
}
