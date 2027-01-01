package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import calcite.world.ChunkPos;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static calcite.runtime.StockOrbLavaOwnerTest.*;

/** Native ItemEntity's last self move, reused during actual rest turns.
 * Only exact already-held ordinary support/inside geometry is admitted. */
public final class StockItemShelfContactOwnerTest{
    private static final String[] FACINGS={"north","south","west","east"};
    static int shelf(int shape){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:shelf_mushroom"),"properties",new CompoundTag(Map.of("age",new StringTag(Integer.toString(shape/4)),"facing",new StringTag(FACINGS[shape%4]))))));}
    static CompoundTag row(int shape,int id,int mode,boolean noGravity)throws IOException{
        var f=new LinkedHashMap<String,Tag>();
        f.put("UUID",LiveItemEntities.uuidTag(new UUID(1785,id)));f.put("id",new StringTag("minecraft:item"));
        int facing=shape%4;double x=facing==2?8.78:facing==3?8.22:8.5,z=facing==0?8.78:facing==1?8.22:8.5;
        double y,tangent,vy,fall=2;boolean ground=false;
        switch(mode){
            case 0 -> {y=64.7075;tangent=.025;vy=-.06;}
            case 1 -> {y=64.6875;tangent=.02;vy=-.1;}
            case 2 -> {y=64.7075;tangent=0;vy=-.01;}
            case 3 -> {y=64.6875;tangent=.001;vy=-.01;ground=true;fall=.5;}
            default -> throw new IllegalArgumentException();
        }
        Vec3 pos=new Vec3(x,y,z),motion=new Vec3(facing<2?tangent:0,vy,facing>=2?tangent:0);
        f.put("Pos",vec(pos));f.put("Motion",vec(motion));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Age",new ShortTag((short)20));f.put("Health",new ShortTag((short)5));f.put("PickupDelay",new ShortTag((short)8));
        f.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:apple"),1,List.of())));
        f.put("fall_distance",new DoubleTag(fall));f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)(ground?1:0)));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        if(noGravity)f.put("NoGravity",new ByteTag((byte)1));return new CompoundTag(f);
    }
    static void note(Object actual,Object expected,String label,String key){if(!Objects.equals(actual,expected))throw new AssertionError(key+":"+label+" "+actual+" != "+expected);}
    static void compare(String[] want,ItemEntityAnvil disk,LiveItemEntities owner,WorldgenRandom.Legacy level,
                        List<String> posts,int floor)throws Exception{
        String key=String.join("/",Arrays.copyOf(want,6));int id=Integer.parseInt(want[1]);var actual=disk.read(COL).entities();eq(actual.size(),1);var f=actual.getFirst().children();
        note(f.get("UUID"),LiveItemEntities.uuidTag(new UUID(1785,id)),"UUID",key);
        var p=LiveItemEntities.savedPosition(f.get("Pos"));var v=LiveItemEntities.strictSavedVector(f.get("Motion"));
        double[] values={p.x(),p.y(),p.z(),v.x(),v.y(),v.z(),((DoubleTag)f.get("fall_distance")).value()};
        for(int i=0;i<values.length;i++)note(bits(values[i]),Long.parseUnsignedLong(want[6+i]),"body "+i,key);
        note(((ByteTag)f.get("OnGround")).value()!=0,Boolean.parseBoolean(want[13]),"ground",key);
        note(((ShortTag)f.get("Age")).value(),Short.parseShort(want[14]),"age",key);
        note(((ShortTag)f.get("PickupDelay")).value(),Short.parseShort(want[15]),"pickup",key);
        note(level.rawSeed(),Long.parseLong(want[16]),"world RNG",key);
        note(owner.bodyRandomState(new UUID(1785,id)).orElseThrow().seed(),Long.parseLong(want[17]),"body RNG",key);
        note(posts,List.of(want).subList(20,want.length),"events",key);
        note(Integer.parseInt(want[19]),0,"native quiet",key);
    }
    static LiveItemEntities admit(int id,LiveItemPhysics physics,ItemEntityAnvil disk,AtomicLong time)throws IOException{
        var items=new LiveItemEntities(physics,disk,new AtomicInteger(id-1)::incrementAndGet,UUID::randomUUID);
        items.bindBodySeeds(new RegionCounters.Seeds(3051L,0),time::get);
        // Only the existing physical bodies on held FULL chunks, no new actor.
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)items.activate(new ChunkPos(x,z));
        eq(items.views().size(),1);eq(items.views().getFirst().entity(),id);
        return items;
    }
    static void run(int shape,int id,int mode,boolean cold,boolean noGravity,List<String[]> source)throws Exception{
        var root=Files.createTempDirectory("stock-item-shelf-contact");var clock=new AtomicLong();
        try{
            var terrain=new Columns(root.resolve("region"),null);
            int floor=shelf(shape);int facing=shape%4;
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                var at=new ChunkPos(x,z);
                terrain.load(at);
                var doc=terrain.read(at).orElseThrow();
                var air=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                var support=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),STONE);
                if(at.equals(COL)){
                    air.set(8,0,8,floor);
                    int wx=facing==2?9:facing==3?7:8,wz=facing==0?9:facing==1?7:8;
                    for(int by=0;by<=4;by++)air.set(wx,by,wz,STONE);
                }
                doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(air.kind(),R.blockStates(),air))
                        .withSection(ChunkSectionNbt.create(3).withPalette(support.kind(),R.blockStates(),support));
                terrain.write(doc);
            }
            var disk=new ItemEntityAnvil(root.resolve("entities"));
            disk.initializeIfAbsent(COL,List.of(row(shape,id,mode,noGravity)),0,()->{});
            var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];
            var posts=new ArrayList<String>();var rng=new WorldgenRandom.Legacy(3046);var draws=new AtomicInteger();
            try(var level=new TicketedStockLevel(2,1,terrain,p->{throw new AssertionError("generation");},
                    new Immediate(),false,TICKS,clock::get,BOUNDS);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),
                    SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned tick){bref[0].tick(tick.tick().kind(),tick.tick().position());}
                        public void fluid(ScheduledBlockTicks.Owned tick){throw new AssertionError("fluid");}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                    },clock::get)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                level.promoteWaitingBodies();level.settleBetweenTicks();
                var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,false,e->{});wref[0]=play;play.bind(sim);
                var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                    public void event(BlockPos p,int id,int n){throw new AssertionError("unowned event");}
                    public void sound(BlockPos p,String sound){throw new AssertionError("sound");}
                    public void blockChanged(BlockPos p){throw new AssertionError("fluid edit");}
                },new Random(0),1,2,false,false,false);
                bref[0]=new LiveBlockUpdates(play,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);
                physics.residentFluids(new LiveFluidCurrents(play,fluids));
                physics.farmlandDraw(()->{rng.nextFloat();draws.incrementAndGet();});
                physics.nativeProjectileSplashSound(sound->{throw new AssertionError("unowned sound "+sound);});
                physics.nativeGroundPosts(event->{eq(event.source(),new UUID(1785,id));eq(event.supportState(),floor);posts.add(event.event());});
                physics.nativeBouncePosts(event->{eq(event.source(),new UUID(1785,id));posts.add("minecraft:bounce");});
                var items=admit(id,physics,disk,clock);
                sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,0,0);
                var holders=items.loadedColumns();
                if(id==1&&mode==3&&!cold){
                    var saved=row(shape,id,mode,noGravity).children();
                    eq(physics.nativeItemShelfCold(LiveItemEntities.savedPosition(saved.get("Pos")),LiveItemEntities.strictSavedVector(saved.get("Motion")),true),true);
                    // Adjacent ordinary stone and empty vertical space do
                    // not borrow the actual shelf contact/cold receipt.
                    eq(physics.nativeItemShelfCold(new Vec3(5.5,64,5.5),new Vec3(0,0,0),true),false);
                    eq(physics.nativeItemShelfCold(new Vec3(8.5,65.6,8.5),new Vec3(0,0,0),true),false);
                }
                for(int turn=1;turn<=8;turn++){
                    if(cold&&turn==4){
                        items.unload(COL);disk=new ItemEntityAnvil(root.resolve("entities"));items=admit(id,physics,disk,clock);
                    }
                    clock.set(turn);sim.tickAt(false,turn,0);items.tick(List.of(COL),turn,2);items.flush(turn,()->{});
                    compare(source.get(turn-1),disk,items,rng,posts,floor);
                    eq(draws.get(),0);posts.clear();eq(items.loadedColumns(),holders);
                    var reopened=new ItemEntityAnvil(root.resolve("entities"));eq(reopened.read(COL).entities(),disk.read(COL).entities());
                }
            }
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;
        try(var in=Objects.requireNonNull(StockItemShelfContactOwnerTest.class.getResourceAsStream("stock-item-shelf-contact-source.tsv"))){
            rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
        }
        eq(rows.size(),1024);int frames=0;
        for(int shape=0;shape<8;shape++)for(int id=1;id<=2;id++)for(int mode=0;mode<4;mode++)for(boolean cold:List.of(false,true)){
            final int sh=shape,identity=id,m=mode;
            if(args.length>0&&shape!=Integer.parseInt(args[0]))continue;
            var wanted=rows.stream().filter(r->Integer.parseInt(r[0])==sh&&Integer.parseInt(r[1])==identity&&Integer.parseInt(r[2])==m&&Boolean.parseBoolean(r[3])==cold).toList();
            run(shape,id,mode,cold,id%2==0,wanted);frames+=wanted.size();
        }
        System.out.println(frames+" actual native shelf contact/cold physical item rows");
    }
}
