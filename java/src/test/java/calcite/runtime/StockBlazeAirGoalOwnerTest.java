package calcite.runtime;

import calcite.game.Vec3;
import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Native active Blaze goal transfer through real held terrain and entity Anvil. */
public final class StockBlazeAirGoalOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3171,1);
    private static final Vec3 START=new Vec3(8.5,200,8.5),ZERO=new Vec3(0,0,0);
    private static void eq(Object a,Object b,String why){
        if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);
    }
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static CompoundTag initial(int mode,boolean silent){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:blaze"));f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("Pos",vec(START));f.put("Motion",vec(new Vec3(0,mode==0?-.2:mode==2?.06:0,0)));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new FloatTag(20));f.put("DeathTime",new ShortTag((short)0));f.put("HurtTime",new ShortTag((short)0));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("OnGround",new ByteTag((byte)0));
        f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));f.put("fall_distance",new DoubleTag(0));
        f.put("AbsorptionAmount",new FloatTag(0));f.put("current_impulse_context_reset_grace_time",new IntTag(0));
        f.put("CanPickUpLoot",new ByteTag((byte)0));f.put("PersistenceRequired",new ByteTag((byte)1));
        f.put("LeftHanded",new ByteTag((byte)0));if(mode!=1)f.put("NoGravity",new ByteTag((byte)1));
        if(silent)f.put("Silent",new ByteTag((byte)1));return new CompoundTag(f);
    }
    private static void player(LiveItemEntities owner,int entity,double y,boolean hostile){
        var at=new Vec3(8.5,y,8.5);var p=Profile.SURVIVAL;
        if(!hostile)p=new Profile(Mode.SPECTATOR,p.abilities(),p.posture(),p.body());
        var state=new Snapshot(new Physics(at,ZERO,false,false,false,false,null,false),new Angles(0,0),
                p,at,at,ZERO,0,0,0,false,0,true,false);
        owner.followSnowballs(new UUID(3171,entity),entity,state);
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,
                                        RegionCounters.Seeds seeds,List<ResidentIdleAmbient.Sound> sounds,boolean selected)throws Exception{
        return owner(level,disk,ids,seeds,sounds,selected,false);
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,
                                        RegionCounters.Seeds seeds,List<ResidentIdleAmbient.Sound> sounds,boolean selected,boolean uncertain)throws Exception{
        var play=new LivePlayWorld(level,true,e->{throw new AssertionError("unexpected terrain publication");});
        var shapes=MovementShapeCatalog.builtin();var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,false);
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("unexpected terrain drop");}
            public void event(BlockPos p,int id,int n){throw new AssertionError("unexpected terrain event");}
            public void sound(BlockPos p,String id){throw new AssertionError("unexpected terrain sound");}
            public void blockChanged(BlockPos p){throw new AssertionError("unexpected terrain change");}
        },new Random(1),1,2,false,true,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));
        var o=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
        if(selected){var reservations=new StockConstructorReservations(seeds,0);if(uncertain)reservations.uncertain();
            o.bindNativeSavedConstructorReservations(reservations);}
        else o.bindBodySeeds(seeds,()->0L);
        o.bindResidentIdleAmbient(sounds::add);o.sunBurning(()->false);
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
            var p=new ChunkPos(x,z);if(level.full(p).isPresent())o.activate(p);
        }
        return o;
    }

    private static int run(TicketedStockLevel level,Path root,List<String[]> rows,boolean selected)throws Exception{
        var first=rows.getFirst();int mode=Integer.parseInt(first[0]),startId=Integer.parseInt(first[1]);
        var input=initial(mode,startId==2);var disk=new ItemEntityAnvil(root);
        disk.initializeIfAbsent(COL,List.of(input),0,()->{});
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var ids=new AtomicInteger(startId-1);var seeds=new RegionCounters.Seeds(1785L,0);
        var o=owner(level,disk,ids,seeds,sounds,selected);var holders=o.loadedColumns();
        var previous=List.of(input);int count=0;
        for(var s:rows){
            int turn=Integer.parseInt(s[2]),id=Integer.parseInt(s[3]);String message=mode+"/"+startId+"/"+selected+"/"+turn;
            if(id!=ids.get()){
                o.unload(COL);disk=new ItemEntityAnvil(root);o=owner(level,disk,ids,seeds,sounds,selected);
                eq(disk.read(COL).entities(),previous,message+" native cold input");
            }
            eq(ids.get(),id,message+" constructor id");sounds.clear();
            double feet=Double.longBitsToDouble(Long.parseUnsignedLong(s[4]));
            if(mode==2||mode==5||mode==6&&turn>=14)player(o,100,feet-24,true);
            if(mode==3)player(o,100,feet+24,true);
            if(mode==4){player(o,100,feet-24,true);player(o,101,feet+24,true);player(o,102,feet+16,false);}
            o.tick(List.of(COL),Map.of(COL,1L),turn,2);o.flush(turn,()->{});
            var live=o.mobViews().getFirst();var v=live.velocity();var p=live.position();
            double[] vals={p.x(),p.y(),p.z(),v.x(),v.y(),v.z()};
            for(int i=0;i<6;i++)eq(Double.doubleToRawLongBits(vals[i]),Long.parseUnsignedLong(s[13+i]),message+" native feet/delta "+i);
            int target=Integer.parseInt(s[5]);
            eq(o.mobGoalTarget(ID),target==-1?null:new UUID(3171,target),message+" native target");
            var goal=o.blazeAirView(ID);if(goal==null)throw new AssertionError(message+" missing actual native air goal");
            eq(goal.running(),Boolean.parseBoolean(s[6]),message+" native attack running");
            eq(goal.step(),Integer.parseInt(s[7]),message+" attack step");
            eq(goal.time(),Integer.parseInt(s[8]),message+" attack time");
            eq(goal.unseen(),Integer.parseInt(s[9]),message+" attack unseen");
            eq(o.residentIdleTicks(ID),Integer.parseInt(s[10]),message+" no action clock");
            eq(goal.hoverTime(),Integer.parseInt(s[11]),message+" hover clock");
            eq(Float.floatToRawIntBits(goal.hoverOffset()),Integer.parseUnsignedInt(s[12]),message+" hover offset");
            eq(o.bodyRandomState(ID).orElseThrow().seed(),Long.parseUnsignedLong(s[20]),message+" exact constructor stream");
            eq(Float.floatToRawIntBits(live.yaw()),Integer.parseUnsignedInt(s[21]),message+" yaw");
            eq(Float.floatToRawIntBits(live.pitch()),Integer.parseUnsignedInt(s[22]),message+" pitch");
            eq(Float.floatToRawIntBits(live.headYaw()),Integer.parseUnsignedInt(s[23]),message+" head yaw");
            eq(sounds.size(),Integer.parseInt(s[24]),message+" native ambient sound count");
            for(int i=0;i<sounds.size();i++){
                var sound=sounds.get(i);eq(sound.kind().name(),"minecraft:"+s[25+i*3],message+" sound identity");
                eq(Float.floatToRawIntBits(sound.kind().volume()),Integer.parseUnsignedInt(s[26+i*3]),message+" volume");
                eq(Float.floatToRawIntBits(sound.pitch()),Integer.parseUnsignedInt(s[27+i*3]),message+" pitch");
            }
            previous=new ItemEntityAnvil(root).read(COL).entities();var saved=previous.getFirst().children();
            eq(saved.get("Pos"),vec(p),message+" physical position");eq(saved.get("Motion"),vec(v),message+" physical motion");
            eq(saved.get("fall_distance"),new DoubleTag(Double.longBitsToDouble(Long.parseUnsignedLong(s[19]))),message+" native physical fall");
            eq(saved.get("Health"),new FloatTag(20),message+" health");
            eq(saved.get("Rotation"),new ListTag(5,List.of(
                    new FloatTag(Float.intBitsToFloat(Integer.parseUnsignedInt(s[21]))),
                    new FloatTag(Float.intBitsToFloat(Integer.parseUnsignedInt(s[22]))))),message+" physical native rotation");
            eq(o.loadedColumns(),holders,message+" no holder acquisition");
            eq(o.mobAttacks().size(),0,message+" no strike");
            eq(o.blazeFireballViews().isEmpty(),true,message+" no fake projectile");
            count++;
        }
        o.unload(COL);o=owner(level,new ItemEntityAnvil(root),ids,seeds,sounds,selected);
        eq(new ItemEntityAnvil(root).read(COL).entities(),previous,"cold body");
        return count;
    }
    private static void control(TicketedStockLevel level,Path root,String kind)throws Exception{
        var fields=new LinkedHashMap<String,Tag>(initial(3,false).children());
        if(kind.equals("moving"))fields.put("Motion",vec(new Vec3(.02,0,0)));
        if(kind.equals("attribute"))fields.put("attributes",new ListTag(10,List.of(new CompoundTag(Map.of(
                "id",new StringTag("minecraft:follow_range"),"base",new DoubleTag(12))))));
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(new CompoundTag(fields)),0,()->{});
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var ids=new AtomicInteger();var seeds=new RegionCounters.Seeds(1785L,0);
        var o=owner(level,disk,ids,seeds,sounds,true,kind.equals("uncertain"));
        player(o,100,kind.equals("close")?204:224,true);
        o.tick(List.of(COL),Map.of(COL,1L),1,2);o.flush(1,()->{});
        eq(o.blazeAirView(ID),null,kind+" not an exact air goal");
        eq(new ItemEntityAnvil(root).read(COL).entities().size(),1,kind+" original ordinary admission retained");
    }
    private static void withdrawal(TicketedStockLevel level,Path root)throws Exception{
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(initial(3,false)),0,()->{});
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var ids=new AtomicInteger();var seeds=new RegionCounters.Seeds(1785L,0);
        var o=owner(level,disk,ids,seeds,sounds,true);
        for(int t=1;t<=8;t++){
            player(o,100,o.mobViews().getFirst().position().y()+24,true);
            o.tick(List.of(COL),Map.of(COL,1L),t,2);
        }
        eq(o.mobGoalTarget(ID),new UUID(3171,100),"actual acquired target");
        eq(o.blazeAirView(ID).running(),true,"actual charging attack");
        var terrain=level.editable(COL).orElseThrow().world();
        int web=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:cobweb"));
        terrain.setBlock(8,212,8,web);
        player(o,100,o.mobViews().getFirst().position().y()+24,true);o.tick(List.of(COL),Map.of(COL,1L),9,2);
        eq(o.blazeAirView(ID),null,"unproved custom ray retires the exact state");
        eq(o.blazeFireballViews().isEmpty(),true,"retirement does not invent a shot");
        terrain.setBlock(8,212,8,0);
        player(o,100,o.mobViews().getFirst().position().y()+24,true);o.tick(List.of(COL),Map.of(COL,1L),10,2);o.flush(10,()->{});
        eq(o.blazeAirView(ID),null,"never restart partial random stream when geometry returns");
        eq(new ItemEntityAnvil(root).read(COL).entities().size(),1,"physical owner retained");
    }
    public static void main(String...args)throws Exception{
        var cases=new LinkedHashMap<String,List<String[]>>();
        try(var in=Objects.requireNonNull(StockBlazeAirGoalOwnerTest.class.getResourceAsStream("stock-blaze-air-goal-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var s=line.split(" ");eq(s.length,25+3*Integer.parseInt(s[24]),"native columns");
                cases.computeIfAbsent(s[0]+"/"+s[1],ignored->new ArrayList<>()).add(s);
            }
        }
        var root=Files.createTempDirectory("stock-blaze-air");int frames=0;
        try{
            var store=new StockAnimalStepOwnerTest.Store(root.resolve("terrain"),false,false);
            try(var level=TicketedStockReadinessTest.level(store);var held=level.holdSpawn(COL)){
                level.settleBetweenTicks();
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){var p=new ChunkPos(x,z);level.startWork(p,true);level.startWork(p,false);}
                for(var rows:cases.values()){
                    if(args.length>0&&!rows.getFirst()[0].equals(args[0]))continue;
                    for(boolean selected:new boolean[]{false,true})
                        frames+=run(level,root.resolve(rows.getFirst()[0]+"-"+rows.getFirst()[1]+"-"+selected),rows,selected);
                }
                if(args.length==0){
                    for(String kind:List.of("moving","attribute","uncertain","close"))control(level,root.resolve(kind),kind);
                    withdrawal(level,root.resolve("withdrawal"));
                }
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        if(args.length==0){eq(cases.size(),14,"native routes");eq(frames,1288,"native physical frames");}
        System.out.println("stock blaze native air goals: "+frames+" exact physical frames");
    }
}
