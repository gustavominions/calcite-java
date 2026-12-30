package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual native FollowParent through held stock kin, path, live body and physical saves. */
public final class StockGroundFollowParentOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3171,74);
    private static final Vec3 START=new Vec3(5.5,64,8.5);
    private static void eq(Object a,Object b,String note){if(!Objects.equals(a,b))throw new AssertionError(note+": "+a+" != "+b);}
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static CompoundTag initial(int mode,boolean silent,int adult){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:cow"));
        f.put("UUID",LiveItemEntities.uuidTag(ID));f.put("Pos",vec(START));
        f.put("Motion",vec(new Vec3(0,-.08,0)));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("OnGround",new ByteTag((byte)1));f.put("Health",new FloatTag(10));f.put("Age",new IntTag(0));
        f.put("ForcedAge",new IntTag(0));f.put("InLove",new IntTag(0));f.put("DeathTime",new ShortTag((short)0));f.put("HurtTime",new ShortTag((short)0));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("PortalCooldown",new IntTag(0));
        f.put("Invulnerable",new ByteTag((byte)0));f.put("fall_distance",new DoubleTag(0));f.put("AbsorptionAmount",new FloatTag(0));
        f.put("current_impulse_context_reset_grace_time",new IntTag(0));f.put("CanPickUpLoot",new ByteTag((byte)0));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("LeftHanded",new ByteTag((byte)0));
        if(adult==0){
            f.put("Age",new IntTag(mode==2?-5:-600));
            if(silent)f.put("Silent",new ByteTag((byte)1));
        }else{
            f.put("UUID",LiveItemEntities.uuidTag(new UUID(3171,74+adult)));
            double x=adult==1?(mode==3?8.4:mode==1?12.5:12.6):5.5,z=adult==1?8.5:1.5;
            f.put("Pos",vec(new Vec3(x,64,z)));f.put("Motion",vec(new Vec3(0,0,0)));
            f.put("OnGround",new ByteTag((byte)0));f.put("NoAI",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)1));
            f.put("Silent",new ByteTag((byte)1));
        }
        return new CompoundTag(f);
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
        int mode=Integer.parseInt(rows.getFirst()[0]),startId=Integer.parseInt(rows.getFirst()[1]);
        int adults=mode==1?2:1;boolean silent=startId==2&&mode==1;
        var initial=new ArrayList<CompoundTag>();for(int i=0;i<=adults;i++)initial.add(initial(mode,silent,i));
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,initial,0,()->{});
        var ids=new AtomicInteger(startId-1);var seeds=new RegionCounters.Seeds(1785L,0);
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new ArrayList<LiveItemPhysics.GroundLanding>();
        var o=owner(level,disk,ids,seeds,selected,sounds,posts,false);var previous=disk.read(COL).entities();
        var holders=o.loadedColumns();int count=0,localTick=0;
        long requests=0;
        for(var s:rows){
            int t=Integer.parseInt(s[2]),id=Integer.parseInt(s[3]);String note=mode+"/"+startId+"/"+selected+"/"+t;
            if(ids.get()!=id+adults){
                o.unload(COL);disk=new ItemEntityAnvil(root);o=owner(level,disk,ids,seeds,selected,sounds,posts,false);
                eq(disk.read(COL).entities(),previous,note+" exact cold cohort");localTick=0;requests=0;
            }
            eq(ids.get(),id+adults,note+" constructor");
            var old=o.mobViews().stream().filter(v->v.uuid().equals(ID)).findFirst().orElseThrow();
            eq(old.entity(),id,note+" actual child constructor");localTick++;sounds.clear();posts.clear();
            o.tick(List.of(COL),Map.of(COL,1L),t,2);o.flush(t,()->{});
            var live=o.mobViews().stream().filter(v->v.uuid().equals(ID)).findFirst().orElseThrow();var p=live.position();var v=live.velocity();
            var state=o.nativeFollowParent(ID);
            if(state==null){
                // Only the existing physical collider shell can withdraw
                // this otherwise exact cohort as the child approaches.
                var nativeEnd=new Vec3(value(s[4]),value(s[5]),value(s[6]));
                var b=old.position();double w=old.baby()?.45F:.9F,h=old.baby()?.7F:1.4F;
                var body=new calcite.game.Aabb(b.x()-w/2,b.y(),b.z()-w/2,b.x()+w/2,b.y()+h,b.z()+w/2);
                var shell=LiveItemEntities.dryCarryShell(body.sweep(nativeEnd.x()-b.x(),nativeEnd.y()-b.y(),nativeEnd.z()-b.z())).inflate(0,1,0);
                boolean overlap=false;
                for(var adult:o.mobViews())if(!adult.uuid().equals(ID)){
                    var q=adult.position();double aw=(double).9F/2;
                    overlap|=shell.intersects(new calcite.game.Aabb(q.x()-aw,q.y(),q.z()-aw,q.x()+aw,q.y()+1.4F,q.z()+aw));
                }
                eq(overlap,true,note+" actual held peer guard withdrawal");
                o.tick(List.of(COL),Map.of(COL,1L),t+1,2);o.flush(t+1,()->{});
                eq(o.nativeFollowParent(ID),null,note+" no restart of incomplete receipt");
                eq(new ItemEntityAnvil(root).read(COL).entities().size(),adults+1,note+" physical cohort retained");
                return count;
            }
            var got=new double[]{p.x(),p.y(),p.z(),v.x(),v.y(),v.z()};
            for(int i=0;i<6;i++)eq(raw(got[i]),num(s[4+i]),note+" native feet/delta "+i);
            eq(Float.floatToRawIntBits(live.yaw()),fnum(s[10]),note+" yaw");eq(Float.floatToRawIntBits(live.pitch()),fnum(s[11]),note+" pitch");
            eq(Float.floatToRawIntBits(live.headYaw()),fnum(s[12]),note+" head yaw");eq(live.ground(),Boolean.parseBoolean(s[13]),note+" grounded");
            eq(o.bodyRandomState(ID).orElseThrow().seed(),num(s[15]),note+" exact body stream");
            eq(o.residentIdleTicks(ID),Integer.parseInt(s[16]),note+" native no-action");
            int parent=Integer.parseInt(s[19]);UUID expected=parent<0?null:new UUID(3171,74+parent-id);
            eq(state.parent(),expected,note+" native actual held parent");
            eq(state.parent()!=null,Boolean.parseBoolean(s[18]),note+" native parent running");
            eq(state.recalc(),Integer.parseInt(s[20]),note+" native parent recalc");
            if(state.parent()!=null&&(localTick==1||((localTick+id)&1)==0)&&state.recalc()==5)requests++;
            eq(state.requests(),requests,note+" actual parent path request count");
            var roam=state.stroll();eq(roam.running(),Boolean.parseBoolean(s[21]),note+" native lower Stroll running");
            var target=roam.target();eq(raw(target==null?0:target.x()+.5),num(s[22]),note+" Stroll target x");
            eq(raw(target==null?0:target.y()),num(s[23]),note+" Stroll target y");eq(raw(target==null?0:target.z()+.5),num(s[24]),note+" Stroll target z");
            eq(roam.nav().view().next(),Integer.parseInt(s[25]),note+" native path cursor");eq(roam.nav().view().made(),Long.parseLong(s[26]),note+" native paths made");
            eq(sounds.size(),Integer.parseInt(s[28]),note+" sound count");
            int steps=0;
            for(int i=0;i<sounds.size();i++){
                var sound=sounds.get(i);String name=s[29+i*3];if(name.endsWith(".step"))steps++;
                eq(sound.kind().name(),"minecraft:"+name,note+" sound name");eq(Float.floatToRawIntBits(sound.kind().volume()),fnum(s[30+i*3]),note+" volume");
                eq(Float.floatToRawIntBits(sound.pitch()),fnum(s[31+i*3]),note+" pitch");
            }
            eq(posts.size(),Integer.parseInt(s[27]),note+" exact native step posts");
            if(!silent)eq(posts.size(),steps,note+" audible native steps");
            int grass=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:grass_block"));
            for(var event:posts){eq(event.event(),"minecraft:step",note+" event");eq(event.source(),ID,note+" event identity");eq(event.feet(),p,note+" event position");eq(event.supportState(),grass,note+" support");}
            previous=new ItemEntityAnvil(root).read(COL).entities();
            eq(previous.size(),adults+1,note+" actual saved cohort");
            var saved=previous.stream().filter(row->LiveItemEntities.uuidTag(ID).equals(row.children().get("UUID"))).findFirst().orElseThrow().children();
            eq(saved.get("Pos"),vec(p),note+" physical position");eq(saved.get("Motion"),vec(v),note+" physical delta");
            eq(saved.get("fall_distance"),new DoubleTag(value(s[14])),note+" native physical fall");
            eq(saved.get("Rotation"),new ListTag(5,List.of(new FloatTag(live.yaw()),new FloatTag(live.pitch()))),note+" physical rotation");
            eq(saved.get("Health"),new FloatTag(10),note+" health");eq(saved.get("Age"),new IntTag(Integer.parseInt(s[17])),note+" actual natural age");
            eq(live.baby(),Integer.parseInt(s[17])<0,note+" physical body size generation");
            for(int j=1;j<=adults;j++){
                var uid=new UUID(3171,74+j);var expectedParent=initial(mode,silent,j).children();
                var actualParent=previous.stream().filter(row->LiveItemEntities.uuidTag(uid).equals(row.children().get("UUID"))).findFirst().orElseThrow().children();
                eq(actualParent.get("Pos"),expectedParent.get("Pos"),note+" actual still parent position");
                eq(actualParent.get("Motion"),expectedParent.get("Motion"),note+" actual still parent velocity");
                eq(actualParent.get("Age"),new IntTag(0),note+" parent age");
            }
            eq(o.loadedColumns(),holders,note+" no new holder");count++;
        }
        o.unload(COL);o=owner(level,new ItemEntityAnvil(root),ids,seeds,selected,sounds,posts,false);
        eq(new ItemEntityAnvil(root).read(COL).entities(),previous,"physical cold final cohort");return count;
    }
    public static void main(String...args)throws Exception{
        var cases=new LinkedHashMap<String,List<String[]>>();
        try(var in=Objects.requireNonNull(StockGroundFollowParentOwnerTest.class.getResourceAsStream("stock-ground-follow-parent-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var s=line.split(" ");eq(s.length,29+3*Integer.parseInt(s[28]),"native columns");
                cases.computeIfAbsent(s[0]+"/"+s[1],ignored->new ArrayList<>()).add(s);
            }
        }
        var root=Files.createTempDirectory("stock-follow-parent");int frames=0;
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
                        frames+=run(level,root.resolve(e.getKey().replace('/','-')+"-"+selected),e.getValue(),selected);
                }

            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        if(args.length==0){eq(cases.size(),9,"native routes");eq(frames,534,"native physical frames");}
        System.out.println("stock ground FollowParent: "+frames+" native physical frames");
    }
}
