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
public final class StockGroundPigStrollOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3171,73);
    private static final Vec3 START=new Vec3(8.5,64,8.5);
    private static void eq(Object a,Object b,String note){if(!Objects.equals(a,b))throw new AssertionError(note+": "+a+" != "+b);}
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static CompoundTag initial(boolean silent){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:pig"));
        f.put("UUID",LiveItemEntities.uuidTag(ID));f.put("Pos",vec(START));
        f.put("Motion",vec(new Vec3(0,-.08,0)));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("OnGround",new ByteTag((byte)1));f.put("Health",new FloatTag(10));f.put("Age",new IntTag(0));
        f.put("ForcedAge",new IntTag(0));f.put("InLove",new IntTag(0));f.put("DeathTime",new ShortTag((short)0));f.put("HurtTime",new ShortTag((short)0));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("PortalCooldown",new IntTag(0));
        f.put("Invulnerable",new ByteTag((byte)0));f.put("fall_distance",new DoubleTag(0));f.put("AbsorptionAmount",new FloatTag(0));
        f.put("current_impulse_context_reset_grace_time",new IntTag(0));f.put("CanPickUpLoot",new ByteTag((byte)0));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("LeftHanded",new ByteTag((byte)0));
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
        int startId=Integer.parseInt(rows.getFirst()[0]);boolean silent=startId==2652;
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(initial(silent)),0,()->{});
        var ids=new AtomicInteger(startId-1);var seeds=new RegionCounters.Seeds(1785L,0);
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new ArrayList<LiveItemPhysics.GroundLanding>();
        var o=owner(level,disk,ids,seeds,selected,sounds,posts,false);var previous=disk.read(COL).entities();
        var holders=o.loadedColumns();int count=0;
        for(var s:rows){
            int t=Integer.parseInt(s[1]),id=Integer.parseInt(s[2]);String note=startId+"/"+selected+"/"+t;
            if(ids.get()!=id){
                o.unload(COL);disk=new ItemEntityAnvil(root);o=owner(level,disk,ids,seeds,selected,sounds,posts,false);
                eq(disk.read(COL).entities(),previous,note+" exact cold body");
            }
            eq(ids.get(),id,note+" constructor");sounds.clear();posts.clear();
            o.tick(List.of(COL),Map.of(COL,1L),t,2);o.flush(t,()->{});
            var live=o.mobViews().getFirst();var p=live.position();var v=live.velocity();
            var state=o.nativePigStroll(ID);
            if(state==null)throw new AssertionError(note+" lost native grounded Stroll receipt");
            var got=new double[]{p.x(),p.y(),p.z(),v.x(),v.y(),v.z()};
            for(int i=0;i<6;i++)eq(raw(got[i]),num(s[3+i]),note+" native feet/delta "+i);
            eq(Float.floatToRawIntBits(live.yaw()),fnum(s[9]),note+" yaw");
            eq(Float.floatToRawIntBits(live.pitch()),fnum(s[10]),note+" pitch");eq(Float.floatToRawIntBits(live.headYaw()),fnum(s[11]),note+" head yaw");
            eq(live.ground(),Boolean.parseBoolean(s[12]),note+" grounded");
            eq(o.bodyRandomState(ID).orElseThrow().seed(),num(s[14]),note+" exact body stream");
            eq(o.residentIdleTicks(ID),Integer.parseInt(s[15]),note+" native no-action");
            eq(state.running(),Boolean.parseBoolean(s[16]),note+" native Stroll running");
            var target=state.target();
            eq(raw(target==null?0:target.x()+.5),num(s[17]),note+" target x");eq(raw(target==null?0:target.y()),num(s[18]),note+" target y");
            eq(raw(target==null?0:target.z()+.5),num(s[19]),note+" target z");
            eq(state.nav().view().next(),Integer.parseInt(s[20]),note+" native path cursor");
            eq(state.nav().view().made(),Long.parseLong(s[21]),note+" native paths made");
            eq(sounds.size(),Integer.parseInt(s[23]),note+" sound count");
            int steps=0;
            for(int i=0;i<sounds.size();i++){
                var sound=sounds.get(i);String name=s[24+i*3];
                if(name.endsWith(".step"))steps++;
                eq(sound.kind().name(),"minecraft:"+name,note+" sound name");
                eq(Float.floatToRawIntBits(sound.kind().volume()),fnum(s[25+i*3]),note+" volume");
                eq(Float.floatToRawIntBits(sound.pitch()),fnum(s[26+i*3]),note+" pitch");
            }
            eq(posts.size(),Integer.parseInt(s[22]),note+" exact native step events");
            if(!silent)eq(posts.size(),steps,note+" audible native steps");
            int grass=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:grass_block"));
            for(var event:posts){
                eq(event.event(),"minecraft:step",note+" source event");
                eq(event.source(),ID,note+" event identity");eq(event.feet(),p,note+" event position");
                eq(event.supportState(),grass,note+" event standing block");
            }
            previous=new ItemEntityAnvil(root).read(COL).entities();var saved=previous.getFirst().children();
            eq(saved.get("Pos"),vec(p),note+" physical position");eq(saved.get("Motion"),vec(v),note+" physical delta");
            eq(saved.get("fall_distance"),new DoubleTag(value(s[13])),note+" native physical fall");
            eq(saved.get("Rotation"),new ListTag(5,List.of(new FloatTag(live.yaw()),new FloatTag(live.pitch()))),note+" physical rotation");
            eq(saved.get("Health"),new FloatTag(10),note+" health");eq(o.loadedColumns(),holders,note+" no new holder");
            count++;
        }
        o.unload(COL);o=owner(level,new ItemEntityAnvil(root),ids,seeds,selected,sounds,posts,false);
        eq(new ItemEntityAnvil(root).read(COL).entities(),previous,"physical cold final body");
        return count;
    }
    private static void cacheProjection(){
        var cache=new NativeResidentChunkReads();var stamps=new HashMap<Long,Long>();
        for(int x=0;x<6;x++)stamps.put(new ChunkPos(x,0).pack(),1L);
        java.util.function.LongUnaryOperator current=k->stamps.getOrDefault(k,0L);
        for(int x=0;x<4;x++)cache.peekFull(new ChunkPos(x,0).pack(),current);
        var before=cache.statusSlots();
        var prefix=new NativeResidentChunkReads.Plan(current);prefix.load(new BlockPos(4*16,64,0));
        eq(cache.allFullAfter(prefix,current,new long[]{new ChunkPos(4,0).pack(),new ChunkPos(3,0).pack()}),true,
                "projected complete seam hits");
        eq(cache.allFullAfter(prefix,current,new long[]{new ChunkPos(4,0).pack(),new ChunkPos(0,0).pack()}),false,
                "evicted FULL owner does not become a hit");
        eq(cache.statusSlots(),before,"projection does not mutate actual cache");
        var pending=new ArrayList<Long>();cache.drain(current,pending::add);
        eq(pending,List.of(),"projection publishes no UNKNOWN");
        stamps.put(new ChunkPos(4,0).pack(),2L);
        eq(cache.allFullAfter(prefix,current,new long[]{new ChunkPos(4,0).pack()}),false,"stale projected receipt");
    }
    private static void withdrawal(TicketedStockLevel level,StockAnimalStepOwnerTest.Store store,Path root)throws Exception{
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(initial(false)),0,()->{});
        var ids=new AtomicInteger(1360);var seeds=new RegionCounters.Seeds(1785L,0);
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new ArrayList<LiveItemPhysics.GroundLanding>();
        var o=owner(level,disk,ids,seeds,true,sounds,posts,false);
        o.tick(List.of(COL),Map.of(COL,1L),1,2);o.flush(1,()->{});
        var active=o.nativePigStroll(ID);
        eq(active!=null&&active.running()&&!active.nav().done(),true,"real active native Stroll");
        int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
        var edit=new LivePlayWorld(level,true,e->{});
        var cell=new BlockPos(14,64,14);
        eq(edit.replace(cell,stone).isPresent(),true,"actual off-path terrain edit");
        eq(SavedChunkFeed.decodeStock(store.read(COL).orElseThrow(),StockAnimalStepOwnerTest.BOUNDS)
                .world().block(14,64,14),stone,"actual cold terrain edit");
        posts.clear();o.tick(List.of(COL),Map.of(COL,1L),2,2);o.flush(2,()->{});
        eq(o.nativePigStroll(ID),null,"changed held geometry retires path lifetime");
        eq(posts.size(),0,"no invented native STEP");
        o.tick(List.of(COL),Map.of(COL,1L),3,2);o.flush(3,()->{});
        eq(o.nativePigStroll(ID),null,"partially unknown path/body stream never restarts");
        eq(new ItemEntityAnvil(root).read(COL).entities().size(),1,"ordinary physical body retained");
    }
    public static void main(String...args)throws Exception{
        var cases=new LinkedHashMap<String,List<String[]>>();
        try(var in=Objects.requireNonNull(StockGroundPigStrollOwnerTest.class.getResourceAsStream("stock-ground-pig-stroll-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var s=line.split(" ");eq(s.length,24+3*Integer.parseInt(s[23]),"native columns");
                cases.computeIfAbsent(s[0],ignored->new ArrayList<>()).add(s);
            }
        }
        var root=Files.createTempDirectory("stock-pig-stroll");int frames=0;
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
                if(args.length==0){cacheProjection();withdrawal(level,store,root.resolve("withdrawal"));}
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        if(args.length==0){eq(cases.size(),6,"native routes");eq(frames,1200,"native frames");}
        System.out.println("stock ground pig Stroll: "+frames+" native physical frames");
    }
}
