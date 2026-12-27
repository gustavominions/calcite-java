package calcite.wire;

import javax.crypto.CipherInputStream;
import javax.crypto.CipherOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;

public final class LoginConfigurationTest {
    private static final UUID CLAIMED = new UUID(0, 1);
    private static final UUID VERIFIED = new UUID(0, 2);
    private static final UUID SERVER_SESSION_ID = new UUID(0, 3);
    private static final String NAME = "Player";
    private static final ConfigurationPackets.KnownPack VANILLA =
            new ConfigurationPackets.KnownPack("minecraft", "core", "26.4.1");
    private static final ConfigurationPackets.KnownPack EXTRAS =
            new ConfigurationPackets.KnownPack("demo", "extra", "1");
    private static final List<ConfigurationPackets.KnownPack> PACKS = List.of(VANILLA, EXTRAS);
    private static final LoginPackets.Profile AUTHENTICATED =
            new LoginPackets.Profile(VERIFIED, NAME, List.of(new LoginPackets.Property("textures", "demo", "signature")));
    private static final List<ConfigurationPackets.RegistryTags> TAGS = List.of(
            new ConfigurationPackets.RegistryTags("minecraft:worldgen/biome", List.of(
                    new ConfigurationPackets.TagIds("minecraft:is_overworld", List.of(0, 128)))));
    private static final NbtCodec.CompoundTag DATA = new NbtCodec.CompoundTag(Map.of(
            "temperature", new NbtCodec.FloatTag(0.8f), "description", new NbtCodec.StringTag("test registry value")));
    private static final ConfigurationPackets.ClientInformation CLIENT_INFO = new ConfigurationPackets.ClientInformation(
            "pt_br", (byte) 12, ConfigurationPackets.ChatVisibility.SYSTEM, true, 127,
            ConfigurationPackets.MainHand.RIGHT, false, true, ConfigurationPackets.ParticleStatus.DECREASED);

    public static void main(String[] args) throws Exception {
        if(args.length==1&&args[0].equals("--about")){deferredInitialAbout();typedAbout();return;}
        if(args.length==1&&args[0].equals("--keepalive")){
            configurationHeartbeat();return;
        }
        successful(PACKS, true, 20);
        successful(List.of(EXTRAS, VANILLA), false, TcpFrameCodec.DISABLED);
        deferredConfigurationSwitch();
        prepareWhileReceiving(false,false);
        offeredServerLinks();
        playPrefixAcrossEncryption(24);
        playPrefixAcrossEncryption(TcpFrameCodec.DISABLED);
        preparedSpawnBootstrap(false);
        preparedSpawnBootstrap(true);
        authenticatedChatPlay();
        registryReloadPlay();
        registryModList();
        duplicateInitialBrand();
        deferredInitialAbout();
        typedAbout();
        nativeConductCodecs();
        conductsAndBenignConfig();
        nativeResourcePackCodecs();
        resourcePackTask(false,false);
        resourcePackTask(true,false);
        resourcePackTask(true,true);
        failsUnsolicitedConfigReply(true);
        failsUnsolicitedConfigReply(false);
        denied();
        rejectsInvalidIntegrity();
        ignoresPrematureFinish();
        System.out.println("LoginConfigurationTest: native configuration and resource pack tasks, encrypted Play prefixes (+/- compression), spawn lifecycle, signed chat/ACK, registry reload, denial and integrity passed");
        System.out.println("ok");
    }

    private static LoginConfigurationSession.Configuration configuration() throws Exception {
        return configuration(List.of());
    }

    private static LoginConfigurationSession.Configuration configuration(List<LoginConfigurationSession.Conduct> conduct) throws Exception {
        return configuration(conduct,Optional.empty());
    }

    private static LoginConfigurationSession.Configuration configuration(List<LoginConfigurationSession.Conduct> conduct,
            Optional<ConfigurationPackets.ResourcePackOffer> pack) throws Exception {
        return new LoginConfigurationSession.Configuration("calcite", List.of("minecraft:vanilla"), PACKS,
                List.of(new LoginConfigurationSession.Registry("minecraft:worldgen/biome", List.of(
                        new LoginConfigurationSession.RegistryValue("minecraft:plains", DATA, VANILLA),
                        new LoginConfigurationSession.RegistryValue("demo:custom", DATA, null)))), TAGS, conduct,pack);
    }

    static void duplicateInitialBrand()throws Exception{
        var flow=new LoginConfigurationSession((name,digest,peer)->Optional.of(AUTHENTICATED),configuration(),
                SERVER_SESSION_ID,TcpFrameCodec.DISABLED,true);
        try(var f=new Fixture(flow)){
            var c=f.client;
            c.begin(false);c.awaitEncryption();c.awaitConfiguration(TcpFrameCodec.DISABLED);
            c.send(ConfigurationPackets.writeBrand(SERVERBOUND,""));
            c.send(ConfigurationPackets.writeBrand(SERVERBOUND,"other"));
            var reason=(NbtCodec.CompoundTag)ConfigurationPackets.readDisconnect(c.receive());
            check(reason.children().get("translate").equals(new NbtCodec.StringTag("disconnect.packetError")),"duplicate CONFIG brand disconnect");
            try{f.result.get(4,TimeUnit.SECONDS);throw new AssertionError("duplicate brand admitted");}
            catch(ExecutionException expected){check(expected.getCause() instanceof ProtocolException,"duplicate brand protocol failure");}
        }
    }

    private static java.util.concurrent.LinkedBlockingQueue<Runnable> debugTurns(LoginConfigurationSession flow){
        var queue=new java.util.concurrent.LinkedBlockingQueue<Runnable>();
        flow.observeConfigurationDebugTurns(queue::add);return queue;
    }
    private static Runnable nextDebug(java.util.concurrent.LinkedBlockingQueue<Runnable> queue)throws Exception{
        var work=queue.poll(4,TimeUnit.SECONDS);check(work!=null,"About must be queued");return work;
    }
    private static byte[] debugMod()throws ProtocolException{
        var fields=new PacketWriter().varInt(1).string("example:client",256).varInt(1)
                .string("example:revision",64).string("42",128).toByteArray();
        return ConfigurationPackets.writeCustomPayload(SERVERBOUND,"minecraft:mod_list",fields);
    }
    private static void typedAbout()throws Exception{
        byte[] large=NativeModListBoundsTest.packet(MinecraftProtocol.State.CONFIGURATION,
                NativeModListBoundsTest.metadata(800,"example:client","example:revision","42"));
        // Actual encrypted verified initial configuration with the owner queue.
        // The typed state is accepted; no larger raw registered callback.
        for(boolean duplicate:new boolean[]{false,true}){
            var flow=new LoginConfigurationSession((name,digest,peer)->Optional.of(AUTHENTICATED),
                    configuration(),SERVER_SESSION_ID,20,true);
            var queue=debugTurns(flow);var callbacks=new AtomicInteger();
            flow.observeConfigurationChannels(new LoginConfigurationSession.ConfigurationChannelObserver(){
                public List<String> channelNames(){return List.of("minecraft:mod_list");}
                public void received(String name,byte[] data){callbacks.incrementAndGet();check(data.length<=32767,"raw callback budget");}
            });
            try(var f=new Fixture(flow)){
                var c=f.client;c.begin(false);c.awaitEncryption();c.awaitConfiguration(20,PACKS,null,"minecraft:mod_list");
                c.send(large);var big=nextDebug(queue);
                check(callbacks.get()==0,"large typed About is not a raw callback");big.run();
                if(duplicate){
                    c.send(debugMod());var repeated=nextDebug(queue);
                    check(callbacks.get()==1,"small registered About callback unchanged");repeated.run();
                    var why=(NbtCodec.CompoundTag)ConfigurationPackets.readDisconnect(c.receive());
                    check(why.children().get("translate").equals(new NbtCodec.StringTag("disconnect.packetError")),"typed About duplicate translation");
                    try{f.result.get(4,TimeUnit.SECONDS);throw new AssertionError("duplicate metadata accepted");}
                    catch(ExecutionException invalid){
                        check(invalid.getCause() instanceof ProtocolException&&invalid.getCause().getMessage().contains("Duplicate mod property: example:client/example:revision"),"large metadata retained in actual quota owner");
                    }
                }else{
                    c.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,PACKS));
                    ConfigurationPackets.readRegistry(c.receive());ConfigurationPackets.readTags(c.receive());
                    check(Arrays.equals(c.receive(),ConfigurationPackets.finish()),"large About owner finish");
                    c.send(ConfigurationPackets.acceptedFinish());
                    check(f.result.get(4,TimeUnit.SECONDS).profile().equals(AUTHENTICATED),"existing verified result");
                }
            }
        }
    }

    private static void deferredInitialAbout()throws Exception{
        // The decoder may finish registry transmission while debug work is
        // still in the owner queue. Only the verifier-bound finish barrier
        // waits for the native About result.
        var flow=new LoginConfigurationSession((name,digest,peer)->Optional.of(AUTHENTICATED),
                configuration(),SERVER_SESSION_ID,20,true);
        var order=new java.util.concurrent.CopyOnWriteArrayList<String>();
        flow.observeConfigurationChannels(new LoginConfigurationSession.ConfigurationChannelObserver(){
            public List<String> channelNames(){return List.of("minecraft:brand");}
            public void received(String channel,byte[] bytes)throws IOException{
                check(channel.equals("minecraft:brand"),"no additional plugin channel");
                check(new PacketReader(bytes).string(32767).equals("deferred-client"),"actual registered brand body");
                order.add("callback");
            }
        });
        var queue=new java.util.concurrent.LinkedBlockingQueue<Runnable>();
        flow.observeConfigurationDebugTurns(work->{order.add("queued");queue.add(work);});
        try(var f=new Fixture(flow)){
            var c=f.client;c.begin(false);c.awaitEncryption();c.awaitConfiguration(20,PACKS,null,"minecraft:brand");
            c.send(ConfigurationPackets.writeBrand(SERVERBOUND,"deferred-client"));c.send(debugMod());
            c.send(ConfigurationPackets.writeCustomPayload(SERVERBOUND,"example:unregistered",new byte[]{1}));
            c.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,PACKS));
            ConfigurationPackets.readRegistry(c.receive());ConfigurationPackets.readTags(c.receive());
            var brand=nextDebug(queue);var mods=nextDebug(queue);
            check(order.equals(List.of("callback","queued","queued")),"registered plugin before About; unknown channel not queued");
            check(!f.result.isDone(),"debug work not yet executed");brand.run();
            check(!f.result.isDone(),"second About still pending");mods.run();
            check(Arrays.equals(c.receive(),ConfigurationPackets.finish()),"finish waits for owner metadata");
            c.send(ConfigurationPackets.acceptedFinish());
            var result=f.result.get(4,TimeUnit.SECONDS);
            check(result.profile().equals(AUTHENTICATED)&&result.clientBrand().orElseThrow().equals("deferred-client"),"verified owner metadata");
            check(queue.isEmpty(),"unknown payload not scheduled");
        }
        // Both duplicate types are rejected only when their second About
        // executes; the existing sole writer wakes even with no later input.
        for(boolean brand:new boolean[]{true,false}){
            var duplicate=new LoginConfigurationSession((name,digest,peer)->Optional.of(AUTHENTICATED),configuration(),
                    SERVER_SESSION_ID,TcpFrameCodec.DISABLED,true);
            var turns=debugTurns(duplicate);
            try(var f=new Fixture(duplicate)){
                var c=f.client;c.begin(false);c.awaitEncryption();c.awaitConfiguration(TcpFrameCodec.DISABLED);
                byte[] first=brand?ConfigurationPackets.writeBrand(SERVERBOUND,"first"):debugMod();
                byte[] second=brand?ConfigurationPackets.writeBrand(SERVERBOUND,"second"):debugMod();
                c.send(first);c.send(second);
                var one=nextDebug(turns);var two=nextDebug(turns);
                check(!f.result.isDone(),"duplicate was not evaluated by decoder");one.run();
                check(!f.result.isDone(),"first About accepted");two.run();
                var why=(NbtCodec.CompoundTag)ConfigurationPackets.readDisconnect(c.receive());
                check(why.children().get("translate").equals(new NbtCodec.StringTag("disconnect.packetError")),"native duplicate translation");
                try{f.result.get(4,TimeUnit.SECONDS);throw new AssertionError("deferred duplicate admitted");}
                catch(ExecutionException invalid){
                    check(invalid.getCause() instanceof ProtocolException&&invalid.getCause().getMessage().contains(brand?"Brand already set":"Duplicate mod property"),"deferred validation reason");
                }
            }
        }
        // About supplied after server finish remains part of this exact
        // verified leg; the final ACK cannot lose its pending metadata.
        var late=new LoginConfigurationSession((name,digest,peer)->Optional.of(AUTHENTICATED),configuration(),
                SERVER_SESSION_ID,TcpFrameCodec.DISABLED,true);
        var turns=debugTurns(late);
        try(var f=new Fixture(late)){
            var c=f.client;c.begin(false);c.awaitEncryption();c.awaitConfiguration(TcpFrameCodec.DISABLED);
            c.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,PACKS));
            ConfigurationPackets.readRegistry(c.receive());ConfigurationPackets.readTags(c.receive());
            check(Arrays.equals(c.receive(),ConfigurationPackets.finish()),"initial finish before late About");
            c.send(ConfigurationPackets.writeBrand(SERVERBOUND,"late"));c.send(ConfigurationPackets.acceptedFinish());
            var work=nextDebug(turns);check(!f.result.isDone(),"final ACK waits");work.run();
            var result=f.result.get(4,TimeUnit.SECONDS);check(result.clientBrand().equals(Optional.of("late")),"late metadata preserved at handoff");
        }
        System.out.println("CAL-3047 owner About: deferred registry decode, registered plugin-before-queue, brand/mod duplicate only on tick, sole writer wake, late ACK metadata");
    }

    private static void successful(List<ConfigurationPackets.KnownPack> response, boolean expectsKnown, int threshold)
            throws Exception {
        var invoked = new AtomicInteger();
        var flow = new LoginConfigurationSession((name, digest, peer) -> {
            check(name.equals(NAME) && digest.matches("[0-9A-V]{40}") && peer.isLoopbackAddress(), "verified inputs");
            invoked.incrementAndGet();
            return Optional.of(AUTHENTICATED);
        }, configuration(), SERVER_SESSION_ID, threshold, true);
        try (Fixture fixture = new Fixture(flow)) {
            Client client = fixture.client;
            client.begin(false);
            client.awaitEncryption();
            client.awaitConfiguration(threshold);
            client.send(ConfigurationPackets.writeClientInformation(CLIENT_INFO));
            client.send(ConfigurationPackets.writeBrand(SERVERBOUND, "test-client"));
            client.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND, response));
            var data = ConfigurationPackets.readRegistry(client.receive());
            check(data.entries().size() == 2 && data.entries().get(0).id().equals("minecraft:plains"), "registry content");
            check(expectsKnown ? data.entries().get(0).data() == null : data.entries().get(0).data().equals(DATA),
                    "registry NBT must be omitted only for accepted packs");
            check(data.entries().get(1).data().equals(DATA), "unknown-origin entry keeps NBT");
            check(ConfigurationPackets.readTags(client.receive()).equals(TAGS), "registry tags");
            check(Arrays.equals(client.receive(), ConfigurationPackets.finish()), "server finish");
            client.send(ConfigurationPackets.acceptedFinish());
            var result = fixture.result.get(4, TimeUnit.SECONDS);
            check(result.profile().equals(AUTHENTICATED) && result.profile().id().equals(VERIFIED), "do not use claimed UUID");
            check(result.acceptedAllKnownPacks() == expectsKnown, "known packs exact equality");
            check(result.clientInformation().equals(CLIENT_INFO) && result.clientBrand().orElseThrow().equals("test-client"),
                    "configuration metadata");
            check(invoked.get() == 1, "one verifier call");
            check(client.receive() == null, "test transport does not enter play");
        }
    }

    public static void checkDimensionWire(LoginConfigurationSession.Configuration initial,LoginConfigurationSession.Configuration next,
            List<ConfigurationPackets.KnownPack> packs,Map<String,byte[]> rows,String first,String then,boolean compact)throws Exception {
        var count=new AtomicInteger();
        var flow=new LoginConfigurationSession((name,digest,peer)->{count.incrementAndGet();return Optional.of(AUTHENTICATED);},initial,SERVER_SESSION_ID,20,true);
        var join=PlayJoinPackets.readLogin(rows.get("join129-in"));
        var prefix=PlayJoinPacketsTest.fixture();
        var serverPrefix=new PlayJoinPackets.Prefix(join,prefix.difficulty(),prefix.abilities(),prefix.heldSlot());
        var groupNames=List.of("respawn129-131","respawn0-3","play-tags");
        var group=(SharedPlayPackets)SharedPlayPackets.forRecipients(groupNames.stream().map(n->rows.get(n+"-in")).toList(),2);
        var bad=new PacketWriter().varInt(PacketRegistry.id(MinecraftProtocol.State.PLAY,CLIENTBOUND,"respawn")).varInt(130).toByteArray();
        var invalid=(SharedPlayPackets)SharedPlayPackets.forRecipients(List.of(group.get(0),bad),2);
        try(var f=new Fixture(flow,null,start->new LoginConfigurationSession.PreparedSpawn(){
            public PlayJoinBootstrap.Bootstrap admit(LoginConfigurationSession.Result r){
                var b=PlayJoinBootstrapTest.fixture();
                return new PlayJoinBootstrap.Bootstrap(serverPrefix,b.recipes(),b.permissions(),b.commands(),b.bookSettings(),b.book(),b.position(),b.data());
            }
            public Optional<PlayPreChunkJoin> preChunkTail(LoginConfigurationSession.Result r){return Optional.of(PlayLevelInfoPacketsTest.tail(r.profile()));}
            public void close(){}
        },(r,c)->{
            try{c.sendShared(invalid);throw new AssertionError("partial invalid dimension group");}catch(ProtocolException expected){}
            c.sendShared(group);
            var reload=c.bindRegistryReload(next);c.send(reload.begin().packets().getFirst());
            try{c.send(group.get(0));throw new AssertionError("Play data before configuration finish");}catch(ProtocolException expected){}
            c.send(reload.receive(c.receive()).packets().getFirst());
            for(var packet:reload.receive(c.receive()).packets())c.send(packet);
            check(reload.receive(c.receive()).resume().isPresent(),"same authenticated configuration handoff");
            c.sendShared(group);c.send(rows.get("respawn1-0-in"));
        })){
            var c=f.client;c.begin(false);c.awaitEncryption();c.awaitConfiguration(20,packs);
            c.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,compact?packs:List.of()));
            check(Arrays.equals(c.receive(),rows.get((compact?"compact-":"full-")+first)),"initial dimension registry");
            check(Arrays.equals(c.receive(),rows.get("config-tags-"+first)),"initial dimension tags");
            check(Arrays.equals(c.receive(),ConfigurationPackets.finish()),"initial finish");c.send(ConfigurationPackets.acceptedFinish());
            check(Arrays.equals(c.receive(),rows.get("join129-"+first)),"first authenticated Play login");
            for(int i=1;i<22;i++)check(c.receive()!=null,"complete initial Play prelude "+i);
            for(String name:groupNames)check(Arrays.equals(c.receive(),rows.get(name+"-"+first)),"first Play "+name);
            RegistryReconfiguration.readStart(c.receive());c.send(RegistryReconfiguration.ackPacket());
            check(ConfigurationPackets.readKnownPacks(CLIENTBOUND,c.receive()).equals(packs),"reload packs");
            c.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,compact?List.of():packs));
            check(Arrays.equals(c.receive(),rows.get((compact?"full-":"compact-")+then)),"replacement dimension registry");
            check(Arrays.equals(c.receive(),rows.get("config-tags-"+then)),"replacement config tags not passed through Play");
            check(Arrays.equals(c.receive(),ConfigurationPackets.finish()),"replacement finish");c.send(ConfigurationPackets.acceptedFinish());
            for(String name:groupNames)check(Arrays.equals(c.receive(),rows.get(name+"-"+then)),"resumed shared Play "+name);
            check(Arrays.equals(c.receive(),rows.get("respawn1-0-"+then)),"resumed ordinary Play writer");
            f.result.get(4,TimeUnit.SECONDS);check(c.receive()==null&&count.get()==1,"one verified TCP identity across both layouts");
        }
        for(int i=0;i<groupNames.size();i++)check(Arrays.equals(group.get(i),rows.get(groupNames.get(i)+"-in")),"shared server source changed");
    }

    public static void checkDamageWire(LoginConfigurationSession.Configuration first,LoginConfigurationSession.Configuration next,
            List<ConfigurationPackets.KnownPack> packs,Map<String,byte[]> damage,Map<String,byte[]> dimensions)throws Exception {
        var verifies=new AtomicInteger();
        var flow=new LoginConfigurationSession((name,digest,peer)->{verifies.incrementAndGet();return Optional.of(AUTHENTICATED);},first,SERVER_SESSION_ID,20,true);
        var original=PlayJoinBootstrapTest.fixture();var p=original.prefix();
        var login=PlayJoinPackets.readLogin(dimensions.get("join129-in"));
        var cuts=new PacketReader(damage.get("stonecut-in"));cuts.varInt();
        check(cuts.varInt()==0,"no item sets");int n=cuts.varInt();
        var recipe=new PlayRecipePackets.Update(List.of(),new PlayRecipePackets.RegistryEntries(n,cuts.bytes(cuts.remaining())));
        var books=new PacketReader(damage.get("book-in"));books.varInt();int entries=books.varInt();
        var book=new PlayRecipePackets.BookAdd(new PlayRecipePackets.RegistryEntries(entries,books.bytes(books.remaining()-1)),books.bool());
        var bootstrap=new PlayJoinBootstrap.Bootstrap(new PlayJoinPackets.Prefix(login,p.difficulty(),p.abilities(),p.heldSlot()),
                recipe,original.permissions(),original.commands(),original.bookSettings(),book,original.position(),original.data());
        var keys=List.of("hit129","items0","items1","items2","holders","play-tags","stonecut","book","ghost0","ghost1","ghost2","ghost3","ghost4","merchant","particle-empty","particle-item","cloud-empty","cloud-item","meta-items","blast-items","award-icons","nested0","nested1","nested2");
        var packets=new java.util.ArrayList<byte[]>();for(var key:keys)packets.add(damage.get(key+"-in"));packets.add(dimensions.get("respawn129-3-in"));
        var group=(SharedPlayPackets)SharedPlayPackets.forRecipients(packets,2);
        var unknown=damage.get("items0-in").clone();unknown[5]=126;
        var invalid=(SharedPlayPackets)SharedPlayPackets.forRecipients(List.of(group.get(0),unknown),2);
        try(var f=new Fixture(flow,null,start->new LoginConfigurationSession.PreparedSpawn(){
            public PlayJoinBootstrap.Bootstrap admit(LoginConfigurationSession.Result r){return bootstrap;}
            public Optional<PlayPreChunkJoin> preChunkTail(LoginConfigurationSession.Result r){return Optional.of(PlayLevelInfoPacketsTest.tail(r.profile()));}
            public void close(){}
        },(result,c)->{
            try{c.sendShared(invalid);throw new AssertionError("partially published a refused item group");}catch(ProtocolException expected){}
            c.sendShared(group);
            var reload=c.bindRegistryReload(next);c.send(reload.begin().packets().getFirst());
            try{c.send(group.get(0));throw new AssertionError("damage during reload");}catch(ProtocolException expected){}
            c.send(reload.receive(c.receive()).packets().getFirst());
            for(var packet:reload.receive(c.receive()).packets())c.send(packet);
            check(reload.receive(c.receive()).resume().isPresent(),"completed registry handoff");
            c.sendShared(group);c.send(damage.get("hit0-in"));
        })){
            var c=f.client;c.begin(false);c.awaitEncryption();c.awaitConfiguration(20,packs);
            c.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,packs));
            check(Arrays.equals(c.receive(),damage.get("compact-server"))&&Arrays.equals(c.receive(),dimensions.get("compact-swap")),"combined compact layout");
            check(Arrays.equals(c.receive(),damage.get("config-tags-server"))&&Arrays.equals(c.receive(),ConfigurationPackets.finish()),"combined config tags and finish");
            c.send(ConfigurationPackets.acceptedFinish());
            for(int i=0;i<22;i++){
                byte[] raw=c.receive();check(raw!=null,"complete Play prelude");
                if(i==0)check(Arrays.equals(raw,dimensions.get("join129-swap")),"Play prelude dimension holder");
                if(i==4)check(Arrays.equals(raw,damage.get("stonecut-server")),"Play prelude recipe damage holder translated exactly once");
                if(i==8)check(Arrays.equals(raw,damage.get("book-server")),"Play prelude populated recipe book translated exactly once");
            }
            for(var key:keys)check(Arrays.equals(c.receive(),damage.get(key+"-server")),"first Play "+key);
            check(Arrays.equals(c.receive(),dimensions.get("respawn129-3-swap")),"first respawn");
            RegistryReconfiguration.readStart(c.receive());c.send(RegistryReconfiguration.ackPacket());
            check(ConfigurationPackets.readKnownPacks(CLIENTBOUND,c.receive()).equals(packs),"replacement packs");
            c.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,List.of()));
            check(Arrays.equals(c.receive(),damage.get("full-fallback"))&&Arrays.equals(c.receive(),dimensions.get("full-server")),"combined replacement full layout");
            check(Arrays.equals(c.receive(),damage.get("config-tags-fallback"))&&Arrays.equals(c.receive(),ConfigurationPackets.finish()),"raw CONFIG bypasses Play projection");
            c.send(ConfigurationPackets.acceptedFinish());
            for(var key:keys)check(Arrays.equals(c.receive(),damage.get(key+"-fallback")),"resumed Play "+key);
            check(Arrays.equals(c.receive(),dimensions.get("respawn129-3-server")),"new dimension in same grouped write");
            check(Arrays.equals(c.receive(),damage.get("hit0-fallback")),"single resumed damage event");
            f.result.get(4,TimeUnit.SECONDS);check(c.receive()==null&&verifies.get()==1,"one authenticated identity");
        }
        for(int i=0;i<packets.size();i++)check(Arrays.equals(group.get(i),packets.get(i)),"immutable shared source");
    }

    public static void checkComposedWire(LoginConfigurationSession.Configuration config,List<ConfigurationPackets.KnownPack> packs,
            byte[] registry,byte[] tags,calcite.runtime.SavedChunkViewSource.Reader reader,List<byte[]> raw,List<byte[]> middle,List<byte[]> wire)throws Exception {
        var flow=new LoginConfigurationSession((n,d,peer)->Optional.of(AUTHENTICATED),config,SERVER_SESSION_ID,20,true);
        try(var f=new Fixture(flow,null,start->new LoginConfigurationSession.PreparedSpawn(){
            public PlayJoinBootstrap.Bootstrap admit(LoginConfigurationSession.Result r){return PlayJoinBootstrapTest.fixture();}
            public Optional<PlayPreChunkJoin> preChunkTail(LoginConfigurationSession.Result r){return Optional.of(PlayLevelInfoPacketsTest.tail(r.profile()));}
            public void close(){}
        },(result,c)->calcite.runtime.StockBlockDeltaViewTest.publishToTransport(reader,result,c,raw,middle))){
            var c=f.client;c.begin(false);c.awaitEncryption();c.awaitConfiguration(20,packs);
            c.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,packs));
            check(Arrays.equals(c.receive(),registry)&&Arrays.equals(c.receive(),tags),"combined damage configuration");
            check(Arrays.equals(c.receive(),ConfigurationPackets.finish()),"combined configuration finish");c.send(ConfigurationPackets.acceptedFinish());
            for(int i=0;i<22;i++)check(c.receive()!=null,"complete mixed-view prelude");
            byte[] body=c.receive();
            for(int i=0;i<32&&body!=null&&!Arrays.equals(body,wire.getFirst());i++)body=c.receive();
            check(Arrays.equals(body,wire.getFirst()),"first mixed registry frame");
            for(int i=1;i<wire.size();i++)check(Arrays.equals(c.receive(),wire.get(i)),"mixed registry frame "+i);
            f.result.get(6,TimeUnit.SECONDS);check(c.receive()==null,"partly delivered a refused mixed registry group");
        }
    }

    public static void checkRecipientConfiguration(LoginConfigurationSession.Configuration config,
            List<ConfigurationPackets.KnownPack> packs,boolean accept,byte[] registry,byte[] tags)throws Exception {
        var flow=new LoginConfigurationSession((name,digest,peer)->Optional.of(AUTHENTICATED),config,SERVER_SESSION_ID,20,true);
        try(var fixture=new Fixture(flow)) {
            var client=fixture.client;
            client.begin(false);client.awaitEncryption();client.awaitConfiguration(20,packs);
            client.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,accept?packs:List.of()));
            check(Arrays.equals(client.receive(),registry),"recipient registry_data wire mismatch");
            check(Arrays.equals(client.receive(),tags),"recipient update_tags wire mismatch");
            check(Arrays.equals(client.receive(),ConfigurationPackets.finish()),"recipient finish");
            client.send(ConfigurationPackets.acceptedFinish());
            check(fixture.result.get(4,TimeUnit.SECONDS).acceptedAllKnownPacks()==accept,"known-pack outcome");
        }
    }

    private static void deferredConfigurationSwitch()throws Exception{
        var flow=new LoginConfigurationSession((name,digest,peer)->Optional.of(AUTHENTICATED),configuration(),SERVER_SESSION_ID,24,true);
        var old=new java.util.concurrent.atomic.AtomicReference<java.util.function.Consumer<ConfigurationPackets.CustomPayload>>();
        var closed=new java.util.concurrent.atomic.AtomicBoolean();
        flow.observeConfigurationChannels(new LoginConfigurationSession.ConfigurationChannelObserver(){
            public List<String> channelNames(){return List.of("mod:x");}
            public boolean supportsDeferred(){return true;}
            public void deferred(java.util.function.Consumer<ConfigurationPackets.CustomPayload> send){
                if(send==null)closed.set(true);else old.set(send);
            }
            public void received(String ignored,byte[] payload){throw new AssertionError("unexpected client message");}
        });
        try(var fixture=new Fixture(flow,result->PlayJoinPacketsTest.fixture())){
            var client=fixture.client;
            client.begin(false);client.awaitEncryption();client.awaitConfiguration(24,PACKS,null,"mod:x");
            var payload=new ConfigurationPackets.CustomPayload("mod:x",new byte[]{0,-1,0,64});
            old.get().accept(payload);
            check(Arrays.equals(ConfigurationPackets.readCustomPayload(CLIENTBOUND,client.receive()).bytes(),payload.bytes()),"deferred data during idle configuration");
            client.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,PACKS));
            ConfigurationPackets.readRegistry(client.receive());ConfigurationPackets.readTags(client.receive());
            check(Arrays.equals(client.receive(),ConfigurationPackets.finish())&&closed.get(),"config writer still bound at finish");
            old.get().accept(payload); // Expired reference must not corrupt the first Play frame.
            client.send(ConfigurationPackets.acceptedFinish());
            for(var expected:PlayJoinPacketsTest.oracle())check(Arrays.equals(expected,client.receive()),"configuration post crossed the Play switch");
            check(fixture.result.get(4,TimeUnit.SECONDS).profile().equals(AUTHENTICATED),"lost verified profile");
        }
    }

    private static void offeredServerLinks() throws Exception {
        var config = new LoginConfigurationSession.Configuration("calcite", List.of("minecraft:vanilla"), PACKS,
                List.of(), TAGS, List.of(), Optional.empty(), ServerLinkPacketsTest.fixture());
        var flow = new LoginConfigurationSession((name, digest, peer) -> Optional.of(AUTHENTICATED), config,
                SERVER_SESSION_ID, 20, true);
        try (var fixture = new Fixture(flow)) {
            var client = fixture.client;
            client.begin(false);
            client.awaitEncryption();
            client.awaitConfiguration(20, PACKS, ServerLinkPacketsTest.reference().getFirst());
            client.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND, PACKS));
            check(ConfigurationPackets.readTags(client.receive()).equals(TAGS), "links did not change registry tags");
            check(Arrays.equals(client.receive(), ConfigurationPackets.finish()), "links did not change finish");
            client.send(ConfigurationPackets.acceptedFinish());
            check(fixture.result.get(4, TimeUnit.SECONDS).acceptedAllKnownPacks(), "ordinary configuration completed");
        }
    }

    private static void playPrefixAcrossEncryption(int threshold) throws Exception {
        var flow = new LoginConfigurationSession((name, digest, peer) -> Optional.of(AUTHENTICATED), configuration(),
                SERVER_SESSION_ID, threshold, true);
        var calls = new AtomicInteger();
        try (Fixture fixture = new Fixture(flow, result -> {
            check(result.profile().equals(AUTHENTICATED) && !result.profile().id().equals(CLAIMED), "join trusts verified profile only");
            check(result.acceptedAllKnownPacks(), "join factory runs after config ack");
            calls.incrementAndGet();
            return PlayJoinPacketsTest.fixture();
        })) {
            Client client = fixture.client;
            client.begin(false); client.awaitEncryption(); client.awaitConfiguration(threshold);
            client.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND, PACKS));
            ConfigurationPackets.readRegistry(client.receive()); ConfigurationPackets.readTags(client.receive());
            check(Arrays.equals(client.receive(), ConfigurationPackets.finish()), "expected configuration finish");
            check(calls.get() == 0, "no admission before explicit acknowledgement");
            client.send(ConfigurationPackets.acceptedFinish());
            for (var nativeFrame : PlayJoinPacketsTest.oracle()) {
                check(Arrays.equals(client.receive(), nativeFrame), "Play prefix differs from native framed body");
            }
            check(client.receive() == null, "no synthetic remainder of join");
            fixture.result.get(4, TimeUnit.SECONDS);
            check(calls.get() == 1, "one authenticated prefix");
        }
    }

    private static void preparedSpawnBootstrap(boolean disconnect) throws Exception {
        var flow = new LoginConfigurationSession((name, digest, peer) -> Optional.of(AUTHENTICATED), configuration(),
                SERVER_SESSION_ID, 20, true);
        var prepared = new AtomicInteger();
        var admitted = new AtomicInteger();
        var released = new AtomicInteger();
        var observed = new AtomicInteger();
        LoginConfigurationSession.PlayConversation active = disconnect ? null : (result, channel) -> {
            check(result.profile().equals(AUTHENTICATED), "only verified identity reaches Play callback");
            check(PlayMovementPackets.read(channel.receive()) instanceof PlayMovementPackets.TickEnd, "Play transport reads through ciphers");
            var writer=new FutureTask<Void>(() -> {
                try { channel.receive(); throw new AssertionError("writer became an additional reader"); }
                catch(IllegalStateException expected) { }
                channel.send(PlayWorldPackets.writeChunkCenter(new PlayWorldPackets.ChunkCenter(-12,345)));
                return null;
            });
            Thread.ofVirtual().start(writer);
            try { writer.get(4,TimeUnit.SECONDS); }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new java.io.IOException("interrupted active writer",e);
            } catch(ExecutionException | java.util.concurrent.TimeoutException e) {
                throw new java.io.IOException("active writer failed",e);
            }
            try {
                channel.send(PlayWorldPackets.writeBatchStart()); throw new AssertionError("reader became an additional writer");
            } catch(IllegalStateException expected) { }
            observed.incrementAndGet();
            check(channel.receive() == null, "active Play sees EOF");
        };
        try (Fixture fixture = new Fixture(flow, null, initial -> {
            check(initial.profile().equals(AUTHENTICATED), "spawn uses the verifier profile");
            prepared.incrementAndGet();
            return new LoginConfigurationSession.PreparedSpawn() {
                @Override public PlayJoinBootstrap.Bootstrap admit(LoginConfigurationSession.Result received) {
                    check(received.profile().equals(AUTHENTICATED) && received.clientInformation().equals(CLIENT_INFO),
                            "admit uses current configuration options");
                    admitted.incrementAndGet();
                    return PlayJoinBootstrapTest.fixture();
                }
                @Override public Optional<PlayPreChunkJoin> preChunkTail(LoginConfigurationSession.Result current) {
                    return Optional.of(PlayLevelInfoPacketsTest.tail(current.profile()));
                }
                @Override public void close() { released.incrementAndGet(); }
            };
        }, active)) {
            Client client = fixture.client;
            client.begin(false); client.awaitEncryption(); client.awaitConfiguration(20);
            client.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND, PACKS));
            ConfigurationPackets.readRegistry(client.receive());
            ConfigurationPackets.readTags(client.receive());
            check(Arrays.equals(ConfigurationPackets.finish(),client.receive()), "finish sent after spawn is prepared");
            check(prepared.get() == 1 && admitted.get() == 0, "prepared but not admitted before ACK");
            if (disconnect) {
                fixture.socket.shutdownOutput();
                try { fixture.result.get(4, TimeUnit.SECONDS); throw new AssertionError("expected EOF"); }
                catch (ExecutionException e) { check(e.getCause() instanceof java.io.EOFException, "only EOF ends this flow"); }
            } else {
                client.send(ConfigurationPackets.writeClientInformation(CLIENT_INFO));
                client.send(ConfigurationPackets.acceptedFinish());
                var expected = new java.util.ArrayList<>(PlayJoinPacketsTest.oracle());
                expected.addAll(PlayJoinBootstrapTest.reference().subList(0,7));
                expected.addAll(PlayLevelInfoPacketsTest.reference().subList(0,11));
                for (byte[] nativeFrame : expected) check(Arrays.equals(client.receive(),nativeFrame), "native clean-join order");
                client.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                check(PlayWorldPackets.readChunkCenter(client.receive()).equals(new PlayWorldPackets.ChunkCenter(-12,345)),
                        "explicit Play callback sends through negotiated ciphers");
                fixture.socket.shutdownOutput();
                check(client.receive() == null, "active handoff closes cleanly");
                fixture.result.get(4, TimeUnit.SECONDS);
            }
            check(admitted.get() == (disconnect ? 0 : 1) && released.get() == 1, "admission and release of prepared spawn");
            check(observed.get() == (disconnect ? 0 : 1), "active callback requires complete authentic join");
        }
    }

    private static void authenticatedChatPlay() throws Exception {
        var generator=java.security.KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var authority=generator.generateKeyPair();
        var player=generator.generateKeyPair();
        long now=1712345678901L;
        var sessionId=new UUID(0,101);
        byte[] der=player.getPublic().getEncoded();
        var blank=new PlayPlayerListPacket.ChatSession(sessionId,now+60000,der,new byte[0]);
        var cert=new PlayPlayerListPacket.ChatSession(sessionId,blank.expiryMs(),der,
                rsaSign(authority.getPrivate(),"SHA1withRSA",SignedChatValidation.certificatePayload(VERIFIED,blank)));
        var forgedProfileCert=new PlayPlayerListPacket.ChatSession(sessionId,blank.expiryMs(),der,
                rsaSign(authority.getPrivate(),"SHA1withRSA",SignedChatValidation.certificatePayload(CLAIMED,blank)));
        var first=new PlayChatPackets.Signature(rsaSign(player.getPrivate(),"SHA256withRSA",
                SignedChatValidation.messagePayload(VERIFIED,sessionId,0,"message",now,42,List.of())));
        var second=new PlayChatPackets.Signature(rsaSign(player.getPrivate(),"SHA256withRSA",
                SignedChatValidation.messagePayload(VERIFIED,sessionId,1,"following",now,43,List.of(first))));
        var testType=new PlayChatPackets.ChatType(0,new NbtCodec.StringTag(NAME),Optional.empty());
        var emptySeen=new PlayChatPackets.Seen(0,0,(byte)0);
        var noticed=new AtomicInteger();
        for(boolean forged : new boolean[]{false,true}) {
            var flow=new LoginConfigurationSession((name,digest,peer)->Optional.of(AUTHENTICATED),configuration(),
                    SERVER_SESSION_ID,20,false);
            try(var fixture=new Fixture(flow,null,result->new LoginConfigurationSession.PreparedSpawn() {
                @Override public PlayJoinBootstrap.Bootstrap admit(LoginConfigurationSession.Result profile) {
                    return PlayJoinBootstrapTest.fixture();
                }
                @Override public Optional<PlayPreChunkJoin> preChunkTail(LoginConfigurationSession.Result current) {
                    return Optional.of(PlayLevelInfoPacketsTest.tail(current.profile()));
                }
                @Override public void close() {}
            },(authenticated,channel)->{
                var chat=channel.bindChat(List.of(authority.getPublic()));
                check(chat.authenticatedId().equals(VERIFIED),"chat is bound to verified, not claimed UUID");
                try { channel.bindChat(List.of()); throw new AssertionError("duplicate chat owner"); }
                catch(IllegalStateException expected) { }
                if(forged) {
                    var reply=(AuthenticatedPlayChat.Close)chat.receive(channel.receive(),now);
                    check(reply.translationKey().equals("multiplayer.disconnect.invalid_public_key_signature"),"wrong profile cert rejected");
                    channel.send(ConnectionPackets.disconnect(MinecraftProtocol.State.PLAY,translated(reply.translationKey())));
                    noticed.incrementAndGet();
                    return;
                }
                var policy=(AuthenticatedPlayChat.Notice)chat.receive(channel.receive(),now);
                check(policy.translationKey().equals("chat.disabled.missingProfileKey"),"secure chat has no unsigned fallback");
                var session=(AuthenticatedPlayChat.SessionAnnouncement)chat.receive(channel.receive(),now);
                channel.send(PlayPlayerListPacket.writeUpdate(session.tabUpdate()));
                var accepted=(AuthenticatedPlayChat.MessageAccepted)chat.receive(channel.receive(),now);
                check(accepted.profile().equals(AUTHENTICATED)&&accepted.trusted()&&accepted.index()==0,"signed accepted from authority");
                check(chat.deliver(accepted,testType,Optional.empty(),new PlayChatPackets.Pass()).isEmpty(),
                        "SYSTEM visibility does not receive player chat");
                chat.updateVisibility(ConfigurationPackets.ChatVisibility.FULL);
                check(chat.deliver(accepted,testType,Optional.empty(),new PlayChatPackets.FullyFiltered()).isEmpty(),
                        "fully filtered chat is not sent or tracked");
                channel.send(chat.deliver(accepted,testType,Optional.empty(),new PlayChatPackets.Pass()).orElseThrow().packet());
                check(chat.receive(channel.receive(),now) instanceof AuthenticatedPlayChat.Ignored,"valid ACK shifts received signature into window");
                var next=(AuthenticatedPlayChat.MessageAccepted)chat.receive(channel.receive(),now);
                check(next.index()==1&&next.lastSeen().size()==1,"message uses last seen from tracked delivery only");
                channel.send(chat.deliver(next,testType,Optional.empty(),new PlayChatPackets.Pass()).orElseThrow().packet());
                var rejected=(AuthenticatedPlayChat.Close)chat.receive(channel.receive(),now);
                check(rejected.translationKey().equals("multiplayer.disconnect.chat_validation_failed"),"invalid ACK ends connection");
                channel.send(ConnectionPackets.disconnect(MinecraftProtocol.State.PLAY,translated(rejected.translationKey())));
                noticed.incrementAndGet();
            })) {
                var client=fixture.client;
                client.begin(false); client.awaitEncryption(); client.awaitConfiguration(20);
                client.send(ConfigurationPackets.writeClientInformation(CLIENT_INFO));
                client.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,PACKS));
                ConfigurationPackets.readRegistry(client.receive()); ConfigurationPackets.readTags(client.receive());
                check(Arrays.equals(client.receive(),ConfigurationPackets.finish()),"configuration completed before chat");
                client.send(ConfigurationPackets.acceptedFinish());
                for(int i=0;i<22;i++) check(client.receive()!=null,"clean Play initialization before chat");
                if(!forged) {
                    client.send(PlayChatPackets.writeInbound(new PlayChatPackets.Message("not signed",now,0,Optional.empty(),emptySeen)));
                }
                client.send(PlayChatPackets.writeInbound(new PlayChatPackets.SessionUpdate(forged?forgedProfileCert:cert)));
                if(!forged) {
                    var listed=PlayPlayerListPacket.readUpdate(client.receive());
                    check(listed.actions()==PlayPlayerListPacket.INITIALIZE_CHAT &&
                            listed.entries().getFirst().id().equals(VERIFIED) && listed.entries().getFirst().chat().isPresent(),
                            "trusted profile key announced using exact tab-list action");
                    client.send(PlayChatPackets.writeInbound(new PlayChatPackets.Message("message",now,42,Optional.of(first),emptySeen)));
                    var echoed=PlayChatPackets.readPlayerMessage(client.receive());
                    check(echoed.sender().equals(VERIFIED)&&echoed.globalIndex()==0&&echoed.index()==0&&echoed.body().signedText().equals("message"),
                            "encrypted outbound preserves signed message");
                    client.send(PlayChatPackets.writeInbound(new PlayChatPackets.Ack(1)));
                    var secondSeen=new PlayChatPackets.Seen(0,1<<19,SignedChatValidation.checksum(List.of(first)));
                    client.send(PlayChatPackets.writeInbound(new PlayChatPackets.Message("following",now,43,Optional.of(second),secondSeen)));
                    var successor=PlayChatPackets.readPlayerMessage(client.receive());
                    check(successor.globalIndex()==1&&successor.index()==1&&successor.body().lastSeen().getFirst().cacheIndex()==0,
                            "recipient sees cached last-seen signature");
                    client.send(PlayChatPackets.writeInbound(new PlayChatPackets.Ack(999)));
                }
                check(ConnectionPackets.readDisconnect(MinecraftProtocol.State.PLAY,client.receive()).equals(translated(forged?
                        "multiplayer.disconnect.invalid_public_key_signature":"multiplayer.disconnect.chat_validation_failed")),
                        "encrypted translated reject");
                fixture.result.get(4,TimeUnit.SECONDS);
                check(client.receive()==null,"chat does not enable public play loop");
            }
        }
        check(noticed.get()==2,"valid and invalid encrypted chat conversations finished");
    }

    private static byte[] rsaSign(java.security.PrivateKey key,String algorithm,byte[] payload) throws Exception {
        var signer=java.security.Signature.getInstance(algorithm);
        signer.initSign(key); signer.update(payload); return signer.sign();
    }

    private static NbtCodec.CompoundTag translated(String name) {
        return new NbtCodec.CompoundTag(Map.of("translate",new NbtCodec.StringTag(name)));
    }

    private static void registryModList()throws Exception{
        var fields=new PacketWriter().varInt(1).string("example:client",256).varInt(1)
                .string("example:revision",64).string("42",128).toByteArray();
        var mod=ConfigurationPackets.writeCustomPayload(SERVERBOUND,"minecraft:mod_list",fields);
        var replacement=RegistryReconfigurationTest.replacement();
        var flow=new LoginConfigurationSession((name,digest,peer)->Optional.of(AUTHENTICATED),
                configuration(),SERVER_SESSION_ID,20,true);
        // Reusing the configured session factory must not reuse an old connection's data.
        for(int run=0;run<2;run++)try(var f=new Fixture(flow,null,start->new LoginConfigurationSession.PreparedSpawn(){
            public PlayJoinBootstrap.Bootstrap admit(LoginConfigurationSession.Result r){return PlayJoinBootstrapTest.fixture();}
            public Optional<PlayPreChunkJoin> preChunkTail(LoginConfigurationSession.Result r){return Optional.of(PlayLevelInfoPacketsTest.tail(r.profile()));}
            public void close(){}
        },(r,c)->{
            var reload=c.bindRegistryReload(replacement);
            c.send(reload.begin().packets().getFirst());
            c.send(reload.receive(c.receive()).packets().getFirst());
            var fresh=reload.receive(c.receive());
            check(fresh.closeKey().isEmpty(),"previous mod properties must be reset at registry restart");
            var closed=reload.receive(c.receive());
            check(closed.closeKey().orElseThrow().equals("disconnect.packetError"),"duplicate in same registry leg remains refused");
            c.send(closed.packets().getFirst());
        })){
            var c=f.client;c.begin(false);c.awaitEncryption();c.awaitConfiguration(20);
            c.send(mod);c.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,PACKS));
            ConfigurationPackets.readRegistry(c.receive());ConfigurationPackets.readTags(c.receive());
            check(Arrays.equals(c.receive(),ConfigurationPackets.finish()),"fresh connection accepted property");
            c.send(ConfigurationPackets.acceptedFinish());
            for(int i=0;i<22;i++)check(c.receive()!=null,"stock Play prefix");
            RegistryReconfiguration.readStart(c.receive());c.send(RegistryReconfiguration.ackPacket());
            ConfigurationPackets.readKnownPacks(CLIENTBOUND,c.receive());
            if(run==0)c.send(mod);
            else c.send(NativeModListBoundsTest.packet(MinecraftProtocol.State.CONFIGURATION,
                    NativeModListBoundsTest.metadata(800,"example:client","example:revision","42")));
            c.send(mod);
            var reason=(NbtCodec.CompoundTag)ConfigurationPackets.readDisconnect(c.receive());
            check(reason.children().get("translate").equals(new NbtCodec.StringTag("disconnect.packetError")),"native CONFIG refusal");
            f.result.get(4,TimeUnit.SECONDS);
        }
    }

    private static void registryReloadPlay() throws Exception {
        var nativeFrames=RegistryReconfigurationTest.reference();
        var replacement=RegistryReconfigurationTest.replacement();
        var duringReload=new ConfigurationPackets.ClientInformation("en_gb",(byte)7,ConfigurationPackets.ChatVisibility.FULL,
                true,34,ConfigurationPackets.MainHand.LEFT,false,true,ConfigurationPackets.ParticleStatus.ALL);
        var verifies=new AtomicInteger();
        var resumed=new AtomicInteger();
        var flow=new LoginConfigurationSession((name,digest,peer)->{
            verifies.incrementAndGet(); return Optional.of(AUTHENTICATED);
        },configuration(),SERVER_SESSION_ID,20,true);
        try(var fixture=new Fixture(flow,null,start->new LoginConfigurationSession.PreparedSpawn() {
            @Override public PlayJoinBootstrap.Bootstrap admit(LoginConfigurationSession.Result result) {
                return PlayJoinBootstrapTest.fixture();
            }
            @Override public Optional<PlayPreChunkJoin> preChunkTail(LoginConfigurationSession.Result result) {
                return Optional.of(PlayLevelInfoPacketsTest.tail(result.profile()));
            }
            @Override public void close() {}
        },(authenticated,channel)->{
            for(int i=0;i<2;i++) {
                var machine=channel.bindRegistryReload(replacement);
                for(byte[] packet:machine.begin().packets()) channel.send(packet);
                try { channel.bindRegistryReload(replacement); throw new AssertionError("second pending registry reload"); }
                catch(IllegalStateException expected) { }
                while(machine.phase()!=RegistryReconfiguration.Phase.COMPLETE) {
                    byte[] packet=channel.receive();
                    if(packet==null) throw new java.io.EOFException("unexpected reload EOF");
                    var next=machine.receive(packet);
                    for(byte[] payload:next.packets()) channel.send(payload);
                    if(next.resume().isPresent()) {
                        var result=next.resume().get().connection();
                        check(result.profile().equals(AUTHENTICATED) && result.clientInformation().equals(duringReload) &&
                                result.clientBrand().equals(i==0?Optional.of("during-reload"):Optional.empty()) && result.acceptedAllKnownPacks()==(i==0),"resume original verifier id and latest settings");
                        resumed.incrementAndGet();
                    }
                }
            }
        })) {
            var client=fixture.client;
            client.begin(false); client.awaitEncryption(); client.awaitConfiguration(20);
            client.send(ConfigurationPackets.writeClientInformation(CLIENT_INFO));
            client.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,PACKS));
            ConfigurationPackets.readRegistry(client.receive()); ConfigurationPackets.readTags(client.receive());
            check(Arrays.equals(client.receive(),ConfigurationPackets.finish()),"fresh config before active Play");
            client.send(ConfigurationPackets.acceptedFinish());
            for(int i=0;i<22;i++) check(client.receive()!=null,"fresh authenticated Play sequence");
            for(int i=0;i<2;i++) {
                check(Arrays.equals(client.receive(),nativeFrames.get(0)),"encrypted start_configuration");
                client.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd())); // pipelined old-world packet
                client.send(nativeFrames.get(1));
                check(Arrays.equals(client.receive(),nativeFrames.get(2)),"only registry task offer after Play acknowledgement");
                if(i==0) {
                    client.send(ConfigurationPackets.writeClientInformation(duringReload));
                    client.send(ConfigurationPackets.writeBrand(SERVERBOUND,"during-reload"));
                }
                client.send(nativeFrames.get(i==0?3:4));
                check(Arrays.equals(client.receive(),nativeFrames.get(i==0?5:6)),"exact compact/full pinned registry bytes");
                check(Arrays.equals(client.receive(),nativeFrames.get(7)),"exact tags");
                check(Arrays.equals(client.receive(),nativeFrames.get(8)),"no brand, conduct, fresh spawn, or optional pack");
                client.send(nativeFrames.get(9));
            }
            fixture.result.get(4,TimeUnit.SECONDS);
            check(client.receive()==null&&verifies.get()==1&&resumed.get()==2,"same connection, verifier invoked once; world owns resume output");
        }
    }

    static void pinnedSnapshotLoopback(PinnedVanillaRegistrySnapshot snapshot) throws Exception {
        var verified=new AtomicInteger();
        var configuration=LoginConfigurationSession.Configuration.fromPinnedVanilla(snapshot,"calcite");
        var flow=new LoginConfigurationSession((name,digest,peer)->{
            verified.incrementAndGet(); return Optional.of(AUTHENTICATED);
        },configuration,SERVER_SESSION_ID,80,true);
        for(boolean known:new boolean[]{false,true}) {
            try(var fixture=new Fixture(flow)) {
                var client=fixture.client;
                client.begin(false); client.awaitEncryption(); client.awaitConfiguration(80,snapshot.knownPacks());
                client.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,known?snapshot.knownPacks():List.of()));
                var expected=known?snapshot.compactPackets():snapshot.fullPackets();
                for(byte[] p:expected) check(Arrays.equals(client.receive(),p),"native registry body retained in encrypted login");
                check(Arrays.equals(client.receive(),snapshot.tagPacket()),"native tags retained in encrypted login");
                check(Arrays.equals(client.receive(),ConfigurationPackets.finish()),"configuration completion after native registry bodies");
                client.send(ConfigurationPackets.acceptedFinish());
                var result=fixture.result.get(8,TimeUnit.SECONDS);
                check(result.profile().equals(AUTHENTICATED)&&result.acceptedAllKnownPacks()==known,"both official pack branches");
                check(client.receive()==null,"config-only official snapshot test does not enter Play");
            }
        }
        check(verified.get()==2,"one authority verification per local connection");
    }

    static void pinnedMetadataLoopback(PinnedVanillaRegistrySnapshot snapshot,List<byte[]> expected) throws Exception {
        var configuration=LoginConfigurationSession.Configuration.fromPinnedVanilla(snapshot,"calcite");
        var asked=new AtomicInteger();
        var flow=new LoginConfigurationSession((name,digest,peer)->{
            asked.incrementAndGet(); return Optional.of(AUTHENTICATED);
        },configuration,SERVER_SESSION_ID,80,true);
        for(boolean known:new boolean[]{false,true}) {
            try(var fixture=new Fixture(flow,null,auth->new PinnedPlayMetadataTest.Prepared(snapshot,auth))) {
                var client=fixture.client;
                client.begin(false); client.awaitEncryption(); client.awaitConfiguration(80,snapshot.knownPacks());
                client.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,known?snapshot.knownPacks():List.of()));
                for(byte[] p:known?snapshot.compactPackets():snapshot.fullPackets())
                    check(Arrays.equals(client.receive(),p),"real configuration registry packet");
                check(Arrays.equals(client.receive(),snapshot.tagPacket()),"real configuration tags");
                check(Arrays.equals(client.receive(),ConfigurationPackets.finish()),"spawn prepared before server finish");
                client.send(ConfigurationPackets.acceptedFinish());
                for(byte[] p:expected) check(Arrays.equals(client.receive(),p),"exact authoritative initial Play metadata");
                check(client.receive()==null,"initial metadata sends no chunks");
                check(fixture.result.get(8,TimeUnit.SECONDS).profile().id().equals(VERIFIED),"same verified identity");
            }
        }
        check(asked.get()==2,"each local connection separately verified");
    }

    private static List<byte[]> configReference() throws Exception {
        return vectors("/wire/configuration-tasks-779.hex");
    }
    private static List<byte[]> vectors(String file) throws Exception {
        try (var reader = new java.io.BufferedReader(new java.io.InputStreamReader(java.util.Objects.requireNonNull(
                LoginConfigurationTest.class.getResourceAsStream(file)),java.nio.charset.StandardCharsets.US_ASCII))) {
            return reader.lines().map(java.util.HexFormat.of()::parseHex).toList();
        }
    }
    private static void nativeConductCodecs() throws Exception {
        var packets=configReference();
        check(packets.size()==6,"six native task packets");
        check(Arrays.equals(packets.get(0),ConfigurationPackets.writeCodeOfConduct("Regra\nSegunda §Xlinha")),"native conduct");
        check(Arrays.equals(packets.get(1),ConfigurationPackets.acceptCodeOfConduct()),"native conduct acknowledgement");
        ConfigurationPackets.readAcceptedCodeOfConduct(packets.get(1));
        ConfigurationPackets.readPong(packets.get(2));
        ConfigurationPackets.readCustomClickAction(packets.get(3));
        try {
            ConfigurationPackets.readCustomClickAction(Arrays.copyOf(packets.get(3),packets.get(3).length+1));
            throw new AssertionError("unexpected outer trailing click action byte");
        } catch (ProtocolException expected) { /* Strict packet boundary. */ }
    }

    private static void conductsAndBenignConfig() throws Exception {
        var codes = List.of(new LoginConfigurationSession.Conduct("en_US","Basic"),
                new LoginConfigurationSession.Conduct("PT_BR","§aRegra\r\nSegunda §Xlinha\n"));
        check(LoginConfigurationSession.codeFor(codes,"en_UK").equals("Basic"),"fallback to en_us");
        check(LoginConfigurationSession.codeFor(codes.subList(1,2),"fr_fr").equals("Regra\nSegunda §Xlinha"),
                "fallback to first available code");
        var flow = new LoginConfigurationSession((name,digest,peer) -> Optional.of(AUTHENTICATED),configuration(codes),
                SERVER_SESSION_ID,32,true);
        var prepared = new AtomicInteger();
        try (Fixture fixture = new Fixture(flow,null,result -> {
            prepared.incrementAndGet();
            return new LoginConfigurationSession.PreparedSpawn() {
                @Override public PlayJoinBootstrap.Bootstrap admit(LoginConfigurationSession.Result current) {
                    return PlayJoinBootstrapTest.fixture();
                }
                @Override public void close() {}
            };
        })) {
            Client client=fixture.client;
            client.begin(false); client.awaitEncryption(); client.awaitConfiguration(32);
            client.send(ConfigurationPackets.writeClientInformation(CLIENT_INFO));
            client.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,PACKS));
            ConfigurationPackets.readRegistry(client.receive()); ConfigurationPackets.readTags(client.receive());
            var nativeFrames = configReference();
            check(Arrays.equals(client.receive(),nativeFrames.get(0)),"localized conduct from Calx fixture");
            check(prepared.get()==0,"no spawn preparation before conduct");
            client.send(ConfigurationPackets.acceptedFinish()); // Out of order, as in an original server probe.
            client.send(nativeFrames.get(2)); // Pong has no effect.
            client.send(nativeFrames.get(3));
            client.send(nativeFrames.get(1));
            check(Arrays.equals(client.receive(), ConfigurationPackets.finish()) && prepared.get()==1,
                    "only conduct acknowledgement advances to preparation");
            client.send(ConfigurationPackets.acceptedFinish());
            for (int i=0;i<11;i++) check(client.receive()!=null,"bootstrap after consent");
            fixture.result.get(4, TimeUnit.SECONDS);
        }
    }

    private static ConfigurationPackets.ResourcePackOffer fixturePack(boolean required) {
        return new ConfigurationPackets.ResourcePackOffer(new UUID(0,66),"https://example.invalid/pack.zip",
                required?"0123456789abcdef0123456789abcdef01234567":"",required,
                required?Optional.of(new NbtCodec.StringTag("Fixture pack")):Optional.empty());
    }

    private static void nativeResourcePackCodecs() throws Exception {
        var nativeFrames=vectors("/wire/resource-pack-779.hex");
        check(nativeFrames.size()==11,"resource pack fixture size");
        for (int i=0;i<2;i++) {
            var v=fixturePack(i==1);
            check(Arrays.equals(ConfigurationPackets.writeResourcePackOffer(v),nativeFrames.get(i)) &&
                    ConfigurationPackets.readResourcePackOffer(nativeFrames.get(i)).equals(v),"resource pack offer "+i);
        }
        for (var action : ConfigurationPackets.ResourcePackAction.values()) {
            byte[] reference=nativeFrames.get(2+action.ordinal());
            var v=new ConfigurationPackets.ResourcePackReply(new UUID(0,66),action);
            check(Arrays.equals(ConfigurationPackets.writeResourcePackReply(v),reference) &&
                    ConfigurationPackets.readResourcePackReply(reference).equals(v),"resource pack action "+action);
        }
        var invalid=nativeFrames.get(2).clone(); invalid[invalid.length-1]=8;
        try {
            ConfigurationPackets.readResourcePackReply(invalid); throw new AssertionError("accepted unknown pack action");
        } catch(ProtocolException expected) { /* pinned enum rejects unknown indices */ }
    }

    private static void resourcePackTask(boolean required, boolean declineRequired) throws Exception {
        var codes=required?List.of(new LoginConfigurationSession.Conduct("en_us","A rule")):List.<LoginConfigurationSession.Conduct>of();
        var flow=new LoginConfigurationSession((name,digest,peer)->Optional.of(AUTHENTICATED),
                configuration(codes,Optional.of(fixturePack(required))),SERVER_SESSION_ID,20,false);
        var prepared=new AtomicInteger();
        var frames=vectors("/wire/resource-pack-779.hex");
        try(var fixture=new Fixture(flow,null,result->{
            prepared.incrementAndGet();
            return new LoginConfigurationSession.PreparedSpawn() {
                @Override public PlayJoinBootstrap.Bootstrap admit(LoginConfigurationSession.Result current) {
                    return PlayJoinBootstrapTest.fixture();
                }
                @Override public void close() {}
            };
        })) {
            Client client=fixture.client;
            client.begin(false); client.awaitEncryption(); client.awaitConfiguration(20);
            client.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,PACKS));
            ConfigurationPackets.readRegistry(client.receive()); ConfigurationPackets.readTags(client.receive());
            if(required) {
                check(ConfigurationPackets.readCodeOfConduct(client.receive()).equals("A rule"),"rules before resource pack");
                client.send(ConfigurationPackets.acceptCodeOfConduct());
            }
            check(Arrays.equals(client.receive(),frames.get(required?1:0)) && prepared.get()==0,"offer before preparation");
            client.send(frames.get(5)); // ACCEPTED
            client.send(frames.get(6)); // DOWNLOADED
            client.send(ConfigurationPackets.acceptedFinish()); // neither progress report completed the task
            if(declineRequired) {
                client.send(frames.get(3)); // DECLINED
                check(Arrays.equals(client.receive(),frames.get(10)) && prepared.get()==0,"required decline must disconnect");
                awaitFailure(fixture,"required resource pack declined");
                return;
            }
            client.send(frames.get(required?2:3)); // optional decline and required success are both terminal
            check(Arrays.equals(client.receive(),ConfigurationPackets.finish()) && prepared.get()==1,"terminal disposition advances");
            client.send(ConfigurationPackets.acceptedFinish());
            for(int i=0;i<11;i++) check(client.receive()!=null,"play packets after terminal pack reply");
            fixture.result.get(4,TimeUnit.SECONDS);
        }
    }

    private static void prepareWhileReceiving(boolean waitHeartbeat,boolean silent)throws Exception{
        var ready=new java.util.concurrent.CountDownLatch(1);
        var started=new java.util.concurrent.CountDownLatch(1);
        var cancelled=new AtomicInteger();var admitted=new AtomicInteger();var closed=new AtomicInteger();
        var setup=new LoginConfigurationSession.SpawnPreparation(){
            public boolean prepareOffThread(){return true;}
            public LoginConfigurationSession.PreparedSpawn prepare(LoginConfigurationSession.Result initial)throws java.io.IOException{
                check(initial.profile().equals(AUTHENTICATED)&&!initial.clientInformation().equals(CLIENT_INFO),"wrong preparation snapshot");
                started.countDown();
                try{
                    if(!ready.await(40,TimeUnit.SECONDS))throw new java.io.IOException("world did not release spawn");
                }catch(InterruptedException stop){
                    cancelled.incrementAndGet();Thread.currentThread().interrupt();
                    throw new java.io.InterruptedIOException("world preparation cancelled");
                }
                return new LoginConfigurationSession.PreparedSpawn(){
                    public PlayJoinBootstrap.Bootstrap admit(LoginConfigurationSession.Result latest){
                        check(latest.profile().equals(AUTHENTICATED)&&latest.clientInformation().equals(CLIENT_INFO),"lost new configuration options");
                        admitted.incrementAndGet();return PlayJoinBootstrapTest.fixture();
                    }
                    public void close(){closed.incrementAndGet();}
                };
            }
        };
        var flow=new LoginConfigurationSession((name,digest,address)->Optional.of(AUTHENTICATED),configuration(),SERVER_SESSION_ID,20,true);
        try(var f=new Fixture(flow,null,setup,null,waitHeartbeat?45_000:5_000)){
            var client=f.client;client.begin(false);client.awaitEncryption();client.awaitConfiguration(20);
            byte[] known=ConfigurationPackets.writeKnownPacks(SERVERBOUND,PACKS);
            client.send(known);ConfigurationPackets.readRegistry(client.receive());ConfigurationPackets.readTags(client.receive());
            check(started.await(3,TimeUnit.SECONDS),"world preparation never started");
            client.send(ConfigurationPackets.acceptedFinish()); // ignored until the world really is ready
            client.send(ConfigurationPackets.writeClientInformation(CLIENT_INFO));
            client.send(known);ConfigurationPackets.readRegistry(client.receive());ConfigurationPackets.readTags(client.receive());
            check(admitted.get()==0,"early ACK admitted a player");
            if(waitHeartbeat){
                long challenge=ConnectionPackets.readKeepAlive(MinecraftProtocol.State.CONFIGURATION,CLIENTBOUND,client.receive());
                if(silent){
                    check(Arrays.equals(client.receive(),configReference().get(5)),"slow world suppressed timeout");
                    awaitFailure(f,"keepalive timed out");
                    check(cancelled.get()==1&&admitted.get()==0&&closed.get()==0,"timed-out reservation survived");
                    return;
                }
                Thread.sleep(80);
                client.send(ConnectionPackets.keepAlive(MinecraftProtocol.State.CONFIGURATION,SERVERBOUND,challenge));
            }
            ready.countDown();
            check(Arrays.equals(client.receive(),ConfigurationPackets.finish()),"finish before readiness or out of order");
            client.send(ConfigurationPackets.acceptedFinish());
            for(int i=0;i<11;i++)check(client.receive()!=null,"missing encrypted play bootstrap");
            var result=f.result.get(4,TimeUnit.SECONDS);
            check(result.clientInformation().equals(CLIENT_INFO)&&(!waitHeartbeat||result.latencyMillis()>0),"lost live result");
            check(admitted.get()==1&&closed.get()==1&&cancelled.get()==0,"incorrect spawn cleanup");
        }finally{ready.countDown();}
    }

    /** Use actual native 15 s intervals rather than making the production timer faster in tests. */
    private static void configurationHeartbeat()throws Exception{
        try(var pool=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()){
            var runs=new java.util.ArrayList<java.util.concurrent.Future<Void>>();
            for(int mode=0;mode<3;mode++){
                final int which=mode;
                runs.add(pool.submit(()->{
                    var flow=new LoginConfigurationSession((n,d,p)->Optional.of(AUTHENTICATED),configuration(),
                            SERVER_SESSION_ID,20,true);
                    try(var f=new Fixture(flow,null,null,null,which==1?30_000:45_000)){
                        var client=f.client;
                        client.begin(false);client.awaitEncryption();client.awaitConfiguration(20);
                        long challenge=0;
                        if(which!=2)challenge=ConnectionPackets.readKeepAlive(MinecraftProtocol.State.CONFIGURATION,
                                CLIENTBOUND,client.receive());
                        if(which!=1){
                            client.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,PACKS));
                            ConfigurationPackets.readRegistry(client.receive());ConfigurationPackets.readTags(client.receive());
                            check(Arrays.equals(ConfigurationPackets.finish(),client.receive()),"expected finish before acknowledgement");
                        }
                        if(which==0){
                            // The finish closes the listener, not its already outstanding challenge.
                            Thread.sleep(80);
                            client.send(ConnectionPackets.keepAlive(MinecraftProtocol.State.CONFIGURATION,SERVERBOUND,challenge));
                            client.send(ConfigurationPackets.acceptedFinish());
                            var result=f.result.get(3,TimeUnit.SECONDS);
                            check(result.profile().equals(AUTHENTICATED)&&result.latencyMillis()>0,"lost measured configuration RTT");
                        }else{
                            check(Arrays.equals(client.receive(),configReference().get(5)),"expected native timeout, not another challenge");
                            awaitFailure(f,"keepalive timed out");
                        }
                    }
                    return null;
                }));
            }
            for(boolean silent:new boolean[]{true,false})runs.add(pool.submit(()->{prepareWhileReceiving(true,silent);return null;}));
            for(var run:runs)run.get(48,TimeUnit.SECONDS);
        }
        System.out.println("configuration keepalive: authenticated encrypted challenge, late valid answer, idle and finish deadlines passed");
    }

    private static void failsUnsolicitedConfigReply(boolean cookie) throws Exception {
        var flow=new LoginConfigurationSession((name,digest,peer) -> Optional.of(AUTHENTICATED),configuration(),
                SERVER_SESSION_ID,TcpFrameCodec.DISABLED,true);
        try (Fixture fixture=new Fixture(flow)) {
            Client client=fixture.client;
            client.begin(false); client.awaitEncryption(); client.awaitConfiguration(TcpFrameCodec.DISABLED);
            var w=new PacketWriter().varInt(cookie?1:4);
            if(cookie) w.string("minecraft:test",32767).bool(false); else w.i64(0x0102030405060708L);
            client.send(w.toByteArray());
            byte[] actual=client.receive();
            check(Arrays.equals(actual,configReference().get(cookie?4:5)), "native configuration disconnect bytes");
            var reason=(NbtCodec.CompoundTag)ConfigurationPackets.readDisconnect(actual);
            check(reason.children().get("translate").equals(new NbtCodec.StringTag(cookie?
                    "multiplayer.disconnect.unexpected_query_response":"disconnect.timeout")),"correct configuration disconnect");
            awaitFailure(fixture,cookie?"cookie reply":"keepalive reply");
        }
    }

    private static void denied() throws Exception {
        var flow = new LoginConfigurationSession((name, digest, peer) -> Optional.empty(), configuration(),
                SERVER_SESSION_ID, 256, false);
        try (Fixture fixture = new Fixture(flow, x -> { throw new AssertionError("not admitted"); })) {
            fixture.client.begin(false);
            var disconnect = new PacketReader(fixture.client.receive());
            check(disconnect.varInt() == 0 && disconnect.string(262144).contains("Failed to verify username"),
                    "denial before any options");
            disconnect.finish();
            check(fixture.client.receive() == null, "unverified socket closed");
            awaitFailure(fixture, "was not verified");
        }
    }

    private static void rejectsInvalidIntegrity() throws Exception {
        var invoked = new AtomicInteger();
        var flow = new LoginConfigurationSession((name, digest, peer) -> {
            invoked.incrementAndGet();
            return Optional.of(AUTHENTICATED);
        }, configuration(), SERVER_SESSION_ID, 256, false);
        try (Fixture fixture = new Fixture(flow)) {
            fixture.client.begin(true);
            awaitFailure(fixture, "integrity");
            check(invoked.get() == 0, "unverified key must never reach the authority");
        }
    }

    private static void ignoresPrematureFinish() throws Exception {
        var flow = new LoginConfigurationSession((name, digest, peer) -> Optional.of(AUTHENTICATED), configuration(),
                SERVER_SESSION_ID, 34, false);
        var admitted = new AtomicInteger();
        try (Fixture fixture = new Fixture(flow, result -> {
            check(result.profile().equals(AUTHENTICATED) && result.acceptedAllKnownPacks(), "admitted without verified registries");
            admitted.incrementAndGet();
            return PlayJoinPacketsTest.fixture();
        })) {
            fixture.client.begin(false);
            fixture.client.awaitEncryption();
            fixture.client.awaitConfiguration(34);
            fixture.client.send(ConfigurationPackets.acceptedFinish());
            fixture.client.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND, PACKS));
            ConfigurationPackets.readRegistry(fixture.client.receive());
            ConfigurationPackets.readTags(fixture.client.receive());
            check(Arrays.equals(ConfigurationPackets.finish(),fixture.client.receive()),"registry synchronization still precedes finish");
            check(admitted.get()==0 && !fixture.result.isDone(),"premature finish admitted the connection");
            fixture.client.send(ConfigurationPackets.acceptedFinish());
            check(fixture.result.get(4,TimeUnit.SECONDS).acceptedAllKnownPacks() && admitted.get()==1,
                    "matching finish permits one admission");
        }
    }

    private static void awaitFailure(Fixture fixture, String expected) throws Exception {
        try {
            fixture.result.get(4, TimeUnit.SECONDS);
            throw new AssertionError("expected protocol rejection");
        } catch (ExecutionException e) {
            check(e.getCause() instanceof ProtocolException && e.getCause().getMessage().contains(expected),
                    "unexpected rejection: " + e.getCause());
        }
    }

    private static final class Fixture implements AutoCloseable {
        final ServerSocket listener = new ServerSocket();
        final Socket socket = new Socket();
        final FutureTask<LoginConfigurationSession.Result> result;
        final Client client;

        Fixture(LoginConfigurationSession flow) throws Exception { this(flow, null); }

        Fixture(LoginConfigurationSession flow, LoginConfigurationSession.PlayPrefixSource prefix) throws Exception {
            this(flow, prefix, null);
        }

        Fixture(LoginConfigurationSession flow, LoginConfigurationSession.PlayPrefixSource prefix,
                LoginConfigurationSession.SpawnPreparation preparation) throws Exception {
            this(flow,prefix,preparation,null);
        }

        Fixture(LoginConfigurationSession flow, LoginConfigurationSession.PlayPrefixSource prefix,
                LoginConfigurationSession.SpawnPreparation preparation, LoginConfigurationSession.PlayConversation active) throws Exception {
            this(flow,prefix,preparation,active,4000);
        }
        Fixture(LoginConfigurationSession flow, LoginConfigurationSession.PlayPrefixSource prefix,
                LoginConfigurationSession.SpawnPreparation preparation, LoginConfigurationSession.PlayConversation active,
                int readTimeout)throws Exception{
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            listener.setSoTimeout(4000);
            result = new FutureTask<>(() -> {
                try (var server = listener.accept()) {
                    server.setSoTimeout(readTimeout);
                    server.setTcpNoDelay(true);
                    if (active != null)
                        return flow.runWithPlayConversation(server.getInputStream(), server.getOutputStream(), server.getInetAddress(), preparation,active);
                    if (preparation != null)
                        return flow.runWithPlayBootstrap(server.getInputStream(), server.getOutputStream(), server.getInetAddress(), preparation);
                    return prefix == null ? flow.run(server.getInputStream(), server.getOutputStream(), server.getInetAddress())
                            : flow.runWithPlayPrefix(server.getInputStream(), server.getOutputStream(), server.getInetAddress(), prefix);
                }
            });
            Thread.ofVirtual().start(result);
            socket.connect(listener.getLocalSocketAddress(), 4000);
            socket.setSoTimeout(readTimeout);
            socket.setTcpNoDelay(true);
            client = new Client(socket.getInputStream(), socket.getOutputStream());
        }
        @Override public void close() throws java.io.IOException {
            try { socket.close(); } finally { listener.close(); }
        }
    }

    private static final class Client {
        private InputStream in;
        private OutputStream out;
        private SessionCrypto.Keys keys;
        private TcpFrameCodec frames = TcpFrameCodec.uncompressed();
        Client(InputStream in, OutputStream out) { this.in = in; this.out = out; }

        private void begin(boolean alterSignature) throws Exception {
            send(LoginPackets.writeHello(new LoginPackets.Hello(NAME, CLAIMED)));
            var server = LoginPackets.readServerKey(receive());
            check(server.serverId().equals("server") && server.shouldAuthenticate(), "online exchange requested");
            var client = SessionCrypto.generateKey();
            keys = SessionCrypto.derive(779, server.salt(), true, false, client, NAME, server.publicKey(), server.serverId());
            byte[] signature = keys.integrityDigest();
            if (alterSignature) signature[0] ^= 1;
            send(LoginPackets.writeClientKey(new LoginPackets.ClientKey(client.getPublic().getEncoded(), signature)));
        }
        private void awaitEncryption() throws Exception {
            check(LoginPackets.readApplyOptions(receive()) == LoginPackets.ENCRYPTION, "apply encryption options");
            send(LoginPackets.writeOptionsApplied());
            in = new CipherInputStream(in, keys.cipher(true, false));
            out = new CipherOutputStream(out, keys.cipher(false, true));
        }
        private void awaitConfiguration(int threshold) throws Exception { awaitConfiguration(threshold,PACKS); }

        private void awaitConfiguration(int threshold,List<ConfigurationPackets.KnownPack> expectedPacks) throws Exception {
            awaitConfiguration(threshold, expectedPacks, null);
        }

        private void awaitConfiguration(int threshold, List<ConfigurationPackets.KnownPack> expectedPacks,
                                        byte[] expectedLinks) throws Exception {
            awaitConfiguration(threshold,expectedPacks,expectedLinks,null);
        }
        private void awaitConfiguration(int threshold,List<ConfigurationPackets.KnownPack> expectedPacks,
                                        byte[] expectedLinks,String announced)throws Exception{
            if (threshold >= 0) check(LoginPackets.readCompression(receive()) == threshold, "deferred compression setup");
            var finish = LoginPackets.readFinished(receive());
            check(finish.profile().equals(AUTHENTICATED) && finish.sessionId().equals(SERVER_SESSION_ID), "authority profile finish");
            check(finish.options() == (threshold >= 0 ? LoginPackets.COMPRESSION : 0), "finish compression flag");
            send(LoginPackets.writeLoginAcknowledged());
            if (threshold >= 0) frames = new TcpFrameCodec(threshold);
            var brand = ConfigurationPackets.readCustomPayload(CLIENTBOUND, receive());
            check(brand.channel().equals("minecraft:brand") && new PacketReader(brand.bytes()).string(32767).equals("calcite"),
                    "brand opens configuration");
            if (expectedLinks != null) {
                check(Arrays.equals(receive(), expectedLinks), "server links follow brand and precede enabled features");
            }
            check(ConfigurationPackets.readEnabledFeatures(receive()).equals(List.of("minecraft:vanilla")), "features");
            if(announced!=null){
                var names=ConfigurationPackets.readCustomPayload(CLIENTBOUND,receive());
                check(names.channel().equals("minecraft:register")&&Arrays.equals(names.bytes(),announced.getBytes(java.nio.charset.StandardCharsets.UTF_8)),"declared configuration channel");
            }
            check(ConfigurationPackets.readKnownPacks(CLIENTBOUND, receive()).equals(expectedPacks), "known pack offer");
        }
        private void send(byte[] payload) throws Exception { frames.write(out, payload); out.flush(); }
        private byte[] receive() throws Exception { return frames.read(in); }
    }

    private static void check(boolean passed, String message) { if (!passed) throw new AssertionError(message); }
}
