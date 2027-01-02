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
public final class StockTerraceFollowParentOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3171,74);
    private static final Vec3 START=new Vec3(5.5,64,8.5);
    private static void eq(Object a,Object b,String note){if(!Objects.equals(a,b))throw new AssertionError(note+": "+a+" != "+b);}
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static String family(int species){return switch(species){
        case 0->"minecraft:mooshroom";case 1->"minecraft:pig";case 2->"minecraft:chicken";case 3->"minecraft:sheep";case 4->"minecraft:cow";
        default->throw new IllegalArgumentException();
    };}
    private static float health(int species){return species==2?4:species==3?8:10;}
    private static float width(int species,boolean baby){return species==2?(baby?.3F:.4F):baby?.45F:.9F;}
    private static float height(int species,boolean baby){return switch(species){
        case 1->baby?.45F:.9F;case 2->baby?.4F:.7F;case 3->baby?.65F:1.3F;default->baby?.7F:1.4F;
    };}
    private static CompoundTag initial(int species,int mode,boolean silent,int adult){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag(family(species)));
        if(species==0)f.put("Type",new StringTag("brown"));
        if(species==2){f.put("EggLayTime",new IntTag(9999));f.put("IsChickenJockey",new ByteTag((byte)0));}
        if(species==3){f.put("Sheared",new ByteTag((byte)(adult==0?1:0)));f.put("Color",new ByteTag((byte)4));}
        f.put("UUID",LiveItemEntities.uuidTag(ID));f.put("Pos",vec(START));
        f.put("Motion",vec(new Vec3(0,-.08,0)));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("OnGround",new ByteTag((byte)1));f.put("Health",new FloatTag(health(species)));f.put("Age",new IntTag(0));
        f.put("ForcedAge",new IntTag(0));f.put("InLove",new IntTag(0));f.put("DeathTime",new ShortTag((short)0));f.put("HurtTime",new ShortTag((short)0));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("PortalCooldown",new IntTag(0));
        f.put("Invulnerable",new ByteTag((byte)0));f.put("fall_distance",new DoubleTag(0));f.put("AbsorptionAmount",new FloatTag(0));
        f.put("current_impulse_context_reset_grace_time",new IntTag(0));f.put("CanPickUpLoot",new ByteTag((byte)0));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("LeftHanded",new ByteTag((byte)0));
        if(adult==0){
            f.put("Age",new IntTag(switch(mode){case 5->-1200;case 6->-100;case 7->-500;case 8->-1230;case 2->-5;default->-6000;}));
            if(silent)f.put("Silent",new ByteTag((byte)1));
        }else{
            f.put("UUID",LiveItemEntities.uuidTag(new UUID(3171,74+adult)));
            double x=adult==1?(mode==3?8.4:mode==1?12.5:mode==4?13.8:12.6):5.5,z=adult==1?8.5:1.5;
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
    private static final class Stats {
        final int[] speciesFrames=new int[5];
        int starts,meals,concurrentMeals,concurrentStarts,steps,cold,withdrawals,grown,mealGrowth,air,followingAir,landings;
    }
    private static int run(TicketedStockLevel level,Path root,List<String[]> rows,boolean selected,Stats stats,int scene)throws Exception{
        int mode=Integer.parseInt(rows.getFirst()[0]),startId=Integer.parseInt(rows.getFirst()[1]);
        var first=rows.getFirst();int species=Integer.parseInt(first[first.length-9]);long base=Long.parseLong(first[first.length-8]);
        int stop=species==3?(startId==1?(scene==0?41:42):(scene==0?49:47)):
                startId==2?8:species==1?(scene==0?36:38):(scene==0?41:43);
        int adults=mode>=5?0:mode==1?2:1;boolean silent=startId==2&&mode==1;
        var initial=new ArrayList<CompoundTag>();for(int i=0;i<=adults;i++)initial.add(initial(species,mode,silent,i));
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,initial,0,()->{});
        var ids=new AtomicInteger(startId-1);var seeds=new RegionCounters.Seeds(base,0);
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new ArrayList<LiveItemPhysics.GroundLanding>();
        var o=owner(level,disk,ids,seeds,selected,sounds,posts,false);var previous=disk.read(COL).entities();
        var holders=o.loadedColumns();int count=0,localTick=0;
        long requests=0;
        for(var s:rows){
            int t=Integer.parseInt(s[2]),id=Integer.parseInt(s[3]);String note=family(species)+"/"+mode+"/"+startId+"/"+base+"/"+selected+"/"+t;
            if(ids.get()!=id+adults){
                o.unload(COL);disk=new ItemEntityAnvil(root);o=owner(level,disk,ids,seeds,selected,sounds,posts,false);
                eq(disk.read(COL).entities(),previous,note+" exact cold cohort");stats.cold++;localTick=0;requests=0;
            }
            eq(ids.get(),id+adults,note+" constructor");
            var old=o.mobViews().stream().filter(v->v.uuid().equals(ID)).findFirst().orElseThrow();
            eq(old.entity(),id,note+" actual child constructor");localTick++;sounds.clear();posts.clear();
            o.tick(List.of(COL),Map.of(COL,1L),t,2);o.flush(t,()->{});
            var live=o.mobViews().stream().filter(v->v.uuid().equals(ID)).findFirst().orElseThrow();var p=live.position();var v=live.velocity();
            var state=o.nativeFollowParent(ID);
            if(t==stop){
                eq(state,null,note+" exact held withdrawal");
                if(stop==8){
                    // The ten-choice prefix includes an unproved raw
                    // path-type-cache seam even though the ultimately
                    // selected native target itself is interior.
                    eq(Boolean.parseBoolean(s[21]),true,note+" native lower Stroll selected");
                }else{
                    var nativeEnd=new Vec3(value(s[4]),value(s[5]),value(s[6]));var b=old.position();
                    double w=width(species,old.baby()),h=height(species,old.baby());
                    var body=new calcite.game.Aabb(b.x()-w/2,b.y(),b.z()-w/2,b.x()+w/2,b.y()+h,b.z()+w/2);
                    var shell=LiveItemEntities.dryCarryShell(body.sweep(nativeEnd.x()-b.x(),nativeEnd.y()-b.y(),nativeEnd.z()-b.z())).inflate(0,1,0);
                    boolean overlap=false;
                    for(var adult:o.mobViews())if(!adult.uuid().equals(ID)){
                        var q=adult.position();double aw=(double)width(species,false)/2;
                        overlap|=shell.intersects(new calcite.game.Aabb(q.x()-aw,q.y(),q.z()-aw,q.x()+aw,q.y()+height(species,false),q.z()+aw));
                    }
                    eq(overlap,true,note+" actual existing peer shell refuses closer travel");
                }
                eq(posts.size(),0,note+" no fabricated native event");
                eq(o.loadedColumns(),holders,note+" no new admitted holder");
                o.tick(List.of(COL),Map.of(COL,1L),t+1,2);o.flush(t+1,()->{});
                eq(o.nativeFollowParent(ID),null,note+" no restart from partial native stream");
                previous=disk.read(COL).entities();o.unload(COL);
                eq(new ItemEntityAnvil(root).read(COL).entities(),previous,note+" actual cold cohort retained");
                stats.withdrawals++;stats.cold++;return count;
            }
            if(state==null)throw new AssertionError(note+" unexpectedly lost exact held parent source");
            var got=new double[]{p.x(),p.y(),p.z(),v.x(),v.y(),v.z()};
            for(int i=0;i<6;i++)eq(raw(got[i]),num(s[4+i]),note+" native feet/delta "+i);
            eq(Float.floatToRawIntBits(live.yaw()),fnum(s[10]),note+" yaw");eq(Float.floatToRawIntBits(live.pitch()),fnum(s[11]),note+" pitch");
            eq(Float.floatToRawIntBits(live.headYaw()),fnum(s[12]),note+" head yaw");eq(live.ground(),Boolean.parseBoolean(s[13]),note+" grounded");
            eq(o.bodyRandomState(ID).orElseThrow().seed(),num(s[15]),note+" exact body stream");
            eq(o.residentIdleTicks(ID),Integer.parseInt(s[16]),note+" native no-action");
            int eatingStart=Integer.parseInt(s[s.length-5]),mealCount=Integer.parseInt(s[s.length-4]);
            eq(state.eating(),Boolean.parseBoolean(s[s.length-7]),note+" native EatBlock running");
            eq(state.eatRemaining(),Integer.parseInt(s[s.length-6]),note+" native EatBlock remaining");
            if(species==3)eq(live.sheared(),Boolean.parseBoolean(s[s.length-3]),note+" native wool");
            eq(live.grazing()-old.grazing(),(long)eatingStart,note+" native eating start event sequence");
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
            int landings=Integer.parseInt(s[s.length-1]);
            eq(posts.size(),Integer.parseInt(s[27])+mealCount+landings,note+" exact native step/meal/landing posts");
            if(!silent)eq(Integer.parseInt(s[27]),steps,note+" audible native steps");
            int grass=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:grass_block"));
            for(int k=0;k<posts.size();k++){
                var event=posts.get(k);eq(event.source(),ID,note+" event identity");
                if(k<mealCount){
                    eq(event.event(),"minecraft:eat",note+" native pretravel meal event");
                    eq(event.feet(),old.position(),note+" native meal source");
                    eq(event.supportState(),-1,note+" meal no block state");
                    eq(event.height(),height(species,old.baby()),note+" meal source body before growth");
                }else{
                    eq(event.event(),k-mealCount<Integer.parseInt(s[27])?"minecraft:step":"minecraft:hit_ground",note+" event");
                    eq(event.feet(),p,note+" event position");eq(event.supportState(),grass,note+" support");
                }
            }
            previous=new ItemEntityAnvil(root).read(COL).entities();
            eq(previous.size(),adults+1,note+" actual saved cohort");
            var saved=previous.stream().filter(row->LiveItemEntities.uuidTag(ID).equals(row.children().get("UUID"))).findFirst().orElseThrow().children();
            eq(saved.get("Pos"),vec(p),note+" physical position");eq(saved.get("Motion"),vec(v),note+" physical delta");
            eq(saved.get("fall_distance"),new DoubleTag(value(s[14])),note+" native physical fall");
            eq(saved.get("Rotation"),new ListTag(5,List.of(new FloatTag(live.yaw()),new FloatTag(live.pitch()))),note+" physical rotation");
            eq(saved.get("Health"),new FloatTag(health(species)),note+" health");eq(saved.get("Age"),new IntTag(Integer.parseInt(s[17])),note+" actual natural age");
            if(species==2)eq(saved.get("EggLayTime"),new IntTag(Integer.parseInt(s[s.length-2])),note+" native child egg timer");
            if(species==3)eq(saved.get("Sheared"),new ByteTag((byte)(live.sheared()?1:0)),note+" physical wool");
            eq(live.baby(),Integer.parseInt(s[17])<0,note+" physical body size generation");
            for(int j=1;j<=adults;j++){
                var uid=new UUID(3171,74+j);var expectedParent=initial(species,mode,silent,j).children();
                var actualParent=previous.stream().filter(row->LiveItemEntities.uuidTag(uid).equals(row.children().get("UUID"))).findFirst().orElseThrow().children();
                eq(actualParent.get("Pos"),expectedParent.get("Pos"),note+" actual still parent position");
                eq(actualParent.get("Motion"),expectedParent.get("Motion"),note+" actual still parent velocity");
                eq(actualParent.get("Age"),new IntTag(0),note+" parent age");
                if(species==2)eq(actualParent.get("EggLayTime"),new IntTag(9999-t),note+" native still adult egg timer");
            }
            eq(o.loadedColumns(),holders,note+" no new holder");count++;
            stats.speciesFrames[species]++;stats.starts+=eatingStart;stats.meals+=mealCount;
            if(state.parent()!=null){stats.concurrentMeals+=mealCount;stats.concurrentStarts+=eatingStart;}
            stats.landings+=landings;if(!live.ground()){stats.air++;if(state.parent()!=null)stats.followingAir++;}
            stats.steps+=Integer.parseInt(s[27]);if(old.baby()&&!live.baby()){stats.grown++;if(mealCount>0)stats.mealGrowth++;}
        }
        o.unload(COL);o=owner(level,new ItemEntityAnvil(root),ids,seeds,selected,sounds,posts,false);
        eq(new ItemEntityAnvil(root).read(COL).entities(),previous,"physical cold final cohort");stats.cold++;return count;
    }
    private static int floorY(int scene,int x){
        boolean ridge=scene<2?x>=7&&x<=9:x>=10&&x<=11;
        return ridge?(scene%2==0?64:62):63;
    }
    public static void main(String...args)throws Exception{
        var cases=new LinkedHashMap<String,List<String[]>>();
        try(var in=Objects.requireNonNull(StockTerraceFollowParentOwnerTest.class.getResourceAsStream("stock-retained-farm-terrace-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var all=line.split(" ");if(!all[0].equals("parent"))continue;
                var s=Arrays.copyOfRange(all,2,all.length);
                eq(s.length,38+3*Integer.parseInt(s[28]),"native columns");
                cases.computeIfAbsent(all[1]+"/"+s[s.length-9]+"/"+s[1]+"/"+s[s.length-8],ignored->new ArrayList<>()).add(s);
            }
        }
        int frames=0;var stats=new Stats();
        var root=Files.createTempDirectory("stock-retained-farm-terrace");
        try{
            for(int scene=0;scene<2;scene++){
                String prefix=scene+"/";
                if(args.length>0&&!args[0].startsWith(prefix))continue;
                var store=new StockAnimalStepOwnerTest.Store(root.resolve("terrain"+scene),false,false);
                var registry=VanillaWorldRegistries.v26_4_1().blockStates();int grass=registry.decode(new StringTag("minecraft:grass_block"));
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                    var c=new ChunkPos(x,z);store.load(c);var doc=store.read(c).orElseThrow();
                    var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);
                    var upper=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);
                    for(int xp=0;xp<16;xp++)for(int zp=0;zp<16;zp++)for(int y=60;y<=floorY(scene,x*16+xp);y++)
                        (y>=64?upper:floor).set(xp,y&15,zp,grass);
                    var changed=doc.withSection(ChunkSectionNbt.create(3).withPalette(floor.kind(),registry,floor))
                            .withSection(ChunkSectionNbt.create(4).withPalette(upper.kind(),registry,upper));
                    var tags=new LinkedHashMap<>(changed.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
                    store.write(changed.withTag(new CompoundTag(tags)));
                }
                try(var level=TicketedStockReadinessTest.level(store);var hold=level.holdSpawn(COL)){
                    level.settleBetweenTicks();
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){var c=new ChunkPos(x,z);level.startWork(c,true);level.startWork(c,false);}
                    level.settleBetweenTicks();
                    for(var e:cases.entrySet()){
                        if(!e.getKey().startsWith(prefix)||args.length>0&&!e.getKey().startsWith(args[0]))continue;
                        for(boolean selected:new boolean[]{false,true}){
                            frames+=run(level,root.resolve(e.getKey().replace('/','-')+"-"+selected),e.getValue(),selected,stats,scene);
                        }
                        System.out.println(e.getKey()+" finished");
                    }
                }
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        if(args.length==0){
            eq(cases.size(),16,"native path routes");eq(frames,906,"native accepted frames");
            eq(stats.air,198,"native airborne frames");eq(stats.followingAir,136,"native airborne parent frames");
            eq(stats.landings,28,"native landings");eq(stats.meals,4,"native lamb meals");eq(stats.withdrawals,32,"prior peer/cache withdrawals");
        }
        System.out.println("stock retained parent terrace: "+frames+" exact native physical frames; "+stats.air+" airborne, "
                +stats.followingAir+" following while airborne, "+stats.landings+" landings, "+stats.meals+" meals, "+stats.withdrawals+" preserved withdrawals");
    }
}
