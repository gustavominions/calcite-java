package calcite.runtime;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import java.util.List;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.UUID;

/** Final real owner turn, distinct from a world tick and before player/world drains. */
record StockShutdownReceipt(long ticks,boolean healthy,List<Peer> peers) {
    static final int TAG=253;
    record Peer(long connection,UUID player,int entity){}
    StockShutdownReceipt{
        peers=List.copyOf(peers);
        if(ticks<0||peers.size()>4096||!healthy&&!peers.isEmpty()||
                new HashSet<>(peers.stream().map(Peer::connection).toList()).size()!=peers.size()||
                new HashSet<>(peers.stream().map(Peer::player).toList()).size()!=peers.size())
            throw new IllegalArgumentException("invalid stock shutdown roster");
        int last=-1;
        for(var p:peers){
            if(p.connection()<0||p.entity()<=last||p.player()==null)throw new IllegalArgumentException("invalid stock shutdown order");
            last=p.entity();
        }
    }
    byte[] encode(){
        var w=new PacketWriter().varLong(ticks).bool(healthy).varInt(peers.size());
        for(var p:peers)w.varLong(p.connection()).uuid(p.player()).varInt(p.entity());
        return w.toByteArray();
    }
    static StockShutdownReceipt decode(byte[] bytes)throws ProtocolException{
        var r=new PacketReader(bytes);long ticks=r.varLong();int bit=r.u8(),n=r.count(4096);
        if(bit>1)throw new ProtocolException("invalid stock shutdown health");
        var peers=new ArrayList<Peer>(n);
        for(int i=0;i<n;i++)peers.add(new Peer(r.varLong(),r.uuid(),r.varInt()));
        r.finish();
        try{return new StockShutdownReceipt(ticks,bit==1,peers);}
        catch(IllegalArgumentException invalid){throw new ProtocolException("invalid stock shutdown receipt");}
    }
}
