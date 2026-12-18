package calcite.runtime;

import java.util.ArrayList;
import java.util.List;
import calcite.game.ChunkTickets;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;

public final class ChunkTicketsTest {
    static void eq(Object a,Object b){if(!java.util.Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    public static void main(String[] args){
        var log=new ArrayList<String>();
        var s=new ChunkTickets((sim,key,level,only)->log.add(sim+":"+key+":"+level+":"+only));
        eq(s.level(0,false),45);eq(s.force(0,true),true);eq(s.force(0,true),false);
        eq(log,List.of("true:0:31:true","false:0:31:true"));eq(s.anchors(2),List.of(new RegionLayout.Ticket(2,0,0,1)));
        s.add(0,new Ticket(Type.PORTAL,27));eq(s.anchors(2).getFirst().radius(),5);
        s.remove(0,Type.PORTAL,27);s.deactivate();eq(s.forcedChunks(),List.of());eq(s.anchors(0),List.of());
        s.activate();eq(s.forcedChunks(),List.of(0L));eq(s.level(0,true),31);
        s.add(2,new Ticket(Type.PLAYER_SIMULATION,20));eq(s.anchors(0).size(),1);
        s.add(10,new Ticket(Type.UNKNOWN,29));s.add(20,new Ticket(Type.SPAWN_SEARCH,30));
        s.purge(k->false);s.purge(k->false);eq(s.level(10,false),45);eq(s.level(20,false),30);
        s.purge(k->true);s.purge(k->true);eq(s.level(20,false),45);
        System.out.println("Chunk ticket trackers, anchors, forced chunks, deactivation and expiry passed");
    }
}
