package calcite.wire;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Pinned signed-chat wire records, not a key trust or signed-message authorization implementation. */
public final class PlayChatPackets {
    private static final int CHAT=id(SERVERBOUND,"chat"), ACK=id(SERVERBOUND,"chat_ack"), COMMAND=id(SERVERBOUND,"chat_command");
    private static final int SIGNED_COMMAND=id(SERVERBOUND,"chat_command_signed"), PLAYER=id(CLIENTBOUND,"player_chat");
    private static final int SESSION=id(SERVERBOUND,"chat_session_update");
    private static final int DISGUISED=id(CLIENTBOUND,"disguised_chat");
    private static final int SIGNATURE_BYTES=256;
    private PlayChatPackets() {}
    public record Signature(byte[] bytes) {
        public Signature {
            if(bytes.length!=SIGNATURE_BYTES) throw new IllegalArgumentException("message signature must be 256 bytes");
            bytes=bytes.clone();
        }
        @Override public byte[] bytes() { return bytes.clone(); }
        private void raw(PacketWriter w) { w.raw(bytes); }
    }
    /** windowBits preserves the exact three bytes, including the upper four unused bits. */
    public record Seen(int offset,int windowBits,byte checksum) {
        public Seen { if((windowBits & ~0xffffff)!=0) throw new IllegalArgumentException("last-seen bit window is three bytes"); }
        public boolean acknowledges(int index) {
            if(index<0 || index>=20) throw new IndexOutOfBoundsException(index);
            return (windowBits & (1<<index))!=0;
        }
    }
    public sealed interface Inbound permits Message,Ack,Command,SignedCommand,SessionUpdate {}
    public record SessionUpdate(PlayPlayerListPacket.ChatSession session) implements Inbound {
        public SessionUpdate { Objects.requireNonNull(session); }
    }
    public record Message(String message,long timestampMs,long salt,Optional<Signature> signature,Seen seen) implements Inbound {
        public Message { Objects.requireNonNull(message); Objects.requireNonNull(signature); Objects.requireNonNull(seen); }
    }
    public record Ack(int offset) implements Inbound {}
    public record Command(String command) implements Inbound { public Command { Objects.requireNonNull(command); } }
    public record Argument(String name,Signature signature) {
        public Argument { Objects.requireNonNull(name); Objects.requireNonNull(signature); }
    }
    public record SignedCommand(String command,long timestampMs,long salt,List<Argument> arguments,Seen seen) implements Inbound {
        public SignedCommand { Objects.requireNonNull(command); arguments=List.copyOf(arguments); Objects.requireNonNull(seen); }
    }
    public record PackedSignature(int cacheIndex,Optional<Signature> full) {
        public PackedSignature {
            Objects.requireNonNull(full);
            if((cacheIndex==-1)!=full.isPresent()) throw new IllegalArgumentException("signature cache discriminant");
        }
    }
    public record Body(String signedText,long timestampMs,long salt,List<PackedSignature> lastSeen) {
        public Body { Objects.requireNonNull(signedText); lastSeen=List.copyOf(lastSeen); }
    }
    public sealed interface Mask permits Pass,FullyFiltered,Partial {}
    public record Pass() implements Mask {}
    public record FullyFiltered() implements Mask {}
    public record Partial(byte[] mask) implements Mask {
        public Partial { if(mask.length>MAX_PAYLOAD) throw new IllegalArgumentException("filter mask too large"); mask=mask.clone(); }
        @Override public byte[] mask() { return mask.clone(); }
    }
    public record ChatType(int registryId,NbtCodec.Tag name,Optional<NbtCodec.Tag> target) {
        public ChatType { Objects.requireNonNull(name); Objects.requireNonNull(target); }
    }
    public record PlayerMessage(int globalIndex,UUID sender,int index,Optional<Signature> signature,Body body,
                                Optional<NbtCodec.Tag> unsignedContent,Mask filter,ChatType chatType) {
        public PlayerMessage {
            Objects.requireNonNull(sender); Objects.requireNonNull(signature); Objects.requireNonNull(body);
            Objects.requireNonNull(unsignedContent); Objects.requireNonNull(filter); Objects.requireNonNull(chatType);
        }
    }
    public record Disguised(NbtCodec.Tag content,ChatType chatType) {
        public Disguised { Objects.requireNonNull(content); Objects.requireNonNull(chatType); }
    }
    public static Inbound readInbound(byte[] bytes) throws ProtocolException {
        var r=reader(bytes); int id=r.varInt();
        Inbound v;
        if(id==CHAT) v=new Message(r.string(256),r.i64(),r.i64(),signature(r),seen(r));
        else if(id==ACK) v=new Ack(r.varInt());
        else if(id==COMMAND) v=new Command(r.string(MAX_STRING));
        else if(id==SIGNED_COMMAND) {
            String command=r.string(MAX_STRING); long time=r.i64(), salt=r.i64();
            int n=count(r,8,SIGNATURE_BYTES+1);
            var args=new ArrayList<Argument>(n);
            for(int i=0;i<n;i++) args.add(new Argument(r.string(16),new Signature(r.bytes(SIGNATURE_BYTES))));
            v=new SignedCommand(command,time,salt,args,seen(r));
        } else if(id==SESSION) v=new SessionUpdate(PlayPlayerListPacket.readChatSession(r));
        else throw new ProtocolException("not an inbound chat packet "+id);
        r.finish(); return v;
    }
    public static byte[] writeInbound(Inbound v) throws ProtocolException {
        var w=new PacketWriter();
        switch(v) {
            case Message m -> {
                w.varInt(CHAT).string(m.message(),256).i64(m.timestampMs()).i64(m.salt());
                signature(w,m.signature()); seen(w,m.seen());
            }
            case Ack a -> w.varInt(ACK).varInt(a.offset());
            case Command c -> w.varInt(COMMAND).string(c.command(),MAX_STRING);
            case SessionUpdate u -> { w.varInt(SESSION); PlayPlayerListPacket.writeChatSession(w,u.session()); }
            case SignedCommand c -> {
                if(c.arguments().size()>8) throw new ProtocolException("too many command signatures");
                w.varInt(SIGNED_COMMAND).string(c.command(),MAX_STRING).i64(c.timestampMs()).i64(c.salt()).varInt(c.arguments().size());
                for(var a:c.arguments()) { w.string(a.name(),16); a.signature().raw(w); }
                seen(w,c.seen());
            }
        }
        return finish(w);
    }
    public static byte[] writePlayerMessage(PlayerMessage v) throws IOException {
        var w=new PacketWriter().varInt(PLAYER).varInt(v.globalIndex()).uuid(v.sender()).varInt(v.index());
        signature(w,v.signature()); var body=v.body();
        if(body.lastSeen().size()>20) throw new ProtocolException("too many last-seen signatures");
        w.string(body.signedText(),256).i64(body.timestampMs()).i64(body.salt()).varInt(body.lastSeen().size());
        for(var s:body.lastSeen()) {
            w.varInt(s.cacheIndex()+1);
            if(s.cacheIndex()==-1) s.full().orElseThrow().raw(w);
        }
        component(w,v.unsignedContent());
        switch(v.filter()) {
            case Pass ignored -> w.varInt(0);
            case FullyFiltered ignored -> w.varInt(1);
            case Partial p -> w.varInt(2).byteArray(p.mask,MAX_PAYLOAD);
        }
        chatType(w,v.chatType());
        return finish(w);
    }
    public static PlayerMessage readPlayerMessage(byte[] pkt) throws IOException {
        var r=expect(pkt,PLAYER); int global=r.varInt(); UUID sender=r.uuid(); int local=r.varInt();
        var signature=signature(r);
        String message=r.string(256); long timestamp=r.i64(), salt=r.i64(); int n=count(r,20,1);
        var packed=new ArrayList<PackedSignature>(n);
        for(int i=0;i<n;i++) {
            int cacheIndex=r.varInt()-1;
            packed.add(new PackedSignature(cacheIndex,cacheIndex==-1?Optional.of(new Signature(r.bytes(SIGNATURE_BYTES))):Optional.empty()));
        }
        var unsigned=component(r);
        Mask mask=switch(r.varInt()) {
            case 1 -> new FullyFiltered();
            case 2 -> new Partial(r.byteArray(MAX_PAYLOAD));
            default -> new Pass();
        };
        var v=new PlayerMessage(global,sender,local,signature,new Body(message,timestamp,salt,packed),unsigned,mask,chatType(r));
        r.finish(); return v;
    }
    public static byte[] writeDisguised(Disguised v) throws IOException {
        var w=new PacketWriter().varInt(DISGUISED).raw(NbtCodec.writeNetwork(v.content()));
        chatType(w,v.chatType()); return finish(w);
    }
    public static Disguised readDisguised(byte[] p) throws IOException {
        var r=expect(p,DISGUISED); var v=new Disguised(nbt(r),chatType(r)); r.finish(); return v;
    }
    private static Seen seen(PacketReader r) throws ProtocolException {
        return new Seen(r.varInt(),r.u8() | r.u8()<<8 | r.u8()<<16,(byte)r.u8());
    }
    private static void seen(PacketWriter w,Seen v) {
        w.varInt(v.offset()).u8(v.windowBits()&255).u8(v.windowBits()>>>8&255).u8(v.windowBits()>>>16).u8(Byte.toUnsignedInt(v.checksum()));
    }
    private static Optional<Signature> signature(PacketReader r) throws ProtocolException {
        return r.bool()?Optional.of(new Signature(r.bytes(SIGNATURE_BYTES))):Optional.empty();
    }
    private static void signature(PacketWriter w,Optional<Signature> s) {
        w.bool(s.isPresent()); if(s.isPresent()) s.get().raw(w);
    }
    private static NbtCodec.Tag nbt(PacketReader r) throws IOException { return NbtCodec.readNetwork(r,NbtCodec.DEFAULT_LIMITS); }
    private static void component(PacketWriter w,Optional<NbtCodec.Tag> value) throws IOException {
        w.bool(value.isPresent()); if(value.isPresent()) w.raw(NbtCodec.writeNetwork(value.get()));
    }
    private static Optional<NbtCodec.Tag> component(PacketReader r) throws IOException {
        return r.bool()?Optional.of(nbt(r)):Optional.empty();
    }
    private static void chatType(PacketWriter w,ChatType v) throws IOException {
        if (v.registryId()==-1) throw new ProtocolException("a chat type sent whole");
        w.varInt(v.registryId()+1).raw(NbtCodec.writeNetwork(v.name())); component(w,v.target());
    }
    private static ChatType chatType(PacketReader r) throws IOException {
        int holder=r.varInt(); if(holder==0) throw new ProtocolException("a chat type sent whole");
        return new ChatType(holder-1,nbt(r),component(r));
    }
}
