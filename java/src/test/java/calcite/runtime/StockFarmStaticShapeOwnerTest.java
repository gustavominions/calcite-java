package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual ordinary adult farm Stroll family on full-cube terraces. */
public final class StockFarmStaticShapeOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3171,78);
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
        if(species.equals("sheep")){
            f.put("Health",new FloatTag(8));f.put("Color",new ByteTag((byte)5));f.put("Sheared",new ByteTag((byte)1));
        }else if(species.equals("chicken")){
            f.put("Health",new FloatTag(4));f.put("EggLayTime",new IntTag(9000));
        }
        if(silent)f.put("Silent",new ByteTag((byte)1));return new CompoundTag(f);
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,RegionCounters.Seeds seeds,
                                        boolean selected,List<ResidentIdleAmbient.Sound> sounds,List<LiveItemPhysics.GroundLanding> posts,
                                        boolean grief,List<LiveChunkEditor.Edit> edits)throws Exception{
        var play=new LivePlayWorld(level,true,edits::add);
        var shapes=MovementShapeCatalog.builtin();var physics=new LiveItemPhysics(level,shapes,-64,320,play,grief,false);
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("terrain drop");}
            public void event(BlockPos p,int id,int n){throw new AssertionError("terrain event");}
            public void sound(BlockPos p,String id){throw new AssertionError("terrain sound");}
            public void blockChanged(BlockPos p){throw new AssertionError("terrain edit");}
        },new Random(1),1,2,false,true,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));if(posts!=null)physics.nativeGroundPosts(posts::add);
        var o=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
        if(selected){var r=new StockConstructorReservations(seeds,0);o.bindNativeSavedConstructorReservations(r);}
        else o.bindBodySeeds(seeds,()->0L);
        o.bindResidentIdleAmbient(sounds::add);o.sunBurning(()->false);
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){var c=new ChunkPos(x,z);if(level.full(c).isPresent())o.activate(c);}
        return o;
    }
    private static long raw(double d){return Double.doubleToRawLongBits(d);}
    private static long num(String n){return Long.parseUnsignedLong(n);}
    private static int fnum(String n){return Integer.parseUnsignedInt(n);}
    private static double value(String n){return Double.longBitsToDouble(num(n));}
    private static final class Stats{
        int half,air,path,about,steps,shapeSteps,shapeLandings,flaps,meals,cold,withdrawals;
    }
    private static int run(TicketedStockLevel level,StockAnimalStepOwnerTest.Store store,Path root,List<String[]> rows,boolean selected,int stop,Stats stats)throws Exception{
        String species=rows.getFirst()[0];boolean sheep=species.equals("sheep"),chicken=species.equals("chicken");int startId=Integer.parseInt(rows.getFirst()[1]);
        boolean silent=startId==1781||startId==2652,grief=false;
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(initial(species,startId,silent)),0,()->{});
        var ids=new AtomicInteger(startId-1);var seeds=new RegionCounters.Seeds(1785L,0);
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new ArrayList<LiveItemPhysics.GroundLanding>();
        var edits=new ArrayList<LiveChunkEditor.Edit>();var changed=new LinkedHashSet<BlockPos>();
        var o=owner(level,disk,ids,seeds,selected,sounds,posts,grief,edits);var previous=disk.read(COL).entities();
        var holders=o.loadedColumns();int count=0,starts=0;
        var registry=VanillaWorldRegistries.v26_4_1().blockStates();
        int grass=registry.decode(new StringTag("minecraft:grass_block")),dirt=registry.decode(new StringTag("minecraft:dirt"));
        for(var s:rows){
            int t=Integer.parseInt(s[2]),id=Integer.parseInt(s[3]);String note=species+"/"+startId+"/"+selected+"/"+t;
            if(ids.get()!=id){
                o.unload(COL);disk=new ItemEntityAnvil(root);o=owner(level,disk,ids,seeds,selected,sounds,posts,grief,edits);
                eq(disk.read(COL).entities(),previous,note+" exact cold body");starts=0;stats.cold++;
            }
            eq(ids.get(),id,note+" constructor");sounds.clear();posts.clear();edits.clear();
            o.tick(List.of(COL),Map.of(COL,1L),t,2);o.flush(t,()->{});
            var live=o.mobViews().getFirst();var p=live.position();var v=live.velocity();
            var travel=sheep?o.nativeSheepTravel(ID):null;
            var wings=chicken?o.nativeChickenTravel(ID):null;
            var state=sheep?(travel==null?null:travel.stroll()):chicken?(wings==null?null:wings.stroll()):o.nativeFarmStroll(ID);
            if(t==stop){
                eq(state,null,note+" exact pre-existing unproved path-cache seam refusal");
                eq(o.loadedColumns(),holders,note+" no new holder");
                eq(posts.size(),0,note+" no fabricated native post");
                eq(edits.size(),0,note+" unchanged actual terrain");
                o.tick(List.of(COL),Map.of(COL,1L),t+1,2);o.flush(t+1,()->{});
                eq(sheep?o.nativeSheepTravel(ID):chicken?o.nativeChickenTravel(ID):o.nativeFarmStroll(ID),null,note+" no partial history restart");
                previous=disk.read(COL).entities();o.unload(COL);
                eq(new ItemEntityAnvil(root).read(COL).entities(),previous,note+" actual cold resident retained");
                stats.withdrawals++;return count;
            }
            if(state==null)throw new AssertionError(note+" unexpectedly lost actual static farm shape owner");
            var got=new double[]{p.x(),p.y(),p.z(),v.x(),v.y(),v.z()};
            for(int i=0;i<6;i++)eq(raw(got[i]),num(s[4+i]),note+" native feet/delta "+i);
            eq(Float.floatToRawIntBits(live.yaw()),fnum(s[10]),note+" yaw");
            eq(Float.floatToRawIntBits(live.pitch()),fnum(s[11]),note+" pitch");eq(Float.floatToRawIntBits(live.headYaw()),fnum(s[12]),note+" head yaw");
            eq(live.ground(),Boolean.parseBoolean(s[13]),note+" grounded");
            eq(o.bodyRandomState(ID).orElseThrow().seed(),num(s[15]),note+" exact body stream");
            eq(o.residentIdleTicks(ID),Integer.parseInt(s[16]),note+" native no-action");
            if(sheep){
                eq(travel.remaining(),Integer.parseInt(s[17]),note+" native EatBlock countdown");
                eq(travel.running(),Boolean.parseBoolean(s[18]),note+" native EatBlock running");
                starts+=Integer.parseInt(s[19]);eq(live.grazing(),(long)starts,note+" actual event 10 sequence");
                eq(live.sheared(),Boolean.parseBoolean(s[24]),note+" native wool");
            }
            if(chicken){
                eq(Float.floatToRawIntBits(wings.speed()),fnum(s[33]),note+" native flap speed");
                eq(Float.floatToRawIntBits(wings.nextFlap()),fnum(s[34]),note+" native next flap");
            }
            eq(state.running(),Boolean.parseBoolean(s[26]),note+" native Stroll running");
            var target=state.target();
            eq(raw(target==null?0:target.x()+.5),num(s[27]),note+" target x");eq(raw(target==null?0:target.y()),num(s[28]),note+" target y");eq(raw(target==null?0:target.z()+.5),num(s[29]),note+" target z");
            eq(state.nav().view().next(),Integer.parseInt(s[30]),note+" native path cursor");
            eq(state.nav().view().made(),Long.parseLong(s[31]),note+" native paths made");
            var view=state.nav().view();int source=s.length-8;
            eq(view.id()==null?-1L:view.id().longValue(),Long.parseLong(s[source]),note+" actual native path id");
            eq(view.lifetime().nodes(),Integer.parseInt(s[source+1]),note+" native retained node count");
            var about=view.lifetime().about();
            if(view.id()!=null)stats.path++;
            if(about!=null)stats.about++;
            if(p.y()==64.5)stats.half++;
            if(!live.ground())stats.air++;
            int[] nodes={about==null?0:about.previous().x(),about==null?0:about.previous().y(),about==null?0:about.previous().z(),
                        about==null?0:about.next().x(),about==null?0:about.next().y(),about==null?0:about.next().z()};
            for(int i=0;i<6;i++)eq(nodes[i],Integer.parseInt(s[source+2+i]),note+" actual retained adjacent node "+i);
            eq(raw(sheep?(double).23F:chicken||species.equals("pig")?.25:(double).2F),num(s[32]),note+" native movement-speed base");
            int events=Integer.parseInt(s[36]),heard=Integer.parseInt(s[37]);
            eq(sounds.size(),heard,note+" sound count");
            for(int i=0;i<sounds.size();i++){
                var sound=sounds.get(i);int row=38+events*5+i*3;
                eq(sound.kind().name(),"minecraft:"+s[row],note+" sound name");
                eq(Float.floatToRawIntBits(sound.kind().volume()),fnum(s[row+1]),note+" volume");
                eq(Float.floatToRawIntBits(sound.pitch()),fnum(s[row+2]),note+" pitch");
            }
            eq(posts.size(),events,note+" exact native movement events");
            for(int i=0;i<events;i++){
                var event=posts.get(i);int at=38+i*5;
                eq(event.event(),s[at],note+" source event");eq(event.source(),ID,note+" event identity");
                eq(event.feet(),new Vec3(value(s[at+1]),value(s[at+2]),value(s[at+3])),note+" actual event position");
                eq(event.supportState(),Integer.parseInt(s[at+4]),note+" actual event state");
                boolean shaped=Set.of(BOTTOM,TOP,DOUBLE,STAIR,CORNER).contains(event.supportState());
                switch(event.event()){
                    case "minecraft:step" -> {stats.steps++;if(shaped)stats.shapeSteps++;}
                    case "minecraft:hit_ground" -> {if(shaped)stats.shapeLandings++;}
                    case "minecraft:flap" -> stats.flaps++;
                    case "minecraft:eat" -> stats.meals++;
                }
            }
            int grazed=Integer.parseInt(s[20]);eq(edits.size(),grief?grazed:0,note+" terrain publication count");
            if(grazed>0){
                var cell=new BlockPos(Integer.parseInt(s[21]),Integer.parseInt(s[22]),Integer.parseInt(s[23]));
                if(grief)changed.add(cell);
                eq(level.block(cell).orElseThrow(),grief?dirt:grass,note+" actual grazed cell");
                var cp=new ChunkPos(cell.x()>>4,cell.z()>>4);
                var cold=SavedChunkFeed.decodeStock(store.read(cp).orElseThrow(),StockAnimalStepOwnerTest.BOUNDS).world();
                eq(cold.block(cell.x()&15,cell.y(),cell.z()&15),grief?dirt:grass,note+" exact cold grazed cell");
            }
            eq(changed.size(),Integer.parseInt(s[25]),note+" native terrain changes");
            previous=new ItemEntityAnvil(root).read(COL).entities();var saved=previous.getFirst().children();
            eq(saved.get("Pos"),vec(p),note+" physical position");eq(saved.get("Motion"),vec(v),note+" physical delta");
            eq(saved.get("fall_distance"),new DoubleTag(value(s[14])),note+" native physical fall");
            eq(saved.get("Rotation"),new ListTag(5,List.of(new FloatTag(live.yaw()),new FloatTag(live.pitch()))),note+" physical rotation");
            eq(saved.get("Health"),new FloatTag(sheep?8:chicken?4:10),note+" health");
            if(chicken)eq(saved.get("EggLayTime"),new IntTag(Integer.parseInt(s[35])),note+" exact egg clock");
            if(sheep){eq(saved.get("Color"),new ByteTag((byte)5),note+" wool color");eq(saved.get("Sheared"),new ByteTag((byte)(live.sheared()?1:0)),note+" saved wool");}
            eq(o.loadedColumns(),holders,note+" no new holder");count++;
        }
        eq(stop,0,"expected seam reached");
        o.unload(COL);o=owner(level,new ItemEntityAnvil(root),ids,seeds,selected,sounds,posts,grief,edits);
        eq(new ItemEntityAnvil(root).read(COL).entities(),previous,"physical cold final body");
        var finalBody=o.mobViews().getFirst();var cold=previous.getFirst().children();
        eq(vec(finalBody.position()),cold.get("Pos"),"cold live position");
        eq(vec(finalBody.velocity()),cold.get("Motion"),"cold live delta");
        eq(new FloatTag(finalBody.health()),cold.get("Health"),"cold live health");
        return count;
    }
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static int shape(String name,Map<String,Tag> properties){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(properties))));
    }
    private static int slab(String type){
        return shape("stone_slab",Map.of("type",new StringTag(type),"waterlogged",new StringTag("false")));
    }
    private static int stair(String facing,String kind){
        return shape("stone_stairs",Map.of("facing",new StringTag(facing),"half",new StringTag("bottom"),"shape",new StringTag(kind),"waterlogged",new StringTag("false")));
    }
    private static final int BOTTOM=slab("bottom"),TOP=slab("top"),DOUBLE=slab("double"),STAIR=stair("east","straight"),CORNER=stair("south","outer_left");
    private static int upper(int scene,int x,int z,int grass){
        if(scene==0)return x==10?BOTTOM:x==11?STAIR:x>=12?grass:0;
        return z==10?BOTTOM:z==11?CORNER:z==12?x%2==0?TOP:DOUBLE:z>=13?grass:0;
    }
    private static void guardChecks(TicketedStockLevel level)throws Exception{
        var play=new LivePlayWorld(level,true,e->{throw new AssertionError("unexpected geometry proof edit");});
        var shapes=MovementShapeCatalog.builtin();
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,false);
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("unexpected drops");}
            public void event(BlockPos p,int id,int n){throw new AssertionError("unexpected event");}
            public void sound(BlockPos p,String id){throw new AssertionError("unexpected sound");}
            public void blockChanged(BlockPos p){throw new AssertionError("unexpected edit");}
        },new Random(1),1,2,false,true,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));
        var feet=new Vec3(9.25,64,8.5);var ask=new Vec3(.75,-.08,0);
        var world=level.editable(COL).orElseThrow().world();
        eq(world.block(10,64,8),BOTTOM,"actual dry shape fixture");
        var exact=physics.nativeFarmShapeCarry(feet,.9F,1.4F,ask,true,false);
        if(exact==null)throw new AssertionError("proved native static shape refused");
        if(physics.nativeFarmShapePath(new Vec3(8.5,64,8.5),new BlockPos(13,65,8),.9F,1.4F)==null)
            throw new AssertionError("actual neutral static shape route refused");
        int wet=shape("stone_slab",Map.of("type",new StringTag("bottom"),"waterlogged",new StringTag("true")));
        world.setBlock(10,64,8,wet);
        eq(physics.nativeFarmShapeCarry(feet,.9F,1.4F,ask,true,false),null,"waterlogged partial refused");
        world.setBlock(10,64,8,REG.blockStates().decode(new StringTag("minecraft:honey_block")));
        eq(physics.nativeFarmShapeCarry(feet,.9F,1.4F,ask,true,false),null,"special factor rejected");
        world.setBlock(10,64,8,BOTTOM);
        eq(physics.nativeFarmShapeCarry(new Vec3(10.5,64.25,8.5),.9F,1.4F,ask,true,false),null,"actual initial overlap rejected");
        world.setBlock(10,64,8,REG.blockStates().decode(new StringTag("minecraft:oak_fence")));
        eq(physics.nativeFarmShapeCarry(feet,.9F,1.4F,ask,true,false),null,"non-stock-shape scope rejected");
        world.setBlock(10,64,8,BOTTOM);
    }
    public static void main(String...args)throws Exception{
        var cases=new LinkedHashMap<String,List<String[]>>();
        try(var in=Objects.requireNonNull(StockFarmStaticShapeOwnerTest.class.getResourceAsStream("stock-farm-static-shapes-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var all=line.split(" ");var s=Arrays.copyOfRange(all,1,all.length);
                eq(s.length,46+5*Integer.parseInt(s[36])+3*Integer.parseInt(s[37]),"native columns");
                cases.computeIfAbsent(all[0]+"-"+s[0]+"-"+s[1],ignored->new ArrayList<>()).add(s);
            }
        }
        var blocked=new HashMap<String,Integer>();
        for(int scene=0;scene<2;scene++){
            for(String species:List.of("cow","mooshroom")){
                blocked.put(scene+"-"+species+"-2562",24);blocked.put(scene+"-"+species+"-3983",1);
            }
            blocked.put(scene+"-pig-3983",1);blocked.put(scene+"-sheep-1781",51);blocked.put(scene+"-chicken-2562",14);
        }
        var stats=new Stats();int frames=0;
        for(var e:cases.entrySet()){
            if(args.length>0&&!e.getKey().startsWith(args[0]))continue;
            int scene=Integer.parseInt(e.getKey().substring(0,1));
            for(boolean selected:new boolean[]{false,true}){
                var root=Files.createTempDirectory("stock-farm-family-terrace");
                try{
                    var store=new StockAnimalStepOwnerTest.Store(root.resolve("terrain"),false,false);
                    var registry=VanillaWorldRegistries.v26_4_1().blockStates();int grass=registry.decode(new StringTag("minecraft:grass_block"));
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                        var c=new ChunkPos(x,z);store.load(c);var doc=store.read(c).orElseThrow();
                        var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);
                        var upper=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);
                        for(int xp=0;xp<16;xp++)for(int zp=0;zp<16;zp++){
                            for(int y=60;y<=63;y++)floor.set(xp,y&15,zp,grass);
                            upper.set(xp,0,zp,upper(scene,x*16+xp,z*16+zp,grass));
                        }
                        var changed=doc.withSection(ChunkSectionNbt.create(3).withPalette(floor.kind(),registry,floor))
                                .withSection(ChunkSectionNbt.create(4).withPalette(upper.kind(),registry,upper));
                        var tags=new LinkedHashMap<>(changed.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
                        store.write(changed.withTag(new CompoundTag(tags)));
                    }
                    try(var level=TicketedStockReadinessTest.level(store);var hold=level.holdSpawn(COL)){
                        level.settleBetweenTicks();
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){var c=new ChunkPos(x,z);level.startWork(c,true);level.startWork(c,false);}
                        level.settleBetweenTicks();
                        frames+=run(level,store,root.resolve("entities"),e.getValue(),selected,blocked.getOrDefault(e.getKey(),0),stats);
                        if(selected&&e.getKey().equals("0-pig-1361"))guardChecks(level);
                    }
                }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
            }
            System.out.println(e.getKey()+" passed");
        }
        if(args.length==0){
            eq(cases.size(),62,"native routes");eq(frames,9710,"native physical frames");
            eq(stats.half,532,"native half-block turns");eq(stats.air,98,"native airborne turns");
            eq(stats.path,4476,"native retained path frames");eq(stats.about,4400,"native adjacent pairs");
            eq(stats.steps,234,"native STEP");eq(stats.shapeSteps,70,"native shaped STEP");eq(stats.shapeLandings,6,"native shaped HIT_GROUND");
            eq(stats.flaps,12,"native FLAP");eq(stats.meals,8,"native EAT");eq(stats.cold,8,"native mid-route cold constructors");
            eq(stats.withdrawals,28,"original seam withdrawals");
        }
        System.out.println("stock farm static shapes: "+frames+" exact native physical frames, "+stats.half+" half-block, "
                +stats.air+" airborne, "+stats.path+" retained paths, "+stats.shapeSteps+" shaped STEP, "
                +stats.shapeLandings+" shaped HIT_GROUND, "+stats.withdrawals+" held seam refusals");
    }
}
