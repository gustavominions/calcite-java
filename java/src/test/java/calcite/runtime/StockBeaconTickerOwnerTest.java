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

/** Exact native D520 source cuts over actual ordinary saved FULL terrain. */
public final class StockBeaconTickerOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final String DIM="minecraft:overworld";
    private static final BlockPos[] POS={new BlockPos(8,-48,8),new BlockPos(24,-48,8),new BlockPos(-16,-48,-1),new BlockPos(8,-48,-24),new BlockPos(-16,-48,24)};
    private static final BlockPos BAD=new BlockPos(8,-48,24);
    private static final String[] BASE={"iron_block","gold_block","diamond_block","emerald_block","netherite_block"};
    private static final long[] TIMES={1,2,3,4,79,80,81,82,159,160,161,162,239,240,241,242,319,320},COLD={321,322,323,400};
    private static final Map<BlockPos,Integer> CELLS=new HashMap<>();
    private static final Map<ChunkPos,List<CompoundTag>> ROWS=new HashMap<>();
    private static final Map<String,String[]> REFERENCE=new LinkedHashMap<>();
    private static String[] FACTS;
    private static int state(String s){return R.blockStates().decode(new StringTag("minecraft:"+s));}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean b,String what){if(!b)throw new AssertionError(what);}
    private static String sha(byte[] b)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
    private static ChunkPos col(BlockPos p){return new ChunkPos(p.x()>>4,p.z()>>4);}
    private static void put(BlockPos p,String name){CELLS.put(p,state(name));}
    private static CompoundTag row(BlockPos p,boolean malformed){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:beacon"));
        f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));
        f.put("keepPacked",new ByteTag((byte)0));f.put("Levels",new IntTag(0));
        f.put("primary_effect",new StringTag("minecraft:speed"));f.put("secondary_effect",new StringTag("minecraft:regeneration"));
        if(malformed)f.put("fixture:unowned",new IntTag(99));
        return new CompoundTag(f);
    }
    private static void plans(){
        int[] depths={4,1,2,0,3};
        for(int id=0;id<POS.length;id++){
            var p=POS[id];put(p,"beacon");
            for(int d=1;d<=depths[id];d++)for(int x=-d;x<=d;x++)for(int z=-d;z<=d;z++)
                put(p.offset(x,-d,z),BASE[(id+d+x+z+20)%5]);
            if(id==0){put(p.offset(0,12,0),"red_stained_glass");put(p.offset(0,18,0),"bedrock");put(p.offset(0,24,0),"blue_stained_glass_pane");}
            if(id==2)put(p.offset(0,2,0),"stone");
            ROWS.computeIfAbsent(col(p),ignored->new ArrayList<>()).add(row(p,false));
        }
        put(BAD,"beacon");ROWS.computeIfAbsent(col(BAD),ignored->new ArrayList<>()).add(row(BAD,true));
    }
    private static void verifyFacts(StockFluidFacts f)throws Exception{
        check(f.stockBeaconFactsReady(),"verified authored #beacon_base_blocks");var light=LightStates.vanilla26_4_1();
        byte[] raw=new byte[light.stateCount()*3];for(int s=0;s<light.stateCount();s++){
            raw[s*3]=(byte)(f.stockBeaconBase(s)?1:0);raw[s*3+1]=(byte)(f.stockBeaconBeam(s)?1:0);raw[s*3+2]=(byte)light.dampening(s);}
        eq(raw.length,Integer.parseInt(FACTS[1]));
        var nativeRaw=HexFormat.of().parseHex(FACTS[3]);
        for(int i=0;i<raw.length;i++)if(raw[i]!=nativeRaw[i])throw new AssertionError("native beacon fact state "+i/3+" "+R.commandText(i/3)+" field "+i%3+" java "+raw[i]+" native "+nativeRaw[i]);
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
        throw new AssertionError("missing held beacon "+p);
    }
    private static int levels(CompoundTag b){return ((IntTag)b.children().get("Levels")).value();}
    private static void verifyTurn(LiveStockBeacons owner,LivePlayWorld world,Path dir,LiveBlockPublications pubs,
            int pass,long time,int id,List<LiveBlockPublications.Packet> expectedSounds)throws Exception{
        var p=POS[id];var ref=REFERENCE.get((pass==0?"turn/":"cold/")+time+"/"+id);
        var want=new LiveStockBeacons.Cursor(Integer.parseInt(ref[3]),Boolean.parseBoolean(ref[4]),Boolean.parseBoolean(ref[5]),Integer.parseInt(ref[6]));
        eq(owner.cursor(p),want);
        var actual=world.blockEntity(p).orElseThrow();eq(levels(actual),Integer.parseInt(ref[7]));
        eq(actual.children().keySet(),row(p,false).children().keySet());
        eq(actual.children().get("primary_effect"),new StringTag("minecraft:speed"));eq(actual.children().get("secondary_effect"),new StringTag("minecraft:regeneration"));
        // On cold admission the existing stock load projection resets
        // Levels in memory; old bytes may survive until its owner next saves.
        if(pass==0||time==400)eq(levels(physical(dir,p)),Integer.parseInt(ref[7]));
        for(String event:ref[8].split(","))if(event.startsWith("S:")){
            var e=event.split(":");int sound=ScalarItemStacks.builtin().stockSoundId("minecraft:"+e[1]);
            var expected=new PlaySoundPackets.At(new PlaySoundPackets.Registered(sound),PlaySoundPackets.Source.values()[Integer.parseInt(e[3])],
                    PlaySoundPackets.Position.fromBlocks(p.x()+.5,p.y()+.5,p.z()+.5),1,1,Long.parseLong(e[2]));
            expectedSounds.add(new LiveBlockPublications.Packet(DIM,col(p),false,expected.encode(),new Vec3(p.x()+.5,p.y()+.5,p.z()+.5),16));
        }
    }
    private static void run(StockFluidFacts facts)throws Exception{
        plans();var temp=Files.createTempDirectory("stock-beacon-ticker");var root=Files.createDirectory(temp.resolve("world"));SavedWorldStartTest.setUp(root);
        var dir=root.resolve("dimensions/minecraft/overworld/region");var age=new AtomicLong();var pubs=new LiveBlockPublications();
        try{
            for(int pass=0;pass<2;pass++)try(var owner=SavedWorldStart.open(root)){
                var bounds=owner.realms().stream().filter(r->r.name().equals(DIM)).findFirst().orElseThrow().bounds();
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];var stations=new LiveStockStations[1];var beacons=new LiveStockBeacons[1];
                try(var level=new TicketedStockLevel(2,1,storage,p->{throw new AssertionError("unexpected generation "+p);},new Immediate(),bounds.hasSky(),TICKS,age::get,bounds);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                        public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected fluid");}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{
                            // Exercise the real station scan, in the same ordered local
                            // source sequence as the native fixture.
                            for(var p:POS){check(cols.contains(p.chunk()),"actual prepared block ticker "+p);stations[0].tick(Set.of(p.chunk()),null,null,null,null,null,null,null,beacons[0]);}
                            if(cols.contains(BAD.chunk()))stations[0].tick(Set.of(BAD.chunk()),null,null,null,null,null,null,null,beacons[0]);
                        }
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                    },age::get)){
                    var tickets=new ArrayList<TicketSavedData.Restored>();for(var p:POS)tickets.add(new TicketSavedData.Restored(col(p),new Ticket(Type.FORCED,31)));
                    tickets.add(new TicketSavedData.Restored(col(BAD),new Ticket(Type.FORCED,31)));level.restoreTickets(tickets);
                    for(var p:level.fullDemand())writeIfAbsent(dir,p,bounds,pass==0);
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,bounds.hasSky(),edit->{if(edit.block()!=null)pubs.sink(DIM).accept(edit);bref[0].changed(edit,wref[0].updateFlags());beacons[0].changed(edit,wref[0].previousState());});wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),facts,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("unexpected drop");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("unexpected event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("unexpected sound");}
                        public void blockChanged(BlockPos p){}
                    },new StockLevelRandom(42),1,2,false,true,true);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    stations[0]=new LiveStockStations(world,level,blocks,null);
                    beacons[0]=new LiveStockBeacons(world,level,facts,pubs,DIM);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==1)for(var p:POS)eq(levels(world.blockEntity(p).orElseThrow()),0);
                    for(long time:pass==0?TIMES:COLD){
                        age.set(time);
                        if(time==81)check(world.replace(POS[1].offset(0,2,0),state("stone"),2).isPresent(),"physical blocked beam");
                        if(time==161){
                            check(world.replace(POS[1].offset(0,2,0),state("air"),2).isPresent(),"physical cleared beam");
                            check(world.replace(POS[0].offset(0,-1,0),state("stone"),2).isPresent(),"physical removed base");
                            check(world.replace(POS[2].offset(0,2,0),state("air"),2).isPresent(),"physical cleared signed seam beam");
                        }
                        if(time==242)check(world.replace(POS[1].offset(0,-1,0),state("stone"),2).isPresent(),"physical deactivation base");
                        pubs.drain();
                        sim.tickAt(true,time,0);
                        var expected=new ArrayList<LiveBlockPublications.Packet>();
                        for(int id=0;id<POS.length;id++)verifyTurn(beacons[0],world,dir,pubs,pass,time,id,expected);
                        var actual=pubs.drain();eq(actual.size(),expected.size());
                        for(int n=0;n<actual.size();n++){
                            check(actual.get(n).effect()!=null&&Arrays.equals(actual.get(n).body(),expected.get(n).body()),"native registered beacon sound "+time+"/"+n);
                        }
                        eq(beacons[0].cursor(BAD),null);eq(world.blockEntity(BAD).orElseThrow(),row(BAD,true));eq(physical(dir,BAD),row(BAD,true));
                    }
                    if(pass==1){
                        // A registered spectator is still a live roster. Admission
                        // is deliberately refused, with no effects/advancement, even
                        // when it would not add a chunk distance source.
                        var p=new Vec3(24,-47,8);var zero=new Vec3(0,0,0);
                        var profile=new AuthoritativeMovement.Profile(AuthoritativeMovement.Mode.SPECTATOR,AuthoritativeMovement.Abilities.SURVIVAL,
                                AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER);
                        level.enter(7,new AuthoritativeMovement.Snapshot(new AuthoritativeMovement.Physics(p,zero,false,false,false,false,null,false),
                                new AuthoritativeMovement.Angles(0,0),profile,p,p,zero,0,0,0,false,0,true,false));
                        var before=world.blockEntity(POS[2]).orElseThrow();
                        age.set(480);sim.tickAt(true,480,0);eq(pubs.drain(),List.of());eq(beacons[0].cursor(POS[2]),null);eq(world.blockEntity(POS[2]).orElseThrow(),before);
                        level.leave(7);age.set(560);sim.tickAt(true,560,0);eq(pubs.drain(),List.of());eq(beacons[0].cursor(POS[2]),null);eq(world.blockEntity(POS[2]).orElseThrow(),before);
                    }
                }
            }
            for(int id=0;id<POS.length;id++)eq(levels(physical(dir,POS[id])),Integer.parseInt(REFERENCE.get("cold/400/"+id)[7]));
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    public static void main(String[] args)throws Exception{
        Path source=Path.of(args.length>0?args[0]:"java/src/test/resources/calcite/runtime/stock-beacon-ticker-native.tsv.gz");
        try(var input=Files.newInputStream(source);var reader=new BufferedReader(new InputStreamReader(
                source.toString().endsWith(".gz")?new java.util.zip.GZIPInputStream(input):input,java.nio.charset.StandardCharsets.UTF_8))){
            for(String line;(line=reader.readLine())!=null;){
                var ref=line.split("[|]",-1);if(ref[0].equals("facts"))FACTS=ref;else REFERENCE.put(ref[0]+"/"+ref[1]+"/"+ref[2],ref);
            }
        }
        eq(REFERENCE.size(),110);var facts=StockFluidFacts.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS"))).resolve("features.gz"));
        verifyFacts(facts);run(facts);System.out.println("37,840 exact native tag/beam/dampening states; 110 native beacon cursor/level cuts, physical signed seam/mineral pyramid/opaque/glass/bedrock/activation and deactivation, cold stock loaded rows, exact registered native sound stream, unsupported row and live roster fenced");
    }
    private static final class Immediate extends AbstractExecutorService{
        boolean stopped;
        public void execute(Runnable r){r.run();}public void shutdown(){stopped=true;}public List<Runnable> shutdownNow(){stopped=true;return List.of();}
        public boolean isShutdown(){return stopped;}public boolean isTerminated(){return stopped;}
        public boolean awaitTermination(long t,TimeUnit u){return stopped;}
    }
}
