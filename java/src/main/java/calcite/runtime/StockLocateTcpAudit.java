package calcite.runtime;

import calcite.world.SavedWorldStart;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.ToIntFunction;

/** Explicit private stock capture/replay owner. No public dispatch opens this owner. */
final class StockLocateTcpAudit implements AutoCloseable {
    private final TicketedStockLevel level;
    private final int dimension;
    private final ReplayInputTape tape;
    private final Set<String> names;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private TicketedStockLevel.PendingLocateCommand phase;
    private PreparedWorldPlay source;
    private UUID player;
    private boolean feedback,answered,closed;
    static StockLocateTcpAudit open(SavedWorldStart save,PreparedCohortService.TicketedWorld world,ReplayInputTape tape)throws IOException{
        if(!tape.stockLocateAudit())throw new IllegalStateException("private locate audit not enabled");
        for(int d=0;d<save.realms().size();d++){
            String name=save.realms().get(d).name();
            if(name.equals("minecraft:the_nether")){
                var level=world.locateLevel(name);
                if(level.isPresent()){
                    var names=level.orElseThrow().knownLocateNames();
                    if(!names.isEmpty())return new StockLocateTcpAudit(level.orElseThrow(),d,tape,names);
                }
            }
        }
        throw new IOException("private locate fixture lacks supported stock Nether");
    }
    private StockLocateTcpAudit(TicketedStockLevel level,int dimension,ReplayInputTape tape,Set<String> names){
        this.level=level;this.dimension=dimension;this.tape=tape;this.names=Set.copyOf(names);
    }
    Set<String> names(String dim){return dim.equals("minecraft:the_nether")?names:Set.of();}
    boolean queue(String command,int permission,PreparedCohortService.Player source,PreparedWorldPlay connection,boolean feedback)throws IOException{
        if(closed||phase!=null)return false;
        var started=level.submitLocateCommand(command,permission,source,worker,tape,dimension);
        if(started.isEmpty())return false;
        phase=started.orElseThrow();this.source=connection;player=source.id();this.feedback=feedback;answered=false;
        return true;
    }
    /** Native locates_in consumes the reads queue before newly answered searches. */
    void afterPeers()throws IOException{
        if(phase==null)return;
        if(answered){
            if(phase.pollReads()){phase.close();phase=null;source=null;player=null;}
            return;
        }
        var got=phase.pollAnswer();
        if(got.isEmpty())return;
        answered=true;
        if(feedback&&source.peerState().filter(s->s.tab().id().equals(player)).isPresent())
            source.sendSystemChat(List.of(StockLocateCommand.response(got.orElseThrow())));
    }
    /** Replay command callback still goes through the verified Play command parser
     * and current peer identity/permission; only this one direct command exists. */
    void bindReplay(PreparedWorldPlay peer,ToIntFunction<UUID> operator){
        peer.withCohortCommand(new PreparedWorldPlay.PeerCommand(){
            @Override public int permission(){
                return peer.peerState().map(s->operator.applyAsInt(s.tab().id())).orElse(0);
            }
            @Override public Set<String> commandRegistryNames(String registry){
                if(!registry.equals(StockLocateCommand.REGISTRY)||permission()<2||permission()>4)return null;
                var current=peer.peerState().orElse(null);if(current==null)return null;
                var names=names(current.dimension());return names.isEmpty()?null:names;
            }
            @Override public Optional<List<byte[]>> execute(String command)throws IOException{
                var s=peer.peerState().orElse(null);if(s==null)return Optional.empty();
                int permission=operator.applyAsInt(s.tab().id());
                var player=new PreparedCohortService.Player(s.tab().id(),s.tab().name(),s.entity(),s.dimension(),s.motion(),
                        s.level(),s.food(),s.saturation(),s.selectedSlot(),s.health());
                return StockLocateCommand.execute(command,permission,true,player,new PreparedCohortService.CommandAccess(){
                    @Override public boolean give(List<UUID> ids,calcite.wire.ScalarItemStacks.Stack item,int count){return false;}
                    @Override public boolean queuePrivateLocate(String requested,boolean feedback)throws IOException{
                        var current=peer.peerState().orElse(null);
                        if(!requested.equals(command)||current==null||current.entity()!=s.entity()||
                                !current.tab().id().equals(s.tab().id())||!current.dimension().equals(s.dimension())||
                                !current.motion().position().equals(s.motion().position()))return false;
                        return queue(requested,permission,player,peer,feedback);
                    }
                });
            }
        });
    }
    @Override public void close(){
        if(closed)return;closed=true;
        RuntimeException failure=null;
        try{if(phase!=null){phase.close();phase=null;}}
        catch(RuntimeException error){failure=error;}
        finally{
            worker.shutdownNow();
            try{
                if(!worker.awaitTermination(10,TimeUnit.SECONDS)){
                    var error=new IllegalStateException("private locate worker did not stop");
                    if(failure==null)failure=error;else failure.addSuppressed(error);
                }
            }catch(InterruptedException interrupted){
                Thread.currentThread().interrupt();
                var error=new IllegalStateException("private locate owner stop interrupted",interrupted);
                if(failure==null)failure=error;else failure.addSuppressed(error);
            }
        }
        if(failure!=null)throw failure;
    }
}
