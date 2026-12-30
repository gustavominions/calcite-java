package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual ordinary native airborne cow BreedGoal and exact stock newborn/experience owner. */
public final class StockAirBreedOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ONE=new UUID(3171,75),TWO=new UUID(3171,76);
    private static final Vec3 START=new Vec3(5.5,72,8.5);
    private static void eq(Object a,Object b,String note){if(!Objects.equals(a,b))throw new AssertionError(note+": "+a+" != "+b);}
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static CompoundTag initial(boolean second,boolean silent){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:cow"));
        f.put("UUID",LiveItemEntities.uuidTag(second?TWO:ONE));f.put("Pos",vec(second?new Vec3(8.45,72,8.5):START));
        f.put("Motion",vec(new Vec3(0,0,0)));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("OnGround",new ByteTag((byte)0));f.put("NoGravity",new ByteTag((byte)1));
        f.put("Health",new FloatTag(10));f.put("Age",new IntTag(0));f.put("ForcedAge",new IntTag(0));f.put("InLove",new IntTag(600));
        f.put("DeathTime",new ShortTag((short)0));f.put("HurtTime",new ShortTag((short)0));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("PortalCooldown",new IntTag(0));
        f.put("Invulnerable",new ByteTag((byte)0));f.put("fall_distance",new DoubleTag(0));f.put("AbsorptionAmount",new FloatTag(0));
        f.put("current_impulse_context_reset_grace_time",new IntTag(0));f.put("CanPickUpLoot",new ByteTag((byte)0));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("LeftHanded",new ByteTag((byte)0));
        f.put("variant",new StringTag(second?"minecraft:warm":"minecraft:temperate"));f.put("sound_variant",new StringTag("minecraft:classic"));
        if(silent)f.put("Silent",new ByteTag((byte)1));return new CompoundTag(f);
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,RegionCounters.Seeds seeds,
                                        boolean selected,List<ResidentIdleAmbient.Sound> sounds,List<LiveItemPhysics.GroundLanding> posts,
                                        boolean drops,boolean deny,List<LiveItemEntities.NaturalSpawn> gate)throws Exception{
        var play=new LivePlayWorld(level,true,e->{throw new AssertionError("terrain publication");});
        var shapes=MovementShapeCatalog.builtin();var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,drops);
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
        o.breedingSpawn(value->{gate.add(value);return !deny;});
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){var c=new ChunkPos(x,z);if(level.full(c).isPresent())o.activate(c);}
        return o;
    }
    private static long raw(double d){return Double.doubleToRawLongBits(d);}
    private static long num(String n){return Long.parseUnsignedLong(n);}
    private static int fnum(String n){return Integer.parseUnsignedInt(n);}
    private static double value(String n){return Double.longBitsToDouble(num(n));}
    private static CompoundTag find(List<CompoundTag> rows,UUID id){return rows.stream()
            .filter(row->LiveItemEntities.uuidTag(id).equals(row.children().get("UUID"))).findFirst().orElseThrow();}
    private static UUID uuid(String hi,String lo){return new UUID(Long.parseLong(hi),Long.parseLong(lo));}
    private static int run(TicketedStockLevel level,Path root,List<String[]> rows,boolean selected,boolean deny)throws Exception{
        var first=rows.getFirst();int mode=Integer.parseInt(first[1]),startId=Integer.parseInt(first[2]);
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(initial(false,mode==2),initial(true,mode==2)),0,()->{});
        var ids=new AtomicInteger(startId-1);var seeds=new RegionCounters.Seeds(1785L,0);
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new ArrayList<LiveItemPhysics.GroundLanding>();var gate=new ArrayList<LiveItemEntities.NaturalSpawn>();
        var o=owner(level,disk,ids,seeds,selected,sounds,posts,mode!=1,deny,gate);var previous=disk.read(COL).entities();
        var holders=o.loadedColumns();int count=0,at=0;
        while(at<rows.size()){
            var s=rows.get(at);int t=Integer.parseInt(s[3]),id=Integer.parseInt(s[4]);String note=mode+"/"+startId+"/"+selected+"/"+deny+"/"+t;
            if(ids.get()!=id+1){
                o.unload(COL);disk=new ItemEntityAnvil(root);o=owner(level,disk,ids,seeds,selected,sounds,posts,mode!=1,deny,gate);
                eq(disk.read(COL).entities(),previous,note+" exact physical cold cohort");
            }
            eq(ids.get(),id+1,note+" parent constructors");sounds.clear();posts.clear();
            o.tick(List.of(COL),Map.of(COL,1L),t,2);o.flush(t,()->{});
            previous=new ItemEntityAnvil(root).read(COL).entities();
            for(int j=0;j<=1;j++){
                var n=rows.get(at++);eq(n[0],"P",note+" native parent row");eq(Integer.parseInt(n[5]),j,note+" parent slot");
                UUID u=j==0?ONE:TWO;
                var live=o.mobViews().stream().filter(v->v.uuid().equals(u)).findFirst().orElseThrow();
                eq(live.entity(),id+j,note+" actual body ID");
                var state=o.nativeAirBreed(u);
                if(state==null)throw new AssertionError(note+" lost native BreedGoal "+j);
                var p=live.position();var v=live.velocity();var got=new double[]{p.x(),p.y(),p.z(),v.x(),v.y(),v.z()};
                for(int i=0;i<6;i++)eq(raw(got[i]),num(n[6+i]),note+" native feet/delta "+i+"/"+j);
                eq(Float.floatToRawIntBits(live.yaw()),fnum(n[12]),note+" yaw");eq(Float.floatToRawIntBits(live.pitch()),fnum(n[13]),note+" pitch");
                eq(Float.floatToRawIntBits(live.headYaw()),fnum(n[14]),note+" head yaw");eq(live.ground(),Boolean.parseBoolean(n[15]),note+" grounded");
                var actual=o.bodyRandomState(u).orElseThrow();eq(actual.seed(),num(n[17]),note+" native body RNG "+j);
                var probe=WorldgenRandom.Legacy.fromState(actual);eq(raw(probe.nextGaussian()),num(n[18]),note+" exact next/cached Gaussian "+j);
                eq(probe.rawSeed(),num(n[19]),note+" next Gaussian stream "+j);
                eq(o.residentIdleTicks(u),Integer.parseInt(n[20]),note+" no-action");
                int partner=Integer.parseInt(n[24]);eq(state.partner(),partner<0?null:partner==id?ONE:TWO,note+" actual held partner");
                eq(state.partner()!=null,Boolean.parseBoolean(n[23]),note+" running");eq(state.loveTime(),Integer.parseInt(n[25]),note+" love time");
                eq(Integer.parseInt(n[26]),0,note+" actual native path refusal");
                var saved=find(previous,u).children();
                eq(saved.get("Pos"),vec(p),note+" physical position");eq(saved.get("Motion"),vec(v),note+" physical delta");
                eq(saved.get("fall_distance"),new DoubleTag(value(n[16])),note+" native physical fall");
                eq(saved.get("Rotation"),new ListTag(5,List.of(new FloatTag(live.yaw()),new FloatTag(live.pitch()))),note+" physical rotation");
                eq(saved.get("Age"),new IntTag(Integer.parseInt(n[21])),note+" physical age");eq(saved.get("InLove"),new IntTag(Integer.parseInt(n[22])),note+" physical love timer");
                count++;
            }
            var soundRow=rows.get(at++);eq(soundRow[0],"S",note+" native sounds row");eq(sounds.size(),Integer.parseInt(soundRow[4]),note+" sound count");
            for(int i=0;i<sounds.size();i++){
                var sound=sounds.get(i);int off=5+6*i;
                eq(sound.kind().name(),"minecraft:"+soundRow[off],note+" sound");eq(Float.floatToRawIntBits(sound.kind().volume()),fnum(soundRow[off+1]),note+" volume");
                eq(Float.floatToRawIntBits(sound.pitch()),fnum(soundRow[off+2]),note+" pitch");
                eq(sound.at(),new Vec3(value(soundRow[off+3]),value(soundRow[off+4]),value(soundRow[off+5])),note+" sound position");
            }
            eq(posts.size(),0,note+" stationary air emits no step");eq(o.loadedColumns(),holders,note+" no new holder");
            if(at<rows.size()&&rows.get(at)[0].equals("B")){
                var birth=rows.get(at++);int childId=Integer.parseInt(birth[5]),amount=Integer.parseInt(birth[19]);
                UUID baby=uuid(birth[6],birth[7]);var pos=new Vec3(value(birth[8]),value(birth[9]),value(birth[10]));
                eq(gate.size(),1,note+" existing stock breeding gate called once");
                var offered=gate.getFirst();eq(offered.entity(),childId,note+" precise reserved child ID");eq(offered.uuid(),baby,note+" precise reserved child UUID");
                eq(offered.position(),pos,note+" actual gate child pose");
                if(deny){
                    eq(previous.size(),2,note+" refused gate publishes no newborn/orb");
                    eq(o.orbViews().size(),0,note+" refused gate no experience");
                    return count;
                }
                var child=o.mobViews().stream().filter(v->v.uuid().equals(baby)).findFirst().orElseThrow();
                eq(child.entity(),childId,note+" native child ID");eq(child.position(),pos,note+" newborn pose");eq(child.baby(),true,note+" actual newborn");
                eq(child.velocity(),new Vec3(value(birth[11]),value(birth[12]),value(birth[13])),note+" newborn delta");
                eq(Float.floatToRawIntBits(child.yaw()),fnum(birth[14]),note+" newborn yaw");eq(Float.floatToRawIntBits(child.pitch()),fnum(birth[15]),note+" newborn pitch");
                eq(o.bodyRandomState(baby).orElseThrow().seed(),num(birth[18]),note+" precise newborn next body RNG");
                var saved=find(previous,baby).children();
                eq(saved.get("Age"),new IntTag(Integer.parseInt(birth[16])),note+" newborn physical age");
                eq(saved.get("variant"),new StringTag(Integer.parseInt(birth[17])==1?"minecraft:temperate":"minecraft:warm"),note+" native inherited coat");
                eq(saved.get("sound_variant"),new StringTag("minecraft:classic"),note+" default child voice");
                eq(saved.get("PersistenceRequired"),new ByteTag((byte)0),note+" ordinary child persistence");
                eq(saved.get("Pos"),vec(pos),note+" actual newborn physical position");eq(saved.get("Motion"),vec(child.velocity()),note+" physical delta");
                if(amount>0){
                    var orb=rows.get(at++);eq(orb[0],"O",note+" native single orb");
                    UUID oid=uuid(orb[5],orb[6]);eq(o.orbViews().size(),1,note+" exactly one unsplit native orb");
                    var view=o.orbViews().getFirst();eq(view.uuid(),oid,note+" exact orb UUID");eq(view.entity(),Integer.parseInt(orb[4]),note+" exact orb ID");
                    eq(view.value(),Integer.parseInt(orb[7]),note+" exact native value");
                    eq(view.position(),new Vec3(value(orb[10]),value(orb[11]),value(orb[12])),note+" raw orb pose");
                    eq(view.velocity(),new Vec3(value(orb[13]),value(orb[14]),value(orb[15])),note+" raw orb motion");
                    eq(Float.floatToRawIntBits(view.yaw()),fnum(orb[16]),note+" orb native spin");
                    eq(o.bodyRandomState(oid).orElseThrow().seed(),num(orb[17]),note+" exact orb RNG");
                    var os=find(previous,oid).children();eq(os.get("Value"),new ShortTag((short)amount),note+" physical unsplit orb");
                    eq(os.get("Count"),new IntTag(Integer.parseInt(orb[8])),note+" physical count");eq(os.get("Age"),new ShortTag((short)Integer.parseInt(orb[9])),note+" physical orb age");
                }else eq(o.orbViews().size(),0,note+" mobDrops false");
                eq(previous.size(),amount>0?4:3,note+" exact actual physical roots");
                o.unload(COL);o=owner(level,new ItemEntityAnvil(root),ids,seeds,selected,sounds,posts,mode!=1,deny,gate);
                eq(new ItemEntityAnvil(root).read(COL).entities(),previous,note+" exact final cold parents/newborn/orb");
                eq(o.nativeAirBreed(ONE),null,note+" no guessed postbirth history");eq(o.nativeAirBreed(TWO),null,note+" no guessed postbirth history");
                return count;
            }
        }
        throw new AssertionError("native breeding birth missing");
    }
    private static void peerRefusal(TicketedStockLevel level,Path root)throws Exception{
        var tooNear=new LinkedHashMap<String,Tag>(initial(true,false).children());
        tooNear.put("Pos",vec(new Vec3(8.35,72,8.5)));
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(initial(false,false),new CompoundTag(tooNear)),0,()->{});
        var gate=new ArrayList<LiveItemEntities.NaturalSpawn>();var o=owner(level,disk,new AtomicInteger(),
                new RegionCounters.Seeds(1785L,0),true,new ArrayList<>(),new ArrayList<>(),true,false,gate);
        eq(o.nativeAirBreed(ONE)!=null&&o.nativeAirBreed(TWO)!=null,true,"existing saved seed receipts");
        o.tick(List.of(COL),Map.of(COL,1L),1,2);o.flush(1,()->{});
        eq(o.nativeAirBreed(ONE),null,"actual too-near peer retires precise breed");
        eq(o.nativeAirBreed(TWO),null,"actual too-near peer retires precise breed");
        eq(gate.size(),0,"no premature birth gate");
        eq(new ItemEntityAnvil(root).read(COL).entities().size(),2,"ordinary physical parents retained");
    }
    public static void main(String...args)throws Exception{
        var cases=new LinkedHashMap<String,List<String[]>>();
        try(var in=Objects.requireNonNull(StockAirBreedOwnerTest.class.getResourceAsStream("stock-air-breed-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var s=line.split(" ");cases.computeIfAbsent(s[1]+"/"+s[2],ignored->new ArrayList<>()).add(s);
            }
        }
        var root=Files.createTempDirectory("stock-air-breed");int frames=0;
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
                        frames+=run(level,root.resolve(e.getKey().replace('/','-')+"-"+selected),e.getValue(),selected,false);
                }

            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        if(args.length==0){eq(cases.size(),6,"native routes");eq(frames,1560,"native physical frames");}
        System.out.println("stock air BreedGoal: "+frames+" native physical frames");
    }
}
