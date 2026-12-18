package calcite.wire;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import static calcite.wire.PlayChatPackets.*;

public final class PlayChatPacketsTest {
    private static final long TIME=1712345678901L;
    static Signature signature() {
        byte[] bytes=new byte[256];
        for(int i=0;i<bytes.length;i++) bytes[i]=(byte)i;
        return new Signature(bytes);
    }
    static List<byte[]> emitFixture() throws Exception {
        var seen=new Seen(128,0x080001,(byte)-2);
        var sig=signature();
        var source=new ChatType(0,new NbtCodec.StringTag("Fixture"),Optional.empty());
        var message=new PlayerMessage(128,new UUID(0,2),12,Optional.of(sig),
                new Body("test",TIME,-10,List.of(new PackedSignature(12,Optional.empty()),new PackedSignature(-1,Optional.of(sig)))),
                Optional.of(new NbtCodec.StringTag("display")),new Partial(new byte[]{4}),source);
        return List.of(writeInbound(new Message("héllo",TIME,-10,Optional.of(sig),seen)),
                writeInbound(new Message("unsigned",0,0,Optional.empty(),new Seen(0,0,(byte)0))),
                writeInbound(new Ack(128)),writeInbound(new Command("help page")),
                writeInbound(new SignedCommand("msg Fixture test",TIME,-42,List.of(new Argument("message",sig)),seen)),
                writeDisguised(new Disguised(new NbtCodec.StringTag("test"),source)),writePlayerMessage(message));
    }
    public static void main(String[] args) throws Exception {
        List<byte[]> oracle;
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                PlayChatPacketsTest.class.getResourceAsStream("/wire/play-chat-779.hex")),StandardCharsets.US_ASCII))) {
            oracle=reader.lines().map(HexFormat.of()::parseHex).toList();
        }
        var packets=emitFixture();
        check(packets.size()==oracle.size() && oracle.size()==7,"reference fixture count");
        for(int i=0;i<packets.size();i++) {
            check(Arrays.equals(packets.get(i),oracle.get(i)),"native chat bytes "+i);
            var p=oracle.get(i); check(Arrays.equals(p,roundtrip(i,p)),"chat roundtrip "+i);
            for(int n=0;n<p.length;n++) rejects(i,Arrays.copyOf(p,n));
            rejects(i,Arrays.copyOf(p,p.length+1));
        }
        var incoming=(Message)readInbound(oracle.get(0));
        check(incoming.seen().acknowledges(0) && incoming.seen().acknowledges(19) &&
                !incoming.seen().acknowledges(1) && incoming.seen().checksum()==-2 && incoming.timestampMs()==TIME,
                "signed message metadata");
        var player=readPlayerMessage(oracle.get(6));
        check(player.body().lastSeen().getFirst().cacheIndex()==12 && player.body().lastSeen().getLast().full().isPresent()
                && Arrays.equals(((Partial)player.filter()).mask(),new byte[]{4}),"packed signatures and partial filter");
        var argsTooLarge=new ArrayList<Argument>();
        for(int i=0;i<9;i++) argsTooLarge.add(new Argument("arg",signature()));
        try {
            writeInbound(new SignedCommand("test",0,0,argsTooLarge,new Seen(0,0,(byte)0)));
            throw new AssertionError("accepted nine argument signatures");
        } catch(ProtocolException expected) { }
        System.out.println("PlayChatPacketsTest: 7 native chat packets, signature boundaries, ACK bits and filters matched");
    }
    private static byte[] roundtrip(int i,byte[] p) throws Exception {
        return switch(i) {
            case 5 -> writeDisguised(readDisguised(p));
            case 6 -> writePlayerMessage(readPlayerMessage(p));
            default -> writeInbound(readInbound(p));
        };
    }
    private static void rejects(int i,byte[] p) throws Exception {
        try { roundtrip(i,p); } catch(ProtocolException expected) { return; }
        throw new AssertionError("malformed chat packet accepted "+i);
    }
    private static void check(boolean ok,String msg) { if(!ok) throw new AssertionError(msg); }
}
