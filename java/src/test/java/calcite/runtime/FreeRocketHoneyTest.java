package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

/** The free rocket's Body.land emits event 54 even when Silent, in its own sound category. */
public final class FreeRocketHoneyTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final double FLOOR=64.9375;
    private static final String DIMENSION="minecraft:overworld";
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag row(double pending,boolean silent,boolean touching,boolean expires,boolean launch){
        return new CompoundTag(Map.ofEntries(Map.entry("id",new StringTag("minecraft:firework_rocket")),
                Map.entry("UUID",LiveItemEntities.uuidTag(new UUID(0,3046))),Map.entry("Pos",vector(8.5,FLOOR+(touching?0:.125),8.5)),
                Map.entry("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0)))),Map.entry("Motion",vector(0,-.5,0)),
                Map.entry("Life",new IntTag(launch?0:1)),Map.entry("LifeTime",new IntTag(expires?(launch?0:1):30)),Map.entry("fall_distance",new DoubleTag(pending)),
                Map.entry("Silent",new ByteTag((byte)(silent?1:0))),Map.entry("FireworksItem",new CompoundTag(Map.of("id",new StringTag("minecraft:firework_rocket"),"count",new IntTag(1))))));
    }
    private static TicketedStockLevel level(boolean wet){
        int honey=REG.blockStates().decode(new StringTag("minecraft:honey_block")),water=REG.blockStates().decode(new StringTag("minecraft:water"));
        return TicketedStockReadinessTest.level(new TicketedStockChunks.Storage(){
            private final Map<ChunkPos,ChunkNbtDocument> docs=new HashMap<>();
            @Override public Optional<FreshStockLighting.Full> load(ChunkPos pos)throws java.io.IOException{
                var initial=ChunkNbtDocument.createFull(pos,-4);var fields=new LinkedHashMap<>(initial.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
                var doc=initial.withTag(new CompoundTag(fields));
                if(pos.equals(COL)){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                    palette.set(8,0,8,honey);if(wet)palette.set(8,1,8,water);
                    doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(palette.kind(),REG.blockStates(),palette));
                }
                var old=docs.putIfAbsent(pos,doc);if(old!=null)doc=old;
                var stock=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
                return Optional.of(new FreshStockLighting.Full(stock.packet(),new SavedChunkTicks.Queues(List.of(),List.of()),doc));
            }
            @Override public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit){if(!permit.get()||!docs.replace(p,before,after))throw new AssertionError("unexpected terrain save");}
            @Override public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated data,AtomicBoolean permit){throw new AssertionError("unexpected generation");}
        });
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil store,LiveBlockPublications publications,AtomicInteger seeds)throws Exception{
        var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{});
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int limit){throw new AssertionError();}
            public void event(BlockPos p,int id,int data){throw new AssertionError();}
            public void sound(BlockPos p,String sound){throw new AssertionError();}
            public void blockChanged(BlockPos p){throw new AssertionError();}
        },new Random(1),1,2,false,true,true);
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,true,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));physics.farmlandDraw(()->{throw new AssertionError("premature farmland RNG");});
        // The native source6 is NEUTRAL, never the loose item/orb's AMBIENT.
        physics.honeySound(at->{throw new AssertionError("used loose-item sound");});
        physics.rocketHoneySound(at->publications.rocketHoneySound(DIMENSION,at,16+seeds.incrementAndGet()));
        var owner=new LiveItemEntities(physics,store,new AtomicInteger()::incrementAndGet,UUID::randomUUID);owner.activate(COL);return owner;
    }
    private static byte[] event(int id,int n){return PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(id,(byte)n));}
    private static long count(List<byte[]> frames,byte[] expected){return frames.stream().filter(p->Arrays.equals(p,expected)).count();}
    private static int index(List<byte[]> frames,byte[] expected){for(int i=0;i<frames.size();i++)if(Arrays.equals(frames.get(i),expected))return i;return -1;}
    private static void run(double pending,boolean silent,boolean touching,boolean wet,boolean expires,boolean far,boolean launch)throws Exception{
        var root=Files.createTempDirectory("free-rocket-honey");
        try(var level=level(wet);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var store=new ItemEntityAnvil(root);store.initializeIfAbsent(COL,List.of(row(pending,silent,touching,expires,launch)),0,()->{});
            var publications=new LiveBlockPublications();var seeds=new AtomicInteger();var owner=owner(level,store,publications,seeds);
            var observer=new Vec3(far?68.5:8.5,65,8.5);var tracker=new LiveFireworkTracker(1);var late=new LiveFireworkTracker(1);
            int entity=owner.fireworkViews().getFirst().entity();var slide=event(entity,54);var burst=event(entity,17);
            tracker.refresh(owner.fireworkViews(),owner.fireworkEvents(),observer,p->true);
            late.refresh(List.of(),List.of(),observer,p->true); // interest but not paired
            owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
            boolean landed=!wet&&(pending>0||!touching);int events=landed?1:0;int sounds=landed&&!silent?1:0;
            var frames=tracker.refresh(owner.fireworkViews(),owner.fireworkEvents(),observer,p->true);
            check(count(frames,slide)==events,"honey event count "+count(frames,slide)+" wanted "+events);
            check(count(frames,burst)==(expires?1:0),"ordinary rocket burst count");
            if(expires&&landed)check(index(frames,slide)<index(frames,burst),"slide after burst");
            var launchPacket=new PlaySoundPackets.At(new PlaySoundPackets.Direct("minecraft:entity.firework_rocket.launch",Optional.empty()),
                    PlaySoundPackets.Source.AMBIENT,PlaySoundPackets.Position.fromBlocks(8.5,FLOOR,8.5),3,1,entity).encode();
            check(count(frames,launchPacket)==(launch&&!silent?1:0),"free launch's packet/location/silence");
            if(launch&&!silent&&landed)check(index(frames,slide)<index(frames,launchPacket),"slide after free launch");
            var heard=publications.drain();check(seeds.get()==sounds&&heard.size()==sounds,"unexpected sound seed/packet count");
            if(sounds!=0){
                var expected=new PlaySoundPackets.At(new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockSoundId("minecraft:block.honey_block.slide")),
                        PlaySoundPackets.Source.NEUTRAL,PlaySoundPackets.Position.fromBlocks(8.5,FLOOR,8.5),1,1,17);
                check(Arrays.equals(heard.getFirst().body(),expected.encode()),"neutral registered sound bytes changed");
                check(heard.getFirst().dimension().equals(DIMENSION)&&heard.getFirst().radius()==16,"wrong sound dimension/radius");
            }
            check(count(tracker.refresh(owner.fireworkViews(),owner.fireworkEvents(),observer,p->true),slide)==0,"duplicate event");
            check(count(late.refresh(owner.fireworkViews(),owner.fireworkEvents(),observer,p->true),slide)==0,"new pair saw old slide");
            var fresh=new LiveFireworkTracker(1);check(count(fresh.refresh(owner.fireworkViews(),owner.fireworkEvents(),observer,p->true),slide)==0,"late tracker replay");
            if(!expires){
                check(owner.fireworkViews().getFirst().position().y()==FLOOR,"not on honey");
                check(store.read(COL).entities().getFirst().children().get("fall_distance").equals(new DoubleTag(0)),"fall not settled");
                owner.unload(COL);owner.activate(COL);owner.tick(List.of(COL),2,2);owner.flush(2,()->{});
                int reopened=owner.fireworkViews().getFirst().entity();
                check(count(tracker.refresh(owner.fireworkViews(),owner.fireworkEvents(),observer,p->true),event(reopened,54))==0,"old slide after reload");
                check(publications.drain().isEmpty()&&seeds.get()==sounds,"repeated slide sound");
            }else check(owner.fireworkViews().isEmpty(),"expired rocket still resident");
        }finally{try(var files=Files.walk(root)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
    public static void main(String[] args)throws Exception{
        run(3.125,false,false,false,false,false,false);
        run(3.125,true,false,false,false,false,false);
        run(0,false,true,false,false,false,false);
        run(0,false,false,false,false,false,false);
        run(3.125,false,false,true,false,false,false);
        run(3.125,false,false,false,true,false,false);
        run(3.125,false,false,false,false,true,false);
        run(3.125,false,false,false,false,false,true);
        run(3.125,true,false,false,true,false,true);
        System.out.println("9 free-rocket honey cases: exact NEUTRAL sound bytes, paired event54, silent, zero/water reset, order before burst, 64-block tracking and no replay");
    }
}
