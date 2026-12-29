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
/** Actual nonliving side-only honey contact, not the fallOn/landing effect. */
public final class StockItemHoneySlideOwnerTest {
    static final int HONEY=R.blockStates().decode(new StringTag("minecraft:honey_block"));
    static CompoundTag row(long id,int axis,boolean nog,boolean hit,boolean slow){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:item"));f.put("UUID",LiveItemEntities.uuidTag(new UUID(3053,id)));
        var pos=new Vec3(axis==0?7.9375:8.5,64.49,axis==1?7.9375:8.5);
        double along=hit?.03:0;var motion=new Vec3(axis==0?along:.07,slow?-.12:-.2,axis==1?along:.07);
        f.put("Pos",vec(pos));f.put("Motion",vec(motion));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new ShortTag((short)5));f.put("Age",new ShortTag((short)20));f.put("PickupDelay",new ShortTag((short)10));f.put("fall_distance",new DoubleTag(4.25));
        f.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:dirt"),"count",new IntTag(1))));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        if(nog)f.put("NoGravity",new ByteTag((byte)1));return new CompoundTag(f);
    }
    static List<CompoundTag> run(int axis,boolean nog,boolean cold,boolean hit,boolean slow,List<String[]> rows,String control,boolean seeded)throws Exception{
        var dir=Files.createTempDirectory("stock-item-honey-side");var time=new AtomicLong();var id=new UUID(3053,1);
        try{
            var terrain=new StockOrbLavaOwnerTest.Columns(dir.resolve("region"),null);
            var doc=ChunkNbtDocument.createFull(COL,-4);
            var low=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
            var high=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
            for(int x=0;x<16;x++)for(int z=0;z<16;z++)if(axis==0&&x==8||axis==1&&z==8){
                for(int y=12;y<16;y++)low.set(x,y,z,HONEY);
                for(int y=0;y<5;y++)high.set(x,y,z,HONEY);
            }
            doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),low)).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),high));
            var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));terrain.write(doc.withTag(new CompoundTag(tags)));
            var disk=new ItemEntityAnvil(dir.resolve("entity"));var primary=row(1,axis,nog,hit,slow);
            var initial="peer".equals(control)?List.of(primary,row(2,axis,nog,hit,slow)):List.of(primary);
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

                    if("mixed".equals(control))level.editable(COL).orElseThrow().world().setBlock(8,65,9,LAVA);
                    int first=pass==0?1:3,last=control!=null?1:cold&&pass==0?2:4;
                    for(int tick=first;tick<=last;tick++){
                        time.set(tick);sim.tickAt(false,tick,0);items.tick(List.of(COL),tick,2);items.flush(tick,()->{});
                        var saved=disk.read(COL).entities();eq(sounds,List.of());
                        if(control!=null){check(!initial.equals(saved),"ordinary item must keep ticking");eq(items.bodyRandomState(id),Optional.empty());return saved;}
                        eq(saved.size(),1);var f=saved.getFirst().children();var live=items.views().getFirst();var ref=rows.get(tick-1);
                        double[] values={live.position().x(),live.position().y(),live.position().z(),live.velocity().x(),live.velocity().y(),live.velocity().z(),((DoubleTag)f.get("fall_distance")).value()};
                        for(int i=0;i<values.length;i++)if(bits(values[i])!=Long.parseUnsignedLong(ref[6+i]))throw new AssertionError("honey "+axis+"/"+nog+"/"+cold+"/"+hit+"/"+slow+" tick="+tick+" field="+i+" actual="+values[i]+" expected="+Double.longBitsToDouble(Long.parseUnsignedLong(ref[6+i])));
                        eq(f.get("Pos"),vec(live.position()));eq(f.get("Motion"),vec(live.velocity()));eq(f.get("OnGround"),new ByteTag((byte)0));
                        eq(f.get("Health"),new ShortTag(Short.parseShort(ref[13])));eq(f.get("Age"),new ShortTag(Short.parseShort(ref[14])));eq(f.get("PickupDelay"),new ShortTag(Short.parseShort(ref[15])));eq(f.get("Item"),primary.children().get("Item"));
                        eq(items.bodyRandomState(id).orElseThrow().seed(),Long.parseLong(ref[16]));eq(ref[17],"0");
                        var stack=StockItemData.fromSavedPlay((CompoundTag)f.get("Item")).stack();check(StockSavedItemConstructor.canonicalHoney(saved.getFirst(),stack),"exact honey cold image");
                        if(bits(live.velocity().x())==Long.MIN_VALUE||bits(live.velocity().z())==Long.MIN_VALUE)
                            check(!StockSavedItemConstructor.canonical(saved.getFirst(),stack),"ordinary dry seed gate not widened");
                    }
                }
                disk=new ItemEntityAnvil(dir.resolve("entity"));
            }
            return List.of();
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;try(var in=Objects.requireNonNull(StockItemHoneySlideOwnerTest.class.getResourceAsStream("stock-item-honey-slide-source.tsv"))){rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();}
        eq(rows.size(),128);
        for(int axis:List.of(0,1))for(boolean nog:List.of(false,true))for(boolean cold:List.of(false,true))for(boolean hit:List.of(false,true))for(boolean slow:List.of(false,true)){
            var own=rows.stream().filter(r->Integer.parseInt(r[0])==axis&&Boolean.parseBoolean(r[1])==nog&&Boolean.parseBoolean(r[2])==cold&&Boolean.parseBoolean(r[3])==hit&&Boolean.parseBoolean(r[4])==slow).toList();
            eq(own.size(),4);run(axis,nog,cold,hit,slow,own,null,true);
        }
        for(String reason:List.of("mixed","peer"))eq(run(0,false,false,true,false,List.of(),reason,true),run(0,false,false,true,false,List.of(),reason,false));
        System.out.println("128 actual stock item honey side/threshold/contact/collision/fall/drag/private-seed rows, 16 cold MCA reopens, signed zero images, two supplemental-owner refusals");
    }
}
