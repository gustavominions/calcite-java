package calcite.runtime;

import calcite.game.*;
import calcite.wire.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.io.IOException;

/** First committed owner turn, with transport-free local replay and actual scoreboard. */
public final class StockScoreboardJoinStateTest {
    private static final LoginConfigurationSession.Result ADMISSION=new LoginConfigurationSession.Result(
            new LoginPackets.Profile(new UUID(0,1),"FixturePlayer",List.of()),
            ConfigurationPackets.ClientInformation.defaults(),Optional.empty(),true);
    private static final PreparedCohortService.CommandAccess SILENT=new PreparedCohortService.CommandAccess(){
        public boolean give(List<UUID> ids,ScalarItemStacks.Stack item,int count){throw new AssertionError();}
        public void broadcast(List<byte[]> packets){/* No active fixture peers before admission. */}
    };
    private static BoundedPlayTranscript.Session session(){
        var collision=new AuthoritativeMovement.World(){
            public AuthoritativeMovement.Physics simulate(AuthoritativeMovement.Snapshot old,Vec3 delta,boolean ground){return old.physics();}
            public boolean boxFree(AuthoritativeMovement.Snapshot state,Aabb box){return true;}
            public boolean collidesWithAnythingNew(AuthoritativeMovement.Snapshot state,Aabb box,Vec3 at){return false;}
            public boolean noBlocksAround(AuthoritativeMovement.Snapshot state){return true;}
        };
        var controller=new AuthoritativeMovement(collision,new Vec3(0.5,64,0.5),new AuthoritativeMovement.Angles(0,0));
        var motion=new PlayMotionBinding(controller,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
        var source=new SavedChunkViewSource(at->Optional.empty(),1);
        var view=new PlayerChunkView(source,PlayerChunkView.Rate.vanilla(),1024);
        return new BoundedPlayTranscript.Session(motion,view,source,2,1,motion.snapshot(),(who,step)->{});
    }
    private static void command(StockScoreboardCommands board,String command,PreparedCohortService.CommandAccess access)throws Exception{
        if(board.execute(command,4,true,null,List.of(),access).isEmpty())throw new AssertionError(command);
    }
    private static boolean bytes(List<byte[]> a,List<byte[]> b){
        if(a.size()!=b.size())return false;
        for(int i=0;i<a.size();i++)if(!Arrays.equals(a.get(i),b.get(i)))return false;
        return true;
    }
    private static void reject(List<byte[]> input)throws Exception{
        try(var s=session()){
            try{s.withScoreboardJoin(input);throw new AssertionError("invalid join accepted");}
            catch(ProtocolException expected){}
        }
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("scoreboard-first-play");
        try{
            SavedWorldStartTest.setUp(root);
            try(var world=SavedWorldStart.open(root)){
                var board=StockScoreboardCommands.open(world);
                command(board,"team add red",SILENT);
                command(board,"team join red FixturePlayer",SILENT);
                command(board,"team modify red color red",SILENT);
                command(board,"scoreboard objectives add points dummy",SILENT);
                command(board,"scoreboard players set FixturePlayer points 2",SILENT);
                command(board,"scoreboard objectives setdisplay sidebar points",SILENT);
                List<byte[]> stale=board.joinSnapshot();
                var observed=new ArrayList<byte[]>();var openings=new AtomicInteger();var reads=new AtomicInteger();
                var play=new BoundedPlayTranscript(auth->{
                    if(auth!=ADMISSION)throw new AssertionError("wrong local replay admission");
                    openings.incrementAndGet();
                    return session().withScoreboardJoin(board.joinSnapshot());
                },8,8,Duration.ofSeconds(2));
                play.observeOwnerOutput(body->observed.add(body.clone()));
                // A previously captured bootstrap view becomes stale before active Play.
                command(board,"team add blue",SILENT);
                command(board,"team join blue FixturePlayer",SILENT);
                command(board,"team modify blue color dark_blue",SILENT);
                command(board,"scoreboard players set FixturePlayer points 7",SILENT);
                var current=board.joinSnapshot();
                if(bytes(stale,current))throw new AssertionError("stale reference");
                if(!(PlayTeamPackets.decode(current.getFirst()).action() instanceof PlayTeamPackets.Add))
                    throw new AssertionError("team-first join");
                // Validate wrong packet phases/duplicates on isolated sessions first.
                var duplicate=new ArrayList<>(current);duplicate.add(0,current.getFirst());reject(duplicate);
                var wrong=new ArrayList<>(current);wrong.add(new PlayTeamPackets.Team("red",PlayTeamPackets.Remove.INSTANCE).encode());reject(wrong);
                var reversed=new ArrayList<>(current);Collections.reverse(reversed);reject(reversed);
                play.startReplay(ADMISSION,()->{
                    if(reads.incrementAndGet()==1&&(observed.size()<current.size()||!bytes(observed.subList(0,current.size()),current)))
                        throw new AssertionError("initial scoreboard was not emitted before input");
                    return null;
                });
                play.tick(0);
                if(openings.get()!=1||reads.get()==0||!bytes(observed.subList(0,current.size()),current))
                    throw new AssertionError("missing committed first-play snapshot");
                int before=observed.size();
                play.tick(50);
                if(openings.get()!=1)throw new AssertionError("session opened twice");
                int teamId=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"set_player_team");
                for(var body:observed.subList(before,observed.size()))if(new PacketReader(body).varInt()==teamId)
                    throw new AssertionError("duplicate team Add");
                // Ordinary live team update still traverses the same output queue after initialization.
                var access=new PreparedCohortService.CommandAccess(){
                    public boolean give(List<UUID> ids,ScalarItemStacks.Stack item,int count){throw new AssertionError();}
                    public void broadcast(List<byte[]> packets){if(!play.emitPreparedPeer(packets))throw new AssertionError("owner not active");}
                };
                before=observed.size();
                command(board,"team modify blue color reset",access);
                if(observed.size()!=before+1||
                        !(PlayTeamPackets.decode(observed.getLast()).action() instanceof PlayTeamPackets.Update update)
                        ||update.parameters().color().isPresent())throw new AssertionError("live update order");
                play.shutdownOnCoordinator();
            }
            System.out.println("fresh committed board (teams before objectives/scores) exactly once before first input; later Update only; duplicate/phase/packet refusals");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
