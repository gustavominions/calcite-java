package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.game.BlockPos;
import calcite.game.PlayerInventory;
import calcite.plugin.*;
import calcite.runtime.*;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.jar.*;

/** The real stock post-placement owner through a trusted immutable plugin listener,
 * including the final synchronously powered wire rather than the proposed state. */
public final class StockBlockPlacedNoticeTcpTest {
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(74,1),"Alex",List.of()),
        B=new LoginPackets.Profile(new UUID(74,2),"Steve",List.of());
    private static final UUID SERVER=new UUID(74,3);
    private static final String DIM="minecraft:overworld";
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final BlockPos CANCEL=new BlockPos(25,64,-1),REPLACE=new BlockPos(25,64,0),
        FALLBACK=new BlockPos(25,64,1),NORMAL=new BlockPos(24,64,2),WIRE=new BlockPos(23,64,0),SOURCE=new BlockPos(22,64,0);
    private static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static Stack stack(String name,int count){return new Stack(StockItemData.id("minecraft:"+name),count,List.of());}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    private static Path plugin(Path temp)throws Exception{
        var src=temp.resolve("PlacedFixture.java");var classes=Files.createDirectory(temp.resolve("classes"));
        Files.writeString(src,"""
                package fixture;
                import calcite.plugin.*;
                import java.nio.*;
                import java.util.*;
                public final class PlacedFixture implements CalcitePlugin {
                    public void onLoad(PluginContext c) {
                        c.subscribe("block_place",PluginContext.Priority.NORMAL,x->before(x));
                        c.subscribe("block_placed",PluginContext.Priority.NORMAL,x->after(x,"normal"));
                        c.subscribe("block_placed",PluginContext.Priority.OBSERVE,x->after(x,"observe"));
                    }
                    private static ByteBuffer le(byte[] f){return ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN);}
                    private static String pos(byte[] f){
                        if(f.length!=12)throw new AssertionError("position");
                        var b=le(f);return b.getInt()+","+b.getInt()+","+b.getInt();
                    }
                    private static void before(PluginContext c){
                        String p=pos(c.currentEvent().fields().get("pos"));
                        if(p.equals("25,64,-1"))c.setCancelled(true);
                        else if(p.equals("25,64,0"))c.replaceField("state",ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(%d).array());
                        else if(p.equals("25,64,1"))c.replaceField("state",ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(Integer.MAX_VALUE).array());
                    }
                    private static String str(byte[] v){return new String(v,java.nio.charset.StandardCharsets.UTF_8);}
                    private static void after(PluginContext c,String priority){
                        var e=c.currentEvent();var f=e.fields();
                        if(e.cancellable()||e.cancelled()||e.scope()!=PluginEvent.Scope.REGION||!e.mutableFields().isEmpty()||
                            !f.keySet().equals(Set.of("player","world","pos","against","state","hand","item","tick")))
                            throw new AssertionError("non-native immutable placement receipt");
                        var idBytes=le(f.get("player"));var id=new UUID(idBytes.getLong(),idBytes.getLong());
                        long tick=le(f.get("tick")).getLong();if(tick<=0||tick!=c.tick())throw new AssertionError("wrong owner tick");
                        try{c.setCancelled(true);throw new AssertionError("post receipt cancelled");}
                        catch(IllegalStateException expected){}
                        for(String field:f.keySet())try{c.replaceField(field,f.get(field));throw new AssertionError("post receipt mutated");}
                        catch(IllegalStateException|IllegalArgumentException expected){}
                        c.log("placed "+priority+" "+id+" "+str(f.get("world"))+" "+pos(f.get("pos"))+" "+pos(f.get("against"))+" "+
                              le(f.get("state")).getInt()+" "+le(f.get("hand")).getInt()+" "+str(f.get("item"))+" "+tick);
                    }
                }
                """.formatted(state("andesite")));
        check(javax.tools.ToolProvider.getSystemJavaCompiler().run(null,null,null,"-classpath",System.getProperty("java.class.path"),
                "-d",classes.toString(),src.toString())==0,"fixture compiler");
        var manifest=new Manifest();var attrs=manifest.getMainAttributes();attrs.put(Attributes.Name.MANIFEST_VERSION,"1.0");
        attrs.putValue("Calcite-Plugin-Id","placed-probe");attrs.putValue("Calcite-Plugin-Version","1.0.0");
        attrs.putValue("Calcite-Java-SPI","1");attrs.putValue("Calcite-Capabilities","events");attrs.putValue("Calcite-Requires","");
        var jar=temp.resolve("placed-probe.jar");
        try(var out=new JarOutputStream(Files.newOutputStream(jar),manifest)){
            out.putNextEntry(new JarEntry("fixture/PlacedFixture.class"));Files.copy(classes.resolve("fixture/PlacedFixture.class"),out);out.closeEntry();
            out.putNextEntry(new JarEntry("META-INF/services/calcite.plugin.CalcitePlugin"));out.write("fixture.PlacedFixture\n".getBytes(StandardCharsets.UTF_8));out.closeEntry();
        }
        return jar;
    }
    private record Native(String label,String row,int state){}
    private static List<Native> fixture()throws Exception{
        var out=new ArrayList<Native>();int rejected=0;
        try(var input=Objects.requireNonNull(StockBlockPlacedNoticeTcpTest.class.getResourceAsStream("stock-block-placed-native.tsv"))){
            for(String line:new String(input.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                var f=line.split("\t");if(f[1].equals("-")){rejected++;continue;}
                out.add(new Native(f[0],String.join(" ",Arrays.copyOfRange(f,1,f.length)),Integer.parseInt(f[3])));
            }
        }
        eq(4,rejected);eq(4,out.size());return out;
    }
    private static List<String> rows(Queue<String> log){
        return log.stream().filter(s->s.startsWith("plugin placed-probe: placed ")).map(s->s.substring(s.indexOf("placed ")+7)).toList();
    }
    private static void receipts(List<Native> fixture,Queue<String> log,int count){
        var expected=new ArrayList<String>();
        for(var row:fixture.subList(0,count))for(String priority:List.of("normal","observe"))
            expected.add(priority+" "+A.id()+" "+DIM+" "+row.row());
        var seen=rows(log);eq(expected.size(),seen.size());long tick=0;
        for(int i=0;i<seen.size();i++){
            var row=seen.get(i);int end=row.lastIndexOf(' ');long current=Long.parseLong(row.substring(end+1));
            check(current>=tick&&current>0,"native nondecreasing owner ticks");
            if((i&1)!=0)eq(tick,current);tick=current;eq(expected.get(i),row.substring(0,end));
        }
    }
    private static void prepare(Path root)throws Exception{
        var states=REG.blockStates();
        var dir=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
        var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)floor.set(x,15,z,state("stone"));
        var lower=ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,floor);
        var other=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
        other.set(SOURCE.x()&15,SOURCE.y()&15,SOURCE.z()&15,state("redstone_block"));
        var upper=ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,other);
        for(int x=-5;x<=5;x++)for(int z=-4;z<=4;z++){
            var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,-4).withSection(lower);
            if(x==SOURCE.x()>>4&&z==SOURCE.z()>>4)doc=doc.withSection(upper);
            var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
            try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){
                doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,1);
            }
        }
    }
    private static int cold(Path root,BlockPos pos)throws Exception{
        var dir=root.resolve("dimensions/minecraft/overworld/region");
        var chunk=new ChunkPos(pos.x()>>4,pos.z()>>4);
        try(var file=AnvilRegionFile.open(dir,chunk.regionX(),chunk.regionZ(),false)){
            return ChunkNbtDocument.readFrom(file,chunk).orElseThrow().section(pos.y()>>4)
                    .flatMap(s->s.palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()))
                    .map(p->p.get(pos.x()&15,pos.y()&15,pos.z()&15)).orElse(0);
        }
    }
    private static final class Peer {
        final SavedWorldTcpAdmissionTest.Client client;final AtomicInteger ack=new AtomicInteger(-1);
        Peer(SavedWorldTcpAdmissionTest.Client c){client=c;}
        void packet(byte[] body)throws Exception{
            switch(name(body)){
                case "block_changed_ack"->ack.set(((PlayBlockActionPackets.Ack)PlayBlockActionPackets.readResponse(body)).sequence());
                case "chunk_batch_finished"->client.send(PlayWorldPackets.writeBatchAcknowledged(30));
                default->{}
            }
        }
        void place(BlockPos at,int hand,int seq)throws Exception{
            var p=at.offset(0,-1,0);
            client.send(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(hand,p.pack(),1,.5f,1,.5f,false,false,seq)));
        }
    }
    private static Peer join(Socket socket,InetSocketAddress address,LoginPackets.Profile p)throws Exception{
        socket.connect(address);socket.setSoTimeout(20000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(p,address.getPort(),p.id(),SERVER,false);
        check(Arrays.equals(ConfigurationPackets.finish(),c.read()),"configuration finish");c.send(ConfigurationPackets.acceptedFinish());
        var peer=new Peer(c);
        for(int i=0;i<1024;i++){
            var packet=c.read();
            if(name(packet).equals("player_position")){
                SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(packet));c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
            }
            peer.packet(packet);
            if(name(packet).equals("chunk_batch_finished"))return peer;
        }
        throw new AssertionError("missing initial chunk batch");
    }
    private static Thread drain(Socket socket,Peer peer){
        return Thread.startVirtualThread(()->{
            try{while(!socket.isClosed()){var p=peer.client.next();if(p==null||name(p).equals("disconnect"))return;peer.packet(p);}}
            catch(Exception closed){/* actual cohort result checked below */}
        });
    }
    private static void await(java.util.function.BooleanSupplier done,Future<?> drive)throws Exception{
        long limit=System.nanoTime()+Duration.ofSeconds(30).toNanos();
        while(!done.getAsBoolean()&&System.nanoTime()<limit){if(drive.isDone()){drive.get();throw new AssertionError("cohort ended before placement");}Thread.sleep(5);}
        check(done.getAsBoolean(),"timed out waiting for placement");
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(config==null){StandaloneSkip.missing("stock play assets");return;}
        var nativeRows=fixture();var assets=Path.of(config);var temp=Files.createTempDirectory("stock-block-placed");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);prepare(root);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            for(var p:List.of(A,B)){
                var inv=new PlayerInventory<Stack>();
                if(p.equals(A)){inv.setMenuSlot(36,stack("granite",4));inv.setMenuSlot(37,stack("redstone",2));inv.setMenuSlot(45,stack("stone",2));}
                else inv.setMenuSlot(36,stack("oak_planks",1));
                saves.save(p.id(),PlayerSaveFiles.withPose(StockPlayerSlots.write(new CompoundTag(Map.of("Health",new FloatTag(20),
                    "playerGameType",new IntTag(0))),inv,0),DIM,new SavedPlayerPosition.Position(p.equals(A)?24.5:-24.5,64,.5),
                    new SavedPlayerPosition.Rotation(0,0)));
            }
            var rate=new TickRate();var book=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
            var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),
                    new PlayRecipePackets.BookSettings(book,book,book,book),new PlayRecipePackets.BookAdd(empty,true));
            var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
            var policy=new PreparedCohortService.Policy("block-placed",SERVER,32,true,rate,()->17L,2,2000,Duration.ofSeconds(8));
            var stop=new AtomicBoolean();var ready=new AtomicBoolean();var log=new ConcurrentLinkedQueue<String>();
            var actions=new PreparedCohortService.AfterTick(){
                public void worldOpened(PreparedCohortService.TicketedWorld world)throws IOException{
                    world.bindFunctionRunner(ignored->{});world.setGameRule("spawn_mobs",0);world.setGameRule("random_tick_speed",0);
                }
                public boolean continuePlaying(long tick,List<PreparedCohortService.Player> p){
                    if(p.size()==2&&p.stream().allMatch(x->x.motion().loaded()))ready.set(true);
                    return !stop.get();
                }
            };
            var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
            var status=new WireServer.Status(2,0,"committed stock block placement",List.of(),Optional.empty(),true,"");
            var authority=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();
            var chat=new PreparedCohortService.ChatPolicy(List.of(authority),100,100);
            try(var host=new PluginHost(root.resolve("plugin-data"),Set.of("placed-probe"),log::add,Duration.ofSeconds(30),2,Duration.ofMinutes(1));
                var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);
                var service=Executors.newSingleThreadExecutor()){
                host.loadTrusted(plugin(temp));var callbacks=new PluginCohortCallbacks(host,actions);var address=listener.boundAddress();
                var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                        (n,d,ip)->List.of(A,B).stream().filter(p->p.name().equals(n)).findFirst(),policy,
                        (ack,placed)->new PreparedJoinPresentation.OwnerView(status,0,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                        callbacks,factory,pub,chat));
                try(var as=new Socket();var bs=new Socket()){
                    var a=join(as,address,A);var ar=drain(as,a);var b=join(bs,address,B);var br=drain(bs,b);
                    await(ready::get,drive);receipts(nativeRows,log,0);
                    a.place(CANCEL,0,1);await(()->a.ack.get()>=1,drive);receipts(nativeRows,log,0);
                    a.place(REPLACE,0,2);await(()->a.ack.get()>=2,drive);receipts(nativeRows,log,1);
                    a.place(FALLBACK,0,3);await(()->a.ack.get()>=3,drive);receipts(nativeRows,log,2);
                    a.place(NORMAL,0,4);await(()->a.ack.get()>=4,drive);receipts(nativeRows,log,3);
                    a.place(REPLACE,0,5);await(()->a.ack.get()>=5,drive);receipts(nativeRows,log,3); // occupied
                    a.place(CANCEL,1,6);await(()->a.ack.get()>=6,drive);receipts(nativeRows,log,3); // unsupported offhand
                    a.place(new BlockPos(40,64,0),0,7);await(()->a.ack.get()>=7,drive);receipts(nativeRows,log,3); // out of reach
                    a.client.send(PlayHeldInputPackets.write(new PlayHeldInputPackets.Carried((short)1)));
                    a.place(WIRE,0,8);await(()->a.ack.get()>=8,drive);receipts(nativeRows,log,4);
                    stop.set(true);ar.join(1000);br.join(1000);
                }catch(Throwable f){System.err.println(log);f.printStackTrace();throw f;}
                finally{stop.set(true);var result=drive.get(30,TimeUnit.SECONDS);
                    check(result.exits().size()==2&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"unhealthy cohort "+result.exits());}
                receipts(nativeRows,log,4);check(host.listens("block_placed"),"observer retired");
            }
            eq(state("air"),cold(root,CANCEL));eq(nativeRows.get(0).state(),cold(root,REPLACE));
            eq(nativeRows.get(1).state(),cold(root,FALLBACK));eq(nativeRows.get(2).state(),cold(root,NORMAL));eq(nativeRows.get(3).state(),cold(root,WIRE));
            eq(state("redstone_block"),cold(root,SOURCE));eq(state("air"),cold(root,new BlockPos(40,64,0)));
            var a=StockPlayerSlots.restore(saves.load(A.id()).orElseThrow().data());var b=StockPlayerSlots.restore(saves.load(B.id()).orElseThrow().data());
            eq(stack("granite",1),a.menuSlot(36));eq(stack("redstone",1),a.menuSlot(37));eq(stack("stone",2),a.menuSlot(45));eq(stack("oak_planks",1),b.menuSlot(36));
            System.out.println("4 actual native final placements, 8 ordered read-only trusted observations, native substitution/fallback + powered wire state; veto/occupied/offhand/reach refusals, 7 cold terrain cells and 2 cold player saves");
        }finally{try(var files=Files.walk(temp)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
    }
}
