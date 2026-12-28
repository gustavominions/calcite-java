package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** CAL-3171 moving ordinary zombie with a separate external alert target. */
public final class ResidentMovingAlertTargetTest {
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
    private static CompoundTag idle(){
        var f=new LinkedHashMap<>(row(IDLE,"zombie",START.x(),START.z(),false).children());
        f.remove("NoGravity");
        f.put("attributes",new ListTag(10,List.of(attr("follow_range",1))));
        return new CompoundTag(f);
    }
    private static LiveResidentMobs.View body(LiveItemEntities o,UUID who){return o.mobViews().stream().filter(m->m.uuid().equals(who)).findFirst().orElseThrow();}
    private static void hit(LiveItemEntities o,UUID who,UUID attacker)throws Exception{o.smallFireballHit(body(o,who).entity(),new Vec3(0,0,.1),attacker);}
    private static void tick(LiveItemEntities o,int first,int n)throws Exception{for(int i=first;i<first+n;i++)o.tick(List.of(COL),i,2);}
    private static double dist(Vec3 a,Vec3 b){double x=a.x()-b.x(),z=a.z()-b.z();return x*x+z*z;}
    private static void exactSaved(LiveItemEntities o,ItemEntityAnvil disk,int time)throws Exception{
        var view=body(o,IDLE);o.flush(time,()->{});
        var saved=disk.read(COL).entities().stream().filter(r->IDLE.equals(LiveItemEntities.uuid(r.children().get("UUID")))).findFirst().orElseThrow().children();
        var p=view.position();var v=view.velocity();
        eq(saved.get("Pos"),vec(p.x(),p.y(),p.z()));eq(saved.get("Motion"),vec(v.x(),v.y(),v.z()));
    }
    private static void nativeTarget(LiveItemEntities o,int phase,int[] reference){
        UUID expected=switch(reference[phase]){case 3->PREY;case 5->NEXT;default->null;};
        if(!Objects.equals(o.mobGoalTarget(IDLE),expected))System.out.println("phase="+phase+" observer="+body(o,IDLE)+" hurtTarget="+o.mobGoalTarget(HURT));
        eq(o.mobGoalTarget(IDLE),expected);
    }
    private static void run(Path root,int[] reference)throws Exception{
        Files.createDirectory(root);
        var disk=new ItemEntityAnvil(root);
        var rows=List.of(idle(),row(HURT,"zombie",11.5,5.5,false),
                row(PREY,"blaze",11.5,11.5,true),row(LATER,"zombie",12.5,8.5,false),
                row(NEXT,"blaze",12.5,2.5,true));
        disk.initializeIfAbsent(COL,rows,0,()->{});
        try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var terrain=level.editable(COL).orElseThrow().world();
            int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
            for(int x=0;x<16;x++)for(int z=0;z<16;z++){
                terrain.setBlock(x,62,z,stone);terrain.setBlock(x,63,z,stone);
            }
            var o=ResidentWaterFallTest.residents(level,disk,false);
            tick(o,1,2);nativeTarget(o,0,reference);
            var before=body(o,IDLE).position();var target=body(o,PREY).position();
            hit(o,HURT,PREY);tick(o,3,3);nativeTarget(o,1,reference);
            // The ordinary nonzero-speed observer keeps its external
            // target while outside its personal range and really walks.
            for(int t=6;t<=11;t++){tick(o,t,1);nativeTarget(o,2,reference);}
            var after=body(o,IDLE).position();
            if(!(dist(after,target)<dist(before,target)&&dist(after,target)>1&&dist(after,before)>.01))
                throw new AssertionError("actual walking target retention did not move toward the distant prey: "+before+" -> "+after);
            exactSaved(o,disk,11);
            // Another living caller's alert refreshes both prey, but the
            // already-valid moving observer must not switch targets.
            hit(o,LATER,NEXT);tick(o,12,4);eq(o.mobGoalTarget(LATER),NEXT);nativeTarget(o,3,reference);
            exactSaved(o,disk,15);
            var victim=o.mobTarget(body(o,PREY).entity()).orElseThrow();
            Objects.requireNonNull(o.prepareMobStrike(victim,100,victim.position())).run();
            tick(o,16,2);nativeTarget(o,4,reference);
            hit(o,HURT,NEXT);tick(o,18,5);eq(o.mobGoalTarget(HURT),NEXT);nativeTarget(o,5,reference);
            exactSaved(o,disk,22);
        }
    }
    public static void main(String[] args)throws Exception{
        Path tmp=Files.createTempDirectory("resident-moving-alert");
        try {
            var reference=new int[6];
            try(var in=Objects.requireNonNull(ResidentMovingAlertTargetTest.class.getResourceAsStream("stock-moving-alert-source.tsv"))){
                for(var line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                    var row=line.split(" ");reference[Integer.parseInt(row[0])]=Integer.parseInt(row[1]);
                }
            }
            run(tmp.resolve("moving"),reference);
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("native target identities through actual moving ordinary low-range zombie, second alert retention, death and replacement; 3 physical Anvil saves");
    }
}
