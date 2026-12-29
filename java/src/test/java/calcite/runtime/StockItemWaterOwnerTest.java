package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import calcite.world.ChunkPos;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import static calcite.runtime.StockOrbLavaOwnerTest.*;
/** Physically persisted ordinary loose-item water flow, including the after-merge impulse. */
public final class StockItemWaterOwnerTest {
    static final Vec3 MOTION=new Vec3(.012,-.022,.006);
    static final int WATER=R.blockStates().decode(new StringTag("minecraft:water")),LOW=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:water"),"properties",new CompoundTag(Map.of("level",new StringTag("5"))))));
    static CompoundTag row(long id,boolean nog,boolean thin){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:item"));f.put("UUID",LiveItemEntities.uuidTag(new UUID(3053,id)));
        f.put("Pos",vec(new Vec3(8.55,thin?64.80:64.49,8.5)));f.put("Motion",vec(MOTION));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new ShortTag((short)5));f.put("Age",new ShortTag((short)20));f.put("PickupDelay",new ShortTag((short)10));f.put("fall_distance",new DoubleTag(4.25));
        f.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:dirt"),"count",new IntTag(1))));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        if(nog)f.put("NoGravity",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    static List<CompoundTag> run(boolean shallow,boolean nog,boolean cold,boolean thin,List<String[]> rows,String control,boolean seeded)throws Exception{
        var dir=Files.createTempDirectory("stock-item-water");var time=new AtomicLong();var id=new UUID(3053,1);
        try{
            var terrain=new StockOrbLavaOwnerTest.Columns(dir.resolve("region"),null);
            var doc=ChunkNbtDocument.createFull(COL,-4);var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
            var water=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
            for(int x=0;x<16;x++)for(int z=0;z<16;z++){
                floor.set(x,15,z,STONE);water.set(x,0,z,x>=9?LOW:WATER);
                if(!shallow)water.set(x,1,z,x>=9?LOW:WATER);
            }
            doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),floor)).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),water));
            var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));terrain.write(doc.withTag(new CompoundTag(tags)));
            var disk=new ItemEntityAnvil(dir.resolve("entity"));var primary=row(1,nog,thin);
            var initial="peer".equals(control)?List.of(primary,row(2,nog,thin)):List.of(primary);
            disk.initializeIfAbsent(COL,initial,0,()->{});var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
            for(int pass=0;pass<(cold?2:1);pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                try(var level=new TicketedStockLevel(2,1,terrain,p->{throw new AssertionError("generation");},new StockOrbLavaOwnerTest.Immediate(),false,TICKS,time::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                        new TicketedStockSimulation.Hooks(){
                            public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                            public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected fluid");}
                            public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                        },time::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,false,e->{if(e.block()!=null)bref[0].changed(e,wref[0].updateFlags());});wref[0]=play;play.bind(sim);
                    var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int n){throw new AssertionError("unproved event");}
                        public void sound(BlockPos p,String sound){throw new AssertionError("unproved sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("unproved fluid");}
                    },new Random(0),1,2,false,false,false);
                    bref[0]=new LiveBlockUpdates(play,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);physics.residentFluids(new LiveFluidCurrents(play,fluids));
                    var items=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
                    if(seeded)items.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(3051L,0),0));items.bindResidentIdleAmbient(sounds::add);
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)items.activate(new ChunkPos(x,z));
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,time.get(),0);

                    if("changed".equals(control))level.editable(COL).orElseThrow().world().setBlock(8,64,8,LAVA);
                    int first=pass==0?1:3,last=control!=null?1:cold&&pass==0?2:4;
                    for(int tick=first;tick<=last;tick++){
                        time.set(tick);sim.tickAt(false,tick,0);items.tick(List.of(COL),tick,2);items.flush(tick,()->{});
                        var saved=disk.read(COL).entities();eq(sounds,List.of());
                        if(control!=null){check(!initial.equals(saved),"ordinary item must keep ticking");eq(items.bodyRandomState(id),Optional.empty());return saved;}
                        eq(saved.size(),1);var f=saved.getFirst().children();var live=items.views().getFirst();var ref=rows.get(tick-1);
                        double[] values={live.position().x(),live.position().y(),live.position().z(),live.velocity().x(),live.velocity().y(),live.velocity().z(),((DoubleTag)f.get("fall_distance")).value()};
                        for(int i=0;i<values.length;i++)if(bits(values[i])!=Long.parseUnsignedLong(ref[5+i]))throw new AssertionError("water "+shallow+"/"+nog+"/"+cold+"/"+thin+" tick="+tick+" field="+i+" actual="+values[i]+" expected="+Double.longBitsToDouble(Long.parseUnsignedLong(ref[5+i])));
                        eq(f.get("Pos"),vec(live.position()));eq(f.get("Motion"),vec(live.velocity()));eq(f.get("Air"),new ShortTag((short)300));eq(f.get("OnGround"),new ByteTag((byte)0));
                        eq(f.get("Health"),new ShortTag(Short.parseShort(ref[12])));eq(f.get("Fire"),new ShortTag(Short.parseShort(ref[13])));eq(f.get("Age"),new ShortTag(Short.parseShort(ref[14])));
                        eq(f.get("PickupDelay"),new ShortTag(Short.parseShort(ref[15])));eq(f.get("Item"),primary.children().get("Item"));eq(items.bodyRandomState(id).orElseThrow().seed(),Long.parseLong(ref[16]));eq(ref[17],"0");eq(ref[18],"true");
                    }
                }
                disk=new ItemEntityAnvil(dir.resolve("entity"));
            }
            return List.of();
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;try(var in=Objects.requireNonNull(StockItemWaterOwnerTest.class.getResourceAsStream("stock-item-water-source.tsv"))){rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();}
        eq(rows.size(),48);
        long thinRows=rows.stream().filter(r->Double.longBitsToDouble(Long.parseUnsignedLong(r[19]))<=(double).1F).count();eq(thinRows,4L);
        for(boolean shallow:List.of(false,true))for(boolean nog:List.of(false,true))for(boolean cold:List.of(false,true))for(boolean thin:List.of(false,true)){
            if(thin&&!shallow)continue;
            var own=rows.stream().filter(r->Boolean.parseBoolean(r[0])==shallow&&Boolean.parseBoolean(r[1])==nog&&Boolean.parseBoolean(r[2])==cold&&Boolean.parseBoolean(r[3])==thin).toList();
            eq(own.size(),4);run(shallow,nog,cold,thin,own,null,true);
        }
        for(String reason:List.of("changed","peer"))eq(run(true,false,false,false,List.of(),reason,true),run(true,false,false,false,List.of(),reason,false));
        System.out.println("48 actual loose-item double-current/drag/gravity/fall/save/private-seed rows, four sub-0.1F branch turns, six cold Anvil reopens, two supplemental-owner refusals");
    }
}
