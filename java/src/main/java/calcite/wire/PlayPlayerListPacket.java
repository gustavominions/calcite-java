package calcite.wire;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Pinned tab-list messages. Chat session fields are serialized, not trusted by this codec. */
public final class PlayPlayerListPacket {
    private static final int UPDATE=id(CLIENTBOUND,"player_info_update"), REMOVE=id(CLIENTBOUND,"player_info_remove");
    public static final int ADD_PLAYER=1, INITIALIZE_CHAT=2, GAME_MODE=4, LISTED=8, LATENCY=16, DISPLAY_NAME=32, LIST_ORDER=64, HAT=128;
    private static final int MAX_PLAYERS=65536;
    private PlayPlayerListPacket() {}

    public record ChatSession(UUID id,long expiryMs,byte[] publicKeyDer,byte[] keySignature) {
        public ChatSession {
            Objects.requireNonNull(id);
            if(publicKeyDer.length>512 || keySignature.length>4096) throw new IllegalArgumentException("chat key exceeds field limit");
            publicKeyDer=publicKeyDer.clone(); keySignature=keySignature.clone();
        }
        @Override public byte[] publicKeyDer() { return publicKeyDer.clone(); }
        @Override public byte[] keySignature() { return keySignature.clone(); }
    }
    public record Entry(UUID id,String name,List<LoginPackets.Property> properties,Optional<ChatSession> chat,
                        PlayJoinPackets.GameMode mode,boolean listed,int latency,Optional<NbtCodec.Tag> display,
                        int order,boolean hat) {
        public Entry {
            Objects.requireNonNull(id); Objects.requireNonNull(name); properties=List.copyOf(properties); Objects.requireNonNull(chat);
            Objects.requireNonNull(mode); Objects.requireNonNull(display);
        }
        public Entry withHat(boolean value) {
            return hat==value?this:new Entry(id,name,properties,chat,mode,listed,latency,display,order,value);
        }
        public Entry withLatency(int value) {
            return latency==value?this:new Entry(id,name,properties,chat,mode,listed,value,display,order,hat);
        }
    }
    public record Update(int actions,List<Entry> entries) {
        public Update {
            if(actions<0 || actions>255) throw new IllegalArgumentException("action mask exceeds 8 bits");
            entries=List.copyOf(entries);
        }
    }

    public static byte[] writeUpdate(Update v) throws IOException {
        if(v.entries().size()>MAX_PLAYERS) throw new ProtocolException("too many tab list entries");
        int mask=v.actions(); var w=new PacketWriter().varInt(UPDATE).u8(mask).varInt(v.entries().size());
        for(var e:v.entries()) {
            w.uuid(e.id());
            if (has(mask,ADD_PLAYER)) {
                if(e.properties().size()>16) throw new ProtocolException("too many tab list profile properties");
                w.string(e.name(),16).varInt(e.properties().size());
                for(var p:e.properties()) {
                    w.string(p.name(),64).string(p.value(),MAX_STRING).bool(p.signature()!=null);
                    if(p.signature()!=null) w.string(p.signature(),1024);
                }
            }
            if (has(mask,INITIALIZE_CHAT)) {
                w.bool(e.chat().isPresent());
                if(e.chat().isPresent()) {
                    writeChatSession(w,e.chat().get());
                }
            }
            if(has(mask,GAME_MODE)) w.varInt(e.mode().ordinal());
            if(has(mask,LISTED)) w.bool(e.listed());
            if(has(mask,LATENCY)) w.varInt(e.latency());
            if(has(mask,DISPLAY_NAME)) {
                w.bool(e.display().isPresent());
                if(e.display().isPresent()) w.raw(NbtCodec.writeNetwork(e.display().get()));
            }
            if(has(mask,LIST_ORDER)) w.varInt(e.order());
            if(has(mask,HAT)) w.bool(e.hat());
            if(w.size()>MAX_PAYLOAD) throw new ProtocolException("tab list packet exceeds wire budget");
        }
        return finish(w);
    }

    public static Update readUpdate(byte[] p) throws IOException {
        var r=expect(p,UPDATE); int mask=r.u8(), size=count(r,MAX_PLAYERS,16);
        var entries=new ArrayList<Entry>(Math.min(size,256));
        for(int i=0;i<size;i++) {
            UUID id=r.uuid(); String name=""; List<LoginPackets.Property> properties=List.of();
            if(has(mask,ADD_PLAYER)) {
                name=r.string(16); int n=count(r,16,3);
                var list=new ArrayList<LoginPackets.Property>(n);
                for(int j=0;j<n;j++) list.add(new LoginPackets.Property(r.string(64),r.string(MAX_STRING),r.bool()?r.string(1024):null));
                properties=list;
            }
            Optional<ChatSession> chat=Optional.empty();
            if(has(mask,INITIALIZE_CHAT)&&r.bool()) {
                chat=Optional.of(readChatSession(r));
            }
            var mode=has(mask,GAME_MODE)?PlayJoinPackets.GameMode.byId(r.varInt()):PlayJoinPackets.GameMode.SURVIVAL;
            boolean listed=has(mask,LISTED)&&r.bool(); int latency=has(mask,LATENCY)?r.varInt():0;
            Optional<NbtCodec.Tag> display=has(mask,DISPLAY_NAME)&&r.bool()?Optional.of(NbtCodec.readNetwork(r,NbtCodec.DEFAULT_LIMITS)):Optional.empty();
            int order=has(mask,LIST_ORDER)?r.varInt():0; boolean hat=has(mask,HAT)&&r.bool();
            entries.add(new Entry(id,name,properties,chat,mode,listed,latency,display,order,hat));
        }
        r.finish(); return new Update(mask,entries);
    }
    public static byte[] writeRemove(List<UUID> ids) throws ProtocolException {
        if(ids.size()>MAX_PLAYERS) throw new ProtocolException("too many tab list removals");
        var w=new PacketWriter().varInt(REMOVE).varInt(ids.size()); for(var id:ids) w.uuid(id); return finish(w);
    }
    public static List<UUID> readRemove(byte[] p) throws ProtocolException {
        var r=expect(p,REMOVE); int size=count(r,MAX_PLAYERS,16);
        var v=new ArrayList<UUID>(Math.min(size,256));
        for(int i=0;i<size;i++) v.add(r.uuid());
        r.finish(); return List.copyOf(v);
    }
    private static boolean has(int mask,int bit) { return (mask & bit)!=0; }
    static void writeChatSession(PacketWriter w,ChatSession c) throws ProtocolException {
        parseKey(c.publicKeyDer);
        w.uuid(c.id()).i64(c.expiryMs()).byteArray(c.publicKeyDer,512).byteArray(c.keySignature,4096);
    }
    static ChatSession readChatSession(PacketReader r) throws ProtocolException {
        UUID session=r.uuid(); long expires=r.i64(); byte[] der=r.byteArray(512); parseKey(der);
        return new ChatSession(session,expires,der,r.byteArray(4096));
    }
    static java.security.PublicKey parseKey(byte[] der) throws ProtocolException {
        try { return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der)); }
        catch (GeneralSecurityException invalid) { throw new ProtocolException("Malformed public key bytes",invalid); }
    }
}
