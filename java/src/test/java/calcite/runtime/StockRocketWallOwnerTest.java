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
/** Same actual ordinary stock rocket; uninterrupted and cold MCA reload against native Body and Projectile. */
public final class StockRocketWallOwnerTest {
    static final Vec3 START=new Vec3(8.70,64.2,8.70),MOTION=new Vec3(.2,.01,.18);
    static CompoundTag row(boolean wrap){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:firework_rocket"));f.put("UUID",LiveItemEntities.uuidTag(new UUID(3053,1)));
        f.put("Pos",vec(START));f.put("Motion",vec(MOTION));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(wrap?-300F:0F),new FloatTag(wrap?-80F:0F))));
        f.put("Life",new IntTag(1));f.put("LifeTime",new IntTag(30));f.put("HasBeenShot",new ByteTag((byte)1));
        f.put("FireworksItem",new CompoundTag(Map.of("id",new StringTag("minecraft:firework_rocket"),"count",new IntTag(1))));
        f.put("fall_distance",new DoubleTag(0));f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        return new CompoundTag(f);
    }
    static void run(int axis,boolean cold,boolean wrap,List<String[]> rows,boolean positionsOnly)throws Exception{
        var dir=Files.createTempDirectory("stock-rocket-wall");var time=new AtomicLong();
        try{
            var terrain=new StockOrbLavaOwnerTest.Columns(dir.resolve("region"),null);
            var doc=ChunkNbtDocument.createFull(COL,-4);var wall=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
            for(int x=0;x<16;x++)for(int z=0;z<16;z++)for(int y=0;y<(axis>=3?1:4);y++)if((axis==0||axis==3)&&x==9||(axis==1||axis==4)&&z==9)wall.set(x,y,z,STONE);
            doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),wall));
            var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));terrain.write(doc.withTag(new CompoundTag(tags)));
            var disk=new ItemEntityAnvil(dir.resolve("entity"));var original=row(wrap);disk.initializeIfAbsent(COL,List.of(original),0,()->{});
            var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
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
                    items.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(3051L,0),0));items.bindResidentIdleAmbient(sounds::add);
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)items.activate(new ChunkPos(x,z));
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,time.get(),0);

                    int first=pass==0?1:3,last=cold&&pass==0?2:8;
                    for(int tick=first;tick<=last;tick++){
                        time.set(tick);sim.tickAt(false,tick,0);items.tick(List.of(COL),tick,2);items.flush(tick,()->{});
                        var saved=disk.read(COL).entities();eq(saved.size(),1);var live=items.fireworkViews().getFirst();var ref=rows.get(tick-1);var f=saved.getFirst().children();
                        double[] values={live.position().x(),live.position().y(),live.position().z(),live.velocity().x(),live.velocity().y(),live.velocity().z()};
                        for(int i=0;i<values.length;i++)if(bits(values[i])!=Long.parseUnsignedLong(ref[4+i]))throw new AssertionError("wall "+axis+"/"+cold+"/"+wrap+" tick="+tick+" field="+i+" actual="+values[i]+" expected="+Double.longBitsToDouble(Long.parseUnsignedLong(ref[4+i])));
                        eq(f.get("Pos"),vec(live.position()));eq(f.get("Motion"),vec(live.velocity()));
                        if(!positionsOnly){
                            eq(Float.floatToRawIntBits(live.yaw()),Integer.parseUnsignedInt(ref[10]));eq(Float.floatToRawIntBits(live.pitch()),Integer.parseUnsignedInt(ref[11]));
                            eq(f.get("Rotation"),new ListTag(5,List.of(new FloatTag(live.yaw()),new FloatTag(live.pitch()))));
                        }
                        eq(bits(((DoubleTag)f.get("fall_distance")).value()),Long.parseUnsignedLong(ref[13]));eq(f.get("Life"),new IntTag(Integer.parseInt(ref[14])));eq(f.get("LifeTime"),new IntTag(Integer.parseInt(ref[15])));
                        eq(f.get("FireworksItem"),original.children().get("FireworksItem"));check(!f.containsKey("horizontalCollision"),"native transient flag is not persisted");
                        eq(items.fireworkEvents(),List.of());eq(ref[17],"false");
                    }
                }
                disk=new ItemEntityAnvil(dir.resolve("entity"));
            }
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;try(var in=Objects.requireNonNull(StockRocketWallOwnerTest.class.getResourceAsStream("stock-rocket-wall-source.tsv"))){rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();}
        eq(rows.size(),160);
        for(int axis:List.of(0,1,2,3,4))for(boolean cold:List.of(false,true))for(boolean wrap:List.of(false,true)){
            var own=rows.stream().filter(r->Integer.parseInt(r[0])==axis&&Boolean.parseBoolean(r[1])==cold&&Boolean.parseBoolean(r[2])==wrap).toList();
            eq(own.size(),8);run(axis,cold,wrap,own,args.length!=0);
        }
        System.out.println("160 exact physical stock rocket turns: X/Z stone walls and unobstructed controls, velocity/pose/fall/lifetime, ten cold Anvil reopens, no burst");
    }
}
