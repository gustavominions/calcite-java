package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual ordinary native pig Stroll selection, path and physical body. */
public final class StockFarmTravelOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3171,73);
    private static final Vec3 START=new Vec3(8.5,64,8.5);
    private static void eq(Object a,Object b,String note){if(!Objects.equals(a,b))throw new AssertionError(note+": "+a+" != "+b);}
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static CompoundTag initial(String species,int startId,boolean silent){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+species));
        f.put("UUID",LiveItemEntities.uuidTag(ID));f.put("Pos",vec(START));
        f.put("Motion",vec(new Vec3(0,-.08,0)));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("OnGround",new ByteTag((byte)1));f.put("Health",new FloatTag(10));f.put("Age",new IntTag(0));
        f.put("ForcedAge",new IntTag(0));f.put("InLove",new IntTag(0));f.put("DeathTime",new ShortTag((short)0));f.put("HurtTime",new ShortTag((short)0));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("PortalCooldown",new IntTag(0));
        f.put("Invulnerable",new ByteTag((byte)0));f.put("fall_distance",new DoubleTag(0));f.put("AbsorptionAmount",new FloatTag(0));
        f.put("current_impulse_context_reset_grace_time",new IntTag(0));f.put("CanPickUpLoot",new ByteTag((byte)0));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("LeftHanded",new ByteTag((byte)0));
        Vec3 p,v;
        boolean grounded=startId==3983,nog=startId==2652||startId==1696||startId==5001;
        switch(startId){
            case 1361 -> {p=new Vec3(8.5,66.5,8.5);v=new Vec3(.13,-.29,-.07);}
            case 2562 -> {p=new Vec3(8.5,66.8,8.5);v=new Vec3(-.17,-.22,.11);}
            case 2652 -> {p=new Vec3(8.5,66,8.5);v=new Vec3(.10,.24,.15);}
            case 3983 -> {p=START;v=new Vec3(0,-.08,0);}
            case 120 -> {p=new Vec3(8.5,66.9,8.5);v=new Vec3(-.03,-.35,0);}
            case 1696 -> {p=new Vec3(8.5,66,8.5);v=new Vec3(.4,-.05,-.2);}
            default -> {p=new Vec3(8.5,66,8.5);v=new Vec3(.08,-.05,.04);}
        }
        f.put("Pos",vec(p));f.put("Motion",vec(v));f.put("OnGround",new ByteTag((byte)(grounded?1:0)));
        if(nog)f.put("NoGravity",new ByteTag((byte)1));
        if(silent)f.put("Silent",new ByteTag((byte)1));return new CompoundTag(f);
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
        String species=rows.getFirst()[0];int startId=Integer.parseInt(rows.getFirst()[1]);boolean silent=startId==2652;
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(initial(species,startId,silent)),0,()->{});
        var ids=new AtomicInteger(startId-1);var seeds=new RegionCounters.Seeds(1785L,0);
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new ArrayList<LiveItemPhysics.GroundLanding>();
        var o=owner(level,disk,ids,seeds,selected,sounds,posts,false);var previous=disk.read(COL).entities();
        var holders=o.loadedColumns();int count=0;
        for(var s:rows){
            int t=Integer.parseInt(s[2]),id=Integer.parseInt(s[3]);String note=species+"/"+startId+"/"+selected+"/"+t;
            if(ids.get()!=id){
                o.unload(COL);disk=new ItemEntityAnvil(root);o=owner(level,disk,ids,seeds,selected,sounds,posts,false);
                eq(disk.read(COL).entities(),previous,note+" exact cold body");
            }
            eq(ids.get(),id,note+" constructor");sounds.clear();posts.clear();
            o.tick(List.of(COL),Map.of(COL,1L),t,2);o.flush(t,()->{});
            var live=o.mobViews().getFirst();var p=live.position();var v=live.velocity();
            var state=o.nativeFarmStroll(ID);
            if(startId==1696&&t==72){
                // Actual native positive selection at the corner of two
                // chunk seams. Preserve the current exact-cache boundary:
                // no guessed path-type read or continued private RNG.
                eq(raw(15.5),num(s[18]),note+" native corner target x");
                eq(raw(.5),num(s[20]),note+" native corner target z");
                eq(state,null,note+" unproved corner candidate withdraws");
                eq(posts.size(),0,note+" no fabricated movement event");
                eq(o.loadedColumns(),holders,note+" no added holder");
                previous=new ItemEntityAnvil(root).read(COL).entities();
                eq(previous.size(),1,note+" actual body retained");
                break;
            }
            if(state==null)throw new AssertionError(note+" lost native farm body receipt");
            var got=new double[]{p.x(),p.y(),p.z(),v.x(),v.y(),v.z()};
            for(int i=0;i<6;i++)eq(raw(got[i]),num(s[4+i]),note+" native feet/delta "+i);
            eq(Float.floatToRawIntBits(live.yaw()),fnum(s[10]),note+" yaw");
            eq(Float.floatToRawIntBits(live.pitch()),fnum(s[11]),note+" pitch");eq(Float.floatToRawIntBits(live.headYaw()),fnum(s[12]),note+" head yaw");
            eq(live.ground(),Boolean.parseBoolean(s[13]),note+" grounded");
            eq(o.bodyRandomState(ID).orElseThrow().seed(),num(s[15]),note+" exact body stream");
            eq(o.residentIdleTicks(ID),Integer.parseInt(s[16]),note+" native no-action");
            eq(state.running(),Boolean.parseBoolean(s[17]),note+" native Stroll running");
            var target=state.target();
            eq(raw(target==null?0:target.x()+.5),num(s[18]),note+" target x");eq(raw(target==null?0:target.y()),num(s[19]),note+" target y");
            eq(raw(target==null?0:target.z()+.5),num(s[20]),note+" target z");
            eq(state.nav().view().next(),Integer.parseInt(s[21]),note+" native path cursor");
            eq(state.nav().view().made(),Long.parseLong(s[22]),note+" native paths made");
            eq(raw(species.equals("pig")?.25:(double).2F),num(s[23]),note+" native movement-speed base");
            int events=Integer.parseInt(s[24]),heard=Integer.parseInt(s[25]);
            eq(sounds.size(),heard,note+" sound count");
            for(int i=0;i<sounds.size();i++){
                var sound=sounds.get(i);int row=26+events+i*3;
                eq(sound.kind().name(),"minecraft:"+s[row],note+" sound name");
                eq(Float.floatToRawIntBits(sound.kind().volume()),fnum(s[row+1]),note+" volume");
                eq(Float.floatToRawIntBits(sound.pitch()),fnum(s[row+2]),note+" pitch");
            }
            eq(posts.size(),events,note+" exact native movement events");
            int grass=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:grass_block"));
            for(int i=0;i<events;i++){
                var event=posts.get(i);
                eq(event.event(),s[26+i],note+" source event");
                eq(event.source(),ID,note+" event identity");eq(event.feet(),p,note+" event position");
                eq(event.supportState(),grass,note+" event state");
            }
            previous=new ItemEntityAnvil(root).read(COL).entities();var saved=previous.getFirst().children();
            eq(saved.get("Pos"),vec(p),note+" physical position");eq(saved.get("Motion"),vec(v),note+" physical delta");
            eq(saved.get("fall_distance"),new DoubleTag(value(s[14])),note+" native physical fall");
            eq(saved.get("Rotation"),new ListTag(5,List.of(new FloatTag(live.yaw()),new FloatTag(live.pitch()))),note+" physical rotation");
            eq(saved.get("Health"),new FloatTag(10),note+" health");
            count++;
        }
        o.unload(COL);o=owner(level,new ItemEntityAnvil(root),ids,seeds,selected,sounds,posts,false);
        eq(new ItemEntityAnvil(root).read(COL).entities(),previous,"physical cold final body");
        var finalBody=o.mobViews().getFirst();var cold=previous.getFirst().children();
        eq(vec(finalBody.position()),cold.get("Pos"),"cold live position");
        eq(vec(finalBody.velocity()),cold.get("Motion"),"cold live delta");
        eq(new FloatTag(finalBody.health()),cold.get("Health"),"cold live health");
        return count;
    }
    private static void withdraw(TicketedStockLevel level,Path root)throws Exception{
        var primary=initial("pig",1361,false);var other=new LinkedHashMap<>(primary.children());
        var foreign=new UUID(3172,73);other.put("UUID",LiveItemEntities.uuidTag(foreign));
        other.put("Pos",vec(new Vec3(9.2,66.5,8.5)));
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(primary,new CompoundTag(other)),0,()->{});
        var ids=new AtomicInteger(1360);var seeds=new RegionCounters.Seeds(1785L,0);
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new ArrayList<LiveItemPhysics.GroundLanding>();
        var o=owner(level,disk,ids,seeds,true,sounds,posts,false);var held=o.loadedColumns();
        eq(o.nativeFarmStroll(ID)!=null,true,"ordinary initially exact candidate");
        o.tick(List.of(COL),Map.of(COL,1L),1,2);o.flush(1,()->{});
        eq(o.nativeFarmStroll(ID),null,"unproved peer withdraws flight");
        eq(o.nativeFarmStroll(foreign),null,"unproved peer withdraws second flight");
        eq(posts.size(),0,"no invented stock movement events");
        eq(o.loadedColumns(),held,"no new holder from rejected owner");
        eq(new ItemEntityAnvil(root).read(COL).entities().size(),2,"both actual stock bodies retained");
    }
    public static void main(String...args)throws Exception{
        var cases=new LinkedHashMap<String,List<String[]>>();
        try(var in=Objects.requireNonNull(StockFarmTravelOwnerTest.class.getResourceAsStream("stock-farm-travel-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var s=line.split(" ");eq(s.length,26+Integer.parseInt(s[24])+3*Integer.parseInt(s[25]),"native columns");
                cases.computeIfAbsent(s[0]+"-"+s[1],ignored->new ArrayList<>()).add(s);
            }
        }
        var root=Files.createTempDirectory("stock-farm-travel");int frames=0;
        try{
            var store=new StockAnimalStepOwnerTest.Store(root.resolve("terrain"),false,false);
            var registry=VanillaWorldRegistries.v26_4_1().blockStates();int grass=registry.decode(new StringTag("minecraft:grass_block"));
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                var c=new ChunkPos(x,z);store.load(c);var doc=store.read(c).orElseThrow();
                var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);
                for(int xp=0;xp<16;xp++)for(int zp=0;zp<16;zp++)floor.set(xp,15,zp,grass);
                var changed=doc.withSection(ChunkSectionNbt.create(3).withPalette(floor.kind(),registry,floor));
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
                        frames+=run(level,root.resolve(e.getKey()+"-"+selected),e.getValue(),selected);
                }
                if(args.length==0)withdraw(level,root.resolve("withdrawal"));
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        if(args.length==0){eq(cases.size(),21,"native routes");eq(frames,4026,"native frames");}
        System.out.println("stock farm travel: "+frames+" native physical frames");
    }
}
