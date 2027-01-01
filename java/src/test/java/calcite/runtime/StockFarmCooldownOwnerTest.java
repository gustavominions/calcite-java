package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Exact native post-breeding adult cooldown, with no new breeding or movement authority. */
public final class StockFarmCooldownOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3171,79);
    private static final Vec3 START=new Vec3(8.5,64,8.5);
    private static final List<String> SPECIES=List.of("cow","mooshroom","pig","chicken","sheep");
    private static void eq(Object a,Object b,String note){if(!Objects.equals(a,b))throw new AssertionError(note+": "+a+" != "+b);}
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static float health(String species){return species.equals("sheep")?8:species.equals("chicken")?4:10;}
    private static CompoundTag initial(String species,int cooldown){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+species));f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("Pos",vec(START));f.put("Motion",vec(new Vec3(0,-.08,0)));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("OnGround",new ByteTag((byte)1));f.put("Health",new FloatTag(health(species)));f.put("Age",new IntTag(cooldown));
        f.put("ForcedAge",new IntTag(0));f.put("InLove",new IntTag(0));f.put("DeathTime",new ShortTag((short)0));f.put("HurtTime",new ShortTag((short)0));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("PortalCooldown",new IntTag(0));
        f.put("Invulnerable",new ByteTag((byte)0));f.put("fall_distance",new DoubleTag(0));f.put("AbsorptionAmount",new FloatTag(0));
        f.put("current_impulse_context_reset_grace_time",new IntTag(0));f.put("CanPickUpLoot",new ByteTag((byte)0));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("LeftHanded",new ByteTag((byte)0));
        if(species.equals("chicken")){f.put("EggLayTime",new IntTag(9000));f.put("IsChickenJockey",new ByteTag((byte)0));}
        if(species.equals("sheep")){f.put("Sheared",new ByteTag((byte)1));f.put("Color",new ByteTag((byte)5));}
        if(species.equals("mooshroom"))f.put("Type",new StringTag("brown"));
        return new CompoundTag(f);
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,RegionCounters.Seeds seeds,
                                        boolean selected,List<ResidentIdleAmbient.Sound> sounds,List<LiveItemPhysics.GroundLanding> posts,
                                        boolean uncertain)throws Exception{
        return owner(level,disk,ids,seeds,selected,sounds,posts,uncertain,false);
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,RegionCounters.Seeds seeds,
                                         boolean selected,List<ResidentIdleAmbient.Sound> sounds,List<LiveItemPhysics.GroundLanding> posts,
                                         boolean uncertain,boolean grief)throws Exception{
        var play=new LivePlayWorld(level,true,e->{throw new AssertionError("terrain publication");});
        var shapes=MovementShapeCatalog.builtin();var physics=new LiveItemPhysics(level,shapes,-64,320,play,grief,false);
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
        o.breedingSpawn(v->{throw new AssertionError("new birth authority");});
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){var c=new ChunkPos(x,z);if(level.full(c).isPresent())o.activate(c);}
        return o;
    }
    private static long raw(double d){return Double.doubleToRawLongBits(d);}
    private static long num(String n){return Long.parseUnsignedLong(n);}
    private static int fnum(String n){return Integer.parseUnsignedInt(n);}
    private static double value(String n){return Double.longBitsToDouble(num(n));}

    private static StockPigStroll.State state(LiveItemEntities o,String species){
        return switch(species){
            case "chicken" -> {var v=o.nativeChickenTravel(ID);yield v==null?null:v.stroll();}
            case "sheep" -> {var v=o.nativeSheepTravel(ID);yield v==null?null:v.stroll();}
            default -> o.nativeFarmStroll(ID);
        };
    }
    private static final class Stats {
        int frames,expired,cold,positive,afterExpiry,motions,meals,starts,steps;
        final int[] bySpecies=new int[SPECIES.size()];
    }
    private static void run(TicketedStockLevel level,Path root,List<String[]> rows,boolean selected,Stats stats)throws Exception{
        var first=rows.getFirst();String species=first[0];int startId=Integer.parseInt(first[1]),cooldown=Integer.parseInt(first[3]);
        long base=Long.parseLong(first[2]);
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(initial(species,cooldown)),0,()->{});
        var ids=new AtomicInteger(startId-1);var seeds=new RegionCounters.Seeds(base,0);
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new ArrayList<LiveItemPhysics.GroundLanding>();
        var o=owner(level,disk,ids,seeds,selected,sounds,posts,false);var previous=disk.read(COL).entities();
        var holders=o.loadedColumns();int oldAge=cooldown;
        for(var s:rows){
            int t=Integer.parseInt(s[5]),id=Integer.parseInt(s[6]);String note=species+"/"+startId+"/"+cooldown+"/"+selected+"/"+t;
            if(ids.get()!=id){
                o.unload(COL);disk=new ItemEntityAnvil(root);o=owner(level,disk,ids,seeds,selected,sounds,posts,false);
                eq(disk.read(COL).entities(),previous,note+" exact mid-cooldown cold save");stats.cold++;
            }
            eq(ids.get(),id,note+" actual constructor");
            var old=o.mobViews().getFirst();sounds.clear();posts.clear();
            o.tick(List.of(COL),Map.of(COL,1L),t,2);o.flush(t,()->{});
            var lower=state(o,species);
            if(lower==null)throw new AssertionError(note+" ordinary cooldown body withdrew");
            var live=o.mobViews().getFirst();var p=live.position();var v=live.velocity();
            eq(live.entity(),id,note+" native id");eq(live.baby(),false,note+" adult throughout");
            var got=new double[]{p.x(),p.y(),p.z(),v.x(),v.y(),v.z()};
            for(int i=0;i<6;i++)eq(raw(got[i]),num(s[7+i]),note+" native feet/delta "+i);
            eq(Float.floatToRawIntBits(live.yaw()),fnum(s[13]),note+" yaw");eq(Float.floatToRawIntBits(live.pitch()),fnum(s[14]),note+" pitch");
            eq(Float.floatToRawIntBits(live.headYaw()),fnum(s[15]),note+" head yaw");eq(live.ground(),Boolean.parseBoolean(s[16]),note+" ground");
            eq(o.bodyRandomState(ID).orElseThrow().seed(),num(s[18]),note+" body seed");
            eq(o.residentIdleTicks(ID),Integer.parseInt(s[19]),note+" no-action");
            eq(lower.running(),Boolean.parseBoolean(s[22]),note+" Stroll active");var target=lower.target();
            eq(raw(target==null?0:target.x()+.5),num(s[23]),note+" target x");eq(raw(target==null?0:target.y()),num(s[24]),note+" target y");
            eq(raw(target==null?0:target.z()+.5),num(s[25]),note+" target z");
            eq(lower.nav().view().next(),Integer.parseInt(s[26]),note+" path cursor");eq(lower.nav().view().made(),Long.parseLong(s[27]),note+" paths");
            if(species.equals("sheep")){
                var eat=o.nativeSheepTravel(ID);eq(eat.running(),Boolean.parseBoolean(s[28]),note+" eating");
                eq(eat.remaining(),Integer.parseInt(s[29]),note+" EatBlock timer");eq(live.sheared(),Boolean.parseBoolean(s[31]),note+" wool");
                eq(live.grazing()-old.grazing(),Long.parseLong(s[30]),note+" event 10");stats.starts+=Integer.parseInt(s[30]);
            }
            previous=new ItemEntityAnvil(root).read(COL).entities();eq(previous.size(),1,note+" no fabricated offspring");
            var saved=previous.getFirst().children();
            eq(saved.get("Pos"),vec(p),note+" physical coordinates");eq(saved.get("Motion"),vec(v),note+" physical motion");
            eq(saved.get("fall_distance"),new DoubleTag(value(s[17])),note+" physical fall");
            eq(saved.get("Rotation"),new ListTag(5,List.of(new FloatTag(live.yaw()),new FloatTag(live.pitch()))),note+" physical rotation");
            eq(saved.get("Health"),new FloatTag(health(species)),note+" health");
            int age=Integer.parseInt(s[20]);eq(saved.get("Age"),new IntTag(age),note+" native physical adult cooldown");
            eq(saved.get("InLove"),new IntTag(Integer.parseInt(s[21])),note+" love remains disabled");
            eq(saved.get("ForcedAge"),new IntTag(0),note+" no forced age");
            if(species.equals("chicken"))eq(saved.get("EggLayTime"),new IntTag(Integer.parseInt(s[32])),note+" independent egg timer");
            if(species.equals("sheep"))eq(saved.get("Sheared"),new ByteTag((byte)(live.sheared()?1:0)),note+" physical wool");
            int events=Integer.parseInt(s[33]),heard=Integer.parseInt(s[34]);eq(s.length,35+events+heard*6,note+" native fields");
            eq(posts.size(),events,note+" exact ordered events");
            int grass=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:grass_block"));
            for(int i=0;i<events;i++){
                var post=posts.get(i);String name=s[35+i];eq(post.event(),name,note+" event");eq(post.source(),ID,note+" source");
                eq(post.feet(),name.equals("minecraft:eat")?old.position():p,note+" event position");
                eq(post.supportState(),name.equals("minecraft:eat")||name.equals("minecraft:flap")?-1:grass,note+" event support");
                if(name.equals("minecraft:eat"))stats.meals++;if(name.equals("minecraft:step"))stats.steps++;
            }
            eq(sounds.size(),heard,note+" exact ordered sounds");
            for(int i=0;i<heard;i++){
                var sound=sounds.get(i);int k=35+events+i*6;
                eq(sound.kind().name(),"minecraft:"+s[k],note+" sound");
                eq(Float.floatToRawIntBits(sound.kind().volume()),fnum(s[k+1]),note+" volume");
                eq(Float.floatToRawIntBits(sound.pitch()),fnum(s[k+2]),note+" pitch");
                eq(sound.at(),new Vec3(value(s[k+3]),value(s[k+4]),value(s[k+5])),note+" sound position");
            }
            eq(o.loadedColumns(),holders,note+" unchanged holders");
            if(age>0)stats.positive++;else stats.afterExpiry++;
            if(oldAge>0&&age==0)stats.expired++;oldAge=age;
            if(!p.equals(old.position()))stats.motions++;
            stats.bySpecies[SPECIES.indexOf(species)]++;stats.frames++;
        }
        o.unload(COL);o=owner(level,new ItemEntityAnvil(root),ids,seeds,selected,sounds,posts,false);
        eq(new ItemEntityAnvil(root).read(COL).entities(),previous,"cold physical final adult");
        eq(vec(o.mobViews().getFirst().position()),previous.getFirst().children().get("Pos"),"cold live feet");
        stats.cold++;
    }
    private static void refusals(TicketedStockLevel level,Path root)throws Exception{
        for(String control:List.of("outside-cooldown","forced-age","in-love","saved-kin-cause","untyped-age","airborne","two-residents","griefing")){
            String species=control.equals("griefing")?"sheep":"pig";
            var fields=new LinkedHashMap<>(initial(species,25).children());
            switch(control){
                case "outside-cooldown" -> fields.put("Age",new IntTag(6001));
                case "forced-age" -> fields.put("ForcedAge",new IntTag(17));
                case "in-love" -> fields.put("InLove",new IntTag(25));
                case "saved-kin-cause" -> fields.put("LoveCause",LiveItemEntities.uuidTag(new UUID(201,3)));
                case "untyped-age" -> fields.put("Age",new ShortTag((short)25));
                case "airborne" -> {fields.put("OnGround",new ByteTag((byte)0));fields.put("Pos",vec(new Vec3(8.5,66.5,8.5)));}
                default -> {}
            }
            var rows=new ArrayList<CompoundTag>();rows.add(new CompoundTag(fields));
            if(control.equals("two-residents")){
                var peer=new LinkedHashMap<>(fields);peer.put("UUID",LiveItemEntities.uuidTag(new UUID(3171,80)));
                peer.put("Pos",vec(new Vec3(11.5,64,8.5)));rows.add(new CompoundTag(peer));
            }
            var disk=new ItemEntityAnvil(root.resolve(control));disk.initializeIfAbsent(COL,rows,0,()->{});
            var o=owner(level,disk,new AtomicInteger(3982),new RegionCounters.Seeds(1785L,0),true,
                    new ArrayList<>(),new ArrayList<>(),false,control.equals("griefing"));
            var held=o.loadedColumns();
            if(!control.equals("two-residents"))eq(state(o,species),null,control+" construction remains outside owner");
            o.tick(List.of(COL),Map.of(COL,1L),1,2);o.flush(1,()->{});
            eq(state(o,species),null,control+" existing fence");
            eq(disk.read(COL).entities().size(),rows.size(),control+" original bodies retained");
            eq(o.loadedColumns(),held,control+" no holder admission");
            o.unload(COL);
        }
    }
    public static void main(String...args)throws Exception{
        var cases=new LinkedHashMap<String,List<String[]>>();
        try(var in=Objects.requireNonNull(StockFarmCooldownOwnerTest.class.getResourceAsStream("stock-farm-cooldown-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var s=line.split(" ");cases.computeIfAbsent(String.join("/",Arrays.copyOfRange(s,0,5)),ignored->new ArrayList<>()).add(s);
            }
        }
        var root=Files.createTempDirectory("stock-farm-cooldown");var stats=new Stats();
        try{
            var store=new StockAnimalStepOwnerTest.Store(root.resolve("terrain"),false,false);
            var registry=VanillaWorldRegistries.v26_4_1().blockStates();int grass=registry.decode(new StringTag("minecraft:grass_block"));
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                var c=new ChunkPos(x,z);store.load(c);var doc=store.read(c).orElseThrow();var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);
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
                    for(boolean selected:new boolean[]{false,true})run(level,root.resolve(e.getKey().replace('/','-')+"-"+selected),e.getValue(),selected,stats);
                }
                if(args.length==0)refusals(level,root.resolve("guard-controls"));
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        if(args.length==0){
            eq(cases.size(),15,"native routes");eq(stats.frames,2400,"all native physical frames");
            eq(stats.expired,20,"native zero crossings");eq(stats.cold,40,"native/physical cold reopens");
            if(stats.meals==0||stats.motions==0||stats.steps==0)throw new AssertionError("missing actual movement and sheep meals");
        }
        System.out.println("stock farm cooldown "+stats.frames+" frames "+Arrays.toString(stats.bySpecies)+", "+stats.positive+" positive and "+stats.afterExpiry+" expired-clock frames, "+
                stats.expired+" zero crossings, "+stats.cold+" cold reopens, "+stats.motions+" moves, "+stats.steps+" steps, "+stats.starts+" eat starts and "+stats.meals+" meals");
    }
}
