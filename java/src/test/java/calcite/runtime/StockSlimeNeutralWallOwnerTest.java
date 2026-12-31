package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual active ordinary saved cube, native full-cube side collision,
 * corner/ledge, native signed restitution and retained body saves. */
public final class StockSlimeNeutralWallOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(1785,71);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int STONE=REG.blockStates().decode(new StringTag("minecraft:stone"));
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static int i(String s){return Integer.parseInt(s);}
    private static long bits(double d){return Double.doubleToRawLongBits(d);}
    private static long raw(String s){return Long.parseUnsignedLong(s);}
    private static int fb(float f){return Float.floatToRawIntBits(f);}
    private static int fr(String s){return Integer.parseUnsignedInt(s);}
    private static CompoundTag row(int size,int mode){
        var f=new LinkedHashMap<>(StockSavedSlimeOwnerTest.row(size,mode==3,false).children());
        f.remove("NoAI");f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("Pos",vec(new Vec3(8.5,mode==3?64:65.5,8.5)));
        f.put("Motion",vec(switch(mode){
            case 0 -> new Vec3(1.45,-.10,0);
            case 1 -> new Vec3(-1.45,-.10,0);
            case 2 -> new Vec3(1.45,-.10,1.45);
            default -> new Vec3(0,-0.0784000015258789,1.45);
        }));
        f.put("wasOnGround",new ByteTag((byte)(mode==3?1:0)));f.put("PersistenceRequired",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static void terrain(StockAnimalStepOwnerTest.Store store,int mode)throws Exception{
        for(int cx=-1;cx<=1;cx++)for(int cz=-1;cz<=1;cz++){
            var pos=new ChunkPos(cx,cz);store.load(pos);var doc=store.read(pos).orElseThrow();
            var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
            boolean mixed=false;
            for(int x=0;x<16;x++)for(int z=0;z<16;z++){
                int gx=(cx<<4)+x,gz=(cz<<4)+z;
                boolean wall=switch(mode){case 0->gx==12;case 1->gx==4;case 2->gx==12||gz==12;default->gz>=12;};
                if(wall){for(int y=64;y<=(mode==3?64:68);y++)palette.set(x,y&15,z,STONE);mixed=true;}
            }
            if(mixed)store.write(doc.withSection(ChunkSectionNbt.create(4).withPalette(palette.kind(),REG.blockStates(),palette)));
        }
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,long seed,
            List<ResidentIdleAmbient.Sound> sounds,List<LiveItemPhysics.GroundLanding> posts,boolean reserved)throws Exception{
        var play=new LivePlayWorld(level,true,e->{throw new AssertionError("unexpected terrain publication");});
        var shapes=MovementShapeCatalog.builtin();
        var liquids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("terrain drop");}
            public void event(BlockPos p,int id,int n){throw new AssertionError("terrain event");}
            public void sound(BlockPos p,String id){throw new AssertionError("terrain sound");}
            public void blockChanged(BlockPos p){throw new AssertionError("terrain edit");}
        },new Random(0),1,2,false,true,true);
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,false);
        physics.residentFluids(new LiveFluidCurrents(play,liquids));physics.nativeGroundPosts(posts::add);
        var o=new LiveItemEntities(physics,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
        // Actual saved cube admission requires the constructor reservations
        // route; don't broaden it for a new detached test helper.
        if(!reserved)throw new AssertionError("slime saved-owner reservation required");
        o.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(seed,0),0));
        o.bindResidentIdleAmbient(sounds::add);
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
            var p=new ChunkPos(x,z);if(level.full(p).isPresent())o.activate(p);
        }
        return o;
    }
    private static boolean oneFootColumn(String[] s,int size){
        double x=Double.longBitsToDouble(raw(s[4])),z=Double.longBitsToDouble(raw(s[6])),r=(.52F*size)/2F;
        return (((int)Math.floor(x-r))>>4)==(((int)Math.floor(x+r))>>4)
                &&(((int)Math.floor(z-r))>>4)==(((int)Math.floor(z+r))>>4);
    }
    private static int[] run(Path root,List<String[]> rows)throws Exception{
        var first=rows.getFirst();int mode=i(first[0]),size=i(first[1]);long seed=Long.parseLong(first[2]);
        var store=new StockAnimalStepOwnerTest.Store(root.resolve("terrain"),false,false);
        terrain(store,mode);
        try(var level=TicketedStockReadinessTest.level(store);var held=level.holdSpawn(COL)){
            level.settleBetweenTicks();
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                var pos=new ChunkPos(x,z);level.startWork(pos,true);level.startWork(pos,false);
            }
            level.settleBetweenTicks();
            var disk=new ItemEntityAnvil(root.resolve("entities"));disk.initializeIfAbsent(COL,List.of(row(size,mode)),0,()->{});
            var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new ArrayList<LiveItemPhysics.GroundLanding>();
            var o=owner(level,disk,seed,sounds,posts,true);
            eq(o.mobViews().size(),1,"ordinary saved owner initially admitted");
            var demand=Set.copyOf(level.fullDemand());
            int frames=0,hits=0,steps=0,lands=0,zeroes=0,refusals=0;
            Vec3 lastPosition=o.mobViews().getFirst().position();
            for(var s:rows){
                int tick=i(s[3]);String why=mode+"/"+size+"/"+seed+"/"+tick;
                sounds.clear();posts.clear();
                // The source may cross the foot/support column seam.
                // Its actual known held path is not authority to invent
                // the retained support cache key for a STEP here.
                if(!oneFootColumn(s,size)){
                    var before=disk.read(COL).entities();
                    o.tick(List.of(COL),Map.of(COL,1L),tick,2);o.flush(tick,()->{});
                    eq(o.mobViews().size(),0,why+" unsupported foot-column emission retires");
                    eq(disk.read(COL).entities(),before,why+" unchanged actual saved body");
                    eq(posts.isEmpty(),true,why+" no fabricated seam event");
                    eq(sounds.isEmpty(),true,why+" no speculative seam sound");
                    refusals++;break;
                }
                o.tick(List.of(COL),Map.of(COL,1L),tick,2);o.flush(tick,()->{});
                eq(o.mobViews().size(),1,why+" actual active owner retained");
                var body=o.mobViews().getFirst();var p=body.position();var v=body.velocity();
                double[] values={p.x(),p.y(),p.z(),v.x(),v.y(),v.z()};
                for(int k=0;k<6;k++)eq(bits(values[k]),raw(s[4+k]),why+" native motion "+k);
                eq(body.ground(),Boolean.parseBoolean(s[11]),why+" native on_ground");
                eq(o.bodyRandomState(ID).orElseThrow().seed(),raw(s[12]),why+" native body random");
                eq(fb(body.yaw()),fr(s[14]),why+" native body rot");
                eq(fb(body.pitch()),fr(s[15]),why+" native pitch");
                eq(fb(body.headYaw()),fr(s[16]),why+" native head rotation");
                eq(body.health(),(float)(size*size),why+" no false damage");
                eq(fr(s[18]),fb(.6F),why+" native stock step height");
                hits+=Boolean.parseBoolean(s[17])?1:0;
                if(bits(v.x())==Long.MIN_VALUE)zeroes++;if(bits(v.z())==Long.MIN_VALUE)zeroes++;
                int soundCount=i(s[19]);eq(sounds.size(),soundCount,why+" native sounds");
                int j=20;
                for(var sound:sounds){
                    eq(sound.kind().name(),"minecraft:"+s[j++],why+" native sound");
                    eq(fb(sound.kind().volume()),fr(s[j++]),why+" volume");
                    eq(fb(sound.pitch()),fr(s[j++]),why+" pitch");
                    eq(bits(sound.at().x()),raw(s[j++]),why+" sound x");
                    eq(bits(sound.at().y()),raw(s[j++]),why+" sound y");
                    eq(bits(sound.at().z()),raw(s[j++]),why+" sound z");
                }
                int events=i(s[j++]);eq(posts.size(),events,why+" actual native movement event receipts");
                for(var post:posts){
                    eq(post.source(),ID,why+" event actual UUID");
                    eq(post.event(),s[j++],why+" native event");
                    eq(post.feet(),p,why+" source bearing event origin");
                    eq(post.supportState(),STONE,why+" actual stone support");
                    if(post.event().equals("minecraft:step"))steps++;else lands++;
                }
                var save=disk.read(COL).entities().getFirst().children();
                eq(save.get("Pos"),vec(p),why+" actual disk position");
                eq(save.get("Motion"),vec(v),why+" actual disk velocity");
                eq(bits(((DoubleTag)save.get("fall_distance")).value()),raw(s[10]),why+" native fall distance");
                eq(save.get("wasOnGround"),new ByteTag((byte)(body.ground()?1:0)),why+" native cube landing state");
                eq(Set.copyOf(level.fullDemand()),demand,why+" no new holder");
                frames++;lastPosition=p;
            }
            var before=disk.read(COL).entities();var position=lastPosition;
            o.unload(COL);
            o=owner(level,new ItemEntityAnvil(root.resolve("entities")),seed,sounds,posts,true);
            eq(o.mobViews().size(),1,"cold same ordinary saved owner");
            eq(o.mobViews().getFirst().position(),position,"cold actual position");
            eq(new ItemEntityAnvil(root.resolve("entities")).read(COL).entities(),before,"cold physical entity row");
            // Actual unexpected effect material invalidates the complete
            // held shell and returns the unchanged last saved body.
            var at=new BlockPos((int)Math.floor(position.x()),(int)Math.floor(position.y()),(int)Math.floor(position.z()));
            var cell=level.editable(COL).orElseThrow().world();
            int prev=cell.block(at.x()&15,at.y(),at.z()&15);
            cell.setBlock(at.x()&15,at.y(),at.z()&15,REG.blockStates().decode(new StringTag("minecraft:cobweb")));
            o.tick(List.of(COL),Map.of(COL,1L),frames+1,2);o.flush(frames+1,()->{});
            eq(o.mobViews().size(),0,"unexpected inside shape retires exact owner");
            eq(disk.read(COL).entities().getFirst().children().get("Pos"),vec(position),"no speculative body motion on withdrawal");
            cell.setBlock(at.x()&15,at.y(),at.z()&15,prev);
            return new int[]{frames,hits,steps,lands,zeroes,refusals};
        }
    }
    public static void main(String[] args)throws Exception{
        var source=args.length==1?Files.readAllLines(Path.of(args[0])):
                new String(Objects.requireNonNull(StockSlimeNeutralWallOwnerTest.class.getResourceAsStream("stock-slime-neutral-wall-source.tsv"))
                        .readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList();
        var routes=new LinkedHashMap<String,List<String[]>>();
        for(var line:source){var s=line.split(" ");routes.computeIfAbsent(s[0]+"/"+s[1]+"/"+s[2],ignored->new ArrayList<>()).add(s);}
        var root=Files.createTempDirectory("stock-slime-neutral-wall");int[] totals=new int[6];
        try{for(var entry:routes.entrySet()){
            var result=run(root.resolve(entry.getKey().replace('/','-')),entry.getValue());
            for(int i=0;i<totals.length;i++)totals[i]+=result[i];
        }}finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        if(args.length==0){
            eq(routes.size(),24,"complete source routes");
            eq(Arrays.toString(totals),"[636, 89, 37, 42, 79, 2]","complete native physical witness");
        }
        System.out.println("native ordinary slime neutral wall: "+Arrays.toString(totals)+" frames, side hits, steps, landings, signed zeros, unowned seam controls; "+routes.size()+" physical cold reopens");
    }
}
