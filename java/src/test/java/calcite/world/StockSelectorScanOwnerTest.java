package calcite.world;

import calcite.command.StockPlayerSelectors;
import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.runtime.PreparedCohortService;
import calcite.runtime.PreparedCohortService.Player;
import calcite.runtime.StockScoreboardCommands;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;

import java.nio.file.*;
import java.util.*;

/** Current stock selector path: source-derived stable scan/order and actual durable score holder edits. */
public final class StockSelectorScanOwnerTest {
    private static final String OVERWORLD="minecraft:overworld",NETHER="minecraft:the_nether";
    private static final String KEY="data/minecraft/scoreboard.dat";
    private static final PreparedCohortService.CommandAccess ACCESS=(ids,stack,count)->{throw new AssertionError();};
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Player player(String name,int id,long enter,String dim,double x,double y,double z,float yaw,float pitch,
                                 float health,int level,boolean alive){
        var pos=new Vec3(x,y,z);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        var original=AuthoritativeMovement.Profile.SURVIVAL;
        var b=original.body();
        var body=new AuthoritativeMovement.Body(b.pose(),b.scale(),b.stepHeight(),b.noPhysics(),b.gliding(),b.spinning(),
                b.levitation(),b.impulseGrace(),b.gravity(),alive);
        var profile=new AuthoritativeMovement.Profile(original.mode(),original.abilities(),original.posture(),body);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(yaw,pitch),profile,
                pos,pos,zero,0,0,0,false,0,true,false);
        return new Player(new UUID(0,id),name,id*3,dim,motion,level,-1,0,-1,health).withSelectorOrder(id,enter);
    }
    private static final Player ORIGIN=player("Origin",20000,20000,OVERWORLD,0,64,0,0,0,20,0,true);
    private static List<String> names(List<Player> rows){return rows.stream().map(Player::name).toList();}
    private record Row(String selector,List<String> want){}
    private static Row row(String selector,String...names){return new Row(selector,List.of(names));}
    private static final List<Row> FIXED=List.of(
        row("@a","Dead","B","A","C","Away","Gone"),
        row("@e[type=player]","B","A","C","Away"),
        row("@n[type=player]","B"),
        row("@p","Dead"),
        row("@a[sort=nearest,limit=4]","Dead","Gone","B","A"),
        row("@e[type=player,sort=nearest,limit=3]","B","A","Away"),
        row("@a[sort=furthest,limit=2]","C","B"),
        row("@a[x_rotation=0.1000000005]","B","A"),
        row("@a[y_rotation=179.999997..-179.999997]","B","A"),
        row("@a[distance=0]","Dead","Gone"),
        row("@e[type=player,distance=0]"),
        row("@e[type=player,distance=0..1,sort=nearest]","A","B"),
        row("@a[dx=-1,dy=0,dz=0,sort=arbitrary]","A","B","Dead","Gone"),
        row("@a[x=0,limit=3]","A","C","B")
    );
    private static List<Player> fixture(){
        var dead=player("Dead",1,4,OVERWORLD,0,64,0,0,0,0,0,false);
        var b=player("B",2,3,OVERWORLD,1,64,0,180,.1f,20,5,true);
        var a=player("A",3,1,OVERWORLD,-1,64,0,-180,.1f,20,5,true);
        var c=player("C",4,2,OVERWORLD,3,64,0,45,5,20,7,true);
        var away=player("Away",5,6,NETHER,1,64,0,0,0,20,0,true);
        var gone=player("Gone",6,5,OVERWORLD,0,64,0,0,0,20,0,false);
        return List.of(c,away,b,gone,dead,a);
    }
    private static CompoundTag feedback(StockScoreboardCommands board,String command,List<Player> players)throws Exception{
        var out=board.execute(command,4,true,ORIGIN,players,ACCESS).orElseThrow(()->new AssertionError("refused "+command));
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(out.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag l)tag=(CompoundTag)l.elements().getFirst();
        return tag;
    }
    private static String key(CompoundTag tag){return ((StringTag)tag.children().get("translate")).value();}
    private static List<String> scoreRows(Path file,String objective)throws Exception{
        var root=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(file)).tag();
        var data=(CompoundTag)root.children().get("data");
        var rows=(ListTag)data.children().get("PlayerScores");
        var result=new ArrayList<String>();
        if(rows!=null)for(var tag:rows.elements()){
            var fields=((CompoundTag)tag).children();
            if(!new StringTag(objective).equals(fields.get("Objective")))continue;
            eq(fields.get("Score"),new IntTag(7));
            result.add(((StringTag)fields.get("Name")).value());
        }
        return result;
    }
    private static void owner()throws Exception{
        var all=fixture();var scratch=Files.createTempDirectory("selector-scan-owner");
        try{
            var world=Files.createDirectory(scratch.resolve("world"));var rescue=Files.createDirectory(scratch.resolve("rescue"));
            SavedWorldStartTest.setUp(world);Path file=world.resolve(KEY);int batches=0;
            try(var owner=SavedWorldStart.openWithRescueJournal(world,rescue,"world",8L<<20)){
                var board=StockScoreboardCommands.open(owner);
                for(int i=0;i<FIXED.size();i++){
                    var row=FIXED.get(i);String objective="scan"+i;
                    StockPlayerSelectors.validate(row.selector());
                    eq(names(StockPlayerSelectors.select(row.selector(),ORIGIN,all)),row.want);
                    owner.rescueTick(2L*i+1);
                    eq(key(feedback(board,"scoreboard objectives add "+objective+" dummy",all)),
                            "commands.scoreboard.objectives.add.success");
                    batches++;owner.rescueTick(2L*i+2);byte[] before=Files.readAllBytes(file);
                    var reply=key(feedback(board,"scoreboard players set "+row.selector()+" "+objective+" 7",all));
                    if(row.want.isEmpty()){
                        eq(reply,"argument.entity.notfound.entity");eq(Arrays.equals(before,Files.readAllBytes(file)),true);
                    }else{
                        if(!reply.startsWith("commands.scoreboard.players.set.success."))throw new AssertionError(reply);
                        batches++;
                    }
                    eq(scoreRows(file,objective),row.want);
                    var frames=RescueJournalFrames.read(Files.readAllBytes(rescue.resolve("journal-1.bin")));
                    eq(frames.problem(),null);eq(frames.torn(),0);eq(frames.batches().size(),batches);
                    eq(Arrays.equals(frames.batches().getLast().records().getFirst().payload(),Files.readAllBytes(file)),true);
                }
                eq(board.execute("scoreboard players set @e[type=player] scan0 99",1,true,ORIGIN,all,ACCESS).isPresent(),false);
                try{
                    StockPlayerSelectors.select("@a[tag=other]",ORIGIN,all);throw new AssertionError("unsupported option admitted");
                }catch(StockPlayerSelectors.UnsupportedOption expected){}
            }
            try(var reopened=SavedWorldStart.openWithRescueJournal(world,rescue,"world",8L<<20)){
                for(int i=0;i<FIXED.size();i++)eq(scoreRows(file,"scan"+i),FIXED.get(i).want);
            }
            System.out.println(FIXED.size()+" source rows; "+batches+" actual durable command batches and cold reopen");
        }finally{
            try(var walk=Files.walk(scratch)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
    // Separate direct transcription of the native player scan and insertion
    // sort, not using the Java selector implementation's helpers.
    private static double distance(Player p){
        var q=p.motion().position();double dx=q.x(),dy=q.y()-64,dz=q.z();
        return dx*dx+dy*dy+dz*dz;
    }
    private static List<Player> reference(List<Player> all,int shape,int sort,int limit,boolean alive){
        boolean local=shape!=0;
        var ordered=new ArrayList<>(all);
        ordered.sort(Comparator.comparingLong(local?Player::selectorEntered:Player::selectorJoined));
        var result=new ArrayList<Player>();
        for(Player p:ordered){
            var pos=p.motion().position();
            if(local&&!p.dimension().equals(OVERWORLD))continue;
            if(alive&&(!p.motion().profile().body().alive()||p.health()<=0))continue;
            if(shape==1&&distance(p)>16.0)continue;
            if(shape==2){
                double half=.6f/2.0f,height=1.8f;
                if(!(pos.x()-half<5&&pos.x()+half>0&&pos.y()<65&&pos.y()+height>64&&pos.z()-half<5&&pos.z()+half>0))continue;
            }
            if(shape==3&&p.level()<4)continue;
            result.add(p);
            if(sort==0&&result.size()>=limit)break;
        }
        if(sort!=0){
            for(int i=1;i<result.size();i++){
                int j=i;
                while(j>0){
                    double after=distance(result.get(j)),before=distance(result.get(j-1));
                    if(!(sort==1?after<before:after>before))break;
                    Collections.swap(result,j,j-1);j--;
                }
            }
        }
        return result.subList(0,Math.min(limit,result.size()));
    }
    private static void large(){
        var random=new Random(1837);var all=new ArrayList<Player>();int n=384;
        for(int i=1;i<=n;i++)
            all.add(player("P"+i,i,n+1-i,i%7==0?NETHER:OVERWORLD,
                    random.nextInt(13)-6,64+random.nextInt(5)-2,random.nextInt(13)-6,
                    random.nextInt(360)-180,random.nextInt(180)-90,i%13==0?0:20,i%9,i%11!=0));
        Collections.shuffle(all,random);int cases=0;long selected=0;
        for(int shape=0;shape<4;shape++)for(int sort=0;sort<3;sort++)for(int limit:new int[]{1,2,7,39,400})for(boolean alive:new boolean[]{false,true}){
            String order=new String[]{"arbitrary","nearest","furthest"}[sort];
            String geometry=new String[]{"","distance=0..4,","dx=4,dy=0,dz=4,","level=4..,x=0,"}[shape];
            String selector=(alive?"@e[type=player,":"@a[")+geometry+"sort="+order+",limit="+limit+"]";
            StockPlayerSelectors.validate(selector);
            var expected=reference(all,shape,sort,limit,alive);
            var actual=StockPlayerSelectors.select(selector,ORIGIN,all);
            eq(names(actual),names(expected));cases++;selected+=actual.size();
        }
        // The native strict comparator treats NaN as an insertion barrier.
        // This is only a detached robustness control, not a live position claim.
        var barrier=List.of(player("A",1,1,OVERWORLD,8,64,0,0,0,20,0,true),
                player("NaN",2,2,OVERWORLD,Double.NaN,64,0,0,0,20,0,true),
                player("B",3,3,OVERWORLD,1,64,0,0,0,20,0,true));
        eq(names(StockPlayerSelectors.select("@p",ORIGIN,barrier)),List.of("A"));
        eq(names(StockPlayerSelectors.select("@a[sort=nearest]",ORIGIN,barrier)),List.of("A","NaN","B"));
        // Native arbitrary selection scans only until the requested match.
        // Metadata order validation scans each row once, so total list
        // accesses here are exactly N+3 rather than two full scans plus copy.
        all.sort(Comparator.comparingLong(Player::selectorJoined));
        class Probe extends AbstractList<Player>{
            int reads;public int size(){return all.size();}
            public Player get(int i){reads++;return all.get(i);}
        }
        var probe=new Probe();
        eq(names(StockPlayerSelectors.select("@a[limit=3]",ORIGIN,probe)),List.of("P1","P2","P3"));
        eq(probe.reads,n+3);
        System.out.println(cases+" large source-transcribed selector scans; "+selected+" ordered selected rows; "+probe.reads+" reads for ordered arbitrary limit3");
    }
    public static void main(String[] args)throws Exception{large();owner();}
}
