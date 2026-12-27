package calcite.runtime;

import calcite.game.*;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Admitted one-turn ordinary air/stone arrow contact; no entity or listener receiver. */
public final class StockArrowFirstStoneHitTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID P=new UUID(1,2),ARROW=new UUID(7,1);
    private static final Vec3 START=new Vec3(6.5,6.25,8.5),VELOCITY=new Vec3(2.,0.,0.),
            LANDED=new Vec3(8.-(double).05F,6.25,8.5),ZERO=new Vec3(0,0,0);
    private static final long SOUND_SEED=6123;
    private static final float NATIVE_X_AIM=Float.intBitsToFloat(0x42b3ffff);
    private static ListTag vector(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag flying(boolean aligned){
        var f=new LinkedHashMap<>(StockEmbeddedArrowSourceTest.row(1,P,START,0,0).children());
        f.remove("inBlockState");f.put("inGround",new ByteTag((byte)0));f.put("Motion",vector(VELOCITY));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(aligned?NATIVE_X_AIM:0f),new FloatTag(0f))));
        return new CompoundTag(f);
    }
    private static CompoundTag embedded(int life,int shake){
        var f=new LinkedHashMap<>(StockEmbeddedArrowSourceTest.row(1,P,LANDED,life,shake).children());
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(NATIVE_X_AIM),new FloatTag(0f))));
        f.put("inBlockState",new StringTag("minecraft:stone"));return new CompoundTag(f);
    }
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean b,String msg){if(!b)throw new AssertionError(msg);}
    private static byte[] sound(float pitch){
        // Native registered arrow.hit sound registry 65 (wire holder66), sound
        // packet 120, NEUTRAL6, native truncation to eighth-block positions.
        return ByteBuffer.allocate(31).put((byte)120).put((byte)66).put((byte)6)
                .putInt((int)(8.*LANDED.x())).putInt((int)(8.*LANDED.y())).putInt((int)(8.*LANDED.z()))
                .putFloat(1f).putFloat(pitch).putLong(SOUND_SEED).array();
    }
    private static void run(String mode)throws Exception{
        boolean good=mode.equals("good");var root=Files.createTempDirectory("first-arrow-hit");
        var store=new ItemEntityAnvil(root.resolve("entities"));var row=flying(!mode.equals("rotation"));
        store.initializeIfAbsent(COL,List.of(row),0,()->{});
        if(mode.equals("opaque"))store.initializeIfAbsent(new ChunkPos(1,1),List.of(new CompoundTag(Map.of(
                "id",new StringTag("minecraft:armor_stand"),"Pos",vector(new Vec3(22,6,22)),
                "UUID",LiveItemEntities.uuidTag(new UUID(7,2)),"Motion",vector(ZERO),
                "Passengers",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:cow")))))))),0,()->{});
        var terrain=new Columns(root.resolve("region"),mode.equals("listener"),mode.equals("fluid"));
        try(var level=new TicketedStockLevel(2,1,terrain,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,()->0L,BOUNDS)){
            level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
            for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
            level.promoteWaitingBodies();level.settleBetweenTicks();
            var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),0,32,null,true,true);
            if(mode.equals("border"))physics.growthBorder(()->new BlockRaycast.Border(7,0,8,16));
            var pubs=new LiveBlockPublications();var pitches=new ArrayList<Float>();
            physics.ordinaryArrowSound((at,pitch)->{eq(at,LANDED);pitches.add(pitch);pubs.ordinaryArrowSound("minecraft:overworld",at,pitch,SOUND_SEED);});
            var ids=new AtomicInteger();var owner=new LiveItemEntities(physics,store,ids::incrementAndGet,()->new UUID(8,0));
            var seeds=new RegionCounters.Seeds(517L,19);var ref=new RegionCounters.Seeds(517L,19);
            owner.bindBodySeeds(seeds,()->0);
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                var p=new ChunkPos(x,z);if(mode.equals("unlisted")&&x==1&&z==1)continue;owner.activate(p);
            }
            owner.arrowFlightPlayers(mode.equals("online")?Set.of(P):Set.of());
            var gates=new AtomicInteger();
            owner.projectileImpact(hit->{
                eq(hit.projectileUuid(),ARROW);eq(hit.block(),new calcite.game.BlockPos(8,6,8));
                check(hit.entity()==null,"no entity owner");gates.incrementAndGet();return !mode.equals("veto");
            });
            if(good){
                var before=owner.embeddedArrowViews();eq(before.size(),1);eq(before.getFirst().position(),START);
                eq(owner.embeddedArrowPresentations(START,64,p->true,p->true),List.of());
                var random=new WorldgenRandom.Legacy(ref.take(before.getFirst().entity(),0));random.nextLong();random.nextLong();
                eq(owner.bodyRandomState(ARROW).orElseThrow(),random.snapshot());
                float pitch=1.2F/(random.nextFloat()*.2F+.9F);
                owner.tick(List.of(COL),1,2);
                var after=owner.embeddedArrowViews().getFirst();eq(after.position(),LANDED);eq(after.life(),0);eq(after.shake(),7);
                eq(owner.bodyRandomState(ARROW).orElseThrow(),random.snapshot());eq(pitches,List.of(pitch));eq(gates.get(),1);
                var packets=pubs.drain();eq(packets.size(),1);check(Arrays.equals(packets.getFirst().body(),sound(pitch)),"native registered sound body");
                owner.flush(1,()->{});eq(store.read(COL).entities(),List.of(embedded(0,7)));
                owner.tick(List.of(COL),2,2);eq(owner.embeddedArrowViews().getFirst().life(),1);eq(owner.embeddedArrowViews().getFirst().shake(),6);eq(pitches.size(),1);
                owner.flush(2,()->{});eq(store.read(COL).entities(),List.of(embedded(1,6)));
                owner.unload(COL);owner.activate(COL);eq(owner.embeddedArrowViews().getFirst().position(),LANDED);
                owner.tick(List.of(COL),3,2);eq(owner.embeddedArrowViews().getFirst().life(),2);eq(pitches.size(),1);
                owner.flush(3,()->{});eq(store.read(COL).entities(),List.of(embedded(2,5)));
            }else{
                owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
                eq(store.read(COL).entities(),List.of(row));eq(pitches,List.of());eq(pubs.drain(),List.of());eq(gates.get(),mode.equals("veto")?1:0);
                eq(owner.responsibleArrowSources(1,Set.of(P)),List.of());eq(owner.embeddedArrowPresentations(START,64,p->true,p->true),List.of());
            }
        }finally{try(var fs=Files.walk(root)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        for(var mode:List.of("good","online","opaque","rotation","unlisted","listener","fluid","border","veto"))run(mode);
        System.out.println("ordinary next-turn stone arrow contact: exact 0.05f backoff/motion/life/shake, one body pitch draw and registered NEUTRAL sound, physical Anvil reopen and eight conservative refusals including existing impact veto");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;private final boolean listener,fluid;
        Columns(Path dir,boolean listener,boolean fluid)throws IOException{this.dir=Files.createDirectories(dir);this.listener=listener;this.fluid=fluid;}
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
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(COL)&&y==0){
                        palette.set(8,6,8,R.blockStates().decode(new StringTag("minecraft:stone")));
                        if(fluid)palette.set(7,6,8,R.blockStates().decode(new StringTag("minecraft:water")));
                    }
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(listener&&p.equals(new ChunkPos(1,0)))f.put("block_entities",new ListTag(10,List.of(new CompoundTag(Map.of(
                        "id",new StringTag("minecraft:sculk_sensor"),"x",new IntTag(20),"y",new IntTag(6),"z",new IntTag(8))))));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"column compare");write(after);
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
