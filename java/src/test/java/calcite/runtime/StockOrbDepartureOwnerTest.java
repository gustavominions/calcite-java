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
import java.util.concurrent.atomic.*;
import static calcite.runtime.StockOrbLavaOwnerTest.*;

/** Existing saved one-health source-lava body: after an exact physical
 * air/water replacement the native base fire pulse retires that owner. */
public final class StockOrbDepartureOwnerTest{
    static final int WATER=R.blockStates().decode(new StringTag("minecraft:water"));
    static final UUID ID=new UUID(1785,1);
    static void prepare(Columns terrain)throws IOException{
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
            var at=new ChunkPos(x,z);
            terrain.load(at);var doc=terrain.read(at).orElseThrow();
            var sparse=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
            if(at.equals(COL))for(int y=0;y<=1;y++)for(int bx=7;bx<=9;bx++)for(int bz=7;bz<=9;bz++)sparse.set(bx,y,bz,LAVA);
            terrain.write(doc.withSection(ChunkSectionNbt.create(4).withPalette(sparse.kind(),R.blockStates(),sparse)));
        }
    }
    static void replace(LivePlayWorld play,Columns terrain,int target,boolean mixed)throws IOException{
        for(int y=64;y<=65;y++)for(int x=7;x<=9;x++)for(int z=7;z<=9;z++){
            if(mixed&&x==8&&y==64&&z==8)continue;
            // Use the actual ordinary held terrain edit and durable
            // physical replacement; no direct modification to a body.
            check(play.replace(new BlockPos(x,y,z),target,2).isPresent(),"actual terrain replacement");
        }
        play.flush();
        var stored=terrain.read(COL).orElseThrow().section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
        for(int y=0;y<=1;y++)for(int x=7;x<=9;x++)for(int z=7;z<=9;z++)
            eq(stored.get(x,y,z),mixed&&x==8&&y==0&&z==8?LAVA:target);
    }
    static void run(List<String[]> source,String control)throws Exception{
        var first=source.getFirst();var terminal=source.getLast();
        boolean silent=Boolean.parseBoolean(first[2]),cold=Boolean.parseBoolean(first[3]),nog=Boolean.parseBoolean(first[4]);
        int mode=Integer.parseInt(first[22]),target=mode==0?0:WATER;
        var root=Files.createTempDirectory("stock-orb-departure");
        var time=new AtomicLong();var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
        try{
            var terrain=new Columns(root.resolve("region"),null);prepare(terrain);
            var disk=new ItemEntityAnvil(root.resolve("entities"));
            disk.initializeIfAbsent(COL,List.of(row(1,5,silent,nog,POS)),0,()->{});
            for(int pass=0;pass<(cold?2:1);pass++){
                var wref=new LivePlayWorld[1];
                try(var level=new TicketedStockLevel(2,1,terrain,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,time::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),
                        SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                            public void block(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected block");}
                            public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected fluid");}
                            public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                        },time::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,false,e->{});wref[0]=play;play.bind(sim);
                    var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int n){throw new AssertionError("unowned event");}
                        public void sound(BlockPos p,String sound){throw new AssertionError("unowned sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("unowned fluid edit");}
                    },new Random(0),1,2,false,false,false);
                    var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);physics.residentFluids(new LiveFluidCurrents(play,fluids));
                    var items=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
                    items.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(3051L,0),0));
                    items.bindResidentIdleAmbient(sounds::add);
                    physics.nativeGroundPosts(event->{throw new AssertionError("terminal orb ground event");});
                    physics.nativeResidentDamagePosts(event->{throw new AssertionError("terminal orb damage event");});
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)items.activate(new ChunkPos(x,z));
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,time.get(),0);
                    if(pass==0){
                        time.set(1);sim.tickAt(false,1,0);items.tick(List.of(COL),1,2);items.flush(1,()->{});
                        compare(first,disk,items,sounds,ID);
                        if(cold)continue;
                    }
                    var surviving=disk.read(COL).entities();
                    eq(surviving.size(),1);var before=items.bodyRandomState(ID).orElseThrow();
                    eq(before.seed(),Long.parseLong(terminal[23]));
                    eq(surviving.getFirst().children().get("Fire"),new ShortTag((short)300));
                    eq(surviving.getFirst().children().get("Health"),new ShortTag((short)1));
                    eq(surviving.getFirst().children().get("Value"),new ShortTag((short)7));
                    eq(surviving.getFirst().children().get("Count"),new IntTag(2));
                    if("player".equals(control))items.orbViewer(new ExperienceOrb.Player(99,55,POS,1.62F,false,false));
                    replace(play,terrain,target,"mixed".equals(control));
                    var heard=List.copyOf(sounds);
                    var physicalTerrain=terrain.read(COL).orElseThrow().bytes();
                    // Existing already admitted body must remain through an
                    // un-ticked column; only its next own turn can retire it.
                    items.tick(List.of(),2,2);items.flush(2,()->{});
                    eq(disk.read(COL).entities(),surviving);
                    eq(items.bodyRandomState(ID).orElseThrow(),before);
                    time.set(2);sim.tickAt(false,2,0);items.tick(List.of(COL),2,2);items.flush(2,()->{});
                    eq(sounds,heard);
                    if(control==null){
                        eq(Boolean.parseBoolean(terminal[18]),true);eq(Integer.parseInt(terminal[13]),0);eq(Integer.parseInt(terminal[14]),299);
                        eq(Long.parseLong(terminal[19]),before.seed());
                        eq(disk.read(COL).entities(),List.of());eq(items.orbViews(),List.of());eq(items.bodyRandomState(ID),Optional.empty());
                        var reopened=new ItemEntityAnvil(root.resolve("entities"));eq(reopened.read(COL).entities(),List.of());
                        // Already removed, no duplicate effect on a later own turn.
                        items.tick(List.of(COL),3,2);items.flush(3,()->{});eq(sounds,heard);eq(reopened.read(COL).entities(),List.of());
                    }else{
                        eq(disk.read(COL).entities(),surviving);eq(items.bodyRandomState(ID).orElseThrow(),before);
                    }
                    check(Arrays.equals(physicalTerrain,terrain.read(COL).orElseThrow().bytes()),"orb retirement altered actual terrain");
                }
                disk=new ItemEntityAnvil(root.resolve("entities"));
            }
            if(control==null)eq(disk.read(COL).entities(),List.of());
        }finally{try(var paths=Files.walk(root)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;
        try(var in=Objects.requireNonNull(StockOrbDepartureOwnerTest.class.getResourceAsStream("stock-orb-departure-source.tsv"))){
            rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
        }
        eq(rows.size(),16);
        for(int mode=0;mode<=1;mode++)for(boolean silent:List.of(false,true))for(boolean cold:List.of(false,true)){
            final int route=mode;
            var scenario=rows.stream().filter(r->Integer.parseInt(r[22])==route&&Boolean.parseBoolean(r[2])==silent&&Boolean.parseBoolean(r[3])==cold).toList();
            run(scenario,null);
        }
        var control=rows.stream().filter(r->Integer.parseInt(r[22])==0&&!Boolean.parseBoolean(r[2])&&!Boolean.parseBoolean(r[3])).toList();
        run(control,"mixed");run(control,"player");
        // Direct exact terminal body operation has no private RNG draw,
        // even though the actual physical owner then drops its row.
        var random=ExperienceOrb.restoreSeeded(1,2811729812990449635L,ID,0,POS,MOTION,new ExperienceOrb.Saved((short)1,(short)21,(short)7,2),false);
        var before=random.bodyRandomState().orElseThrow();
        random.nativeTerminalBurnDeparture();eq(random.removed(),true);eq(random.bodyRandomState().orElseThrow(),before);
        System.out.println("8 native source-lava orb departures, 8 exact surviving first rows and terminal no-lava removals, 4 cold re-admissions and 8 cold absent rows, real durable terrain, no new sound/RNG/event, mixed/player refusal");
    }
}
