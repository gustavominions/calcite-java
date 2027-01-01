package calcite.runtime;

import calcite.game.AuthoritativeMovement.*;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.game.ScheduledBlockTicks;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.*;

public final class StockTickBitsRoomTest {
    static final ChunkProperties P=ChunkProperties.vanilla26_4_1();
    static final int PLANT=java.util.stream.IntStream.range(1,P.stateCount()).filter(i->P.ticking(i)&&!P.tickingFluid(i)).findFirst().orElseThrow();
    static final boolean EXACT=WorldChunk.stockTickBitsReferenceEnabled();
    static final ChunkPos FAR=new ChunkPos(80,80);
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static void row(StringBuilder out,List<WorldChunk> chunks,String name){
        int held=0,bytes=0;
        for(var chunk:chunks)if(chunk.holdsStockTickBits()){held++;bytes+=chunk.stockTickBitsBytes();}
        out.append(name).append('|').append(held).append('|').append(bytes).append('\n');
    }
    // The native witness calls actual Chunk.wants_tick_bits/tick_bits_now/
    // hold_tick_bits/rebit, with the scalar Level.give_live_bits budget rule.
    static void nativeChunkRows(){
        var chunks=new ArrayList<WorldChunk>();
        for(int i=0;i<70;i++){var c=new WorldChunk(-64,24,P);c.setBlock(0,-64,0,PLANT);chunks.add(c);}
        var out=new StringBuilder();
        for(int wave=0;wave<2;wave++){
            int left=64;for(var c:chunks)if(left>0&&c.wantsStockTickBits()){left--;c.giveStockTickBits();}
            row(out,chunks,wave==0?"first":"second");
        }
        var first=chunks.getFirst();first.setBlock(0,-48,0,PLANT);row(out,chunks,"new-section");
        first.setBlock(0,-48,0,1);row(out,chunks,"clear-section");
        first.releaseStockTickBits();row(out,chunks,"withdraw");
        first.giveStockTickBits();row(out,chunks,"regrant");
        eq(out.toString(),"first|64|32768\nsecond|70|35840\nnew-section|70|36352\nclear-section|70|36352\nwithdraw|69|35328\nregrant|70|35840\n");
    }
    static final class Disk implements TicketedStockChunks.Storage{
        final Path dir;Disk(Path dir){this.dir=dir;}
        ChunkNbtDocument read(ChunkPos at)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,at.regionX(),at.regionZ())){return ChunkNbtDocument.readFrom(f,at).orElseThrow();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var at=doc.position();try(var f=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        void seed(ChunkPos at)throws IOException{
            var doc=ChunkNbtDocument.createFull(at,-4);var fields=new LinkedHashMap<>(doc.tag().children());
            fields.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(fields));
            var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,P.stateCount(),PLANT);
            doc=doc.withSection(ChunkSectionNbt.create(-4).withPalette(RuntimePalette.Kind.BLOCK_STATES,VanillaWorldRegistries.v26_4_1().blockStates(),palette));
            write(doc);
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException{
            var doc=read(at);var chunk=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
            return Optional.of(new FreshStockLighting.Full(chunk.packet(),new SavedChunkTicks.Queues(List.of(),List.of()),doc));
        }
        public void save(ChunkPos at,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permitted)throws IOException{
            if(!permitted.get()||!Arrays.equals(before.bytes(),read(at).bytes()))throw new IOException("physical column changed");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos at,FreshStockLighting.Generated data,AtomicBoolean p){throw new AssertionError("unexpected generation");}
    }
    static Snapshot motion(ChunkPos p){
        var pos=new Vec3(p.x()*16+1,64,p.z()*16+1);var zero=new Vec3(0,0,0);
        var prof=new Profile(Mode.SURVIVAL,new Abilities(false,false,.05f),Posture.ON_FOOT,Body.PLAYER);
        return new Snapshot(new Physics(pos,zero,false,false,false,false,null,false),new Angles(0,0),prof,pos,pos,zero,0,0,0,false,0,true,false);
    }
    static void turn(TicketedStockSimulation sim,int tick)throws IOException{
        var t=sim.prepareBeforeTickets(true,tick);sim.drainScheduled(t);sim.advanceChunkPhase(t,0);sim.runNaturalSpawn(t,r->{});
        sim.runWeather(t);sim.runOwnerBodies(t,()->{});sim.runBlockEntities(t);sim.finishTurn(t);
    }
    static ChunkPos of(BlockPos.ChunkPos c){return new ChunkPos(c.x(),c.z());}
    static Map<ChunkPos,WorldChunk> bodies(TicketedStockLevel level)throws IOException{
        var out=new LinkedHashMap<ChunkPos,WorldChunk>();
        for(var c:level.weatherColumns())out.put(of(c),level.editable(of(c)).orElseThrow().world());
        return out;
    }
    static void checkHeld(Collection<WorldChunk> bodies,int wanted,int bytes){
        eq((int)bodies.stream().filter(WorldChunk::holdsStockTickBits).count(),EXACT?wanted:0);
        eq(bodies.stream().mapToInt(WorldChunk::stockTickBitsBytes).sum(),EXACT?bytes:0);
    }
    static String physical(Path dir)throws Exception{
        var disk=new Disk(dir);var centers=new ArrayList<ChunkPos>();
        for(int n=0;n<61;n++)centers.add(new ChunkPos(n/9,n%9));
        var speed=new AtomicInteger(3);var out=new StringBuilder();var edited=new BlockPos[1];
        byte[] persisted;
        try(var level=TicketedStockReadinessTest.level(disk)){
            level.enter(999,motion(FAR));
            level.restoreTickets(centers.stream().map(c->new TicketSavedData.Restored(c,new Ticket(Type.FORCED,31))).toList());
            var all=level.fullDemand();for(var c:all){disk.seed(c);TicketedStockReadinessTest.install(level,c);}
            level.promoteWaitingBodies();level.settleBetweenTicks();
            var first=bodies(level);eq(first.size(),70);
            var live=new LivePlayWorld(level,true,ignored->{});
            var callbacks=new AtomicInteger();
            var hooks=new TicketedStockSimulation.Hooks(){
                public void block(ScheduledBlockTicks.Owned t){}
                public void fluid(ScheduledBlockTicks.Owned t){}
                public void save(BlockPos.ChunkPos c,SavedChunkTicks.Queues q,long time){}
                public void precipitate(int x,int z,java.util.random.RandomGenerator r){
                    out.append("p:").append(x).append(',').append(z).append(':').append(r.nextInt()).append('\n');
                }
                public void randomTick(BlockPos at,java.util.random.RandomGenerator r){
                    out.append("b:").append(at).append(':').append(r.nextInt()).append('\n');
                    if(callbacks.incrementAndGet()==1){
                        var pos=new BlockPos((at.x()>>4)*16,-48,(at.z()>>4)*16);edited[0]=pos;
                        try{
                            if(live.replace(pos,PLANT,2).isEmpty())throw new AssertionError("new ticking section refused");
                            var body=level.editable(new ChunkPos(at.x()>>4,at.z()>>4)).orElseThrow().world();
                            if(EXACT){
                                eq(body.stockTickBitsBytes(),1024);
                                eq(body.heldStockTickBits(1).mayTick(0),true);
                            }
                        }catch(IOException e){throw new UncheckedIOException(e);}
                    }
                }
            };
            try(var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),hooks)){
                var rng=new StockLevelRandom(42);sim.bindRandomTicks(speed::get,rng);
                var field=TicketedStockSimulation.class.getDeclaredField("blockRandom");field.setAccessible(true);
                turn(sim,1);out.append("end1:").append(field.getInt(sim)).append(':').append(rng.snapshot()).append('\n');
                checkHeld(first.values(),64,64*512+512);
                for(int i=0;i<70;i++)eq(first.get(of(sim.lastWeatherColumns().get(i))).holdsStockTickBits(),EXACT&&i<64);
                turn(sim,2);out.append("end2:").append(field.getInt(sim)).append(':').append(rng.snapshot()).append('\n');
                checkHeld(first.values(),70,70*512+512);
                if(live.replace(edited[0],1,2).isEmpty())throw new AssertionError("clear section refused");
                checkHeld(first.values(),70,70*512+512); // native keeps the dormant section's held zero bits
                persisted=disk.read(new ChunkPos(edited[0].x()>>4,edited[0].z()>>4)).bytes();
                speed.set(0);level.leave(999);turn(sim,3);
                eq(sim.lastWeatherColumns().size(),61);
                for(var e:first.entrySet())if(!centers.contains(e.getKey()))eq(e.getValue().holdsStockTickBits(),false);
                var retained=bodies(level);
                eq(retained.size(),61);
                for(var body:retained.values())eq(body.holdsStockTickBits(),EXACT);
                out.append("end3:").append(field.getInt(sim)).append(':').append(rng.snapshot()).append('\n');

                level.enter(999,motion(FAR));level.settleBetweenTicks();
                for(var c:level.fullDemand())if(!level.available(c))TicketedStockReadinessTest.install(level,c);
                level.promoteWaitingBodies();level.settleBetweenTicks();
                speed.set(3);turn(sim,4);
                var again=bodies(level);eq(again.size(),70);
                for(var e:again.entrySet())if(!centers.contains(e.getKey())){
                    eq(e.getValue().holdsStockTickBits(),EXACT);eq(e.getValue().stockTickBitsBytes(),EXACT?512:0);
                }
                out.append("end4:").append(field.getInt(sim)).append(':').append(rng.snapshot()).append('\n');
            }
            for(var c:bodies(level).values())eq(c.holdsStockTickBits(),false);
        }
        var at=new ChunkPos(edited[0].x()>>4,edited[0].z()>>4);
        var cold=disk.read(at);eq(Arrays.equals(persisted,cold.bytes()),true);
        var body=SavedChunkFeed.decodeStock(cold,new SavedChunkFeed.Dimension(-64,24,true)).world();
        eq(body.block(0,-48,0),1);eq(body.holdsStockTickBits(),false);
        out.append("physical:").append(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(persisted))).append('\n');
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(out.toString().getBytes(StandardCharsets.UTF_8)));
    }
    public static void main(String[] args)throws Exception{
        if(EXACT)nativeChunkRows();
        var dir=Files.createTempDirectory("stock-tick-bits-room");
        String digest;
        try{digest=physical(dir);}finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        eq(digest,"5d9a4cefcbcd35d8daca75caadc852756ea0ccc8fdaa5d1e52bac77f4d132731");
        System.out.println("TRACE "+digest+" exact="+EXACT);
        if(EXACT)System.out.println("70 real ticking columns: 64 first grants, 6 successor grants, rebit/clear, nine actual withdrawals, re-FULL and cold exact");
    }
}
