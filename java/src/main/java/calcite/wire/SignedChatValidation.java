package calcite.wire;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import static calcite.wire.PlayChatPackets.*;

/** Owner-thread signed-chat validation with explicit trusted-service key input; no network trust fetching. */
public final class SignedChatValidation {
    public static final int WINDOW=20, MAX_PENDING=4096;
    public static final long MESSAGE_EXPIRES_MS=300000;
    private final UUID authenticated;
    private final List<PublicKey> certificateAuthorities;
    private PlayPlayerListPacket.ChatSession session;
    private PublicKey key;
    private int index;
    private long lastTimestamp;
    private boolean broken;

    public SignedChatValidation(UUID authenticated,List<PublicKey> certificateAuthorities) {
        this.authenticated=Objects.requireNonNull(authenticated);
        this.certificateAuthorities=List.copyOf(certificateAuthorities);
    }
    public enum UpdateStatus { UNCHANGED, ACCEPTED, IGNORED_NO_TRUST_KEYS, OLDER_EXPIRY, INVALID_CERTIFICATE }
    public enum Failure { NO_KEY, EXPIRED_KEY, MISSING_SIGNATURE, BROKEN_CHAIN, OUT_OF_ORDER, INVALID_SIGNATURE }
    public record Validation(int index,boolean expired,Optional<Failure> failure) {}

    public UpdateStatus offer(PlayPlayerListPacket.ChatSession candidate) {
        if(session!=null) {
            if(sameKey(session,candidate)) return UpdateStatus.UNCHANGED;
            if(candidate.expiryMs()<session.expiryMs()) return UpdateStatus.OLDER_EXPIRY;
        }
        if(certificateAuthorities.isEmpty()) return UpdateStatus.IGNORED_NO_TRUST_KEYS;
        PublicKey certified;
        try { certified=PlayPlayerListPacket.parseKey(candidate.publicKeyDer()); }
        catch(ProtocolException invalid) { return UpdateStatus.INVALID_CERTIFICATE; }
        byte[] payload=certificatePayload(authenticated,candidate);
        byte[] signature=candidate.keySignature();
        for(PublicKey service:certificateAuthorities) if(verify(service,"SHA1withRSA",payload,signature)) {
            session=candidate; key=certified; index=0; lastTimestamp=0; broken=false;
            return UpdateStatus.ACCEPTED;
        }
        return UpdateStatus.INVALID_CERTIFICATE;
    }

    /**
     * Only signatures from the validated last-seen window may be passed to this call. Status is
     * not permission to broadcast; chat rate, character, filtering and gameplay rules are separate.
     */
    public Validation verifyNext(String text,long timestampMs,long salt,Optional<Signature> signature,
                                 List<Signature> lastSeen,long nowMs) {
        if(session==null) return reject(Failure.NO_KEY);
        if(signature.isEmpty()) return reject(Failure.MISSING_SIGNATURE);
        if(session.expiryMs()<nowMs) return reject(Failure.EXPIRED_KEY);
        if(broken) return reject(Failure.BROKEN_CHAIN);
        if(timestampMs<lastTimestamp) { broken=true; return reject(Failure.OUT_OF_ORDER); }
        lastTimestamp=timestampMs;
        byte[] payload=messagePayload(authenticated,session.id(),index,text,timestampMs,salt,lastSeen);
        if(!verify(key,"SHA256withRSA",payload,signature.get().bytes())) {
            broken=true; return reject(Failure.INVALID_SIGNATURE);
        }
        var result=new Validation(index,timestampMs<nowMs-MESSAGE_EXPIRES_MS,Optional.empty());
        if(index==Integer.MAX_VALUE) broken=true; else index++;
        return result;
    }
    public void breakChain() { broken=true; }
    private static Validation reject(Failure why) { return new Validation(-1,false,Optional.of(why)); }
    private static boolean sameKey(PlayPlayerListPacket.ChatSession a,PlayPlayerListPacket.ChatSession b) {
        return a.expiryMs()==b.expiryMs() && Arrays.equals(a.publicKeyDer(),b.publicKeyDer())
                && Arrays.equals(a.keySignature(),b.keySignature());
    }
    static byte[] certificatePayload(UUID profile,PlayPlayerListPacket.ChatSession c) {
        return new PacketWriter().uuid(profile).i64(c.expiryMs()).raw(c.publicKeyDer()).toByteArray();
    }
    static byte[] messagePayload(UUID profile,UUID session,int index,String text,long timestamp,long salt,List<Signature> seen) {
        if(text.length()>256 || seen.size()>WINDOW) throw new IllegalArgumentException("signed body exceeds protocol field limit");
        byte[] content=text.getBytes(StandardCharsets.UTF_8);
        var w=new PacketWriter(64+content.length+seen.size()*256).i32(1).uuid(profile).uuid(session)
                .i32(index).i64(salt).i64(Math.floorDiv(timestamp,1000)).i32(content.length).raw(content).i32(seen.size());
        for(var s:seen) w.raw(s.bytes());
        return w.toByteArray();
    }
    private static boolean verify(PublicKey key,String algorithm,byte[] payload,byte[] signature) {
        try {
            var validator=java.security.Signature.getInstance(algorithm);
            validator.initVerify(key); validator.update(payload); return validator.verify(signature);
        } catch(GeneralSecurityException invalid) { return false; }
    }

    /**
     * Fixed-width rolling acknowledgement window. As in the original, a rejected malformed ACK is
     * terminal for the connection; this class does not attempt to repair a failed state.
     */
    public static final class LastSeen {
        private final Signature[] ring=new Signature[MAX_PENDING+1];
        private final boolean[] pending=new boolean[ring.length];
        private int head,size=WINDOW;
        private Signature lastSent;
        public int trackedCount() { return size; }
        public boolean addPending(Signature signature) {
            if(lastSent!=null && Arrays.equals(lastSent.bytes(),signature.bytes())) return size<=MAX_PENDING;
            if(size>=ring.length) return false;
            int slot=(head+size)%ring.length;
            ring[slot]=signature; pending[slot]=true; lastSent=signature; size++;
            return size<=MAX_PENDING;
        }
        public void applyOffset(int offset) throws ProtocolException {
            int most=size-WINDOW;
            if(offset<0 || offset>most)
                throw new ProtocolException("Advanced last seen window by "+offset+" messages, but expected at most "+most);
            for(int i=0;i<offset;i++) {
                ring[head]=null; pending[head]=false; head=(head+1)%ring.length;
            }
            size-=offset;
        }
        public List<Signature> apply(Seen update) throws ProtocolException {
            applyOffset(update.offset());
            if((update.windowBits()&0xf00000)!=0) {
                int n=Integer.SIZE-Integer.numberOfLeadingZeros(update.windowBits());
                throw new ProtocolException("Last seen update contained "+n+" messages, but maximum window size is 20");
            }
            var delivered=new ArrayList<Signature>(WINDOW);
            for(int i=0;i<WINDOW;i++) {
                int slot=(head+i)%ring.length;
                if(update.acknowledges(i)) {
                    if(ring[slot]==null) throw new ProtocolException("Last seen update acknowledged unknown or previously ignored message at index "+i);
                    delivered.add(ring[slot]); pending[slot]=false;
                } else if(ring[slot]!=null) {
                    if(!pending[slot]) throw new ProtocolException("Last seen update ignored previously acknowledged message at index "+i);
                    ring[slot]=null; pending[slot]=false;
                }
            }
            if(update.checksum()!=0 && update.checksum()!=checksum(delivered))
                throw new ProtocolException("Checksum mismatch on last seen update: the client and server must have desynced");
            return List.copyOf(delivered);
        }
    }
    static byte checksum(List<Signature> signatures) {
        int result=1;
        for(var sig:signatures) result=31*result+Arrays.hashCode(sig.bytes());
        return (byte)result==0?1:(byte)result;
    }
}
