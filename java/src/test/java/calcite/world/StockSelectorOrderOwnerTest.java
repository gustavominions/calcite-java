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

/** Exact player-only selector order on the current stock command and durable owner. */
public final class StockSelectorOrderOwnerTest {
    private record Row(String phase,String selector,String names) {}
    private static final List<Row> ROWS=List.of(
        new Row("initial","@a","A,B,C,D,E,F"),
        new Row("initial","@a[limit=2]","A,B"),
        new Row("initial","@p","B"),
        new Row("initial","@p[limit=3]","B,D,C"),
        new Row("initial","@a[sort=nearest]","B,D,C,F,A,E"),
        new Row("initial","@a[sort=furthest]","A,E,C,F,B,D"),
        new Row("initial","@a[sort=furthest,limit=3]","A,E,C"),
        new Row("initial","@a[x=0]","D,A,B,F,C"),
        new Row("initial","@a[x=0,limit=3]","D,A,B"),
        new Row("initial","@a[distance=0..]","D,A,B,F,C"),
        new Row("initial","@a[distance=0..2,sort=nearest]","D,B,F,C"),
        new Row("initial","@a[distance=0..3,sort=furthest,limit=3]","A,F,C"),
        new Row("initial","@a[dx=2,sort=nearest,limit=2]","D,B"),
        new Row("initial","@p[x=0]","D"),
        new Row("initial","@a[distance=0..0]",""),
        new Row("away","@a","A,B,C,D,E,F"),
        new Row("away","@a[x=0]","D,A,F,C"),
        new Row("away","@a[distance=0..2,sort=nearest]","D,F,C"),
        new Row("return","@a","A,B,C,D,E,F"),
        new Row("return","@a[x=0]","D,A,F,C,B"),
        new Row("return","@a[distance=0..2,sort=nearest]","D,B,F,C"),
        new Row("return","@a[x=0,limit=2]","D,A"),
        new Row("respawn","@a","A,B,C,D,E,F"),
        new Row("respawn","@p","B"),
        new Row("respawn","@a[x=0]","A,F,C,B,D"),
        new Row("respawn","@p[x=0]","B"),
        new Row("respawn","@a[distance=0..2,sort=nearest]","B,D,F,C"),
        new Row("respawn","@a[x=0,limit=2]","A,F"),
        new Row("respawn","@a[x=0,sort=furthest,limit=3]","A,F,C")
    );
    private static final String OVERWORLD="minecraft:overworld",NETHER="minecraft:the_nether";
    private static final String KEY="data/minecraft/scoreboard.dat";
    private static Player peer(String name,int joined,long entered,String world,double x){
        var pos=new Vec3(x,64,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        // Deliberately not socket-order and IDs have gaps (resident allocations).
        return new Player(new UUID(0,joined),name,joined*3,world,motion,0,-1,0,-1,20)
                .withSelectorOrder(joined*3,entered);
    }
    private static List<Player> phase(String name){
        long b=name.equals("away")?7:name.equals("return")||name.equals("respawn")?8:4;
        long d=name.equals("respawn")?9:1;
        return List.of(peer("D",4,d,OVERWORLD,1),peer("F",6,5,OVERWORLD,2),
                peer("B",2,b,name.equals("away")?NETHER:OVERWORLD,1),
                peer("A",1,2,OVERWORLD,3),peer("E",5,3,NETHER,3),peer("C",3,6,OVERWORLD,2));
    }
    private static final Player ORIGIN=peer("origin",10,10,OVERWORLD,0);
    private static final PreparedCohortService.CommandAccess ACCESS=(ids,stack,count)->{throw new AssertionError();};
    private static CompoundTag reply(StockScoreboardCommands b,String command,List<Player> players)throws Exception{
        var out=b.execute(command,4,true,ORIGIN,players,ACCESS).orElseThrow(()->new AssertionError("refused "+command));
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(out.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag l)tag=(CompoundTag)l.elements().getFirst();
        return tag;
    }
    private static String key(CompoundTag tag){return ((StringTag)tag.children().get("translate")).value();}
    private static List<String> scoreRows(Path file,String name)throws Exception{
        var root=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(file)).tag();
        var data=(CompoundTag)root.children().get("data");
        var rows=(ListTag)data.children().get("PlayerScores");
        var selected=new ArrayList<String>();
        for(var value:rows.elements()){
            var row=(CompoundTag)value;
            if(!new StringTag(name).equals(row.children().get("Objective")))continue;
            if(!new IntTag(7).equals(row.children().get("Score")))throw new AssertionError(row);
            selected.add(((StringTag)row.children().get("Name")).value());
        }
        return selected;
    }
    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("native-selector-order");
        try{
            var world=Files.createDirectory(scratch.resolve("world"));
            var logs=Files.createDirectory(scratch.resolve("rescue"));
            SavedWorldStartTest.setUp(world);
            Path file=world.resolve(KEY);int commands=0;int batches=0;
            try(var saved=SavedWorldStart.openWithRescueJournal(world,logs,"world",8L<<20)){
                var board=StockScoreboardCommands.open(saved);
                for(var row:ROWS){
                    var players=phase(row.phase());
                    var expected=row.names().isEmpty()?List.<String>of():List.of(row.names().split(","));
                    StockPlayerSelectors.validate(row.selector());
                    var actual=StockPlayerSelectors.select(row.selector(),ORIGIN,players).stream().map(Player::name).toList();
                    if(!expected.equals(actual))throw new AssertionError(row+" -> "+actual);
                    String objective="r"+commands++;
                    saved.rescueTick(2L*commands);
                    if(!key(reply(board,"scoreboard objectives add "+objective+" dummy",players)).endsWith(".success"))
                        throw new AssertionError("objective fixture");
                    batches++;
                    saved.rescueTick(2L*commands+1);
                    byte[] before=Files.readAllBytes(file);
                    var changed=reply(board,"scoreboard players set "+row.selector()+" "+objective+" 7",players);
                    if(expected.isEmpty()){
                        if(!key(changed).equals("argument.entity.notfound.entity")||!Arrays.equals(before,Files.readAllBytes(file)))
                            throw new AssertionError("empty selector published "+changed);
                    }else{
                        if(!key(changed).startsWith("commands.scoreboard.players.set.success."))
                            throw new AssertionError(row+" -> "+changed);
                        batches++;
                    }
                    if(!scoreRows(file,objective).equals(expected))throw new AssertionError(row+" owner rows differ");
                    var records=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
                    if(records.problem()!=null||records.torn()!=0||records.batches().size()!=batches||
                            !Arrays.equals(records.batches().getLast().records().getFirst().payload(),Files.readAllBytes(file)))
                        throw new AssertionError("owner journal "+row);
                }
                var players=phase("respawn");
                if(board.execute("scoreboard players set @a r0 1",1,true,ORIGIN,players,ACCESS).isPresent())
                    throw new AssertionError("authority changed");
                try{
                    StockPlayerSelectors.select("@a[team=red]",ORIGIN,players);
                    throw new AssertionError("new selector exposure");
                }catch(StockPlayerSelectors.UnsupportedOption expected){}
                // Legacy detached callers lacking owner metadata retain their existing order.
                var legacy=players.stream().map(p->new Player(p.id(),p.name(),p.entity(),p.dimension(),p.motion(),p.level())).toList();
                if(!StockPlayerSelectors.select("@a[limit=2]",ORIGIN,legacy).stream().map(Player::name).toList().equals(List.of("D","F")))
                    throw new AssertionError("legacy input order changed");
            }
            System.out.println(commands+" native selector lists and actual scoreboard row orders; "+batches+" exact journal batches");
        }finally{
            try(var walk=Files.walk(scratch)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }
}
