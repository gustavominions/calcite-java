package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Real native Cow/Mooshroom goal, path, controls, body travel and voice
 * ownership through held physical Anvil and ordinary tempting roster. */
public final class StockGroundJumpOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3171,70),PLAYER=new UUID(3171,100);
    private static final Vec3 START=new Vec3(8.5,64,8.5),ZERO=new Vec3(0,0,0);
    private static final int WHEAT=StockItemData.id("minecraft:wheat");
    private static void eq(Object a,Object b,String note){if(!Objects.equals(a,b))throw new AssertionError(note+": "+a+" != "+b);}
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static CompoundTag initial(String species,int mode,boolean silent){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+species));
        f.put("UUID",LiveItemEntities.uuidTag(ID));f.put("Pos",vec(START));
        f.put("Motion",vec(mode==3?new Vec3(.03,-.08,-.04):new Vec3(0,-.08,0)));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(mode==3?170:0),new FloatTag(0))));
        f.put("OnGround",new ByteTag((byte)1));f.put("Health",new FloatTag(10));f.put("Age",new IntTag(0));
        f.put("ForcedAge",new IntTag(0));f.put("InLove",new IntTag(0));f.put("DeathTime",new ShortTag((short)0));f.put("HurtTime",new ShortTag((short)0));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("PortalCooldown",new IntTag(0));
        f.put("Invulnerable",new ByteTag((byte)0));f.put("fall_distance",new DoubleTag(0));f.put("AbsorptionAmount",new FloatTag(0));
        f.put("current_impulse_context_reset_grace_time",new IntTag(0));f.put("CanPickUpLoot",new ByteTag((byte)0));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("LeftHanded",new ByteTag((byte)0));
        if(species.equals("mooshroom"))f.put("Type",new StringTag("red"));
        if(silent)f.put("Silent",new ByteTag((byte)1));return new CompoundTag(f);
    }
    private static void feed(LiveItemEntities owner,double x,double z){
        var at=new Vec3(x,x>=10?65:64,z);var p=new Snapshot(new Physics(at,ZERO,true,false,false,false,null,false),new Angles(0,0),
                Profile.SURVIVAL,at,at,ZERO,0,0,0,false,0,true,false);
        owner.followSnowballs(PLAYER,100,p,WHEAT,-1);
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,RegionCounters.Seeds seeds,
                                        boolean selected,List<ResidentIdleAmbient.Sound> sounds,List<LiveItemPhysics.GroundLanding> posts,
                                        boolean uncertain)throws Exception{
        var play=new LivePlayWorld(level,true,e->{throw new AssertionError("terrain publication");});
        var shapes=MovementShapeCatalog.builtin();var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,false);
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("terrain drop");}
            public void event(BlockPos p,int id,int n){throw new AssertionError("terrain event");}
            public void sound(BlockPos p,String id){throw new AssertionError("terrain sound");}
            public void blockChanged(BlockPos p){throw new AssertionError("terrain edit");}
        },new Random(1),1,2,false,true,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));if(posts!=null)physics.nativeGroundPosts(posts::add);
        var o=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
        if(selected){var r=new StockConstructorReservations(seeds,0);if(uncertain)r.uncertain();o.bindNativeSavedConstructorReservations(r);}
        else o.bindBodySeeds(seeds,()->0L);
        o.bindResidentIdleAmbient(sounds::add);o.sunBurning(()->false);
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){var c=new ChunkPos(x,z);if(level.full(c).isPresent())o.activate(c);}
        return o;
    }
    private static long raw(double d){return Double.doubleToRawLongBits(d);}
    private static long num(String n){return Long.parseUnsignedLong(n);}
    private static int fnum(String n){return Integer.parseUnsignedInt(n);}
    private static double value(String n){return Double.longBitsToDouble(num(n));}
    private static int run(TicketedStockLevel level,Path root,List<String[]> rows,boolean selected)throws Exception{
        var first=rows.getFirst();String species=first[0];int mode=Integer.parseInt(first[1]),startId=Integer.parseInt(first[2]);
        boolean silent=startId==2;var input=initial(species,mode,silent);
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(input),0,()->{});
        var ids=new AtomicInteger(startId-1);var seeds=new RegionCounters.Seeds(1785L,0);
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new ArrayList<LiveItemPhysics.GroundLanding>();
        var o=owner(level,disk,ids,seeds,selected,sounds,posts,false);var previous=disk.read(COL).entities();
        var holders=o.loadedColumns();int count=0;
        for(var s:rows){
            int t=Integer.parseInt(s[3]),id=Integer.parseInt(s[4]);String note=species+"/"+mode+"/"+startId+"/"+selected+"/"+t;
            if(ids.get()!=id){
                o.unload(COL);disk=new ItemEntityAnvil(root);o=owner(level,disk,ids,seeds,selected,sounds,posts,false);
                eq(disk.read(COL).entities(),previous,note+" exact cold body");
            }
            eq(ids.get(),id,note+" constructor");
            Vec3 before=o.mobViews().getFirst().position();
            eq(raw(before.x()),num(s[5]),note+" physical entry x");eq(raw(before.y()),num(s[6]),note+" physical entry y");eq(raw(before.z()),num(s[7]),note+" physical entry z");
            feed(o,value(s[8]),value(s[9]));sounds.clear();posts.clear();
            o.tick(List.of(COL),Map.of(COL,1L),t,2);o.flush(t,()->{});
            var live=o.mobViews().getFirst();var p=live.position();var v=live.velocity();
            var got=new double[]{p.x(),p.y(),p.z(),v.x(),v.y(),v.z()};
            for(int i=0;i<6;i++)eq(raw(got[i]),num(s[10+i]),note+" native feet/delta "+i+" exact "+o.nativeGroundMotion(ID));
            eq(Float.floatToRawIntBits(live.yaw()),fnum(s[16]),note+" yaw");
            eq(Float.floatToRawIntBits(live.pitch()),fnum(s[17]),note+" pitch");
            eq(Float.floatToRawIntBits(live.headYaw()),fnum(s[18]),note+" head yaw");
            eq(live.ground(),Boolean.parseBoolean(s[19]),note+" grounded");
            eq(o.nativeGroundMotion(ID),true,note+" continuous native motion");
            eq(o.bodyRandomState(ID).orElseThrow().seed(),num(s[21]),note+" exact body stream");
            eq(o.residentIdleTicks(ID),Integer.parseInt(s[22]),note+" native no-action");
            eq(o.residentTemptTarget(ID),Integer.parseInt(s[23])==100?PLAYER:null,note+" native selected player");
            var path=o.nativeGroundFollow(ID);
            eq(path.next(),Integer.parseInt(s[25]),note+" actual path index");
            eq(path.made(),Long.parseLong(s[26]),note+" actual paths made");
            eq(sounds.size(),Integer.parseInt(s[29]),note+" sound count");
            int steps=0;
            for(int i=0;i<sounds.size();i++){
                var sound=sounds.get(i);String name=s[30+i*3];
                if(name.endsWith(".step"))steps++;
                eq(sound.kind().name(),"minecraft:"+name,note+" sound name");
                eq(Float.floatToRawIntBits(sound.kind().volume()),fnum(s[31+i*3]),note+" volume");
                eq(Float.floatToRawIntBits(sound.pitch()),fnum(s[32+i*3]),note+" pitch");
            }
            int land=Integer.parseInt(s[28]),stepCount=Integer.parseInt(s[27]);
            eq(posts.size(),stepCount+land,note+" native posts total");
            eq(posts.stream().filter(event->event.event().equals("minecraft:hit_ground")).count(),(long)land,note+" exact native landing events");
            eq(posts.stream().filter(event->event.event().equals("minecraft:step")).count(),(long)stepCount,note+" exact native step events");
            if(stepCount!=0&&land!=0)eq(posts.stream().map(LiveItemPhysics.GroundLanding::event).toList(),
                    List.of("minecraft:step","minecraft:hit_ground"),note+" ordered native posts");
            if(!silent)eq(stepCount,steps,note+" audible native steps");
            int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
            for(var event:posts){
                eq(event.source(),ID,note+" event identity");
                eq(event.feet(),p,note+" event position");
                eq(event.supportState(),stone,note+" event standing block");
            }
            previous=new ItemEntityAnvil(root).read(COL).entities();var saved=previous.getFirst().children();
            eq(saved.get("Pos"),vec(p),note+" physical position");eq(saved.get("Motion"),vec(v),note+" physical delta");
            eq(saved.get("fall_distance"),new DoubleTag(value(s[20])),note+" native physical fall");
            eq(saved.get("Rotation"),new ListTag(5,List.of(new FloatTag(live.yaw()),new FloatTag(live.pitch()))),note+" physical rotation");
            eq(saved.get("Health"),new FloatTag(10),note+" health");eq(o.loadedColumns(),holders,note+" no new holder");
            count++;
        }
        o.unload(COL);o=owner(level,new ItemEntityAnvil(root),ids,seeds,selected,sounds,posts,false);
        eq(new ItemEntityAnvil(root).read(COL).entities(),previous,"physical cold final body");
        return count;
    }
    private static void coldAirRefusal(TicketedStockLevel level,Path root,List<String[]> rows)throws Exception{
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(initial("cow",0,false)),0,()->{});
        var ids=new AtomicInteger();var seeds=new RegionCounters.Seeds(1785L,0);
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new ArrayList<LiveItemPhysics.GroundLanding>();
        var o=owner(level,disk,ids,seeds,true,sounds,posts,false);
        for(var s:rows){
            int t=Integer.parseInt(s[3]);feed(o,value(s[8]),value(s[9]));
            o.tick(List.of(COL),Map.of(COL,1L),t,2);o.flush(t,()->{});
            if(!Boolean.parseBoolean(s[19])){
                eq(o.nativeGroundMotion(ID),true,"actual native aerial turn");
                var before=new ItemEntityAnvil(root).read(COL).entities();
                o.unload(COL);o=owner(level,new ItemEntityAnvil(root),ids,seeds,true,sounds,posts,false);
                eq(new ItemEntityAnvil(root).read(COL).entities(),before,"midair cold exact physical body");
                eq(o.nativeGroundMotion(ID),false,"no reconstructed jump control/RNG history from saved midair body");
                eq(o.nativeGroundFollow(ID),null,"no reconstructed path from saved midair body");
                return;
            }
        }
        throw new AssertionError("no actual jump before cold reopen");
    }
    public static void main(String...args)throws Exception{
        var cases=new LinkedHashMap<String,List<String[]>>();
        try(var in=Objects.requireNonNull(StockGroundJumpOwnerTest.class.getResourceAsStream("stock-ground-jump-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var s=line.split(" ");eq(s.length,30+3*Integer.parseInt(s[29]),"native columns");
                cases.computeIfAbsent(s[0]+"/"+s[1]+"/"+s[2],ignored->new ArrayList<>()).add(s);
            }
        }
        var root=Files.createTempDirectory("stock-ground-jump");int frames=0;
        try{
            var store=new StockAnimalStepOwnerTest.Store(root.resolve("terrain"),false,false);
            var registry=VanillaWorldRegistries.v26_4_1().blockStates();
            int stone=registry.decode(new StringTag("minecraft:stone"));
            for(int x=0;x<=1;x++)for(int z=-1;z<=1;z++){
                var c=new ChunkPos(x,z);store.load(c);
                var doc=store.read(c).orElseThrow();
                var step=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);
                for(int xp=0;xp<16;xp++)for(int zp=0;zp<16;zp++)
                    if(c.x()*16+xp>=10)step.set(xp,0,zp,stone);
                var changed=doc.withSection(ChunkSectionNbt.create(4).withPalette(step.kind(),registry,step));
                var tags=new LinkedHashMap<>(changed.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
                store.write(changed.withTag(new CompoundTag(tags)));
            }
            try(var level=TicketedStockReadinessTest.level(store);var hold=level.holdSpawn(COL)){
                level.settleBetweenTicks();
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){var c=new ChunkPos(x,z);level.startWork(c,true);level.startWork(c,false);}
                level.settleBetweenTicks();
                for(var e:cases.entrySet()){
                    if(args.length>0&&!e.getKey().startsWith(args[0]))continue;
                    for(boolean selected:new boolean[]{false,true})
                        frames+=run(level,root.resolve(e.getKey().replace('/','-')+"-"+selected),e.getValue(),selected);
                }
                if(args.length==0)coldAirRefusal(level,root.resolve("cold-air"),cases.get("cow/0/1"));
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        if(args.length==0){eq(cases.size(),12,"native routes");eq(frames,1056,"native frames");}
        System.out.println("stock ground jump: "+frames+" native physical frames");
    }
}
