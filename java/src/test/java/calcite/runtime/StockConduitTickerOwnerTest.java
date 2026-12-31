package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks;
import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlaySoundPackets;
import calcite.wire.ScalarItemStacks;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Native independent nonhunting conduit lifecycle over actual held FULL water/frame cells. */
public final class StockConduitTickerOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final String DIM="minecraft:overworld";
    private static final BlockPos[] POS={new BlockPos(8,20,8),new BlockPos(24,20,8),new BlockPos(-16,20,-1),new BlockPos(8,20,-24),new BlockPos(-16,20,24)};
    private static final BlockPos BAD=new BlockPos(8,20,24);
    private static final String[] MATERIALS={"prismarine","prismarine_bricks","sea_lantern","dark_prismarine"};
    private static final long[] TIMES={1,39,40,41,79,80,81,119,120,121,159,160,161,199,200,201,239,240,241,279,280,281},COLD={282,319,320,321,359,360,361};
    private static final Map<BlockPos,Integer> CELLS=new HashMap<>();
    private static final Map<ChunkPos,List<CompoundTag>> ROWS=new HashMap<>();
    private static final Map<String,String[]> REFERENCE=new LinkedHashMap<>();
    private static String[] FACTS;
    private static int state(String s){return R.blockStates().decode(new StringTag("minecraft:"+s));}
    private static int prop(String name,String key,String value){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(Map.of(key,new StringTag(value))))));}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean b,String what){if(!b)throw new AssertionError(what);}
    private static String sha(byte[] b)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
    private static ChunkPos col(BlockPos p){return new ChunkPos(p.x()>>4,p.z()>>4);}
    private static void put(BlockPos p,String name){CELLS.put(p,state(name));}
    private static CompoundTag row(BlockPos p,boolean target){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:conduit"));
        f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));
        f.put("keepPacked",new ByteTag((byte)0));
        if(target)f.put("Target",new IntArrayTag(new int[]{0,0,0,99}));
        return new CompoundTag(f);
    }
    private static List<BlockPos> offsets(){
        var out=new ArrayList<BlockPos>();
        for(int x=-2;x<=2;x++)for(int y=-2;y<=2;y++)for(int z=-2;z<=2;z++){
            int ax=Math.abs(x),ay=Math.abs(y),az=Math.abs(z);
            if((ax>1||ay>1||az>1)&&((x==0&&(ay==2||az==2))||(y==0&&(ax==2||az==2))||(z==0&&(ax==2||ay==2))))out.add(new BlockPos(x,y,z));
        }
        eq(out.size(),42);return out;
    }
    private static final List<BlockPos> FRAME=offsets();
    private static void initialFrame(BlockPos p,int count){
        for(int i=0;i<42;i++){var a=FRAME.get(i);boolean inside=p.x()==24?i<15||count>=16&&i==17:i<count;
            put(p.offset(a.x(),a.y(),a.z()),inside?MATERIALS[i%4]:"air");}
    }
    private static void plans(){
        int[] counts={16,15,41,42,20};
        for(int id=0;id<POS.length;id++){
            var p=POS[id];
            for(int ox=-1;ox<=1;ox++)for(int oy=-1;oy<=1;oy++)for(int oz=-1;oz<=1;oz++)put(p.offset(ox,oy,oz),"water");
            CELLS.put(p,prop("conduit","waterlogged","true"));
            if(id==0){CELLS.put(p.offset(1,0,0),prop("water","level","5"));CELLS.put(p.offset(0,0,1),prop("oak_fence","waterlogged","true"));}
            initialFrame(p,counts[id]);
            if(id==4)put(p.offset(1,1,1),"stone");
            ROWS.computeIfAbsent(col(p),ignored->new ArrayList<>()).add(row(p,false));
        }
        CELLS.put(BAD,prop("conduit","waterlogged","true"));ROWS.computeIfAbsent(col(BAD),ignored->new ArrayList<>()).add(row(BAD,true));
    }
    private static void verifyFacts(StockFluidFacts f)throws Exception{
        check(f.stockConduitFactsReady(),"verified authored conduit water/frame tags");var n=R.blockStates().size();
        byte[] raw=new byte[n*2];for(int s=0;s<n;s++){raw[s*2]=(byte)(f.stockConduitWater(s)?1:0);raw[s*2+1]=(byte)(f.stockConduitFrame(s)?1:0);}
        eq(raw.length,Integer.parseInt(FACTS[1]));
        var nativeRaw=HexFormat.of().parseHex(FACTS[3]);for(int i=0;i<raw.length;i++)if(raw[i]!=nativeRaw[i])throw new AssertionError("native conduit fact "+i/2+" "+R.commandText(i/2)+" field "+i%2);
        eq(sha(raw),FACTS[2]);
    }
    private static ChunkNbtDocument body(ChunkPos c,SavedChunkFeed.Dimension bounds){
        var doc=ChunkNbtDocument.createFull(c,bounds.minY()>>4);
        var palettes=new TreeMap<Integer,RuntimePalette>();
        for(var cell:CELLS.entrySet())if(col(cell.getKey()).equals(c)){
            var p=cell.getKey();var palette=palettes.computeIfAbsent(p.y()>>4,ignored->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0));
            palette.set(p.x()&15,p.y()&15,p.z()&15,cell.getValue());
        }
        for(var r:palettes.entrySet())doc=doc.withSection(ChunkSectionNbt.create(r.getKey()).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),r.getValue()));
        var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
        if(ROWS.containsKey(c))tags.put("block_entities",new ListTag(10,new ArrayList<Tag>(ROWS.get(c))));
        return doc.withTag(new CompoundTag(tags));
    }
    private static void writeIfAbsent(Path dir,ChunkPos c,SavedChunkFeed.Dimension bounds,boolean initial)throws IOException{
        try(var region=AnvilRegionFile.open(dir,c.regionX(),c.regionZ(),true)){
            if(initial||region.read(c).isEmpty())body(c,bounds).writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    private static CompoundTag physical(Path dir,BlockPos p)throws IOException{
        var c=col(p);try(var region=AnvilRegionFile.openReadOnly(dir,c.regionX(),c.regionZ())){
            var doc=ChunkNbtDocument.readFrom(region,c).orElseThrow();
            for(Tag v:((ListTag)doc.tag().children().get("block_entities")).elements()){
                var row=(CompoundTag)v;var f=row.children();
                if(new IntTag(p.x()).equals(f.get("x"))&&new IntTag(p.y()).equals(f.get("y"))&&new IntTag(p.z()).equals(f.get("z")))return row;
            }
        }
        throw new AssertionError("missing held conduit "+p);
    }
    private static void changeFrame(LivePlayWorld world,boolean placed)throws Exception{
        int i=17;var d=FRAME.get(i);var p=POS[1].offset(d.x(),d.y(),d.z());
        check(world.replace(p,state(placed?MATERIALS[i%4]:"air"),2).isPresent(),"physical 15<->16 frame transition");
    }
    private static byte[] raw(Path dir,ChunkPos c)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(dir,c.regionX(),c.regionZ())){return region.read(c).orElseThrow();}
    }
    private static void verifyTurn(LiveStockConduits owner,LivePlayWorld world,Path dir,int pass,long time,int id,long rng,
            List<LiveBlockPublications.Packet> expectedSounds)throws Exception{
        var p=POS[id];var ref=REFERENCE.get((pass==0?"turn":"cold")+"/"+time+"/"+id);
        if(id==3){
            ref=REFERENCE.get((pass==0?"fence":"cold_fence")+"/"+time+"/"+id);
            eq(owner.frameCount(p),42);eq(owner.cursor(p),null);eq(rng,Long.parseLong(ref[4]));
        }else{
            eq(owner.frameCount(p),Integer.parseInt(ref[3]));
            eq(owner.cursor(p),new LiveStockConduits.Cursor(Boolean.parseBoolean(ref[4]),Long.parseLong(ref[5])));
            eq(rng,Long.parseLong(ref[6]));
            for(String event:ref[7].split(","))if(event.startsWith("S:")){
                var e=event.split(":");int sound=ScalarItemStacks.builtin().stockSoundId("minecraft:"+e[1]);
                var expected=new PlaySoundPackets.At(new PlaySoundPackets.Registered(sound),PlaySoundPackets.Source.values()[Integer.parseInt(e[3])],
                        PlaySoundPackets.Position.fromBlocks(p.x()+.5,p.y()+.5,p.z()+.5),1,1,Long.parseLong(e[2]));
                expectedSounds.add(new LiveBlockPublications.Packet(DIM,col(p),false,expected.encode(),new Vec3(p.x()+.5,p.y()+.5,p.z()+.5),16));
            }
        }
        eq(world.blockEntity(p).orElseThrow(),row(p,false));eq(physical(dir,p),row(p,false));
    }
    private static void run(StockFluidFacts facts)throws Exception{
        plans();var temp=Files.createTempDirectory("stock-conduit-ticker");var root=Files.createDirectory(temp.resolve("world"));SavedWorldStartTest.setUp(root);
        var dir=root.resolve("dimensions/minecraft/overworld/region");var age=new AtomicLong();var pubs=new LiveBlockPublications();var levelRandom=new StockLevelRandom(9123);
        try{
            for(int pass=0;pass<2;pass++)try(var owner=SavedWorldStart.open(root)){
                var bounds=owner.realms().stream().filter(r->r.name().equals(DIM)).findFirst().orElseThrow().bounds();
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];var stations=new LiveStockStations[1];var conduits=new LiveStockConduits[1];
                var rng=new long[POS.length];
                try(var level=new TicketedStockLevel(2,1,storage,p->{throw new AssertionError("unexpected generation "+p);},new Immediate(),bounds.hasSky(),TICKS,age::get,bounds);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                        public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected scheduled fluid mutation");}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{
                            for(int id=0;id<POS.length;id++){var p=POS[id];check(cols.contains(p.chunk()),"actual prepared conduit ticker "+p);
                                stations[0].tick(Set.of(p.chunk()),null,null,null,null,null,null,null,null,conduits[0]);
                                rng[id]=levelRandom.snapshot().seed();}
                            if(cols.contains(BAD.chunk()))stations[0].tick(Set.of(BAD.chunk()),null,null,null,null,null,null,null,null,conduits[0]);
                        }
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                    },age::get)){
                    var tickets=new ArrayList<TicketSavedData.Restored>();for(var p:POS)tickets.add(new TicketSavedData.Restored(col(p),new Ticket(Type.FORCED,31)));
                    tickets.add(new TicketSavedData.Restored(col(BAD),new Ticket(Type.FORCED,31)));level.restoreTickets(tickets);
                    for(var p:level.fullDemand())writeIfAbsent(dir,p,bounds,pass==0);
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,bounds.hasSky(),edit->{if(edit.block()!=null)pubs.sink(DIM).accept(edit);bref[0].changed(edit,wref[0].updateFlags());conduits[0].changed(edit,wref[0].previousState());});wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("unexpected drop");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("unexpected fluid event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("unexpected fluid sound");}
                        public void blockChanged(BlockPos p){}
                    },levelRandom,1,2,false,true,true);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    stations[0]=new LiveStockStations(world,level,blocks,null);
                    conduits[0]=new LiveStockConduits(world,level,facts,levelRandom,pubs,DIM);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    for(var p:POS)eq(conduits[0].cursor(p),null);
                    var held=new LinkedHashSet<ChunkPos>();for(var p:CELLS.keySet())held.add(col(p));
                    for(long time:pass==0?TIMES:COLD){
                        age.set(time);
                        if(time==41||time==161)changeFrame(world,true);
                        if(time==121)changeFrame(world,false);
                        pubs.drain();
                        var before=new LinkedHashMap<ChunkPos,byte[]>();for(var c:held)before.put(c,raw(dir,c));
                        sim.tickAt(true,time,0);
                        var expected=new ArrayList<LiveBlockPublications.Packet>();
                        for(int id=0;id<POS.length;id++)verifyTurn(conduits[0],world,dir,pass,time,id,rng[id],expected);
                        var actual=pubs.drain();eq(actual.size(),expected.size());
                        for(int n=0;n<actual.size();n++)check(actual.get(n).effect()!=null&&Arrays.equals(actual.get(n).body(),expected.get(n).body()),"exact native conduit sound "+time+"/"+n);
                        eq(conduits[0].cursor(BAD),null);eq(world.blockEntity(BAD).orElseThrow(),row(BAD,true));eq(physical(dir,BAD),row(BAD,true));
                        for(var r:before.entrySet())check(Arrays.equals(r.getValue(),raw(dir,r.getKey())),"conduit performs no Anvil/terrain write "+r.getKey()+" "+time);
                    }
                    if(pass==1){
                        // A running 41-cell nonhunting holder becomes a
                        // full frame on the next scan. Do not draw the
                        // unowned hunt RNG or quietly continue afterward.
                        var d=FRAME.get(41);var fullCell=POS[2].offset(d.x(),d.y(),d.z());
                        check(world.replace(fullCell,state(MATERIALS[41%4]),2).isPresent(),"physical full hunting frame");
                        pubs.drain();eq(conduits[0].frameCount(POS[2]),42);var beforeHunt=levelRandom.snapshot();
                        age.set(400);sim.tickAt(false,400,0);
                        stations[0].tick(Set.of(POS[2].chunk()),null,null,null,null,null,null,null,null,conduits[0]);
                        eq(conduits[0].cursor(POS[2]),null);eq(levelRandom.snapshot(),beforeHunt);eq(pubs.drain(),List.of());
                        check(world.replace(fullCell,state("air"),2).isPresent(),"physical return to 41 cells");
                        pubs.drain();eq(conduits[0].frameCount(POS[2]),41);
                        age.set(401);sim.tickAt(false,401,0);
                        stations[0].tick(Set.of(POS[2].chunk()),null,null,null,null,null,null,null,null,conduits[0]);
                        eq(conduits[0].cursor(POS[2]),null);eq(levelRandom.snapshot(),beforeHunt);eq(pubs.drain(),List.of());
                        // Registered spectator still means the level roster
                        // is not absent. No effects/target lookup or draw.
                        var p=new Vec3(24,21,8);var zero=new Vec3(0,0,0);
                        var profile=new AuthoritativeMovement.Profile(AuthoritativeMovement.Mode.SPECTATOR,AuthoritativeMovement.Abilities.SURVIVAL,AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER);
                        level.enter(7,new AuthoritativeMovement.Snapshot(new AuthoritativeMovement.Physics(p,zero,false,false,false,false,null,false),new AuthoritativeMovement.Angles(0,0),profile,p,p,zero,0,0,0,false,0,true,false));
                        var saved=levelRandom.snapshot();
                        age.set(480);sim.tickAt(true,480,0);eq(pubs.drain(),List.of());eq(conduits[0].cursor(POS[0]),null);eq(levelRandom.snapshot(),saved);
                        level.leave(7);age.set(560);sim.tickAt(true,560,0);eq(pubs.drain(),List.of());eq(conduits[0].cursor(POS[0]),null);eq(levelRandom.snapshot(),saved);
                    }
                }
            }
            for(var p:POS)eq(physical(dir,p),row(p,false));eq(physical(dir,BAD),row(BAD,true));
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        Path source=Path.of(args.length>0?args[0]:"java/src/test/resources/calcite/runtime/stock-conduit-ticker-native.tsv.gz");
        try(var input=Files.newInputStream(source);var reader=new BufferedReader(new InputStreamReader(
                source.toString().endsWith(".gz")?new java.util.zip.GZIPInputStream(input):input,java.nio.charset.StandardCharsets.UTF_8))){
            for(String line;(line=reader.readLine())!=null;){var ref=line.split("[|]",-1);if(ref[0].equals("facts"))FACTS=ref;else REFERENCE.put(ref[0]+"/"+ref[1]+"/"+ref[2],ref);}
        }
        eq(REFERENCE.size(),145);var facts=StockFluidFacts.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS"))).resolve("features.gz"));
        verifyFacts(facts);run(facts);System.out.println("37,840 native water/frame predicates exact; 116 nonhunting conduit source turns, 29 full-frame refusals, actual waterlogged/flowing and signed seam, exact level RNG and ambient/activation/deactivation sound packets, cold physical unchanged; saved Target/live roster refused");
    }
    private static final class Immediate extends AbstractExecutorService{
        boolean stopped;
        public void execute(Runnable r){r.run();}public void shutdown(){stopped=true;}public List<Runnable> shutdownNow(){stopped=true;return List.of();}
        public boolean isShutdown(){return stopped;}public boolean isTerminated(){return stopped;}
        public boolean awaitTermination(long t,TimeUnit u){return stopped;}
    }
}
