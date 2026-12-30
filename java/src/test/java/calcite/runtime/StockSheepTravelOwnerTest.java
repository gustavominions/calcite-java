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
public final class StockSheepTravelOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3171,78);
    private static final Vec3 START=new Vec3(8.5,64,8.5);
    private static void eq(Object a,Object b,String note){if(!Objects.equals(a,b))throw new AssertionError(note+": "+a+" != "+b);}
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static CompoundTag initial(String species,int startId,boolean silent){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag(species.equals("sheep")?"minecraft:sheep":"minecraft:mooshroom"));
        f.put("UUID",LiveItemEntities.uuidTag(ID));f.put("Pos",vec(START));
        f.put("Motion",vec(new Vec3(0,-.08,0)));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("OnGround",new ByteTag((byte)1));f.put("Health",new FloatTag(10));f.put("Age",new IntTag(0));
        f.put("ForcedAge",new IntTag(0));f.put("InLove",new IntTag(0));f.put("DeathTime",new ShortTag((short)0));f.put("HurtTime",new ShortTag((short)0));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("PortalCooldown",new IntTag(0));
        f.put("Invulnerable",new ByteTag((byte)0));f.put("fall_distance",new DoubleTag(0));f.put("AbsorptionAmount",new FloatTag(0));
        f.put("current_impulse_context_reset_grace_time",new IntTag(0));f.put("CanPickUpLoot",new ByteTag((byte)0));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("LeftHanded",new ByteTag((byte)0));
        boolean sheep=species.equals("sheep");
        Vec3 p=startId==4462?new Vec3(8.5,64,4.5):START,v=new Vec3(0,-.08,0);boolean grounded=true,nog=false;
        if(sheep){
            f.put("Health",new FloatTag(8));f.put("Color",new ByteTag((byte)5));f.put("Sheared",new ByteTag((byte)1));
            if(startId==1361){p=new Vec3(8.5,66.5,8.5);v=new Vec3(.13,-.29,-.07);grounded=false;}
            else if(startId==5001){p=new Vec3(8.5,66,8.5);v=new Vec3(.08,-.05,.04);grounded=false;nog=true;}
            else if(startId==2336)v=new Vec3(.15,-.08,.1);
        }
        f.put("Pos",vec(p));f.put("Motion",vec(v));f.put("OnGround",new ByteTag((byte)(grounded?1:0)));
        if(nog)f.put("NoGravity",new ByteTag((byte)1));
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
    private static int run(TicketedStockLevel level,StockAnimalStepOwnerTest.Store store,Path root,List<String[]> rows,boolean selected)throws Exception{
        String species=rows.getFirst()[0];boolean sheep=species.equals("sheep");int startId=Integer.parseInt(rows.getFirst()[1]);
        boolean silent=startId==1781,grief=sheep&&Set.of(99,461,159,2336).contains(startId);
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(initial(species,startId,silent)),0,()->{});
        var ids=new AtomicInteger(startId-1);var seeds=new RegionCounters.Seeds(1785L,0);
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new ArrayList<LiveItemPhysics.GroundLanding>();
        var edits=new ArrayList<LiveChunkEditor.Edit>();var changed=new LinkedHashSet<BlockPos>();
        var o=owner(level,disk,ids,seeds,selected,sounds,posts,grief,edits);var previous=disk.read(COL).entities();
        var holders=o.loadedColumns();int count=0,starts=0;
        var registry=VanillaWorldRegistries.v26_4_1().blockStates();
        int grass=registry.decode(new StringTag("minecraft:grass_block")),dirt=registry.decode(new StringTag("minecraft:dirt"));
        if(species.equals("mooshroom"))for(int z=-1;z<=1;z++)for(int cx=-1;cx<=1;cx++)for(int x=0;x<16;x++)
            eq(level.light(new BlockPos(cx*16+x,64,z*16+8),true),x,"actual held light gradient");
        for(var s:rows){
            int t=Integer.parseInt(s[2]),id=Integer.parseInt(s[3]);String note=species+"/"+startId+"/"+selected+"/"+t;
            if(ids.get()!=id){
                o.unload(COL);disk=new ItemEntityAnvil(root);o=owner(level,disk,ids,seeds,selected,sounds,posts,grief,edits);
                eq(disk.read(COL).entities(),previous,note+" exact cold body");starts=0;
            }
            eq(ids.get(),id,note+" constructor");sounds.clear();posts.clear();edits.clear();
            o.tick(List.of(COL),Map.of(COL,1L),t,2);o.flush(t,()->{});
            var live=o.mobViews().getFirst();var p=live.position();var v=live.velocity();
            var travel=sheep?o.nativeSheepTravel(ID):null;
            var state=sheep?(travel==null?null:travel.stroll()):o.nativeFarmStroll(ID);
            if(sheep&&startId==512&&t==34){
                eq(raw(15.5),num(s[26]),note+" actual native seam target x");
                eq(state,null,note+" unproved cache seam retires owner");
                eq(posts.size(),0,note+" no invented native post");eq(edits.size(),0,note+" no invented terrain edit");
                eq(o.loadedColumns(),holders,note+" no new holder");
                previous=new ItemEntityAnvil(root).read(COL).entities();
                eq(previous.size(),1,note+" physical body retained");
                break;
            }
            if(state==null)throw new AssertionError(note+" lost native shared body receipt");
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
                eq(live.sheared(),Boolean.parseBoolean(s[23]),note+" native wool");
            }
            eq(state.running(),Boolean.parseBoolean(s[25]),note+" native Stroll running");
            var target=state.target();
            if(startId==4462&&t==1)eq(target,species.equals("mooshroom")?new BlockPos(7,64,9):new BlockPos(6,64,12),
                    note+" actual source light ranking changes target");
            eq(raw(target==null?0:target.x()+.5),num(s[26]),note+" target x");eq(raw(target==null?0:target.y()),num(s[27]),note+" target y");
            eq(raw(target==null?0:target.z()+.5),num(s[28]),note+" target z");
            eq(state.nav().view().next(),Integer.parseInt(s[29]),note+" native path cursor");
            eq(state.nav().view().made(),Long.parseLong(s[30]),note+" native paths made");
            eq(raw(sheep?(double).23F:(double).2F),num(s[31]),note+" native movement-speed base");
            int events=Integer.parseInt(s[32]),heard=Integer.parseInt(s[33]);
            eq(sounds.size(),heard,note+" sound count");
            for(int i=0;i<sounds.size();i++){
                var sound=sounds.get(i);int row=34+events*5+i*3;
                eq(sound.kind().name(),"minecraft:"+s[row],note+" sound name");
                eq(Float.floatToRawIntBits(sound.kind().volume()),fnum(s[row+1]),note+" volume");
                eq(Float.floatToRawIntBits(sound.pitch()),fnum(s[row+2]),note+" pitch");
            }
            eq(posts.size(),events,note+" exact native movement events");
            for(int i=0;i<events;i++){
                var event=posts.get(i);int at=34+i*5;
                eq(event.event(),s[at],note+" source event");eq(event.source(),ID,note+" event identity");
                eq(event.feet(),new Vec3(value(s[at+1]),value(s[at+2]),value(s[at+3])),note+" actual event position");
                eq(event.supportState(),Integer.parseInt(s[at+4]),note+" actual event state");
            }
            int grazed=Integer.parseInt(s[20]);eq(edits.size(),grief?grazed:0,note+" terrain publication count");
            if(grazed>0){
                var cell=new BlockPos(Integer.parseInt(s[21]),63,Integer.parseInt(s[22]));
                if(grief)changed.add(cell);
                eq(level.block(cell).orElseThrow(),grief?dirt:grass,note+" actual grazed cell");
                var cp=new ChunkPos(cell.x()>>4,cell.z()>>4);
                var cold=SavedChunkFeed.decodeStock(store.read(cp).orElseThrow(),StockAnimalStepOwnerTest.BOUNDS).world();
                eq(cold.block(cell.x()&15,63,cell.z()&15),grief?dirt:grass,note+" exact cold grazed cell");
            }
            eq(changed.size(),Integer.parseInt(s[24]),note+" native terrain changes");
            previous=new ItemEntityAnvil(root).read(COL).entities();var saved=previous.getFirst().children();
            eq(saved.get("Pos"),vec(p),note+" physical position");eq(saved.get("Motion"),vec(v),note+" physical delta");
            eq(saved.get("fall_distance"),new DoubleTag(value(s[14])),note+" native physical fall");
            eq(saved.get("Rotation"),new ListTag(5,List.of(new FloatTag(live.yaw()),new FloatTag(live.pitch()))),note+" physical rotation");
            eq(saved.get("Health"),new FloatTag(sheep?8:10),note+" health");
            if(sheep){eq(saved.get("Color"),new ByteTag((byte)5),note+" wool color");eq(saved.get("Sheared"),new ByteTag((byte)(live.sheared()?1:0)),note+" saved wool");}
            eq(o.loadedColumns(),holders,note+" no new holder");count++;
        }
        o.unload(COL);o=owner(level,new ItemEntityAnvil(root),ids,seeds,selected,sounds,posts,grief,edits);
        eq(new ItemEntityAnvil(root).read(COL).entities(),previous,"physical cold final body");
        var finalBody=o.mobViews().getFirst();var cold=previous.getFirst().children();
        eq(vec(finalBody.position()),cold.get("Pos"),"cold live position");
        eq(vec(finalBody.velocity()),cold.get("Motion"),"cold live delta");
        eq(new FloatTag(finalBody.health()),cold.get("Health"),"cold live health");
        return count;
    }
    public static void main(String...args)throws Exception{
        var cases=new LinkedHashMap<String,List<String[]>>();
        try(var in=Objects.requireNonNull(StockSheepTravelOwnerTest.class.getResourceAsStream("stock-sheep-travel-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var s=line.split(" ");eq(s.length,34+5*Integer.parseInt(s[32])+3*Integer.parseInt(s[33]),"native columns");
                cases.computeIfAbsent(s[0]+"-"+s[1],ignored->new ArrayList<>()).add(s);
            }
        }
        int frames=0;
        for(var e:cases.entrySet()){
            if(args.length>0&&!e.getKey().startsWith(args[0]))continue;
            for(boolean selected:new boolean[]{false,true}){
                var root=Files.createTempDirectory("stock-sheep-travel");
                try{
                    var store=new StockAnimalStepOwnerTest.Store(root.resolve("terrain"),false,false);
                    var registry=VanillaWorldRegistries.v26_4_1().blockStates();int grass=registry.decode(new StringTag("minecraft:grass_block"));
                    boolean gradient=e.getKey().startsWith("mooshroom-");
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                        var c=new ChunkPos(x,z);store.load(c);var doc=store.read(c).orElseThrow();
                        var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);
                        for(int xp=0;xp<16;xp++)for(int zp=0;zp<16;zp++)floor.set(xp,15,zp,grass);
                        var changed=doc.withSection(ChunkSectionNbt.create(3).withPalette(floor.kind(),registry,floor));
                        if(gradient){
                            var sky=new NibbleLayer(0);for(int yy=0;yy<16;yy++)for(int xp=0;xp<16;xp++)for(int zp=0;zp<16;zp++)sky.set(xp,yy,zp,xp);
                            changed=changed.withSection(ChunkSectionNbt.create(4).withLight(true,sky).withLight(false,new NibbleLayer(0)));
                        }
                        var tags=new LinkedHashMap<>(changed.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
                        store.write(changed.withTag(new CompoundTag(tags)));
                    }
                    try(var level=TicketedStockReadinessTest.level(store);var hold=level.holdSpawn(COL)){
                        level.settleBetweenTicks();
                        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){var c=new ChunkPos(x,z);level.startWork(c,true);level.startWork(c,false);}
                        level.settleBetweenTicks();
                        frames+=run(level,store,root.resolve("entities"),e.getValue(),selected);
                    }
                }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
            }
        }
        if(args.length==0){eq(cases.size(),12,"native routes");eq(frames,2378,"native physical frames");}
        System.out.println("stock sheep travel: "+frames+" native physical frames");
    }
}
