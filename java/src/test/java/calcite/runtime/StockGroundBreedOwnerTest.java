package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Aabb;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual ordinary grounded cow BreedGoal and retained path, with no enlarged birth or peer authority. */
public final class StockGroundBreedOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ONE=new UUID(3171,75),TWO=new UUID(3171,76);

    private static void eq(Object a,Object b,String note){if(!Objects.equals(a,b))throw new AssertionError(note+": "+a+" != "+b);}
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static CompoundTag initial(int mode,boolean second){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:cow"));
        f.put("UUID",LiveItemEntities.uuidTag(second?TWO:ONE));double x=second?11.5:4.5,z=8.5;
        if(mode==2){x=8.5;z=second?11.5:4.5;}
        if(mode==3)x=8.5;
        if(mode==4)x=second?12.0:3.5;
        f.put("Pos",vec(new Vec3(x,64,z)));
        f.put("Motion",vec(new Vec3(0,-0.0784000015258789,0)));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("OnGround",new ByteTag((byte)1));
        f.put("Health",new FloatTag(10));f.put("Age",new IntTag(0));f.put("ForcedAge",new IntTag(0));f.put("InLove",new IntTag(mode==1?(second?13:5):mode==3?25:600));
        f.put("DeathTime",new ShortTag((short)0));f.put("HurtTime",new ShortTag((short)0));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("PortalCooldown",new IntTag(0));
        f.put("Invulnerable",new ByteTag((byte)0));f.put("fall_distance",new DoubleTag(0));f.put("AbsorptionAmount",new FloatTag(0));
        f.put("current_impulse_context_reset_grace_time",new IntTag(0));f.put("CanPickUpLoot",new ByteTag((byte)0));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("LeftHanded",new ByteTag((byte)0));
        f.put("variant",new StringTag(second?"minecraft:warm":"minecraft:temperate"));f.put("sound_variant",new StringTag("minecraft:classic"));
        return new CompoundTag(f);
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,RegionCounters.Seeds seeds,
                                        boolean selected,List<ResidentIdleAmbient.Sound> sounds,List<LiveItemPhysics.GroundLanding> posts,
                                        List<LiveItemEntities.NaturalSpawn> gate)throws Exception{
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
        if(selected){var r=new StockConstructorReservations(seeds,0);o.bindNativeSavedConstructorReservations(r);}
        else o.bindBodySeeds(seeds,()->0L);
        o.bindResidentIdleAmbient(sounds::add);o.sunBurning(()->false);
        o.breedingSpawn(value->{gate.add(value);return false;});
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){var c=new ChunkPos(x,z);if(level.full(c).isPresent())o.activate(c);}
        return o;
    }
    private static long raw(double d){return Double.doubleToRawLongBits(d);}
    private static long num(String n){return Long.parseUnsignedLong(n);}
    private static int fnum(String n){return Integer.parseUnsignedInt(n);}
    private static double value(String n){return Double.longBitsToDouble(num(n));}
    private static CompoundTag find(List<CompoundTag> rows,UUID id){return rows.stream()
            .filter(row->LiveItemEntities.uuidTag(id).equals(row.children().get("UUID"))).findFirst().orElseThrow();}

    private static UUID who(int id,int current){return id<0?null:id==current?ONE:TWO;}
    private static LiveResidentMobs.View view(LiveItemEntities owner,UUID id){return owner.mobViews().stream().filter(v->v.uuid().equals(id)).findFirst().orElseThrow();}
    private static Vec3 pos(String[] n){return new Vec3(value(n[7]),value(n[8]),value(n[9]));}
    private static Aabb body(Vec3 p){double w=.9F,h=1.4F;return new Aabb(p.x()-w/2,p.y(),p.z()-w/2,p.x()+w/2,p.y()+h,p.z()+w/2);}
    private static final class Stats{
        int active,starts,stops,paths,steps,stroll,expiry,cold,peer,outer,motions;
    }
    private static int run(TicketedStockLevel level,Path root,List<String[]> rows,boolean selected,Stats stats)throws Exception{
        var first=rows.getFirst();int mode=Integer.parseInt(first[1]),startId=Integer.parseInt(first[2]);long base=Long.parseLong(first[3]);
        int count=mode==3?1:2;
        var roots=count==1?List.of(initial(mode,false)):List.of(initial(mode,false),initial(mode,true));
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,roots,0,()->{});
        var ids=new AtomicInteger(startId-1);var seeds=new RegionCounters.Seeds(base,0);
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new ArrayList<LiveItemPhysics.GroundLanding>();var gate=new ArrayList<LiveItemEntities.NaturalSpawn>();
        var o=owner(level,disk,ids,seeds,selected,sounds,posts,gate);var previous=disk.read(COL).entities();
        var holders=o.loadedColumns();int frames=0,at=0;
        boolean[] running={false,false},wasLove={true,true};long[] paths={0,0};
        while(at<rows.size()){
            var s=rows.get(at);if(s[0].equals("B"))break;int t=Integer.parseInt(s[4]),id=Integer.parseInt(s[5]);String note=mode+"/"+startId+"/"+base+"/"+selected+"/"+t;
            if(ids.get()!=id+count-1){
                o.unload(COL);disk=new ItemEntityAnvil(root);o=owner(level,disk,ids,seeds,selected,sounds,posts,gate);
                eq(disk.read(COL).entities(),previous,note+" exact physical cold cohort");stats.cold++;
                Arrays.fill(running,false);Arrays.fill(paths,0);
            }
            eq(ids.get(),id+count-1,note+" actual constructors");
            Vec3[] old=new Vec3[count];StockGroundBreed[] oldStates=new StockGroundBreed[count];
            for(int j=0;j<count;j++){UUID u=who(id+j,id);old[j]=view(o,u).position();oldStates[j]=o.nativeGroundBreed(u);}
            sounds.clear();posts.clear();o.tick(List.of(COL),Map.of(COL,1L),t,2);o.flush(t,()->{});
            previous=disk.read(COL).entities();
            boolean retired=false;
            for(int j=0;j<count;j++){
                UUID u=who(id+j,id);var n=rows.get(at+j);var state=o.nativeGroundBreed(u);
                if(state==null){
                    var nativeAt=pos(n);var before=old[j];var shell=LiveItemEntities.dryCarryShell(body(before).sweep(nativeAt.x()-before.x(),nativeAt.y()-before.y(),nativeAt.z()-before.z())).inflate(0,1,0);
                    boolean peer=count==2&&shell.intersects(body(j==0?old[1]:pos(rows.get(at))));
                    boolean newPath=Boolean.parseBoolean(n[33])&&(oldStates[j]==null||!oldStates[j].stroll().running());
                    double sx=value(n[34]),sz=value(n[36]);boolean outer=newPath&&(sx<1||sx>=15||sz<1||sz>=15);
                    eq(peer||outer,true,note+" actual peer or unowned Stroll seam "+j);
                    if(peer)stats.peer++;else stats.outer++;
                    // After a genuine held guard withdrawal, no later
                    // partially simulated peer/goal cut is certified.
                    retired=true;break;
                }
            }
            if(retired){eq(gate.size(),0,note+" no new birth authority");break;}
            for(int j=0;j<count;j++){
                var n=rows.get(at++);eq(n[0],"P",note+" actual native body row");
                eq(Integer.parseInt(n[6]),j,note+" body slot");
                UUID u=who(id+j,id);var live=view(o,u);eq(live.entity(),id+j,note+" entity ID");
                var state=o.nativeGroundBreed(u);var p=live.position();var v=live.velocity();var got=new double[]{p.x(),p.y(),p.z(),v.x(),v.y(),v.z()};
                for(int i=0;i<6;i++)eq(raw(got[i]),num(n[7+i]),note+" native feet/delta "+i+"/"+j);
                eq(Float.floatToRawIntBits(live.yaw()),fnum(n[13]),note+" yaw");
                eq(Float.floatToRawIntBits(live.pitch()),fnum(n[14]),note+" pitch");
                eq(Float.floatToRawIntBits(live.headYaw()),fnum(n[15]),note+" head yaw");
                eq(live.ground(),Boolean.parseBoolean(n[16]),note+" grounded");
                var actual=o.bodyRandomState(u).orElseThrow();eq(actual.seed(),num(n[18]),note+" body RNG "+j);
                var probe=WorldgenRandom.Legacy.fromState(actual);
                eq(raw(probe.nextGaussian()),num(n[19]),note+" native cached next Gaussian "+j);
                eq(probe.rawSeed(),num(n[20]),note+" next Gaussian stream "+j);
                eq(o.residentIdleTicks(u),Integer.parseInt(n[21]),note+" no-action");
                eq(state.partner(),who(Integer.parseInt(n[25]),id),note+" actual held partner");
                eq(state.partner()!=null,Boolean.parseBoolean(n[24]),note+" native Breed");
                eq(state.loveTime(),Integer.parseInt(n[26]),note+" native goal love time");
                var lower=state.stroll();var nav=lower.nav();
                long made=Long.parseLong(n[27]);eq(nav.view().made(),made,note+" native paths made");
                eq(nav.view().next(),Integer.parseInt(n[28]),note+" native path cursor");
                var look=lower.look();eq(look!=null,Boolean.parseBoolean(n[29]),note+" lower random look");
                if(look!=null){eq(look.time(),Integer.parseInt(n[30]),note+" lower look clock");
                    eq(raw(look.relX()),num(n[31]),note+" lower look x");eq(raw(look.relZ()),num(n[32]),note+" lower look z");}
                eq(lower.running(),Boolean.parseBoolean(n[33]),note+" lower Stroll");
                var target=lower.target();eq(raw(target==null?0:target.x()+.5),num(n[34]),note+" Stroll target x");
                eq(raw(target==null?0:target.y()),num(n[35]),note+" Stroll target y");
                eq(raw(target==null?0:target.z()+.5),num(n[36]),note+" Stroll target z");
                var saved=find(previous,u).children();eq(saved.get("Pos"),vec(p),note+" physical position");eq(saved.get("Motion"),vec(v),note+" physical delta");
                eq(saved.get("fall_distance"),new DoubleTag(value(n[17])),note+" physical fall");
                eq(saved.get("Rotation"),new ListTag(5,List.of(new FloatTag(live.yaw()),new FloatTag(live.pitch()))),note+" physical body rotation");
                eq(saved.get("Age"),new IntTag(Integer.parseInt(n[22])),note+" physical age");
                eq(saved.get("InLove"),new IntTag(Integer.parseInt(n[23])),note+" physical love timer");
                if(state.partner()!=null){stats.active++;if(!running[j])stats.starts++;}
                else if(running[j])stats.stops++;
                running[j]=state.partner()!=null;
                if(wasLove[j]&&Integer.parseInt(n[23])==0){stats.expiry++;wasLove[j]=false;}
                stats.paths+=(int)(made-paths[j]);paths[j]=made;
                if(lower.running())stats.stroll++;
                if(!p.equals(old[j]))stats.motions++;
                frames++;
            }
            var n=rows.get(at++);eq(n[0],"S",note+" sound row");eq(sounds.size(),Integer.parseInt(n[5]),note+" exact sound count");
            for(int i=0;i<sounds.size();i++){
                var sound=sounds.get(i);int k=6+6*i;
                eq(sound.kind().name(),"minecraft:"+n[k],note+" sound");eq(Float.floatToRawIntBits(sound.kind().volume()),fnum(n[k+1]),note+" volume");
                eq(Float.floatToRawIntBits(sound.pitch()),fnum(n[k+2]),note+" pitch");
                eq(sound.at(),new Vec3(value(n[k+3]),value(n[k+4]),value(n[k+5])),note+" actual sound position");
            }
            n=rows.get(at++);eq(n[0],"E",note+" STEP row");eq(posts.size(),Integer.parseInt(n[5]),note+" native STEP posts");
            int grass=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:grass_block"));
            for(int i=0;i<posts.size();i++){
                var event=posts.get(i);int k=6+4*i;
                eq(event.event(),"minecraft:step",note+" event");eq(event.source(),who(Integer.parseInt(n[k]),id),note+" actual source");
                eq(event.feet(),new Vec3(value(n[k+1]),value(n[k+2]),value(n[k+3])),note+" actual STEP position");
                eq(event.supportState(),grass,note+" actual support");stats.steps++;
            }
            eq(o.loadedColumns(),holders,note+" no new holder");eq(gate.size(),0,note+" no unproved birth gate");
        }
        o.unload(COL);o=owner(level,new ItemEntityAnvil(root),ids,seeds,selected,sounds,posts,gate);
        eq(new ItemEntityAnvil(root).read(COL).entities(),previous,"actual cold final body cohort");stats.cold++;
        return frames;
    }
    public static void main(String...args)throws Exception{
        var cases=new LinkedHashMap<String,List<String[]>>();
        try(var in=Objects.requireNonNull(StockGroundBreedOwnerTest.class.getResourceAsStream("stock-ground-breed-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var n=line.split(" ");cases.computeIfAbsent(n[1]+"/"+n[2]+"/"+n[3],ignored->new ArrayList<>()).add(n);
            }
        }
        var root=Files.createTempDirectory("stock-ground-breed");int frames=0;var stats=new Stats();
        try{
            var store=new StockAnimalStepOwnerTest.Store(root.resolve("terrain"),false,false);
            var registry=VanillaWorldRegistries.v26_4_1().blockStates();int grass=registry.decode(new StringTag("minecraft:grass_block"));
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                var c=new ChunkPos(x,z);store.load(c);var doc=store.read(c).orElseThrow();
                var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);
                for(int xp=0;xp<16;xp++)for(int zp=0;zp<16;zp++)floor.set(xp,15,zp,grass);
                var changed=doc.withSection(ChunkSectionNbt.create(3).withPalette(floor.kind(),registry,floor));
                var tags=new LinkedHashMap<>(changed.tag().children());tags.put("isLightOn",new ByteTag((byte)1));store.write(changed.withTag(new CompoundTag(tags)));
            }
            try(var level=TicketedStockReadinessTest.level(store);var hold=level.holdSpawn(COL)){
                level.settleBetweenTicks();
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){var c=new ChunkPos(x,z);level.startWork(c,true);level.startWork(c,false);}
                level.settleBetweenTicks();
                for(var e:cases.entrySet()){
                    if(args.length>0&&!e.getKey().startsWith(args[0]))continue;
                    for(boolean selected:new boolean[]{false,true})frames+=run(level,root.resolve(e.getKey().replace('/','-')+"-"+selected),e.getValue(),selected,stats);
                }
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("stock grounded BreedGoal: "+frames+" native physical frames, "+stats.active+" active, "+stats.starts+" starts, "+stats.stops+" stops, "+stats.paths+" paths, "+stats.motions+" movements, "+stats.stroll+" lower Stroll, "+stats.expiry+" love expiry, "+stats.steps+" STEP, "+stats.cold+" cold, "+stats.peer+" peer, "+stats.outer+" path withdrawals");
    }
}
