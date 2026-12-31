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
/** Actual native XP orb neutral water/air entry, partial eyes, egress and cold state. */
public final class StockOrbWaterBoundaryOwnerTest {
    static final int WATER=R.blockStates().decode(new StringTag("minecraft:water")),LOW=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:water"),"properties",new CompoundTag(Map.of("level",new StringTag("5"))))));
    static final class Stats{int frames,wet,dry,eyes,partial,cold,enter,leave,reenter,retired;}
    static CompoundTag initial(int mode){
        double x=8.5,y=64.7,vx=0,vy=0;
        if(mode==0){y=65.11;vy=-.09;}
        if(mode==1){y=64.7;vy=.20;}
        if(mode==2){x=8.8;y=64.65;vx=.12;}
        if(mode==3){x=9.3;y=64.65;vx=-.12;}
        if(mode==4){x=8.8;y=64.50;vx=.12;vy=.08;}
        if(mode==5){y=64.8;vy=.10;}
        var f=new LinkedHashMap<String,Tag>(row(1,5,false,mode==2||mode==3||mode==5,new Vec3(x,y,8.5)).children());
        f.put("Motion",vec(new Vec3(vx,vy,0)));return new CompoundTag(f);
    }
    static double raw(String n){return Double.longBitsToDouble(Long.parseUnsignedLong(n));}
    static double run(int mode,boolean cold,List<String[]> rows,boolean seeded,Stats stats)throws Exception{
        var dir=Files.createTempDirectory("stock-orb-water");var time=new AtomicLong();var id=new UUID(1785,1);
        try{
            var terrain=new StockOrbLavaOwnerTest.Columns(dir.resolve("region"),null);
            var doc=ChunkNbtDocument.createFull(COL,-4);var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
            var water=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
            for(int x=0;x<16;x++)for(int z=0;z<16;z++){
                floor.set(x,15,z,STONE);
                if(mode==2||mode==3){
                    if(x<=8){water.set(x,0,z,WATER);water.set(x,1,z,WATER);}
                }else water.set(x,0,z,mode==4&&x>=9?LOW:WATER);
            }
            doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),floor)).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),water));
            var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));terrain.write(doc.withTag(new CompoundTag(tags)));
            var disk=new ItemEntityAnvil(dir.resolve("entity"));
            var primary=initial(mode);disk.initializeIfAbsent(COL,List.of(primary),0,()->{});
            var sounds=new ArrayList<ResidentIdleAmbient.Sound>();boolean retired=false,wasWet=false,seenExit=false;
            List<CompoundTag> previous=disk.read(COL).entities();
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


                    if(pass>0){
                        eq(disk.read(COL).entities(),previous);stats.cold++;
                    }
                    var seed=items.bodyRandomState(id);eq(seed.isPresent(),seeded);
                    int first=pass==0?1:4,last=!seeded?1:cold&&pass==0?3:rows.size();
                    for(int tick=first;tick<=last;tick++){
                        var ref=rows.get(tick-1);var before=items.orbViews().getFirst();
                        time.set(tick);sim.tickAt(false,tick,0);
                        if(seeded){
                            // No side effects: admission proof over the very
                            // same actual held cells only reads the source entry.
                            var proof=physics.nativeOrbWater(before.position(),before.velocity(),true);
                            if(proof==null){
                                check((mode==0||mode==1||mode==4)&&before.position().y()<64.3,"only actual held floor sweep is outside proof "+mode+"/"+tick+" p="+before.position());
                                // The existing generic owner continues this
                                // ordinary orb; no positive boundary parity
                                // is asserted after the exact lane withdraws.
                                items.tick(List.of(COL),tick,2);items.flush(tick,()->{});
                                eq(disk.read(COL).entities().getFirst().children().get("Age"),new ShortTag((short)(20+tick)));
                                retired=true;stats.retired++;break;
                            }
                            eq(proof.wet(),Boolean.parseBoolean(ref[17]));eq(proof.waterEyes(),Boolean.parseBoolean(ref[18]));
                            if(proof.wet()){stats.wet++;if(proof.waterEyes())stats.eyes++;else stats.partial++;}
                            else stats.dry++;
                            if(proof.wet()&&!wasWet&&tick>1){stats.enter++;if(seenExit)stats.reenter++;}
                            if(!proof.wet()&&wasWet){stats.leave++;seenExit=true;}
                            wasWet=proof.wet();
                        }
                        items.tick(List.of(COL),tick,2);items.flush(tick,()->{});
                        var saved=disk.read(COL).entities();previous=saved;eq(sounds,List.of());
                        var f=saved.getFirst().children();
                        if(!seeded)return ((DoubleTag)f.get("fall_distance")).value();
                        eq(items.bodyRandomState(id),seed);var live=items.orbViews().getFirst();
                        double[] values={live.position().x(),live.position().y(),live.position().z(),live.velocity().x(),live.velocity().y(),live.velocity().z(),((DoubleTag)f.get("fall_distance")).value()};
                        for(int i=0;i<values.length;i++)if(bits(values[i])!=Long.parseUnsignedLong(ref[3+i]))
                            throw new AssertionError("boundary "+mode+"/"+cold+" tick="+tick+" field="+i+" actual="+values[i]+" expected="+raw(ref[3+i]));
                        eq(f.get("Pos"),vec(live.position()));eq(f.get("Motion"),vec(live.velocity()));eq(f.get("Air"),new ShortTag((short)300));
                        eq(f.get("OnGround"),new ByteTag((byte)(Boolean.parseBoolean(ref[19])?1:0)));
                        eq(live.ground(),Boolean.parseBoolean(ref[19]));
                        eq(f.get("Health"),new ShortTag(Short.parseShort(ref[10])));eq(f.get("Fire"),new ShortTag(Short.parseShort(ref[11])));eq(f.get("Age"),new ShortTag(Short.parseShort(ref[12])));
                        eq(f.get("Value"),new ShortTag(Short.parseShort(ref[13])));eq(f.get("Count"),new IntTag(Integer.parseInt(ref[14])));
                        eq(seed.orElseThrow().seed(),Long.parseLong(ref[15]));eq(ref[16],"0");
                        stats.frames++;
                    }
                }
                if(retired)break;
                disk=new ItemEntityAnvil(dir.resolve("entity"));
            }
            return Double.NaN;
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }

    public static void main(String[] args)throws Exception{
        List<String[]> rows;try(var in=Objects.requireNonNull(StockOrbWaterBoundaryOwnerTest.class.getResourceAsStream("stock-orb-water-boundary-source.tsv"))){
            rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
        }
        eq(rows.size(),192);var stats=new Stats();
        for(int mode=0;mode<6;mode++)for(boolean cold:List.of(false,true)){
            if(args.length>0&&mode!=Integer.parseInt(args[0]))continue;
            final int chosen=mode;
            var own=rows.stream().filter(r->Integer.parseInt(r[0])==chosen&&Boolean.parseBoolean(r[1])==cold).toList();
            eq(own.size(),16);run(mode,cold,own,true,stats);
        }
        if(args.length==0){
            var own=rows.stream().filter(r->r[0].equals("3")&&!Boolean.parseBoolean(r[1])).toList();
            eq(raw(own.getFirst()[9]),4.25);eq(run(3,false,own,false,new Stats()),0.0);
        }
        System.out.println("stock XP orb fluid boundaries: "+stats.frames+" exact physical native frames, "+stats.wet+" wet / "+stats.dry+" dry, "+stats.eyes+" submerged eyes, "+stats.partial+" partial, "+stats.enter+" entries, "+stats.leave+" exits, "+stats.reenter+" re-entries, "+stats.cold+" cold, "+stats.retired+" actual floor refusals; unseeded legacy entry remains unchanged");
    }
}
