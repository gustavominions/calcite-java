package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.random.RandomGenerator;

/** Physical held stock crop ticks in a darkened sky and a truly skyless world. */
public final class StockCropUndarkenedTickTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final int FARMLAND=state("farmland","moisture","0"),DIRT=state("dirt"),AIR=state("air");
    private record Draw(int bound,int value){}
    private record Edit(BlockPos p,int flags,int state){}
    private record Crop(BlockPos p,int before,int next,List<Draw> bright,List<Draw> dark){}
    private static final List<Crop> CROPS=List.of(
            crop(2,2,"wheat",0,1,false),
            crop(6,2,"carrots",0,1,false),
            crop(10,2,"potatoes",0,1,false),
            crop(14,2,"beetroots",0,1,true),
            new Crop(at(2,6),state("torchflower_crop","age","1"),state("torchflower"),List.of(new Draw(3,1),new Draw(13,0)),List.of(new Draw(3,1))),
            crop(6,6,"melon_stem",0,1,false),
            crop(10,6,"pumpkin_stem",0,1,false),
            new Crop(at(14,6),state("pitcher_crop","age","0","half","lower"),state("pitcher_crop","age","1","half","lower"),List.of(new Draw(13,0)),List.of(new Draw(13,0))),
            new Crop(at(2,10),state("sweet_berry_bush","age","0"),state("sweet_berry_bush","age","1"),List.of(new Draw(5,0)),List.of(new Draw(5,0))));
    private static BlockPos at(int x,int z){return new BlockPos(x,6,z);}
    private static Crop crop(int x,int z,String name,int before,int after,boolean third){
        return new Crop(at(x,z),state(name,"age",""+before),state(name,"age",""+after),
                third?List.of(new Draw(3,1),new Draw(13,0)):List.of(new Draw(13,0)),
                third?List.of(new Draw(3,1)):List.of());
    }
    private static int state(String id,String... properties){
        Map<String,Tag> p=new HashMap<>();
        for(int i=0;i<properties.length;i+=2)p.put(properties[i],new StringTag(properties[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+id),"properties",new CompoundTag(p))));
    }
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static final class Draws implements RandomGenerator {
        private final ArrayDeque<Draw> draws;
        Draws(List<Draw> d){draws=new ArrayDeque<>(d);}
        public long nextLong(){throw new AssertionError("unexpected random draw");}
        public int nextInt(int bound){
            check(!draws.isEmpty(),"unexpected bound "+bound);
            var d=draws.removeFirst();check(d.bound()==bound,"native bound "+d.bound()+" != "+bound);return d.value();
        }
        void done(){check(draws.isEmpty(),"missing native draw "+draws);}
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("stock-crop-undarkened");
        try{
            int writes=0,draws=0;
            for(boolean sky:new boolean[]{true,false}){
                Path dir=Files.createDirectory(root.resolve(sky?"night":"skyless"));
                var disk=new Columns(dir,sky);
                var flags=new ArrayList<Edit>();var events=new ArrayList<String>();
                var worldRef=new LivePlayWorld[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),sky,TICKS,()->0L,disk.bounds);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                        public void block(calcite.game.ScheduledBlockTicks.Owned t){}
                        public void fluid(calcite.game.ScheduledBlockTicks.Owned t){}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t){}
                    })){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,sky,e->{
                        if(e.block()==null)return;
                        var p=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        flags.add(new Edit(new BlockPos(p.x(),p.y(),p.z()),worldRef[0].updateFlags(),e.block().stateId()));
                    });worldRef[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("unexpected drop");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("unexpected event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("unexpected sound");}
                        public void blockChanged(BlockPos p){}
                        public void gameEvent(BlockPos p,String event,int s){events.add(event+":"+p+":"+s);}
                    },new Random(0),1,2,false,false,false);
                    var tick=new LiveRandomBlockTicks(level,world,fluids,sky);
                    tick.environment(p->false,()->12,p->{throw new AssertionError("unexpected push");});
                    for(var crop:CROPS){
                        var lightAt=R.blockType(crop.before)==R.blockType(state("sweet_berry_bush"))?crop.p.offset(0,1,0):crop.p;
                        check(level.light(lightAt,false)==0,"physical block light "+lightAt);
                        check(level.light(lightAt,true)==(sky?15:0),"physical sky light "+lightAt);
                        var selected=sky?crop.bright:crop.dark;var random=new Draws(selected);
                        tick.tick(crop.p,random);random.done();draws+=selected.size();
                        check(world.state(crop.p).orElseThrow()==(sky?crop.next:crop.before),"native selected growth "+R.commandText(crop.before));
                        if(sky)writes++;
                    }
                    var expected=sky?CROPS.stream().map(c->new Edit(c.p,2,c.next)).toList():List.<Edit>of();
                    check(flags.equals(expected),"actual ordered writes/flags "+flags);
                    Crop berry=CROPS.getLast();
                    check(events.equals(sky?List.of("block_change:"+berry.p+":"+berry.next):List.of()),"native berry event "+events);
                }
                // Reopen actual physical Anvil and verify all rows, not just the edit callbacks.
                var doc=disk.read(CENTER).orElseThrow();
                var palette=doc.section(0).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                for(var crop:CROPS)check(palette.get(crop.p.x(),crop.p.y(),crop.p.z())==(sky?crop.next:crop.before),"cold crop "+crop.p);
            }
            check(writes==9&&draws==15,"native total writes/draws: "+writes+"/"+draws);
            System.out.println("stock crop raw brightness: 18 physical cases, 9 flag2 writes, 15 exact RNG draws, one berry block_change, two cold Anvil reads");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final boolean sky;final SavedChunkFeed.Dimension bounds;
        Columns(Path dir,boolean sky){this.dir=dir;this.sky=sky;bounds=new SavedChunkFeed.Dimension(0,1,sky);}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException missing){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);
                var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),AIR);
                if(p.equals(CENTER))for(var c:CROPS){
                    palette.set(c.p.x(),c.p.y(),c.p.z(),c.before);
                    palette.set(c.p.x(),c.p.y()-1,c.p.z(),c==CROPS.getLast()?DIRT:FARMLAND);
                }
                var section=ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette);
                if(sky)section=section.withLight(true,new NibbleLayer(15));
                doc=doc.withSection(section);
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,bounds);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical compare and save");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError("generation");}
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
