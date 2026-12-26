package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.ScheduledBlockTicks;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public final class StockMixedConductorWordsTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ChunkProperties P=ChunkProperties.vanilla26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,2,false);
    private static final int[] STATES={0,state("stone"),state("wheat"),state("chest"),state("dirt")};
    private static final String NATIVE_SHA="7eea555a9f0ad7f8426e8dee28607eaf928017b3739957a500e90c2f229cb8fb";
    private static final int[][] EDITS={{0,0,5,4},{0,0,63,0},{0,4,0,3},{0,1,4,0},{0,2,4,1},{0,0,63,1},
            {1,3,63,value(1,3,63)==1?0:1}};
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int value(int sec,int g,int i){
        int mode=(g+sec)%4;
        if(mode==1)return 1;
        if(mode==2)return i%7==0?2:0;
        if(mode==3)return i==63?3:i%2==0?1:0;
        if((i*13+g)%7<3)return 1;
        return i%5==0?2:0;
    }
    private static BlockPos position(int sec,int g,int i){return new BlockPos(i&15,-64+16*sec+(g>>2),((g&3)<<2)+(i>>4));}
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static void line(MessageDigest digest,int stage,int sec,int g,int i,int k,boolean ticks){
        digest.update((stage+"|"+sec+"|"+g+"|"+i+"|"+k+"|"+(ticks?1:0)+"\n").getBytes(StandardCharsets.US_ASCII));
    }
    private static int observe(TicketedStockLevel level,WorldChunk world,WorldChunk.SpawnTerrain captured,int stage,MessageDigest digest){
        int calls=0;var fallbacks=new AtomicInteger();
        java.util.function.IntPredicate conducts=s->{fallbacks.incrementAndGet();return ResidentSpawnPosition.conductor(s,0);};
        for(int sec=0;sec<2;sec++)for(int g=0;g<64;g++)for(int i=0;i<64;i++){
            var pos=position(sec,g,i);int x=pos.x(),y=pos.y(),z=pos.z();
            int k=world.knownConductor(x,y,z);
            check(captured.knownConductor(x,y,z)==k,"immutable owner snapshot agrees stage "+stage);
            line(digest,stage,sec,g,i,k,world.mayRandomTick(x,y,z));
            if(i==0||i==63){
                int before=fallbacks.get();
                boolean open=level.spawnOriginOpen(pos,conducts);
                check(open==!ResidentSpawnPosition.conductor(world.block(x,y,z),0),"real spawn-origin decision "+pos);
                check(fallbacks.get()==before+(k<0?1:0),"actual fallback only when unknown "+pos);
                calls++;
            }
        }
        if(stage==0)check(fallbacks.get()==64&&calls==256,"known static mixed words avoid the old 64 extra endpoint fallbacks");
        return calls;
    }
    private static void open(TicketedStockLevel level)throws IOException{
        level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
        for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
        level.promoteWaitingBodies();level.settleBetweenTicks();
    }
    public static void main(String[] args)throws Exception{
        check(!P.ticking(STATES[0])&&!P.ticking(STATES[1])&&P.ticking(STATES[2])&&!P.ticking(STATES[3])&&!P.ticking(STATES[4])
                &&ResidentSpawnPosition.conductor(STATES[1],0)&&ResidentSpawnPosition.conductor(STATES[4],0)
                &&!ResidentSpawnPosition.conductor(STATES[0],0)&&!ResidentSpawnPosition.conductor(STATES[2],0),"native symbolic flags align to held stock states");
        var dir=Files.createTempDirectory("mixed-conductors");var disk=new Columns(dir);var age=new AtomicLong();
        var digest=MessageDigest.getInstance("SHA-256");int checks=0;var publications=new AtomicInteger();
        byte[] finalBytes=null;WorldChunk.SpawnTerrain original=null,rebuilt=null;
        try{
            for(int pass=0;pass<2;pass++){
                var wref=new LivePlayWorld[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                        new TicketedStockSimulation.Hooks(){
                            public void block(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected block tick");}
                            public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected fluid tick");}
                            public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                        },age::get)){
                    open(level);
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        publications.incrementAndGet();var p=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        try{
                            var doc=disk.read(CENTER).orElseThrow();var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
                            check(decoded.world().block(p.x(),p.y(),p.z())==e.block().stateId(),"physical edit before publication");
                        }catch(IOException failure){throw new UncheckedIOException(failure);}
                    });wref[0]=world;world.bind(sim);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    var column=level.editable(CENTER).orElseThrow().world();
                    if(pass==1){
                        check(Arrays.equals(finalBytes,disk.read(CENTER).orElseThrow().bytes()),"cold physical document unchanged");
                        var cold=column.spawnTerrain();
                        for(int sec=0;sec<2;sec++)for(int g=0;g<64;g++)for(int i=0;i<64;i++){
                            var pos=position(sec,g,i);
                            check(cold.knownConductor(pos.x(),pos.y(),pos.z())==rebuilt.knownConductor(pos.x(),pos.y(),pos.z()),"cold native rebuilt hints");
                        }
                        check(original.knownConductor(15,-64,3)==1,"old immutable snapshot survives owner retirement");
                        continue;
                    }
                    original=level.spawnTerrain(CENTER).orElseThrow().read();
                    checks+=observe(level,column,original,0,digest);
                    for(int stage=1;stage<=7;stage++){
                        var edit=EDITS[stage-1];var pos=position(edit[0],edit[1],edit[2]);
                        var before=level.editable(CENTER).orElseThrow().world();
                        check(world.replace(pos,STATES[edit[3]],2).isPresent(),"actual physical edit stage "+stage);
                        column=level.editable(CENTER).orElseThrow().world();
                        check(column==before,"actual held owner must retain invalidations");
                        var snapshot=level.spawnTerrain(CENTER).orElseThrow().read();
                        checks+=observe(level,column,snapshot,stage,digest);
                        if(stage==1)check(snapshot.knownConductor(5,-64,0)==1,"same-conductor edit retains native word");
                        if(stage>=2)check(snapshot.knownConductor(0,-64,0)==-1&&original.knownConductor(0,-64,0)==1,"word invalidated, old detached snapshot intact");
                        if(stage>=3)check(snapshot.knownConductor(0,-63,0)==-1,"dynamic cell invalidates whole mixed group");
                        if(stage==6)check(snapshot.knownConductor(15,-64,3)==-1,"reversion doesn't resurrect stale word");
                    }
                    finalBytes=disk.read(CENTER).orElseThrow().bytes();
                    var packed=column.writeSections();
                    var heights=Arrays.stream(WorldChunk.Heightmap.values()).map(column::heightWords).toArray(long[][]::new);
                    column.recount();rebuilt=level.spawnTerrain(CENTER).orElseThrow().read();
                    checks+=observe(level,column,rebuilt,8,digest);
                    check(Arrays.equals(finalBytes,disk.read(CENTER).orElseThrow().bytes())&&Arrays.equals(packed,column.writeSections())
                            &&Arrays.deepEquals(heights,Arrays.stream(WorldChunk.Heightmap.values()).map(column::heightWords).toArray(long[][]::new)),
                            "read-side hints cannot change physical/packet/height bytes");
                }
            }
            String sha=HexFormat.of().formatHex(digest.digest());check(sha.equals(NATIVE_SHA),"native extracted mixed word matrix digest "+sha);
            check(publications.get()==7&&checks==2304,"actual physical edits and owner fallback observations");
            System.out.println("73728 source-native mixed word/rank/invalidation + tick-bit observations SHA "+sha+", 2304 actual spawn-origin fallback checks (initial 64/256, old uniform-only reference 128/256), 7 durable physical edits, immutable snapshot and cold Anvil exact");
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;
        Columns(Path dir){this.dir=dir;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var file=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(file,p);}
            catch(NoSuchFileException absent){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{var p=doc.position();try(var file=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,1);}}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,-4);
                var rows=new ArrayList<Tag>();
                if(p.equals(CENTER))for(int sec=0;sec<2;sec++){
                    var pal=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,P.stateCount(),0);
                    for(int g=0;g<64;g++)for(int i=0;i<64;i++){
                        var at=position(sec,g,i);int v=value(sec,g,i);
                        pal.set(at.x(),at.y()&15,at.z(),STATES[v]);
                        if(v==3)rows.add(new CompoundTag(Map.of("id",new StringTag("minecraft:chest"),"x",new IntTag(at.x()),
                                "y",new IntTag(at.y()),"z",new IntTag(at.z()),"Items",new ListTag(0,List.of()))));
                    }
                    doc=doc.withSection(ChunkSectionNbt.create(-4+sec).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),pal));
                }
                var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));fields.put("block_entities",new ListTag(rows.isEmpty()?0:10,rows));
                doc=doc.withTag(new CompoundTag(fields));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            check(permit.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner CAS");write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("unexpected generation");}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}
