package calcite.wire;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.InputStreamReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import static calcite.wire.ConfigurationPackets.ChatVisibility;
import static calcite.wire.PlayChatPackets.*;
import static calcite.wire.PlayChatPresentation.*;

public final class PlayChatPresentationTest {
    static final String TEXT="A🧭BCDEFGHI";
    private static final UUID SENDER=new UUID(0,42);
    private static final ChatType TYPE=new ChatType(0,new NbtCodec.StringTag("Sender"),Optional.empty());
    private static final Mask PARTIAL=new Partial(new byte[]{6,1});
    private static final Seen EMPTY_SEEN=new Seen(0,0,(byte)0);
    private static final int SYSTEM=125;

    static List<byte[]> fixture()throws Exception{
        // Existing adapter, local handoff fixture only, without any account or published listener.
        var sender=adapter(SENDER,"Sender",ChatVisibility.FULL);
        var a=adapter(new UUID(0,43),"A",ChatVisibility.FULL);
        var b=adapter(new UUID(0,44),"B",ChatVisibility.FULL);
        var hidden=adapter(new UUID(0,45),"Hidden",ChatVisibility.HIDDEN);
        var excluded=adapter(new UUID(0,46),"Excluded",ChatVisibility.FULL);
        var system=adapter(new UUID(0,47),"System",ChatVisibility.SYSTEM);
        var adapters=List.of(a,b,hidden,excluded,system);
        var options=List.of(new Peer(ChatVisibility.FULL,true,false),new Peer(ChatVisibility.FULL,false,false),
                new Peer(ChatVisibility.HIDDEN,true,false),new Peer(ChatVisibility.FULL,false,true),
                new Peer(ChatVisibility.SYSTEM,false,false));
        var warmup=message(sender,1233);
        seed(sender,warmup,3);seed(a,warmup,5);seed(b,warmup,9);seed(excluded,warmup,13);
        var out=new ArrayList<byte[]>();
        emit(out,sender,adapters,message(sender,1234),broadcast(new Peer(ChatVisibility.FULL,false,false),options,PARTIAL,false));
        emit(out,sender,adapters,message(sender,1235),broadcast(new Peer(ChatVisibility.FULL,false,false),options,new FullyFiltered(),false));
        // SYSTEM can still send a message and receive the system warning, never the player echo.
        sender.updateVisibility(ChatVisibility.SYSTEM);
        emit(out,sender,adapters,message(sender,1236),broadcast(new Peer(ChatVisibility.SYSTEM,false,true),options,new FullyFiltered(),true));
        emit(out,sender,adapters,message(sender,1237),broadcast(new Peer(ChatVisibility.SYSTEM,true,false),options,PARTIAL,false));
        check(out.size()==9,"native fanout transcript shape");
        sender.updateVisibility(ChatVisibility.FULL);
        hidden.updateVisibility(ChatVisibility.FULL);
        system.updateVisibility(ChatVisibility.FULL);
        check(index(hidden,warmup)==0&&index(system,warmup)==0&&index(excluded,warmup)==13,
                "hidden/system/excluded recipients did not gain a global index");
        check(index(a,warmup)==7&&index(b,warmup)==12&&index(sender,warmup)==5,
                "drop and recipients do not consume another peer's index");
        // Wire-only opaque signatures: the actual adapter above never sees these fixture values.
        var old=fake((byte)'a');var current=fake((byte)'b');
        out.add(signedFixture(128,current,new PackedSignature(0,Optional.empty()),PARTIAL));
        out.add(signedFixture(255,current,new PackedSignature(-1,Optional.of(old)),new Pass()));
        return List.copyOf(out);
    }

    private static AuthenticatedPlayChat adapter(UUID id,String name,ChatVisibility visibility){
        var d=ConfigurationPackets.ClientInformation.defaults();
        var options=new ConfigurationPackets.ClientInformation(d.language(),d.viewDistance(),visibility,d.chatColors(),
                d.modelCustomisation(),d.mainHand(),d.textFiltering(),d.allowsListing(),d.particleStatus());
        var verifiedFixture=new LoginConfigurationSession.Result(new LoginPackets.Profile(id,name,List.of()),options,Optional.empty(),false);
        return new AuthenticatedPlayChat(verifiedFixture,false,List.of(),()->true);
    }
    private static AuthenticatedPlayChat.MessageAccepted message(AuthenticatedPlayChat sender,long now)throws ProtocolException {
        return (AuthenticatedPlayChat.MessageAccepted)sender.receive(writeInbound(new Message(TEXT,now,0,Optional.empty(),EMPTY_SEEN)),now);
    }
    private static void seed(AuthenticatedPlayChat recipient,AuthenticatedPlayChat.MessageAccepted m,int count)throws IOException{
        for(int i=0;i<count;i++)recipient.deliver(m,TYPE,Optional.empty(),new Pass()).orElseThrow();
    }
    private static int index(AuthenticatedPlayChat target,AuthenticatedPlayChat.MessageAccepted m)throws IOException{
        return readPlayerMessage(target.deliver(m,TYPE,Optional.empty(),new Pass()).orElseThrow().packet()).globalIndex();
    }
    private static void emit(List<byte[]> out,AuthenticatedPlayChat sender,List<AuthenticatedPlayChat> peers,
                             AuthenticatedPlayChat.MessageAccepted message,Broadcast plan)throws IOException{
        for(var choice:plan.peers())out.add(peers.get(choice.offset()).deliver(message,TYPE,Optional.empty(),choice.mask()).orElseThrow().packet());
        if(plan.echoMask().isPresent())out.add(sender.deliver(message,TYPE,Optional.empty(),plan.echoMask().orElseThrow()).orElseThrow().packet());
        if(plan.notice().isPresent())out.add(plan.notice().orElseThrow().encode());
    }
    private static Signature fake(byte value){
        byte[] b=new byte[256];Arrays.fill(b,value);return new Signature(b);
    }
    private static byte[] signedFixture(int global,Signature current,PackedSignature seen,Mask mask)throws IOException{
        return writePlayerMessage(new PlayerMessage(global,SENDER,7,Optional.of(current),
                new Body(TEXT,1238,91,List.of(seen)),Optional.empty(),mask,TYPE));
    }

    public static void main(String[] args)throws Exception{
        var typed=fixture();
        if(args.length==2&&args[0].equals("--emit")){
            try(var out=new DataOutputStream(Files.newOutputStream(Path.of(args[1])))){
                for(var b:typed){out.writeInt(b.length);out.write(b);}
            }
            return;
        }
        List<byte[]> nativeBodies;
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(PlayChatPresentationTest.class
                .getResourceAsStream("/wire/chat-routing-779.hex")),StandardCharsets.US_ASCII))){
            nativeBodies=reader.lines().map(HexFormat.of()::parseHex).toList();
        }
        check(typed.size()==11&&nativeBodies.size()==11,"mask fanout count");
        for(int i=0;i<typed.size();i++) {
            var p=nativeBodies.get(i);
            exact(p,typed.get(i),"original fanout bytes "+i);
            if((p[0]&255)==SYSTEM){
                exact(p,decodeSystem(p).encode(),"warning information unchanged");
                denied(()->decodeSystem(Arrays.copyOf(p,p.length+1)));
                for(int k=0;k<p.length;k++){
                    byte[] prefix=Arrays.copyOf(p,k);
                    denied(()->decodeSystem(prefix));
                }
            }else{
                var decoded=readPlayerMessage(p);
                check(decoded.body().signedText().equals(TEXT),"underlying accepted message stays unchanged");
                exact(p,writePlayerMessage(decoded),"player projection roundtrip "+i);
            }
        }

        var full=new FullyFiltered();
        var visible=new Peer(ChatVisibility.FULL,false,true);
        var available=List.of(new Peer(ChatVisibility.HIDDEN,true,true));
        var notice=broadcast(visible,available,full,false);
        check(notice.peers().isEmpty()&&!notice.echoSender()&&notice.notifySender(),"excluded hidden filtered peer still causes notification");
        var hidden=broadcast(new Peer(ChatVisibility.HIDDEN,true,false),available,full,true);
        check(hidden.peers().isEmpty()&&!hidden.echoSender()&&!hidden.notifySender(),"hidden sender gets neither echo nor warning");
        var only=broadcast(new Peer(ChatVisibility.FULL,true,false),List.of(),full,true);
        check(only.peers().isEmpty()&&only.echoMask().orElseThrow() instanceof Pass&&!only.notifySender(),"self echo unaffected without peers");
        denied(()->decodeSystem(new PacketWriter().varInt(SYSTEM).u8(0).bool(false).toByteArray()));
        check(decodeSystem(new SystemMessage(new NbtCodec.StringTag("overlay"),true).encode()).overlay(),"system overlay bit retained");
        System.out.println("Chat presentation: 11 exact pinned bodies, detached mask/visibility/exclusion and warning behavior, skipped-peer index stays unchanged");
    }
    private static void exact(byte[] a,byte[] b,String why){
        if(!Arrays.equals(a,b))throw new AssertionError(why+": "+HexFormat.of().formatHex(a)+" != "+HexFormat.of().formatHex(b));
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    @FunctionalInterface private interface Checked{void run()throws IOException;}
    private static void denied(Checked f)throws IOException{
        try{f.run();}catch(ProtocolException expected){return;}
        throw new AssertionError("malformed system chat accepted");
    }
}
