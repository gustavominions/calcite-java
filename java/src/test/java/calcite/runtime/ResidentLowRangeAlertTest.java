package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** The CAL-3171 idle low-range zombie with a separate external alert target. */
public final class ResidentLowRangeAlertTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID IDLE=new UUID(3171,1),HURT=new UUID(3171,2),PREY=new UUID(3171,3),
            LATER=new UUID(3171,4),NEXT=new UUID(3171,5);
    private static final Vec3 START=new Vec3(5.5,64,5.5),ZERO=new Vec3(0,0,0);
    private static void eq(Object actual,Object wanted){if(!Objects.equals(actual,wanted))throw new AssertionError(actual+" != "+wanted);}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static Tag attr(String name,double base){return new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"base",new DoubleTag(base)));}
    private static CompoundTag row(UUID id,String type,double x,double z,boolean noAi){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+type));f.put("UUID",LiveItemEntities.uuidTag(id));
        f.put("Pos",vec(x,64,z));f.put("Motion",vec(0,0,0));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("NoGravity",new ByteTag((byte)1));f.put("OnGround",new ByteTag((byte)1));f.put("NoAI",new ByteTag((byte)(noAi?1:0)));
        f.put("Health",new FloatTag(20));f.put("PersistenceRequired",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static CompoundTag idle(double speed){
        var f=new LinkedHashMap<>(row(IDLE,"zombie",START.x(),START.z(),false).children());
        f.put("attributes",new ListTag(10,List.of(attr("movement_speed",speed),attr("follow_range",1))));
        return new CompoundTag(f);
    }
    private static LiveResidentMobs.View body(LiveItemEntities o,UUID who){return o.mobViews().stream().filter(m->m.uuid().equals(who)).findFirst().orElseThrow();}
    private static void hit(LiveItemEntities o,UUID who,UUID attacker)throws Exception{o.smallFireballHit(body(o,who).entity(),new Vec3(0,0,.1),attacker);}
    private static void tick(LiveItemEntities o,int first,int n)throws Exception{for(int i=first;i<first+n;i++)o.tick(List.of(COL),i,2);}
    private static void exactStill(LiveItemEntities o,ItemEntityAnvil disk)throws Exception{
        eq(body(o,IDLE).position(),START);eq(body(o,IDLE).velocity(),ZERO);
        o.flush(99,()->{});
        var saved=disk.read(COL).entities().stream().filter(r->IDLE.equals(LiveItemEntities.uuid(r.children().get("UUID")))).findFirst().orElseThrow().children();
        eq(saved.get("Pos"),vec(START.x(),START.y(),START.z()));eq(saved.get("Motion"),vec(0,0,0));
    }
    private static void run(Path root,double speed,boolean opaque,boolean ownHurt,boolean baseline)throws Exception{
        Files.createDirectory(root);
        var disk=new ItemEntityAnvil(root);
        var rows=new ArrayList<CompoundTag>(List.of(idle(speed),row(HURT,"zombie",11.5,5.5,false),
                row(PREY,"blaze",11.5,11.5,true),row(LATER,"zombie",12.5,8.5,false),row(NEXT,"blaze",12.5,2.5,true)));
        if(opaque)rows.add(row(new UUID(3171,9),"armor_stand",6.5,6.5,true));
        disk.initializeIfAbsent(COL,rows,0,()->{});
        try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var terrain=level.editable(COL).orElseThrow().world();
            int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
            for(int x=0;x<16;x++)for(int z=0;z<16;z++){
                terrain.setBlock(x,62,z,stone);terrain.setBlock(x,63,z,stone);
            }
            var o=ResidentWaterFallTest.residents(level,disk,false);
            tick(o,1,2);eq(o.mobGoalTarget(IDLE),null);
            if(ownHurt){
                hit(o,IDLE,PREY);tick(o,3,8);
                eq(o.mobGoalTarget(IDLE),null);return; // an actual HurtBy goal still owns its continuation gate
            }
            hit(o,HURT,PREY);tick(o,3,5);
            eq(o.mobGoalTarget(HURT),PREY);
            if(speed!=0||opaque){
                eq(o.mobGoalTarget(IDLE),null);return;
            }
            eq(o.mobGoalTarget(IDLE),PREY);
            if(baseline)return;
            exactStill(o,disk);
            for(int i=8;i<=14;i++){tick(o,i,1);eq(o.mobGoalTarget(IDLE),PREY);}
            exactStill(o,disk);
            // A real death invalidates the external target; a new alert
            // may take it up without manufacturing a running TargetGoal.
            var victim=o.mobTarget(body(o,PREY).entity()).orElseThrow();
            var lethal=Objects.requireNonNull(o.prepareMobStrike(victim,100,victim.position()));lethal.run();
            tick(o,15,2);eq(o.mobGoalTarget(IDLE),null);
            hit(o,LATER,NEXT);tick(o,17,5);
            eq(o.mobGoalTarget(IDLE),NEXT);exactStill(o,disk);
        }
    }
    public static void main(String[] args)throws Exception{
        Path tmp=Files.createTempDirectory("resident-low-range-alert");
        boolean old=Arrays.equals(args,new String[]{"--old-owner-probe"});
        try{
            run(tmp.resolve("called"),0,false,false,old);
            if(!old){
                run(tmp.resolve("moving"),.2,false,false,false);
                run(tmp.resolve("opaque"),0,true,false,false);
                run(tmp.resolve("own-hurt"),0,false,true,false);
            }
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("ResidentLowRangeAlertTest: external resident target retained on actual stationary follow_range=1 idle, unchanged physical pose/velocity, dead/re-alert, moving/opaque/own-hurt controls");
    }
}
