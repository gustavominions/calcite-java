package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Native grounded sheep EatBlock selector, voice and actual physical
 * food edits through the ordinary held Anvil owner. */
public final class StockGroundSheepEatOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3171,72);
    private static final Vec3 START=new Vec3(8.5,64,8.5);
    private static void eq(Object a,Object b,String note){if(!Objects.equals(a,b))throw new AssertionError(note+": "+a+" != "+b);}
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static CompoundTag initial(boolean silent){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:sheep"));
        f.put("UUID",LiveItemEntities.uuidTag(ID));f.put("Pos",vec(START));
        f.put("Motion",vec(new Vec3(0,-.08,0)));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("OnGround",new ByteTag((byte)1));f.put("Health",new FloatTag(8));f.put("Age",new IntTag(0));
        f.put("ForcedAge",new IntTag(0));f.put("InLove",new IntTag(0));f.put("DeathTime",new ShortTag((short)0));f.put("HurtTime",new ShortTag((short)0));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("PortalCooldown",new IntTag(0));
        f.put("Invulnerable",new ByteTag((byte)0));f.put("fall_distance",new DoubleTag(0));f.put("AbsorptionAmount",new FloatTag(0));
        f.put("current_impulse_context_reset_grace_time",new IntTag(0));f.put("CanPickUpLoot",new ByteTag((byte)0));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("LeftHanded",new ByteTag((byte)0));
        f.put("Color",new ByteTag((byte)5));f.put("Sheared",new ByteTag((byte)1));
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
    private static int run(Path root,List<String[]> rows,boolean selected)throws Exception{
        var first=rows.getFirst();int mode=Integer.parseInt(first[0]),startId=Integer.parseInt(first[1]);
        boolean silent=startId==1781,grief=mode==1||mode==2;
        var input=initial(silent);var store=new StockAnimalStepOwnerTest.Store(root.resolve("terrain"),false,false);
        store.load(COL);
        var registry=VanillaWorldRegistries.v26_4_1().blockStates();int stone=registry.decode(new StringTag("minecraft:stone"));
        int firstGround=Integer.parseInt(first[24]),firstPlant=Integer.parseInt(first[25]);
        var doc=store.read(COL).orElseThrow();
        var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)floor.set(x,15,z,stone);
        floor.set(8,15,8,firstGround);
        doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(floor.kind(),registry,floor));
        if(firstPlant!=0){
            var plant=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);plant.set(8,0,8,firstPlant);
            doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(plant.kind(),registry,plant));
        }
        var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
        store.write(doc.withTag(new CompoundTag(tags)));
        try(var level=TicketedStockReadinessTest.level(store);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){var c=new ChunkPos(x,z);level.startWork(c,true);level.startWork(c,false);}
            level.settleBetweenTicks();
            var disk=new ItemEntityAnvil(root.resolve("entities"));disk.initializeIfAbsent(COL,List.of(input),0,()->{});
            var ids=new AtomicInteger(startId-1);var seeds=new RegionCounters.Seeds(1785L,0);
            var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new ArrayList<LiveItemPhysics.GroundLanding>();var edits=new ArrayList<LiveChunkEditor.Edit>();
            var o=owner(level,disk,ids,seeds,selected,sounds,posts,grief,edits);var previous=disk.read(COL).entities();
            var holders=o.loadedColumns();int count=0,starts=0;
            for(var s:rows){
                int t=Integer.parseInt(s[2]),id=Integer.parseInt(s[3]);String note=mode+"/"+startId+"/"+selected+"/"+t;
                if(ids.get()!=id){
                    o.unload(COL);disk=new ItemEntityAnvil(root.resolve("entities"));o=owner(level,disk,ids,seeds,selected,sounds,posts,grief,edits);
                    eq(disk.read(COL).entities(),previous,note+" physical cold body");starts=0;
                }
                eq(ids.get(),id,note+" constructor");
                sounds.clear();posts.clear();edits.clear();
                o.tick(List.of(COL),Map.of(COL,1L),t,2);o.flush(t,()->{});
                var live=o.mobViews().getFirst();var p=live.position();var v=live.velocity();
                if(mode==3&&(startId==99&&t==1||startId==2336&&t==2)){
                    eq(o.nativeSheepEat(ID),null,note+" real possible Stroll search withdraws native receipt");
                    eq(posts.size(),0,note+" no invented meal");
                    eq(new ItemEntityAnvil(root.resolve("entities")).read(COL).entities().size(),1,note+" ordinary body remains");
                    o.tick(List.of(COL),Map.of(COL,1L),t+1,2);o.flush(t+1,()->{});
                    eq(o.nativeSheepEat(ID),null,note+" unsupported selector history never restarts");
                    eq(level.block(new BlockPos(8,63,8)).orElseThrow(),stone,note+" no terrain edit");
                    return count;
                }
                var got=new double[]{p.x(),p.y(),p.z(),v.x(),v.y(),v.z()};
                for(int i=0;i<6;i++)eq(raw(got[i]),num(s[4+i]),note+" native feet/delta "+i);
                eq(Float.floatToRawIntBits(live.yaw()),fnum(s[10]),note+" yaw");
                eq(Float.floatToRawIntBits(live.pitch()),fnum(s[11]),note+" pitch");
                eq(Float.floatToRawIntBits(live.headYaw()),fnum(s[12]),note+" head yaw");
                eq(live.ground(),Boolean.parseBoolean(s[13]),note+" grounded");
                var g=o.nativeSheepEat(ID);
                if(g==null)throw new AssertionError(note+" lost native sheep selector");
                eq(o.bodyRandomState(ID).orElseThrow().seed(),num(s[15]),note+" exact body stream");
                eq(o.residentIdleTicks(ID),Integer.parseInt(s[16]),note+" native no-action");
                eq(g.remaining(),Integer.parseInt(s[17]),note+" native EatBlock timer");
                eq(g.running(),Boolean.parseBoolean(s[18]),note+" native EatBlock running");
                starts+=Integer.parseInt(s[19]);eq(live.grazing(),(long)starts,note+" native event 10 sequence");
                eq(live.sheared(),Boolean.parseBoolean(s[23]),note+" native wool");
                eq(posts.size(),Integer.parseInt(s[21]),note+" EAT posts");
                for(var event:posts){
                    eq(event.event(),"minecraft:eat",note+" source event");eq(event.source(),ID,note+" identity");
                    eq(event.feet(),p,note+" event position");eq(event.supportState(),-1,note+" source state none");
                }
                eq(sounds.size(),Integer.parseInt(s[26]),note+" sound count");
                for(int i=0;i<sounds.size();i++){
                    var sound=sounds.get(i);
                    eq(sound.kind().name(),"minecraft:"+s[27+i*3],note+" sound name");
                    eq(Float.floatToRawIntBits(sound.kind().volume()),fnum(s[28+i*3]),note+" volume");
                    eq(Float.floatToRawIntBits(sound.pitch()),fnum(s[29+i*3]),note+" pitch");
                }
                eq(edits.size(),grief?Integer.parseInt(s[20]):0,note+" terrain mutation count");
                eq(level.block(new BlockPos(8,63,8)).orElseThrow(),Integer.parseInt(s[24]),note+" actual ground");
                eq(level.block(new BlockPos(8,64,8)).orElseThrow(),Integer.parseInt(s[25]),note+" actual plant");
                var cold=SavedChunkFeed.decodeStock(store.read(COL).orElseThrow(),StockAnimalStepOwnerTest.BOUNDS).world();
                eq(cold.block(8,63,8),Integer.parseInt(s[24]),note+" physical ground");
                eq(cold.block(8,64,8),Integer.parseInt(s[25]),note+" physical plant");
                previous=new ItemEntityAnvil(root.resolve("entities")).read(COL).entities();var saved=previous.getFirst().children();
                eq(saved.get("Pos"),vec(p),note+" physical position");eq(saved.get("Motion"),vec(v),note+" physical delta");
                eq(saved.get("fall_distance"),new DoubleTag(value(s[14])),note+" native physical fall");
                eq(saved.get("Rotation"),new ListTag(5,List.of(new FloatTag(live.yaw()),new FloatTag(live.pitch()))),note+" physical rotation");
                eq(saved.get("Health"),new FloatTag(8),note+" health");eq(saved.get("Color"),new ByteTag((byte)5),note+" wool color");
                eq(saved.get("Sheared"),new ByteTag((byte)(live.sheared()?1:0)),note+" saved wool");
                eq(o.loadedColumns(),holders,note+" no new holder");count++;
            }
            o.unload(COL);o=owner(level,new ItemEntityAnvil(root.resolve("entities")),ids,seeds,selected,sounds,posts,grief,edits);
            eq(new ItemEntityAnvil(root.resolve("entities")).read(COL).entities(),previous,"exact final physical cold body");
            return count;
        }
    }
    public static void main(String...args)throws Exception{
        var cases=new LinkedHashMap<String,List<String[]>>();
        try(var in=Objects.requireNonNull(StockGroundSheepEatOwnerTest.class.getResourceAsStream("stock-ground-sheep-eat-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var s=line.split(" ");eq(s.length,27+3*Integer.parseInt(s[26]),"native columns");
                cases.computeIfAbsent(s[0]+"/"+s[1],ignored->new ArrayList<>()).add(s);
            }
        }
        int frames=0;
        for(var e:cases.entrySet()){
            if(args.length>0&&!e.getKey().startsWith(args[0]))continue;
            for(boolean selected:new boolean[]{false,true}){
                var root=Files.createTempDirectory("stock-sheep-eat");
                try{frames+=run(root,e.getValue(),selected);}
                finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
            }
        }
        if(args.length==0){eq(cases.size(),12,"native routes");eq(frames,818,"native frames");}
        System.out.println("stock ground sheep eat: "+frames+" native physical frames");
    }
}
