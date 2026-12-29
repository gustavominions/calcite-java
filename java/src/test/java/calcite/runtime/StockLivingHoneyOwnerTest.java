package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static calcite.runtime.StockSavedSlimeOwnerTest.eq;
import static calcite.runtime.StockSavedSlimeOwnerTest.vec;

/** Native positive living honey side contact is after travel; its level trials are ordered. */
public final class StockLivingHoneyOwnerTest {
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3051,67);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static Vec3 start(int side){return new Vec3(side==0?8.58:side==1?8.42:8.5,72.5,side==2?8.58:side==3?8.42:8.5);}
    private static void terrain(TicketedStockLevel level,int side,boolean mixed)throws Exception{
        var w=level.editable(C).orElseThrow().world();int honey=state("honey_block");
        for(int y=65;y<90;y++){
            w.setBlock(9,y,8,side==0?honey:0);w.setBlock(7,y,8,side==1?honey:0);
            w.setBlock(8,y,9,side==2?honey:0);w.setBlock(8,y,7,side==3?honey:0);
        }
        w.setBlock(10,74,8,mixed?state("water"):0);
    }
    private static final class Open implements AutoCloseable{
        final TicketedStockSimulation sim;
        final LiveItemPhysics physics;
        final LiveItemEntities owner;
        final StockLevelRandom levelRandom;
        final ArrayList<Integer> draws=new ArrayList<>();
        final ArrayList<ResidentIdleAmbient.Sound> sounds=new ArrayList<>();
        Open(TicketedStockLevel level,ItemEntityAnvil disk,StockLevelRandom rng)throws Exception{
            levelRandom=rng;
            sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned b){throw new AssertionError();}
                        public void fluid(ScheduledBlockTicks.Owned b){throw new AssertionError();}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long tick){}
                    },()->0L);
            sim.bindRandomTicks(()->0,levelRandom);
            var play=new LivePlayWorld(level,true,e->{});
            var shapes=MovementShapeCatalog.builtin();
            var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                public void event(BlockPos p,int id,int n){throw new AssertionError();}
                public void sound(BlockPos p,String name){throw new AssertionError();}
                public void blockChanged(BlockPos p){throw new AssertionError();}
            },new Random(1),1,2,false,true,true);
            physics=new LiveItemPhysics(level,shapes,-64,320,play,true,true);
            physics.residentFluids(new LiveFluidCurrents(play,fluids));
            physics.livingHoneyDraws(()->{int drawn=sim.drawLivingHoney();draws.add(drawn);return drawn;});
            owner=new LiveItemEntities(physics,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
            owner.bindResidentIdleAmbient(sounds::add);owner.activate(C);
        }
        public void close()throws Exception{owner.unload(C);sim.close();}
    }
    private static void verify(Open o,ItemEntityAnvil disk,String[] row)throws Exception{
        var live=o.owner.mobViews().getFirst();var saved=disk.read(C).entities().getFirst().children();
        var p=live.position();var v=live.velocity();
        double[] values={p.x(),p.y(),p.z(),v.x(),v.y(),v.z(),((DoubleTag)saved.get("fall_distance")).value()};
        for(int i=0;i<values.length;i++)if(Double.doubleToRawLongBits(values[i])!=Long.parseUnsignedLong(row[i+4]))
            throw new AssertionError(String.join(" ",row)+" actual["+i+"]="+Long.toUnsignedString(Double.doubleToRawLongBits(values[i])));
        eq(live.health(),4F);eq(live.ground(),false);eq(saved.get("Pos"),vec(p));eq(saved.get("Motion"),vec(v));
        eq(o.levelRandom.snapshot().seed(),Long.parseLong(row[14]));
    }
    private static void run(TicketedStockLevel level,Path root,String species,int side,int mode,boolean silent,List<String[]> rows)throws Exception{
        var p=start(side);var v=new Vec3(0,-.25,0);var input=new LinkedHashMap<String,Tag>();
        input.put("id",new StringTag("minecraft:"+species));input.put("UUID",LiveItemEntities.uuidTag(ID));
        input.put("Pos",vec(p));input.put("Motion",vec(v));input.put("fall_distance",new DoubleTag(4.25));
        input.put("Health",new FloatTag(4));input.put("OnGround",new ByteTag((byte)0));
        if(mode>=2)input.put("NoAI",new ByteTag((byte)1));if(mode%2==1)input.put("NoGravity",new ByteTag((byte)1));
        if(silent)input.put("Silent",new ByteTag((byte)1));input.put("PersistenceRequired",new ByteTag((byte)1));
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(C,List.of(new CompoundTag(input)),0,()->{});
        var rng=new StockLevelRandom(7241);int previousSounds=0;
        for(int seg=0;seg<2;seg++){
            if(seg>0)disk=new ItemEntityAnvil(root);
            try(var o=new Open(level,disk,rng)){
                if(seg>0)verify(o,disk,rows.get(3));
                int heard=0,slides=0;
                for(int tick=seg*4+1;tick<=seg*4+4;tick++){
                    var row=rows.get(tick-1);
                    level.clearResidentReadSlots();o.owner.tick(List.of(C),tick,2);o.owner.flush(tick,()->{});
                    verify(o,disk,row);eq(level.residentReadSlots(),List.of(C.pack()));
                    if(Boolean.parseBoolean(row[11])){
                        slides++;int flags=(Boolean.parseBoolean(row[12])?1:0)|(Boolean.parseBoolean(row[13])?2:0);
                        eq(o.draws.getLast(),flags);
                        if((flags&1)!=0&&!silent){
                            heard++;var sound=o.sounds.getLast();eq(sound.kind().name(),"minecraft:block.honey_block.slide");
                            eq(sound.at(),o.owner.mobViews().getFirst().position());eq(sound.kind().volume(),1F);eq(sound.pitch(),1F);
                        }
                    }
                    eq(o.draws.size(),slides);
                    eq(o.sounds.stream().filter(s->s.kind().name().equals("minecraft:block.honey_block.slide")).count(),(long)heard);
                }
                previousSounds+=heard;
            }
        }
        eq(previousSounds, silent?0:(int)rows.stream().filter(r->Boolean.parseBoolean(r[12])).count());
    }
    private static void mixedControl(TicketedStockLevel level,Path root)throws Exception{
        terrain(level,0,true);var rng=new StockLevelRandom(7241);
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(C,List.of(new CompoundTag(Map.of(
                "id",new StringTag("minecraft:pig"),"UUID",LiveItemEntities.uuidTag(ID),"Pos",vec(start(0)),
                "Motion",vec(new Vec3(0,-.25,0)),"Health",new FloatTag(4),"OnGround",new ByteTag((byte)0),
                "NoAI",new ByteTag((byte)1),"fall_distance",new DoubleTag(4.25)))),0,()->{});
        try(var o=new Open(level,disk,rng)){
            var before=rng.snapshot();o.owner.tick(List.of(C),1,2);o.owner.flush(1,()->{});
            eq(o.draws.isEmpty(),true);eq(rng.snapshot(),before);
            eq(disk.read(C).entities().getFirst().children().get("fall_distance"),new DoubleTag(4.25));
        }
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;
        try(var in=Objects.requireNonNull(StockLivingHoneyOwnerTest.class.getResourceAsStream("stock-living-honey-source.tsv"))){
            rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
        }
        var root=Files.createTempDirectory("stock-living-honey");int route=0;
        try(var level=ResidentWaterFallTest.level(0)){
            level.restoreTickets(List.of(new TicketSavedData.Restored(C,new ChunkTickets.Ticket(ChunkTickets.Type.FORCED,31))));
            for(var pos:level.fullDemand())TicketedStockReadinessTest.install(level,pos);
            level.promoteWaitingBodies();level.settleBetweenTicks();eq(level.blocksTicking(C),true);
            for(int side=0;side<4;side++){
                terrain(level,side,false);final int s=side;
                for(String species:List.of("cow","pig","sheep","mooshroom"))for(int mode=0;mode<4;mode++){
                    final int m=mode;var selected=rows.stream().filter(v->v[0].equals(species)&&v[1].equals(""+s)&&v[2].equals(""+m)).toList();
                    eq(selected.size(),8);run(level,root.resolve("case-"+route++),species,s,m,species.equals("sheep"),selected);
                }
            }
            mixedControl(level,root.resolve("mixed"));
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println(route+" ordinary living honey routes, "+(route*8)+" native frames, same owner RNG trials and sound, NoAI and active drag, "+route+" cold physical reopens; mixed water refused");
    }
}
