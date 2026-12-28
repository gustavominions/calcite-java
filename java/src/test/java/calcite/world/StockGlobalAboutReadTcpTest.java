package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.plugin.CalciteV1AdmissionView.Net;
import calcite.runtime.*;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import static calcite.world.StockRegistryRefreshTcpTest.*;
import static calcite.wire.MinecraftProtocol.State.PLAY;
import static calcite.wire.PacketRegistry.Direction.*;

/** Actual stable verified cohort. The socket-read callback cut precedes both
 * peers' scheduled movement and debug acceptance. No plugin registers a new channel. */
public final class StockGlobalAboutReadTcpTest{
    static byte[] brand(String value)throws Exception{
        return ConfigurationPackets.writeCustomPayload(PLAY,SERVERBOUND,"minecraft:brand",new PacketWriter().string(value,32767).toByteArray());
    }
    static byte[] mods()throws Exception{return mods(PLAY);}
    static byte[] mods(MinecraftProtocol.State phase)throws Exception{
        return ConfigurationPackets.writeCustomPayload(phase,SERVERBOUND,"minecraft:mod_list",new PacketWriter().varInt(1)
                .string("test:mod",256).varInt(1).string("key:v",64).string("value",128).toByteArray());
    }
    static void readFence(SavedWorldTcpAdmissionTest.Client c,long token)throws Exception{
        c.send(ConnectionPackets.latency(SERVERBOUND,token));
        for(int i=0;i<256;i++){var body=c.read();if(name(body).equals("pong_response")){
            eq(ConnectionPackets.readLatency(CLIENTBOUND,body),token);return;
        }}
        throw new AssertionError("reader fence missing");
    }
    static SavedWorldTcpAdmissionTest.Client enter(Socket socket,PreparedCohortListener listener,LoginPackets.Profile who)throws Exception{
        socket.connect(listener.boundAddress());socket.setSoTimeout(12000);
        var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.readConfigurationOpening(who,listener.boundAddress().getPort(),who.id(),SERVER,"localhost");
        eq(ConfigurationPackets.readCustomPayload(CLIENTBOUND,c.read()).channel(),"minecraft:register");
        eq(ConfigurationPackets.readKnownPacks(CLIENTBOUND,c.read()).size(),1);
        return c;
    }
    static SavedWorldTcpAdmissionTest.Client joinRegistered(Socket socket,PreparedCohortListener listener,LoginPackets.Profile who)throws Exception{
        return joinRegistered(socket,listener,who,false);
    }
    static SavedWorldTcpAdmissionTest.Client joinRegistered(Socket socket,PreparedCohortListener listener,LoginPackets.Profile who,boolean conduct)throws Exception{
        var c=enter(socket,listener,who);
        c.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,List.of()));
        for(String registry:PinnedVanillaRegistrySnapshot.REGISTRY_ORDER)eq(ConfigurationPackets.readRegistry(c.read()).id(),registry);
        check(!ConfigurationPackets.readTags(c.read()).isEmpty(),"registered tags");
        if(conduct){
            eq(ConfigurationPackets.readCodeOfConduct(c.read()),"fixture conduct");
            c.send(new PacketWriter().varInt(PacketRegistry.id(MinecraftProtocol.State.CONFIGURATION,SERVERBOUND,"custom_click_action"))
                    .string("test:click",32767).byteArray(NbtCodec.writeNetwork(NbtCodec.End.INSTANCE),65536).toByteArray());
            c.send(ConfigurationPackets.acceptCodeOfConduct());
        }
        check(Arrays.equals(c.read(),ConfigurationPackets.finish()),"initial finish");
        c.send(ConfigurationPackets.acceptedFinish());return c;
    }
    static byte[] sign(java.security.PrivateKey key,String algorithm,byte[] bytes)throws Exception{
        var signer=java.security.Signature.getInstance(algorithm);signer.initSign(key);signer.update(bytes);return signer.sign();
    }
    static PlayPlayerListPacket.ChatSession certificate(UUID profile,UUID session,java.security.KeyPair pair,java.security.KeyPair authority)throws Exception{
        byte[] key=pair.getPublic().getEncoded();long expiry=System.currentTimeMillis()+120_000;
        return new PlayPlayerListPacket.ChatSession(session,expiry,key,sign(authority.getPrivate(),"SHA1withRSA",new PacketWriter().uuid(profile).i64(expiry).raw(key).toByteArray()));
    }
    static PlayChatPackets.Message signed(UUID profile,UUID session,java.security.KeyPair pair)throws Exception{
        String content="ordered signed chat";byte[] text=content.getBytes(java.nio.charset.StandardCharsets.UTF_8);long now=System.currentTimeMillis(),salt=9;
        byte[] data=new PacketWriter().i32(1).uuid(profile).uuid(session).i32(0).i64(salt).i64(Math.floorDiv(now,1000)).i32(text.length).raw(text).i32(0).toByteArray();
        return new PlayChatPackets.Message(content,now,salt,Optional.of(new PlayChatPackets.Signature(sign(pair.getPrivate(),"SHA256withRSA",data))),new PlayChatPackets.Seen(0,0,(byte)0));
    }
    static void awaitCertificate(SavedWorldTcpAdmissionTest.Client client,UUID subject)throws Exception{
        for(int i=0;i<256;i++){
            var frame=client.read();if(!name(frame).equals("player_info_update"))continue;
            var update=PlayPlayerListPacket.readUpdate(frame);
            if((update.actions()&PlayPlayerListPacket.INITIALIZE_CHAT)!=0&&update.entries().stream().anyMatch(e->e.id().equals(subject)&&e.chat().isPresent()))return;
        }throw new AssertionError("verified chat session missing");
    }
    public static void main(String[] args)throws Exception{
        String supplied=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(supplied==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(supplied),temp=Files.createTempDirectory("stock-global-about-"),world=temp.resolve("world");
        try{
            StockWorldInitializer.createFlat(world,assets,42);seed(world);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));var pub=new LiveBlockPublications();var rate=new TickRate();rate.setRate(40);
            var policy=new PreparedCohortService.Policy("global read fixture",SERVER,32,true,rate,()->17L,3,1200,Duration.ofSeconds(8));
            var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
            var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
            var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
            var stop=new AtomicBoolean();var requestCut=new AtomicBoolean();var cut=new CountDownLatch(1);var release=new CountDownLatch(1);
            var ready=ConcurrentHashMap.<UUID>newKeySet();var trace=new CopyOnWriteArrayList<String>();var record=new AtomicBoolean();
            var configurationReads=new AtomicInteger();
            var generator=java.security.KeyPairGenerator.getInstance("RSA");generator.initialize(2048);
            var authority=generator.generateKeyPair();var chatKey=generator.generateKeyPair();UUID chatSession=new UUID(1797,6);
            var signed=signed(B.id(),chatSession,chatKey);
            var actions=new PreparedCohortService.AfterTick(){
                public void worldOpened(PreparedCohortService.TicketedWorld w)throws java.io.IOException{
                    w.bindFunctionRunner(s->{});w.setGameRule("spawn_mobs",0);w.setGameRule("random_tick_speed",0);w.setGameRule("advance_weather",0);
                }
                public void beforeTick(long tick)throws java.io.IOException{
                    if(requestCut.compareAndSet(true,false)){
                        cut.countDown();
                        try{check(release.await(7,TimeUnit.SECONDS),"reader cut timeout");}
                        catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new java.io.IOException(interrupted);}
                    }
                }
                public LoginConfigurationSession.Configuration networkConfiguration(LoginConfigurationSession.Configuration config)throws java.io.IOException{
                    return config.withServerOptions(List.of(new LoginConfigurationSession.Conduct("en_us","fixture conduct")),Optional.empty(),List.of());
                }
                public Optional<String> preprocessCommand(PreparedCohortService.Player player,String command){
                    if(record.get()){eq(player.id(),B.id());eq(command,"list");trace.add("command");}
                    return Optional.of(command);
                }
                public boolean hasConfigurationChannels(){return true;}
                public List<String> configurationChannelNames(){return List.of("minecraft:brand");}
                public void configurationPayload(Net peer,String channel,byte[] bytes){
                    eq(channel,"minecraft:brand");configurationReads.incrementAndGet();
                }
                public void configurationResourcePackStatus(Net peer,ConfigurationPackets.ResourcePackReply reply){
                    if(record.get()){eq(reply.action(),ConfigurationPackets.ResourcePackAction.ACCEPTED);trace.add("config pack");}
                }
                public Optional<PlaySignedChatAudience.Moderation> moderateChat(calcite.wire.AuthenticatedPlayChat.MessageAccepted message){
                    if(record.get()){eq(message.profile().id(),B.id());eq(message.content(),signed.message());check(message.trusted(),"signed chat must be verified");trace.add("signed chat");}
                    return Optional.of(new PlaySignedChatAudience.Moderation(new PlayChatPackets.Pass(),false,Set.of()));
                }
                public boolean hasPlayChannels(){return true;}
                public List<String> playChannelNames(){return List.of("minecraft:brand","minecraft:mod_list");}
                public void playPayload(Net peer,String channel,byte[] data){
                    // Mirror the existing registered channel gate; no other payload is handled.
                    if(!record.get()||!playChannelNames().contains(channel))return;
                    if(channel.equals("minecraft:brand"))try{
                        var r=new PacketReader(data);trace.add("read "+r.string(32767));r.finish();
                    }catch(Exception failed){throw new AssertionError(failed);}
                    else trace.add("read mods");
                }
                public boolean listensForMovement(boolean block){return !block;}
                public AuthoritativeMovement.Cancel cancelMovement(PreparedCohortService.Player who,AuthoritativeMovement.Proposed move){
                    if(record.get())trace.add("move "+who.name());return AuthoritativeMovement.Cancel.NONE;
                }
                public boolean continuePlaying(long tick,List<PreparedCohortService.Player> peers){
                    for(var p:peers)if(p.motion().loaded()&&!p.motion().awaitingTeleport())ready.add(p.id());
                    return !stop.get();
                }
            };
            var originalErr=System.err;
            System.setErr(new java.io.PrintStream(originalErr){
                @Override public void println(String message){
                    if(record.get()&&message.contains("Duplicate mod property: test:mod/key:v"))trace.add("config rejected");
                    super.println(message);
                }
            });
            try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,22000,3);
                var worker=Executors.newSingleThreadExecutor()){
                var drive=worker.submit(()->PreparedCohortService.runWithTicketedWorld(listener,world,registry,
                        (n,digest,ip)->List.of(A,B,C).stream().filter(p->p.name().equals(n)).findFirst(),policy,
                        (a,j)->new PreparedJoinPresentation.OwnerView(new WireServer.Status(3,0,"global read fixture",List.of(),Optional.empty(),true,""),0,2,0,rate.snapshot(),recipes,effects,
                                new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                        actions,LocatorStockWorldFixture.factory(assets,registry,pub,rate),pub,
                        new PreparedCohortService.ChatPolicy(List.of(authority.getPublic()),100,100)));
                try(var sa=new Socket();var sb=new Socket();var sc=new Socket()){
                    var a=joinRegistered(sa,listener,A,true);readView(a);var b=joinRegistered(sb,listener,B,true);readView(b);
                    SavedWorldTcpAdmissionTest.until(()->ready.containsAll(Set.of(A.id(),B.id())));
                    b.send(PlayChatPackets.writeInbound(new PlayChatPackets.SessionUpdate(certificate(B.id(),chatSession,chatKey,authority))));
                    awaitCertificate(b,B.id());
                    var c=enter(sc,listener,C);
                    c.send(ConfigurationPackets.writeCustomPayload(SERVERBOUND,"minecraft:brand",new PacketWriter().string("config",32767).toByteArray()));
                    SavedWorldTcpAdmissionTest.until(()->configurationReads.get()==1);
                    requestCut.set(true);check(cut.await(5,TimeUnit.SECONDS),"global owner cut");
                    record.set(true);
                    // All six scheduled bodies and their read receipts enter before the owner cut.
                    // Reverse admission order, then interleave another packet from B.
                    SavedWorldTcpAdmissionTest.move(b,new Vec3(8.75,64,1.5),0,0);
                    b.send(mods());b.send(PlayChatPackets.writeInbound(signed));b.send(PlayChatPackets.writeInbound(new PlayChatPackets.Command("list")));readFence(b,172);
                    // Resource status is an actual CONFIG scheduled task, not
                    // a separate callback turn ahead of already admitted PLAY.
                    c.send(ConfigurationPackets.writeResourcePackReply(new ConfigurationPackets.ResourcePackReply(new UUID(1797,7),ConfigurationPackets.ResourcePackAction.ACCEPTED)));
                    c.send(mods(MinecraftProtocol.State.CONFIGURATION));
                    c.send(mods(MinecraftProtocol.State.CONFIGURATION));
                    c.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,List.of()));
                    // No registry response can escape while the task's world owner is held.
                    sc.setSoTimeout(300);
                    try{c.read();throw new AssertionError("CONFIG task output escaped owner cut");}
                    catch(SocketTimeoutException expected){}finally{sc.setSoTimeout(12000);}
                    SavedWorldTcpAdmissionTest.move(a,new Vec3(1.75,64,1.5),30,12);
                    a.send(brand("old"));readFence(a,171);
                    a.send(brand("duplicate"));
                    SavedWorldTcpAdmissionTest.move(a,new Vec3(2.0,64,1.5),30,12);readFence(a,173);
                    SavedWorldTcpAdmissionTest.move(b,new Vec3(9.0,64,1.5),0,0);readFence(b,175);
                    check(trace.isEmpty(),"read callback executed on socket thread");
                    release.countDown();
                    boolean rejected=false;
                    for(int i=0;i<256;i++)if(name(a.read()).equals("disconnect")){rejected=true;break;}
                    check(rejected,"duplicate About did not reject");
                    SavedWorldTcpAdmissionTest.until(()->trace.stream().filter(x->x.equals("move Steve")).count()==2);
                    byte[] body=c.read();String kind=PacketRegistry.name(MinecraftProtocol.State.CONFIGURATION,CLIENTBOUND,new PacketReader(body).varInt());
                    eq(kind,"disconnect");var why=(NbtCodec.CompoundTag)ConfigurationPackets.readDisconnect(body);
                    eq(why.children().get("translate"),new NbtCodec.StringTag("disconnect.packetError"));
                    eq(List.copyOf(trace),List.of("read mods","signed chat","command","read old","read duplicate","move Steve","config pack","move Alex","move Steve","config rejected"));
                    eq(configurationReads.get(),1);
                    eq(trace.stream().filter(x->x.equals("move Alex")).count(),1L);
                    eq(trace.stream().filter(x->x.equals("move Steve")).count(),2L);
                    // The independent peer gets the original verified signed body once.
                    boolean sawChat=false;
                    for(int i=0;i<256;i++){
                        var frame=b.read();if(!name(frame).equals("player_chat"))continue;
                        var message=PlayChatPackets.readPlayerMessage(frame);
                        eq(message.sender(),B.id());eq(message.body().signedText(),signed.message());
                        check(Arrays.equals(message.signature().orElseThrow().bytes(),signed.signature().orElseThrow().bytes()),"verified signature unchanged");
                        sawChat=true;break;
                    }
                    check(sawChat,"signed chat missing");readFence(b,174);sb.shutdownOutput();
                }catch(Exception|AssertionError failed){release.countDown();stop.set(true);throw new AssertionError("read ordering trace "+trace+" exits "+drive.get(30,TimeUnit.SECONDS).exits(),failed);}
                finally{release.countDown();stop.set(true);}
                var exits=drive.get(30,TimeUnit.SECONDS).exits();check(exits.size()==3,"three real peers");
                check(exits.stream().anyMatch(x->x.player().equals(Optional.of(B.id()))&&x.saved()&&x.failure().isEmpty()),"healthy independent peer");
                check(exits.stream().anyMatch(x->x.player().equals(Optional.of(A.id()))&&x.failure().orElse("").contains("Brand already set to old")),"exact debug failure");
                check(exits.stream().anyMatch(x->x.player().isEmpty()&&!x.saved()&&x.failure().orElse("").contains("Duplicate mod property: test:mod/key:v")),"CONFIG failed before world admission");
            }finally{System.setErr(originalErr);}
            System.out.println("actual three verified peers: signed chat/command read-phase with unchanged signature, all five CONFIG task types including conduct/custom click; CONFIG resource status ordered between B and A moves, duplicate CONFIG suppresses later known-pack output, duplicate PLAY closes only A; B remains healthy");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
