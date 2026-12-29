package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Existing hurt-by alert assigns the sole current player to the real
 * stationary range-one recipient; no active target goal or attack admitted. */
public final class StockPlayerAlertOwnerTest {
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final UUID CALLER=new UUID(3171,6205),IDLE=new UUID(3171,6206),PLAYER=new UUID(3171,6207);
    private static final Vec3 AT=new Vec3(5.5,64,5.5),FROM=new Vec3(11.5,64,5.5),P=new Vec3(11.5,64,7.5),ZERO=new Vec3(0,0,0);
    private static void eq(Object got,Object want,String why){if(!Objects.equals(got,want))throw new AssertionError(why+": "+got+" != "+want);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static Tag attr(String id,double base){return new CompoundTag(Map.of("id",new StringTag("minecraft:"+id),"base",new DoubleTag(base)));}
    private static CompoundTag row(UUID id,Vec3 pos){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:zombie"));f.put("UUID",LiveItemEntities.uuidTag(id));
        f.put("Pos",vec(pos));f.put("Motion",vec(ZERO));f.put("Health",new FloatTag(20));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("NoGravity",new ByteTag((byte)1));f.put("OnGround",new ByteTag((byte)1));
        f.put("PersistenceRequired",new ByteTag((byte)1));
        if(id.equals(IDLE))f.put("attributes",new ListTag(10,List.of(attr("movement_speed",0),attr("follow_range",1))));
        return new CompoundTag(f);
    }
    private static LiveResidentMobs.View body(LiveItemEntities owner,UUID who){
        return owner.mobViews().stream().filter(m->m.uuid().equals(who)).findFirst().orElseThrow();
    }
    private static void observe(LiveItemEntities owner,boolean present,Mode mode,boolean alive){
        var body=new Body(PlayerPose.STANDING,1,.6F,false,false,false,false,0,.08,alive);
        var profile=new Profile(mode,Abilities.SURVIVAL,new Posture(false,!alive,false,false,false),body);
        var snap=new Snapshot(new Physics(P,ZERO,true,false,false,false,null,false),new Angles(0,0),profile,P,P,ZERO,0,0,0,false,0,true,false);
        owner.followSnowballs(PLAYER,100,snap,-1,-1,ResidentHostileSight.PLAIN,null,"Alice",present);
    }
    private static void external(LiveItemEntities owner,boolean active,String why)throws Exception{
        var m=LiveItemEntities.class.getDeclaredField("mobs");m.setAccessible(true);
        var rows=LiveResidentMobs.class.getDeclaredField("mobs");rows.setAccessible(true);
        var mob=((Map<?,?>)rows.get(m.get(owner))).get(IDLE);
        for(String field:List.of("externallyAlerted","nearestPlayerGoal","retaliating")){
            var f=mob.getClass().getDeclaredField(field);f.setAccessible(true);
            eq(f.getBoolean(mob),field.equals("externallyAlerted")&&active,why+" "+field);
        }
    }
    private static CompoundTag team(String name,String... members){
        return new CompoundTag(Map.of("Name",new StringTag(name),"Players",new ListTag(8,Arrays.stream(members).map(x->(Tag)new StringTag(x)).toList())));
    }
    private static void teams(SavedWorldStart.StockScoreboardSave board,boolean allied)throws Exception{
        var before=board.data();var f=new LinkedHashMap<>(before.children());
        var rows=allied?List.of(team("red",IDLE.toString(),"Alice")):List.of(team("red",IDLE.toString()),team("blue","Alice"));
        f.put("Teams",new ListTag(10,new ArrayList<Tag>(rows)));board.checkpoint(before,new CompoundTag(f));
    }
    private static void ray(LiveItemPhysics physics,boolean clear){
        var hit=physics.traceProjectile(new Vec3(AT.x(),AT.y()+(double)1.74F,AT.z()),new Vec3(P.x(),P.y()+(double)1.62F,P.z()));
        eq(hit==null||hit.missed(),clear,"physical held LOS");
    }
    private static void run(Path path,int scene,List<String[]> reference,SavedWorldStart.StockScoreboardSave board)throws Exception{
        var disk=new ItemEntityAnvil(path);disk.initializeIfAbsent(C,List.of(row(CALLER,FROM),row(IDLE,AT)),0,()->{});
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(C)){
            level.settleBetweenTicks();level.startWork(C,true);level.startWork(C,false);
            var terrain=level.editable(C).orElseThrow().world();
            int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
            for(int x=0;x<16;x++)for(int z=0;z<16;z++){terrain.setBlock(x,62,z,stone);terrain.setBlock(x,63,z,stone);}
            var o=ResidentWaterFallTest.residents(level,disk,false);o.sunBurning(()->false);
            if(board!=null){teams(board,false);o.bindResidentTeams(board);}
            eq(body(o,CALLER).entity(),1,"actual caller first");eq(body(o,IDLE).entity(),2,"recipient second");
            var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320);
            int ticks=scene==0?72:scene==3?7:8;
            for(int tick=1;tick<=ticks;tick++){
                String why=scene+"/"+tick;
                if(tick>=3){
                    if(tick==4)for(int y=64;y<=66;y++)terrain.setBlock(8,y,6,stone);
                    ray(physics,tick<4);
                    observe(o,scene!=0||tick<71,scene==1&&tick>=7?Mode.CREATIVE:Mode.SURVIVAL,scene!=2||tick<7);
                }
                if(tick==3){
                    var caller=body(o,CALLER);
                    var target=o.mobTarget(caller.entity()).orElseThrow();
                    Objects.requireNonNull(o.prepareMobStrike(target,1,P,PLAYER)).run();
                    if(!(body(o,CALLER).health()<20))throw new AssertionError("actual hit not committed");
                }
                if(board!=null&&tick==7)teams(board,true);
                var before=o.loadedColumns();o.tick(List.of(C),tick,2);
                boolean present;
                if(scene==3)present=tick>=3&&tick<7; // existing immediate committed team policy
                else{
                    final int t=tick;
                    var r=reference.stream().filter(x->Integer.parseInt(x[0])==scene&&Integer.parseInt(x[1])==t).findFirst().orElseThrow();
                    present=Integer.parseInt(r[2])==100;
                }
                eq(o.mobGoalTarget(IDLE),present?PLAYER:null,why+" native direct assigned target");
                external(o,present,why);
                if(tick==3)eq(o.mobGoalTarget(CALLER),PLAYER,why+" actual hurt-by caller");
                var idle=body(o,IDLE);eq(idle.position(),AT,why+" fixed zero-speed body");eq(idle.velocity(),ZERO,why+" physical zero velocity");
                eq(idle.health(),20F,why+" no damage");
                eq(o.mobAttacks().stream().anyMatch(a->a.attacker()==idle.entity()),false,why+" no recipient attack");
                eq(o.loadedColumns(),before,why+" no new admission");
            }
            o.flush(ticks,()->{});
            var saved=disk.read(C).entities().stream().filter(r->IDLE.equals(LiveItemEntities.uuid(r.children().get("UUID")))).findFirst().orElseThrow().children();
            eq(saved.get("Pos"),vec(AT),"physical recipient pose");eq(saved.get("Motion"),vec(ZERO),"physical recipient delta");
            eq(saved.containsKey("externallyAlerted"),false,"transient alert not stored");
            o.unload(C);var cold=ResidentWaterFallTest.residents(level,new ItemEntityAnvil(path),false);
            eq(cold.mobGoalTarget(IDLE),null,"cold body has no remembered direct target");external(cold,false,"cold");
        }
    }
    public static void main(String[] args)throws Exception{
        var rows=new ArrayList<String[]>();
        try(var in=Objects.requireNonNull(StockPlayerAlertOwnerTest.class.getResourceAsStream("stock-player-alert-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList())rows.add(line.split(":"));
        }
        eq(rows.size(),88,"native rows");
        var root=Files.createTempDirectory("stock-player-alert");
        try{
            for(int scene=0;scene<3;scene++)run(root.resolve("scene-"+scene),scene,rows,null);
            var metadata=Files.createDirectory(root.resolve("team-world"));SavedWorldStartTest.setUp(metadata);
            try(var save=SavedWorldStart.open(metadata)){run(root.resolve("team"),3,rows,save.stockScoreboard());}
        }finally{try(var paths=Files.walk(root)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
        System.out.println("88 native direct-player alert turns, clear and blocked physical rays, removal/creative/dead, committed same-team control, four cold Anvil reopens and no recipient attack");
    }
}
