package calcite.world;

import calcite.runtime.BoundedPlayTranscript;
import calcite.runtime.PlayOptionsAudience;
import calcite.runtime.PlaySignedChatAudience;
import calcite.wire.*;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.wire.MinecraftProtocol.State.PLAY;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayChatPackets.*;
import static calcite.wire.PlayJoinPackets.GameMode.CREATIVE;
import static calcite.world.SavedPlayClientOptionsTcpTest.*;
import static calcite.world.SavedWorldTcpAdmissionTest.*;

public final class SavedSignedChatTcpTest {
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(640,1),"ChatAlice",List.of());
    private static final LoginPackets.Profile B=new LoginPackets.Profile(new UUID(640,2),"ChatBob",List.of());
    private static final UUID SESSION_A=new UUID(641,1),SESSION_B=new UUID(641,2);
    private static final long NOW=1750000000123L, EXPIRY=NOW+60_000;
    private static final String BAD_CERT="multiplayer.disconnect.invalid_public_key_signature";
    private static final Seen EMPTY=new Seen(0,0,(byte)0);
    private static final byte[] PART={2};
    private static Map<String,byte[]> control;
    private static Map<String,byte[]> nativeControl()throws Exception{
        try(var input=SavedSignedChatTcpTest.class.getResourceAsStream("/calcite/wire/saved-signed-chat-control-779.txt")){
            var bytes=new LinkedHashMap<String,byte[]>();
            for(var row:new String(Objects.requireNonNull(input).readAllBytes(),StandardCharsets.UTF_8).lines().toList()){
                var words=row.split(" ");
                bytes.put(words[0],HexFormat.of().parseHex(words[1]));
            }
            equal(bytes.size(),4);
            return Map.copyOf(bytes);
        }
    }

    public static void main(String[] args)throws Exception{
        String local=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(local==null){System.out.println("Saved signed chat TCP fixture skipped: requires verified local registry export");return;}
        control=nativeControl();
        var registries=PinnedVanillaRegistrySnapshot.load(Path.of(local));
        var generator=KeyPairGenerator.getInstance("RSA");generator.initialize(2048);
        var authority=generator.generateKeyPair();var sender=generator.generateKeyPair();var other=generator.generateKeyPair();
        Path root=Files.createTempDirectory("calcite-saved-signed-chat");
        try{
            var actor=new SavedActor(CREATIVE,.05f);
            seed(root,Map.of(A,actor,B,actor));
            var before=bytesByRelativePath(root);
            run(root,registries,authority,sender,other);
            checkSavedBytes(root,before);
            System.out.println("Saved signed chat: encrypted verified sender, signed/cache/mask deltas, skipped index, certificate and replay denial, peer survives, no writes.");
        }finally{
            try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }

    private static void run(Path root,PinnedVanillaRegistrySnapshot registries,KeyPair authority,KeyPair sender,KeyPair other)throws Exception{
        var disk=feed(root);
        byte[] edge=disk.read(EDGE).orElseThrow().encode();
        var stop=new AtomicBoolean();
        var chat=new PlaySignedChatAudience(registries,Set.of(A.id(),B.id()),()->NOW,
                (subject,recipient)->subject.equals(A.id())&&recipient.equals(B.id()),message->{
                    // Local fixture moderation only; no service or fallback.
                    return Optional.of(new PlaySignedChatAudience.Moderation(
                            switch(message.content()){
                                case "primeira" -> new Partial(PART);
                                case "ocultar" -> new FullyFiltered();
                                default -> new Pass();
                            },false,Set.of()));
                });
        int chatId=registries.networkId("minecraft:chat_type","minecraft:chat").orElseThrow();
        try(var world=SavedWorldStart.open(root);var server=new ServerSocket();var aSocket=new Socket();var bSocket=new Socket();
            var owners=Executors.newSingleThreadExecutor();var network=Executors.newVirtualThreadPerTaskExecutor();
            var diskOwner=Executors.newFixedThreadPool(2)){
            server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(),0));server.setSoTimeout(10000);
            var unused=new PlayOptionsAudience();
            var a=new Peer(world,registries,disk,unused,A,B,501,false,false,false);
            var b=new Peer(world,registries,disk,unused,B,A,502,false,true,false);
            a.enableSignedChat(chat,List.of(authority.getPublic()),false,false);
            b.enableSignedChat(chat,List.of(authority.getPublic()),true,true);
            var owner=owners.submit(()->{
                try{while(!stop.get()){a.tick(0);b.tick(0);Thread.sleep(2);}}
                finally{for(var p:List.of(a,b)){p.play.shutdownOnCoordinator();p.bridge.shutdownOnCoordinator();}}
                return null;
            });
            try{
                var aNet=network.submit(()->a.accept(server,diskOwner));
                var clientA=start(aSocket,server,a,edge,CREATIVE);
                var bNet=network.submit(()->b.accept(server,diskOwner));
                var clientB=start(bSocket,server,b,edge,CREATIVE);
                until(()->a.afterMovement.get()!=null&&a.afterMovement.get().loaded()&&b.afterMovement.get()!=null&&b.afterMovement.get().loaded());

                clientA.send(writeInbound(new Message("sem chave",NOW,1,Optional.empty(),EMPTY)));
                notice(clientA,"chat.disabled.missingProfileKey");

                var certA=certificate(A.id(),SESSION_A,sender,authority);
                clientA.send(writeInbound(new SessionUpdate(certA)));
                byte[] legacyAnnouncement=announcement(clientA,A.id(),certA);
                require(Arrays.equals(legacyAnnouncement,announcement(clientB,A.id(),certA)),
                        "recipient that knows A's tab entry received the identical verified session");

                var first=signed(A.id(),SESSION_A,sender,0,"primeira",101,List.of(),EMPTY);
                clientA.send(writeInbound(first));
                packet(clientA,chatId,0,0,first,List.of(),new Pass());
                packet(clientB,chatId,0,0,first,List.of(),new Partial(PART));

                var sig0=first.signature().orElseThrow();
                var second=signed(A.id(),SESSION_A,sender,1,"ocultar",102,List.of(sig0),new Seen(1,1<<19,(byte)0));
                clientA.send(writeInbound(second));
                packet(clientA,chatId,1,1,second,List.of(cached(0)),new Pass());
                notice(clientA,"chat.filtered_full");

                var sig1=second.signature().orElseThrow();
                var third=signed(A.id(),SESSION_A,sender,2,"terceira",103,List.of(sig0,sig1),new Seen(1,3<<18,(byte)0));
                clientA.send(writeInbound(third));
                packet(clientA,chatId,2,2,third,List.of(cached(1),cached(0)),new Pass());
                packet(clientB,chatId,1,2,third,List.of(cached(0),new PackedSignature(-1,Optional.of(sig1))),new Pass());

                var options=b.initial;
                clientB.send(PlayClientInformationPacket.write(new ConfigurationPackets.ClientInformation(options.language(),
                        options.viewDistance(),ConfigurationPackets.ChatVisibility.HIDDEN,options.chatColors(),options.modelCustomisation(),
                        options.mainHand(),options.textFiltering(),options.allowsListing(),options.particleStatus())));
                until(()->b.observedChatVisibility(ConfigurationPackets.ChatVisibility.HIDDEN));
                var sig2=third.signature().orElseThrow();
                var fourth=signed(A.id(),SESSION_A,sender,3,"quarto",104,List.of(sig0,sig1,sig2),new Seen(1,7<<17,(byte)0));
                clientA.send(writeInbound(fourth));
                packet(clientA,chatId,3,3,fourth,List.of(cached(2),cached(1),cached(0)),new Pass());
                // B's next packet must be its own announcement, not the hidden fourth message.
                clientB.send(writeInbound(new Ack(2)));
                var certB=certificate(B.id(),SESSION_B,other,authority);
                clientB.send(writeInbound(new SessionUpdate(certB)));
                announcement(clientB,B.id(),certB); // successful after both actual delivered messages were acknowledged
                clientB.send(writeInbound(new SessionUpdate(certA))); // B cannot borrow the valid local cert for A
                var disconnect=clientB.read();
                equal(name(disconnect),"disconnect");
                require(Arrays.equals(disconnect,control.get(BAD_CERT)),"exact pinned disconnect body");
                translate(ConnectionPackets.readDisconnect(PLAY,disconnect),BAD_CERT);
                until(()->b.close.get()!=null);
                equal(b.close.get().reason(),BoundedPlayTranscript.CloseReason.REJECTED_PACKET);
                try{bNet.get(6,TimeUnit.SECONDS);throw new AssertionError("cross-profile certificate accepted");}
                catch(ExecutionException bad){
                    require(bad.getCause() instanceof ProtocolException&&bad.getCause().getMessage().equals(BAD_CERT),
                            "unrelated certificate rejection");
                }

                var sig3=fourth.signature().orElseThrow();
                var fifth=signed(A.id(),SESSION_A,sender,4,"quinto",105,List.of(sig0,sig1,sig2,sig3),new Seen(1,15<<16,(byte)0));
                clientA.send(writeInbound(fifth));
                packet(clientA,chatId,4,4,fifth,List.of(cached(3),cached(2),cached(1),cached(0)),new Pass());
                var replay=new Message(fifth.message(),fifth.timestampMs(),fifth.salt(),fifth.signature(),new Seen(0,15<<16,(byte)0));
                clientA.send(writeInbound(replay));
                notice(clientA,"chat.disabled.invalid_signature");
                aSocket.shutdownOutput();
                until(()->a.close.get()!=null);
                equal(a.close.get().reason(),BoundedPlayTranscript.CloseReason.PEER_EOF);
                equal(aNet.get(6,TimeUnit.SECONDS).profile(),A);
            }finally{stop.set(true);owner.get(8,TimeUnit.SECONDS);}
        }
    }

    private static PackedSignature cached(int index){return new PackedSignature(index,Optional.empty());}
    private static void packet(Client client,int chatId,int global,int index,Message message,List<PackedSignature> packed,Mask mask)throws Exception{
        byte[] raw=client.read();
        equal(name(raw),"player_chat");
        var expected=new PlayerMessage(global,A.id(),index,message.signature(),
                new Body(message.message(),NOW,message.salt(),packed),Optional.empty(),mask,new ChatType(chatId,new StringTag(A.name()),Optional.empty()));
        var parsed=readPlayerMessage(raw);
        equal(parsed.sender(),A.id());equal(parsed.globalIndex(),global);equal(parsed.index(),index);
        require(Arrays.equals(raw,writePlayerMessage(expected)),"incorrect signed content, cache or filter bytes at "+global+"/"+index);
    }
    private static byte[] announcement(Client client,UUID subject,PlayPlayerListPacket.ChatSession cert)throws Exception{
        var raw=client.read();
        equal(name(raw),"player_info_update");
        var p=PlayPlayerListPacket.readUpdate(raw);
        equal(p.actions(),PlayPlayerListPacket.INITIALIZE_CHAT);equal(p.entries().size(),1);
        byte[] sent=p.entries().getFirst().chat().orElseThrow().keySignature();
        equal(p.entries().getFirst().id(),subject);
        require(Arrays.equals(sent,cert.keySignature()),"certificate signature did not survive the scoped announcement");
        return raw;
    }
    private static void notice(Client client,String key)throws Exception{
        byte[] body=client.read();
        require(Arrays.equals(body,control.get(key)),"exact pinned signed-chat control body for "+key);
        var parsed=PlayChatPresentation.decodeSystem(body);
        require(!parsed.overlay(),"ordinary chat notice");
        translate(parsed.content(),key);
    }
    private static void translate(NbtCodec.Tag payload,String key){
        require(payload instanceof CompoundTag,"translated chat reason");
        equal(((CompoundTag)payload).children().get("translate"),new StringTag(key));
    }
    private static PlayPlayerListPacket.ChatSession certificate(UUID profile,UUID session,KeyPair pair,KeyPair ca)throws Exception{
        byte[] key=pair.getPublic().getEncoded();
        byte[] payload=new PacketWriter().uuid(profile).i64(EXPIRY).raw(key).toByteArray();
        return new PlayPlayerListPacket.ChatSession(session,EXPIRY,key,sign(ca.getPrivate(),"SHA1withRSA",payload));
    }
    private static Message signed(UUID profile,UUID session,KeyPair pair,int index,String content,long salt,List<Signature> seen,Seen ack)throws Exception{
        var text=content.getBytes(StandardCharsets.UTF_8);
        var message=new PacketWriter().i32(1).uuid(profile).uuid(session).i32(index).i64(salt)
                .i64(Math.floorDiv(NOW,1000)).i32(text.length).raw(text).i32(seen.size());
        for(var previous:seen)message.raw(previous.bytes());
        return new Message(content,NOW,salt,Optional.of(new Signature(sign(pair.getPrivate(),"SHA256withRSA",message.toByteArray()))),ack);
    }
    private static byte[] sign(PrivateKey key,String algorithm,byte[] bytes)throws Exception{
        var signer=java.security.Signature.getInstance(algorithm);signer.initSign(key);signer.update(bytes);return signer.sign();
    }
}
